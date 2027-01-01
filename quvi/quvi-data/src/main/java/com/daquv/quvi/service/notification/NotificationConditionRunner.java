package com.daquv.quvi.service.notification;

import com.daquv.quvi.agent.nl2sql.tool.DbSourceFailure;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationQueryExecutor.FederationException;
import com.daquv.quvi.service.sql.OutsideSemanticSchemaException;
import com.daquv.quvi.service.sql.SemanticSchemaRefusal;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.sqlast.ParseException;
import com.daquv.quvi.sqlast.Token;
import com.daquv.quvi.sqlast.TokenType;
import com.daquv.quvi.sqlast.dialect.Dialect;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 받는 곳에 건 SQL 조건 하나를 부른 사람의 신원으로 돌린다 — 행이 하나라도 나오면 맞은 것이다.
 *
 * <p>실행은 Data Endpoint 와 같은 길이다: 저장된 binding 의 DB Source를 부른 사람의 Universe 에 대어 보고(다르면 돌리지 않는다),
 * 실행 시점의 Access Rule·Code Mapping·이름 해석을 main 기준으로 건다. 결과 행은 어디에도 남기지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationConditionRunner {

    static final String UNEXPECTED_FAILURE = "조건을 확인하지 못했습니다.";

    // 주석을 걷고 본 첫 낱말 — 조건은 SELECT 하나다. 실제 쓰기 차단은 고객 DB 계정·승인이 지고, 이것은 잘못 넣은 문장을 일찍 막는다.
    // 요청 시점에는 binding 의 방언을 모르므로 한 방언으로 읽는다 — 문자열·인용 식별자·주석 안의 `;` 를 문장 경계로 세지 않으려는 것뿐이다.
    private static final Dialect CONDITION_READER = Dialect.of("postgres");
    private static final Pattern LEADING_COMMENTS = Pattern.compile("^(\\s+|--[^\\n]*(\\n|$)|/\\*.*?\\*/)+", Pattern.DOTALL);

    private final DbSourceService dbConnectionService;
    private final FederationQueryExecutor federationQueryExecutor;

    /**
     * @param failure 확인하지 못한 까닭 — 있으면 {@code met} 은 뜻이 없다. "맞지 않음"으로 읽지 않는다
     * @param rows    셀 수 있었던 행 수(앞 한 행에서 멈출 수 있어 전체가 아닐 수 있다)
     * @param more    소스가 앞 행만 돌려주고 뒤에 더 있다고 밝혔다 — {@code rows} 는 받은 행까지 센 하한이다
     */
    public record Check(boolean met, long rows, boolean more, String failure) {
        static Check failed(String failure) {
            return new Check(false, 0, false, failure);
        }
    }

    /**
     * @param userId 이 조건을 돌릴 신원 — 그 사람의 Universe 가 binding 의 Universe 와 달라야 하면 실패다
     * @param countAll 행을 끝까지 셀까([조건 시험]) — 알림 판정은 첫 행에서 멈춘다
     */
    public Check check(String userId, String sql, Long universeSourceId, boolean countAll) {
        String invalid = selectOnlyProblem(sql);
        if (invalid != null) return Check.failed(invalid);
        try {
            DbSource connection = dbConnectionService.dbSourceForTurn(userId, universeSourceId)
                    .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "no DB source is available"));
            Counter counter = new Counter(countAll);
            FederationQueryExecutor.ShapedStream stream = federationQueryExecutor.executeShapedStreaming(sql, connection,
                    "notification-condition:" + UUID.randomUUID(), userId, FederationQueryExecutor.REPORT_STREAM_BATCH,
                    counter);
            return new Check(counter.rows > 0, counter.rows, stream.sourceCut(), null);
        } catch (OutsideSemanticSchemaException e) {
            return Check.failed(outsideSemanticSchema(e.refusal()));
        } catch (RuntimeException e) {
            String refusal = refusalOf(e);
            if (refusal == null) {
                // Trigger·MCP Event 의 알림은 요청 밖에서도 돈다 — 이어 줄 ID 가 없으면 여기서 만든다.
                String errorId = Optional.ofNullable(AgentExceptions.currentReferenceId())
                        .orElseGet(AgentExceptions::newReferenceId);
                logIncident(errorId, userId, universeSourceId, e);
                return Check.failed(AgentExceptions.withReference(UNEXPECTED_FAILURE, errorId, UiLanguage.KO));
            }
            logRefusal(userId, universeSourceId, e);
            return Check.failed(refusal.length() > 300 ? refusal.substring(0, 300) : refusal);
        }
    }

    // 조건을 쓴 사람이 고칠 거절(관문·Query Guard·DB 의 문장 거부)이면 그 문장, 아니면 null — 연결·pool·federation·코드 실패의
    // 원문에는 내부 주소·경로가 실린다.
    private static String refusalOf(RuntimeException e) {
        // 실행 중 끊긴 연결도 문장 거부(4xx)로 감싸여 온다.
        if (ToolResponse.DB_CONNECTION_FAILED.equals(DbSourceFailure.codeOf(e))) return null;
        if (e instanceof FederationException fe
                && (fe.getKind() == FederationException.Kind.GATE_BLOCKED
                        || fe.getKind() == FederationException.Kind.SCOPE_LIMIT)) {
            return fe.getMessage();
        }
        String argument = GlobalExceptionHandler.argumentRefusalMessage(e);
        if (argument != null) return argument;
        return AgentExceptions.isWrittenForUser(e) ? AgentExceptions.userMessage(e, null) : null;
    }

    // 관문의 거절 문구는 SQL 을 고쳐 쓸 agent 에게 하는 말이다 — 조건을 쓰는 사람은 운영자라 무엇을 고칠지를 화면 말로 준다.
    static String outsideSemanticSchema(SemanticSchemaRefusal refusal) {
        String names = refusal.names().stream().map(name -> "'" + name + "'").collect(Collectors.joining(", "));
        return SemanticSchemaRefusal.UNKNOWN_TABLE.equals(refusal.code())
                ? "Semantic Layer 에 없는 table 입니다: " + names + " — 조건이 Semantic Table 만 읽게 고치세요."
                : "읽는 Semantic Table 의 INCLUDED Semantic Column 이 아닌 column 입니다: " + names
                        + " — 조건이 INCLUDED Semantic Column 만 쓰게 고치세요.";
    }

    // 조합 오류 원문은 적재한 행의 원본 값과 문장을 되풀이한다 — 문구에서 값을 걷어 낸 것도 cause 에는 원문이 남아 있어, 예외를
    // 넘기면 stack 이 되살린다.
    private static void logIncident(String errorId, String userId, Long universeSourceId, Throwable e) {
        FederationException assembly = null;
        StringJoiner causes = new StringJoiner("<");
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            causes.add(t.getClass().getSimpleName());
            if (assembly == null && t instanceof FederationException fe
                    && fe.getKind() == FederationException.Kind.ASSEMBLY_FAILED) {
                assembly = fe;
            }
        }
        if (assembly == null) {
            log.error("[notification] 조건 확인 실패 [오류 ID: {}] (userId={}, universeSourceId={})", errorId, userId,
                    universeSourceId, e);
            return;
        }
        log.error("[notification] 조건 확인 실패 [오류 ID: {}] (userId={}, universeSourceId={}): 조합 오류 원문 생략 (chars={},"
                        + " errorType={}, causes={})", errorId, userId, universeSourceId,
                assembly.getMessage() == null ? 0 : assembly.getMessage().length(), assembly.assemblyErrorType(), causes);
    }

    // DB 거부 원문은 문장 조각과 조건 값(부른 사람의 신원으로 본 행의 값 포함)을 되풀이한다 — 로그에는 원인 type·SQLState·길이만
    // 남기고, 원문은 Check 의 failure 로 부른 쪽에 돌려준다.
    private static void logRefusal(String userId, Long universeSourceId, Throwable e) {
        SQLException sqlError = null;
        StringJoiner causes = new StringJoiner("<");
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            causes.add(t.getClass().getSimpleName());
            if (sqlError == null && t instanceof SQLException se) {
                sqlError = se;
            }
        }
        log.info("[notification] 조건 확인 거절 (userId={}, universeSourceId={}): 원문 생략 (chars={}, sqlState={}, causes={})",
                userId, universeSourceId, e.getMessage() == null ? 0 : e.getMessage().length(),
                sqlError == null ? null : sqlError.getSQLState(), causes);
    }

    /** SELECT(또는 WITH … SELECT) 하나가 아니면 그 까닭. 맞으면 null. */
    public static String selectOnlyProblem(String sql) {
        if (sql == null || sql.isBlank()) return "the condition SQL is empty";
        List<Token> tokens;
        try {
            tokens = CONDITION_READER.tokenizer(sql).tokenize().stream()
                    .filter(t -> t.type() != TokenType.EOF && t.type() != TokenType.HINT)
                    .toList();
        } catch (ParseException e) {
            // 이 방언으로 못 읽는 SQL(다른 방언의 인용·이스케이프)은 글자로 본다 — 토큰으로 읽기 전보다 느슨해지지 않는다.
            return rawSelectOnlyProblem(sql);
        }
        int end = tokens.size();
        while (end > 0 && tokens.get(end - 1).type() == TokenType.SEMICOLON) end--;
        if (end == 0) return "a condition is a single SELECT";
        String head = tokens.get(0).text().toUpperCase(Locale.ROOT);
        if (!head.equals("SELECT") && !head.equals("WITH")) return "a condition is a single SELECT";
        for (int i = 0; i < end; i++) {
            if (tokens.get(i).type() == TokenType.SEMICOLON) return "a condition is a single statement";
        }
        return null;
    }

    private static String rawSelectOnlyProblem(String sql) {
        String body = LEADING_COMMENTS.matcher(sql).replaceFirst("").strip();
        while (body.endsWith(";")) body = body.substring(0, body.length() - 1).strip();
        String head = body.split("\\s+", 2)[0].toUpperCase(Locale.ROOT);
        if (!head.equals("SELECT") && !head.equals("WITH")) return "a condition is a single SELECT";
        if (body.contains(";")) return "a condition is a single statement";
        return null;
    }

    private static final class Counter implements SqlExecutor.RowBatchHandler {
        private final boolean countAll;
        private long rows;

        private Counter(boolean countAll) {
            this.countAll = countAll;
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            if (batch != null) rows += batch.size();
        }

        @Override
        public boolean wantsMore() {
            return countAll || rows == 0;
        }

        @Override
        public void onRestSkipped(long totalRows, List<Object[]> lastRows) {
            rows = Math.max(rows, totalRows);
        }
    }
}
