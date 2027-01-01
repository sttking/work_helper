package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.CancelMessages;
import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.nl2sql.tool.DbSourceFailure;
import com.daquv.quvi.agent.nl2sql.tool.dto.ExecuteSqlArgs;
import com.daquv.quvi.agent.tool.ExecuteSqlState.StartCoordinate;
import com.daquv.quvi.agent.tool.dto.ConfirmCard;
import com.daquv.quvi.agent.tool.dto.WriteAskData;
import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.AccessRefusalException;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.dbbrowse.AgentWriteService;
import com.daquv.quvi.service.document.DocumentFunctionRunner;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.ConvertedSqlRejectedException;
import com.daquv.quvi.service.sql.PresentationConfig;
import com.daquv.quvi.service.sql.ResultPresentation;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.StatementCancelBinding;
import com.daquv.quvi.util.CancelScope;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;

import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientConnectionException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 질의 agent 밖의 ExecuteSql — operator tools 와 MCP 데이터 표면. 질의 agent 와 같은 도구 이름·인자를 받고 실행은
 * {@link AgentSqlService} 가 한다. 보관(load)은 이 state 의 Query Scope(세션 하나)에 살고, 그 자리가 없는 호출은 보관하지
 * 않는다. 읽기 전용이 아닌 문장은 읽기 길에 들지 않고 {@link AgentWriteService} 가 거절하거나 사람에게 묻거나, 사람이 승인한
 * 호출이면 돈다.
 */
@Slf4j
public class ExecuteSqlHandler extends AbstractToolHandler<ExecuteSqlState, ExecuteSqlArgs> {

    // 한 page 를 위해 DB 에서 읽는 행 — 글자 예산이 실제 page 를 정하고, 이 값은 예산이 넉넉할 때의 바닥이다.
    private static final int PAGE_READ_ROWS = 1000;

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    // null 이면 실행 자리가 없는 조립(factory 를 직접 부르는 테스트) — 호출이 NOT_CONFIGURED 로 끝난다.
    private final AgentSqlService agentSql;
    // 시작점이 없는 state(MCP 데이터 표면)만 쓴다 — 시작점에서 푼 state 에 이 값을 대면 turn 중에 소스가 바뀐다.
    private final Function<String, DbSource> defaultConnection;
    private final ReadBudget fallbackBudget;
    // 결과 page 의 크기 — 읽기 예산은 문서 본문(DOCUMENT_READ)의 양만 정한다.
    private final PresentationConfig presentation;
    // null 이면 쓰기를 가를 자리가 없는 조립 — 읽기 전용이 아닌 문장은 읽기 길의 판정이 지금처럼 거절한다.
    private final AgentWriteService writes;

    // 쓰기의 줄은 AgentWriteService 가 남긴다 — dispatcher 가 같은 호출을 조회 줄로 또 남기지 않게, 같은 스레드에서 이어 묻는
    // recordedElsewhere 에 알린다.
    private static final ThreadLocal<Boolean> WRITE_RECORDED = new ThreadLocal<>();

    /** @param fallbackBudget turn 시작에 모델의 예산이 정해지지 않은 호출(MCP)이 쓰는 예산 */
    public ExecuteSqlHandler(AgentSqlService agentSql, Function<String, DbSource> defaultConnection,
                                ReadBudget fallbackBudget) {
        this(agentSql, defaultConnection, fallbackBudget, null);
    }

    public ExecuteSqlHandler(AgentSqlService agentSql, Function<String, DbSource> defaultConnection,
                                ReadBudget fallbackBudget, AgentWriteService writes) {
        this(agentSql, defaultConnection, fallbackBudget, writes, PresentationConfig.EXEC_SQL);
    }

    public ExecuteSqlHandler(AgentSqlService agentSql, Function<String, DbSource> defaultConnection,
                                ReadBudget fallbackBudget, AgentWriteService writes,
                                PresentationConfig presentation) {
        super(ExecuteSqlArgs.class);
        this.agentSql = agentSql;
        this.defaultConnection = defaultConnection;
        this.fallbackBudget = fallbackBudget;
        this.writes = writes;
        this.presentation = presentation;
    }

    @Override
    public boolean recordedElsewhere(String toolName, String response) {
        boolean recorded = Boolean.TRUE.equals(WRITE_RECORDED.get());
        WRITE_RECORDED.remove();
        return recorded;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EXECUTE_SQL.matches(toolName);
    }

    // 함께 낸 호출은 차례로 돈다 — 한 Query Scope 를 같이 쓰므로, 같은 묶음의 보관이 그 결과를 읽는 조립보다 먼저 끝나야 한다.
    @Override
    public boolean concurrentSafe(String toolName) {
        return false;
    }

    @Override
    protected String handle(ExecuteSqlState state, String toolName, ExecuteSqlArgs args) throws Exception {
        WRITE_RECORDED.remove();
        if (agentSql == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "This deployment has no place to run SQL.");
        }
        if (args == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "sql is required");
        }
        String userId = state.getUserId();
        if (userId == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "userId is not set in AgentState");
        }

        int resultIndex;
        int offset;
        String sql;
        if (args.continuesReading()) {
            if ((args.sql() != null && !args.sql().isBlank()) || args.wantsLoad()) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                        "To continue reading (resultIndex), do not pass sql or load — pass only the resultIndex and nextOffset "
                                + "from the earlier response.");
            }
            sql = state.executedSqlAt(args.resultIndex());
            if (sql == null) {
                return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                        "No SQL was run with resultIndex " + args.resultIndex() + " — pass the value an earlier response returned.");
            }
            resultIndex = args.resultIndex();
            offset = args.offset() == null ? 0 : Math.max(0, args.offset());
        } else {
            if (args.sql() == null || args.sql().isBlank()) {
                return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "sql is required");
            }
            sql = args.sql();
            resultIndex = -1;
            offset = 0;
        }

        StartCoordinate start = state.getStartCoordinate();
        DbSource conn = start != null ? start.source() : defaultConnection.apply(userId);
        if (conn == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "This operator's Universe has no DB Source.");
        }
        RequestAttributes carried = state.agentContext().getRequestAttributes();
        boolean carry = carried != null && !carried.isEmpty();
        // 이어 읽기는 이미 읽기로 돈 문장이다.
        if (writes != null && resultIndex < 0) {
            String written = write(state, toolName, args, conn, userId, sql, carry ? carried : null);
            if (written != null) {
                return written;
            }
        }
        ReadBudget budget = state.getReadBudget() != null ? state.getReadBudget() : fallbackBudget;
        // 이어 읽기는 보관하지 않는다 — 보관은 처음 실행에서 끝났고, 같은 행은 원본에서 다시 읽는다.
        AgentSqlService.Statement statement = AgentSqlService.Statement.of(conn, userId, state.getVersionId(), sql)
                .inScope(state.getQueryScope(), resultIndex < 0 && args.wantsLoad(), DocumentFunctionRunner.readChars(budget));

        // 관문은 권한 속성을 스레드에서 읽는다. agent 스레드에는 요청 스코프가 없어 접속이 실어 온 값을 state 에서
        // 세운다. state 가 비었으면(MCP 처럼 요청 스레드에서 부르는 표면) 그 스레드에 선 값을 그대로 두고, 세웠으면
        // 끝나고 원래 값으로 돌린다.
        AgentSqlService.Result result;
        // turn 의 중지는 DB 로 나간 문장을 그 자리에서 끊는다 — 플래그만으로는 결과나 실행 시간 상한이 올 때까지 연결을 문다.
        CancelScope turnCancel = state.agentContext().getCancelScope();
        try (CancelScope.Registration bound = StatementCancelBinding.bind(turnCancel)) {
            Supplier<AgentSqlService.Result> read = () -> agentSql.read(statement, offset, PAGE_READ_ROWS, false);
            result = carry ? RequestAttributeContext.supplyWith(carried, read) : read.get();
        } catch (Exception e) {
            // 중지가 끊은 실행은 SQL 오류가 아니다 — 오류로 알리면 문장을 고쳐 다시 돌릴 거리로 읽힌다.
            if (turnCancel != null && turnCancel.isCancelled()) {
                return ToolResponse.error(ToolResponse.INTERNAL_ERROR, CancelMessages.OPERATOR);
            }
            return failure(e, userId);
        }
        // 실패한 문장은 이어 읽을 대상이 아니라 번호를 주지 않는다.
        if (resultIndex < 0) {
            resultIndex = state.recordExecutedSql(sql);
        }
        Map<String, Object> data = page(result.rows(), resultIndex, offset, presentation.getFullViewMaxChars());
        // 이어 읽기는 이미 돌려준 결과의 다음 page 라 분해를 다시 싣지 않는다.
        JsonNode breakdown = args.continuesReading() ? null : shownBreakdown(result.breakdown());
        if (breakdown != null) {
            data.put("queryBreakdown", breakdown);
        }
        if (result.load() != null) {
            putLoad(data, result.load());
        }
        return ToolResponse.success(data);
    }

    /** 읽기 전용이 아닌 문장이면 그 응답 — 읽기면 null 이고 읽기 길이 돈다. */
    private String write(ExecuteSqlState state, String toolName, ExecuteSqlArgs args, DbSource conn, String userId,
                         String sql, RequestAttributes carried) {
        Supplier<Optional<AgentWriteService.Write>> recognize =
                () -> writes.recognize(conn, userId, state.getVersionId(), sql);
        Optional<AgentWriteService.Write> write = carried != null
                ? RequestAttributeContext.supplyWith(carried, recognize) : recognize.get();
        if (write.isEmpty()) {
            return null;
        }
        // 쓰지 않는 자리의 쓰기는 물을 사람이 없는 쓰기와 같은 줄로 거절한다 — 그 줄이 남고, 까닭만 그 자리의 것이다.
        String refusal = state.writeRefusal();
        AgentWriteService.Mode mode = refusal != null ? AgentWriteService.Mode.NO_ONE_TO_ASK
                : state.approvesWrite() ? AgentWriteService.Mode.APPROVED
                : state.canAskPerson() ? AgentWriteService.Mode.ASK : AgentWriteService.Mode.NO_ONE_TO_ASK;
        String actor = state.agentContext().getAuditActor() != null ? state.agentContext().getAuditActor() : userId;
        AgentWriteService.Response response;
        // 쓰기 서비스는 받은 쓰기마다 줄을 남긴다 — 실행이 던져도 그 실패의 줄이 남았다.
        WRITE_RECORDED.set(Boolean.TRUE);
        // turn 의 중지는 돌고 있는 쓰기도 끊는다 — 끊긴 transaction 은 rollback 된다.
        try (CancelScope.Registration bound = StatementCancelBinding.bind(state.agentContext().getCancelScope())) {
            Supplier<AgentWriteService.Response> respond = () -> writes.respond(write.get(), mode, actor,
                    state.writeTrail());
            response = carried != null ? RequestAttributeContext.supplyWith(carried, respond) : respond.get();
        }
        if (response.refused()) {
            return ToolResponse.error(response.grade() != null ? response.grade() : ToolResponse.INVALID_ARGUMENT,
                    refusal != null && response.refusal() == AgentWriteService.Refusal.NO_ONE_TO_ASK ? refusal
                            : response.message());
        }
        if (response.run() != null) {
            if (!response.run().committed()) {
                return ToolResponse.error(ToolResponse.SQL_EXECUTION_ERROR, response.message());
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("applied", true);
            data.put("message", response.message());
            List<Map<String, Object>> statements = new ArrayList<>();
            List<Long> changed = response.run().rowsChanged();
            for (int i = 0; i < changed.size(); i++) {
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("statement", i + 1);
                one.put("rowsChanged", changed.get(i));
                statements.add(one);
            }
            data.put("statements", statements);
            return ToolResponse.success(data);
        }
        AgentWriteService.Ask ask = response.ask();
        ConfirmCard card = new ConfirmCard(ToolName.of(toolName).map(ToolName::wire).orElse(toolName),
                state.getVersionId(), argumentsOf(args));
        return ToolResponse.success(new WriteAskData(response.message(), false, true, ask.targets(),
                ask.writeBreakdown(), card));
    }

    // 카드가 실을 호출의 인자 — 넘어온 그대로이고 빈 칸은 싣지 않는다.
    private static Map<String, Object> argumentsOf(ExecuteSqlArgs args) {
        Map<String, Object> given = MAPPER.convertValue(args, new TypeReference<Map<String, Object>>() { });
        Map<String, Object> out = new LinkedHashMap<>();
        given.forEach((k, v) -> {
            if (v != null) {
                out.put(k, v);
            }
        });
        return out;
    }

    // deep 은 Column Label 이 읽는 기계용 키다 — 버킷과 partial 의 뜻은 그것 없이도 같고, 읽는 쪽 model 의 token 만 쓴다.
    private static JsonNode shownBreakdown(JsonNode breakdown) {
        if (!(breakdown instanceof ObjectNode object) || object.isEmpty()) {
            return null;
        }
        ObjectNode shown = object.deepCopy();
        shown.remove("deep");
        return shown;
    }

    private static String failure(Exception e, String userId) throws Exception {
        // 함정: 연결 실패도 SQLException 이고 추출 실패의 거절에도 실려 오므로, 원인 사슬을 보는 다른 분기보다 먼저 가른다.
        String connectionFailure = connectionFailure(e);
        if (connectionFailure != null) {
            // 드라이버 원문은 접속 주소·계정을 담는다 — agent 에는 질의 agent 와 같은 정해진 문구만 싣고 원문은 로그에 둔다.
            log.error("ExecuteSql(operator tools) DB 연결 실패 - userId: {}", userId, e);
            // agent(operator tools·MCP 데이터 표면을 부른 밖의 agent)가 읽는 tool 응답이다 — 사람의 화면 언어를 따르지 않고 종전 한국어판 그대로.
            return ToolResponse.error(connectionFailure, DbSourceFailure.notice(connectionFailure, null));
        }
        // 추출 실패의 거절에도 원인으로 실려 오므로 그 분기보다 먼저 가른다 — 질의 agent 와 같은 code 로 낸다.
        String executeAsRefused = DbSourceFailure.executeAsRefusedResponse(e);
        if (executeAsRefused != null) {
            log.info("ExecuteSql(operator tools) 실행 주체 전환 거절 - userId: {}, err: {}", userId, e.toString());
            return executeAsRefused;
        }
        if (e instanceof AgentSqlService.Refusal refusal) {
            return ToolResponse.error(refusal.code(), refusal.getMessage());
        }
        if (e instanceof AccessRefusalException refusal) {
            // 열 권한·table 거부와 규칙 적용 불가는 행동 가능성이 반대라 질의 agent 와 같은 code 로 가른다.
            return ToolResponse.error(refusal.getCode(), refusal.getMessage());
        }
        if (e instanceof ConvertedSqlRejectedException rejected) {
            // 실패도 바뀐 문장을 싣는다 — agent 는 자기 SQL 이 어떻게 바뀌어 돌았는지 몰라도 되고, 고칠 재료는 바뀐 본문이다.
            String code = errorCode(rejected);
            return ToolResponse.error(code != null ? code : ToolResponse.SQL_EXECUTION_ERROR, rejected.getMessage()
                    + convertedSqlNote(rejected));
        }
        if (e instanceof BusinessException business) {
            String code = errorCode(business);
            if (code == null) {
                // 문장 거절이 아닌 업무 예외는 모든 handler 의 규칙을 따른다 — 4xx 는 부모 handler 가 INVALID_ARGUMENT, server 쪽
                // status 는 dispatcher 가 INTERNAL_ERROR 로 답한다. SQL 오류로 알리면 고쳐서 풀리지 않는 실패를 문장 탓으로 읽는다.
                throw business;
            }
            return ToolResponse.error(code, business.getMessage());
        }
        // agent 가 쓴 SQL 을 DB 가 거절한 것만 SQL 오류다. 그 밖(substrate 사고, 코드 결함)은 dispatcher 가 stack 과 함께
        // ERROR 로 남기고 INTERNAL_ERROR 로 답한다 — SQL 오류로 알리면 agent 는 멀쩡한 문장을 고쳐 다시 돌린다.
        // 연결과 무관한 driver 오류는 SQL 거절과 같은 SQLException 이라 가르지 못하고 SQL 오류에 남는다.
        if (!DbSourceFailure.rejectedByDb(e)) {
            throw e;
        }
        logDbRefusal(userId, e);
        return ToolResponse.error(ToolResponse.SQL_EXECUTION_ERROR, e.getMessage());
    }

    // Access Rule 이 들어간 문장은 규칙이 빠진 본문만 보일 수 있다 — 그 사실을 알리지 않으면 agent 는 규칙 안의 table 을 짚은 DB
    // 오류를 자기 SQL 탓으로 읽고 멀쩡한 문장을 고친다.
    private static String convertedSqlNote(ConvertedSqlRejectedException rejected) throws JsonProcessingException {
        if (!rejected.accessApplied()) {
            return "\n\nSQL as it ran (after Semantic Layer rewrites): " + rejected.convertedSql();
        }
        String note = "\n\nSQL after Semantic Layer rewrites, before Access Rules: " + rejected.convertedSql()
                + "\n\nAn Access Rule was added to this SQL before it ran, so the SQL above is not the exact text that ran. "
                + "An error about a table or column that is not in it may come from the Access Rule, not from your SQL.";
        return rejected.accessRules() == null ? note
                : note + " accessRules: " + MAPPER.writeValueAsString(rejected.accessRules());
    }

    // DB 거부 원문은 문장 조각과 조건 값을 되풀이한다 — 로그에는 원인 type·SQLState·길이만 남기고, 원문은 tool 응답에만 싣는다.
    private static void logDbRefusal(String userId, Throwable e) {
        SQLException sqlError = null;
        StringJoiner causes = new StringJoiner("<");
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            causes.add(t.getClass().getSimpleName());
            if (sqlError == null && t instanceof SQLException se) {
                sqlError = se;
            }
        }
        log.info("ExecuteSql(operator tools) 실행 실패 - userId: {}: DB 거부 원문 생략 (chars={}, sqlState={}, causes={})",
                userId, e.getMessage() == null ? 0 : e.getMessage().length(),
                sqlError == null ? null : sqlError.getSQLState(), causes);
    }

    private static String connectionFailure(Throwable e) {
        String code = DbSourceFailure.codeOf(e);
        if (code != null) {
            return code;
        }
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            // pool 대기 시간 초과는 SQLSTATE 를 싣지 않을 때가 있어 DbSourceFailure 가 못 본다.
            if (t instanceof SQLTransientConnectionException || t instanceof SQLNonTransientConnectionException) {
                return ToolResponse.DB_CONNECTION_FAILED;
            }
        }
        return null;
    }

    private static void putLoad(Map<String, Object> data, AgentSqlService.Load load) {
        if (load.loadedTable() == null) {
            Map<String, Object> refused = new LinkedHashMap<>();
            refused.put("loaded", false);
            refused.put("reason", load.refusal());
            data.put("load", refused);
            return;
        }
        data.put("loadedTable", load.loadedTable());
        data.put("loadedColumns", load.loadedColumns());
        // rows 는 한 page 뿐이다 — 보관한 크기는 이 수로만 보이고, 조립 문장을 쓰기 전에 그 크기를 본다.
        data.put("rowCount", load.rowCount());
        // rows 는 코드를 이름으로 바꿔 보이지만 보관 표에는 코드가 남는다 — 알리지 않으면 agent 는 본 대로 조립 문장에 이름을 쓴다.
        if (!load.storedAsCodes().isEmpty()) {
            data.put("storedAsCodes", load.storedAsCodes());
        }
    }

    // null 이면 문장을 고쳐 풀리는 실패가 아니다.
    private static String errorCode(BusinessException e) {
        if (e.getHttpStatus() == HttpStatus.FORBIDDEN) {
            return ToolResponse.NOT_AUTHORIZED;
        }
        if (e.getHttpStatus() == HttpStatus.BAD_REQUEST) {
            return ToolResponse.INVALID_ARGUMENT;
        }
        if (e.getExceptionMessage() == ExceptionMessage.SQL_EXECUTION_FAILED
                || e.getExceptionMessage() == ExceptionMessage.PROXY_QUERY_FAILED) {
            return ToolResponse.SQL_EXECUTION_ERROR;
        }
        return null;
    }

    /**
     * 읽은 행을 글자 예산까지 싣는다(최소 한 행). 전체 행 수는 세지 않는다 — 다 읽어야 셀 수 있고, 운영자가 보려는
     * 것은 대개 앞 page 다. 더 있으면 이어 읽을 자리를 숫자와 문장으로 함께 준다.
     */
    private static Map<String, Object> page(SqlQueryResultDto result, int resultIndex, int offset, int maxChars) {
        List<Object[]> shown = new ArrayList<>();
        long used = 0;
        for (Object[] row : result.rows()) {
            used += serializedLength(row);
            if (used > maxChars && !shown.isEmpty()) {
                break;
            }
            shown.add(row);
        }
        boolean more = shown.size() < result.rows().size() || result.truncated();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("columns", result.columns().stream().map(TablePreviewDto.PreviewColumn::name).toList());
        data.put("rows", shown);
        if (offset > 0 || more) {
            data.put("offset", offset);
        }
        if (shown.isEmpty() && offset == 0) {
            data.put("notice", ResultPresentation.ZERO_ROWS_NOTICE);
        }
        if (more && resultIndex < 0) {
            data.put("notice", "rows holds rows " + (offset + 1) + " to " + (offset + shown.size())
                    + " and more rows follow, but this result could not keep a number to continue reading — "
                    + "narrow the conditions and run it again.");
        } else if (more) {
            int next = offset + shown.size();
            data.put("resultIndex", resultIndex);
            data.put("nextOffset", next);
            data.put("notice", "rows holds rows " + (offset + 1) + " to " + next + " and more rows follow — to continue reading, pass "
                    + "resultIndex=" + resultIndex + " and offset=" + next + " instead of sql.");
        }
        // 코드값 치환은 싣지 않는다 — agent 가 치환 사실도 코드값도 알면 코드를 직접 쓰게 된다.
        // 실행 직전에 풀린 이름 — 비어 있으면 쓴 이름이 그대로 돌았다.
        if (!result.resolvedNames().isEmpty()) {
            data.put("resolvedNames", result.resolvedNames());
        }
        if (result.accessRules() != null) {
            data.put("accessRules", result.accessRules());
        }
        if (!result.accessNotices().isEmpty()) {
            data.put("accessNotices", result.accessNotices());
        }
        return data;
    }

    private static long serializedLength(Object[] row) {
        try {
            return MAPPER.writeValueAsString(row).length();
        } catch (Exception e) {
            return 0;
        }
    }
}
