package com.daquv.quvi.service.dbbrowse;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.exception.DbRefusalText;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.document.DocumentFunctions;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sql.Exemption;
import com.daquv.quvi.service.sql.access.AccessDenialGrade;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.GoldSqlTemplateResolver;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.WriteBreakdown;
import com.daquv.quvi.service.sql.write.WriteAccessJudge;
import com.daquv.quvi.service.sql.write.WriteAuditLine;
import com.daquv.quvi.service.sql.write.WriteErrorKind;
import com.daquv.quvi.service.sql.write.WriteFenceLocator;
import com.daquv.quvi.service.sql.write.WriteRowRules;
import com.daquv.quvi.service.sql.write.WriteTrail;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.SqlText;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 콘솔 agent 와 MCP 데이터 표면의 ExecuteSql, 그리고 Data Endpoint 가 받은 읽기 전용이 아닌 문장 — 거절하거나, 사람에게 묻거나, 사람이 승인한 것을 그 사람으로
 * 한 transaction 에서 돈다. 질의 agent 의 ExecuteSql 은 물을 사람이 없어 받은 쓰기의 거절 줄만 이 서비스로 남긴다. 판정은 물을 때와 돌 때 매번 처음부터 다시 한다: 그 사이에 쓰기 설정·울타리가 바뀌었을 수 있다.
 * 받은 쓰기마다 Audit Log 한 줄을 남긴다({@link WriteAuditLine}).
 *
 * <p>쓰기는 Federation 분할·보관(load)·분석 함수를 지나지 않는다 — {@link AgentSqlService} 의 읽기 길에 들기 전에 여기서 갈린다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentWriteService {

    // 정의를 스스로 commit 하는 방언 — rollback 이 앞서 돈 정의를 되돌리지 못한다.
    private static final Set<String> DEFINITIONS_COMMIT_ON_THEIR_OWN = Set.of("mysql", "oracle", "snowflake",
            "sap_iq", "sybase", "clickhouse", "databricks");
    private static final Set<String> DEFINITION_VERBS = Set.of("CREATE", "ALTER", "DROP", "TRUNCATE", "RENAME",
            "COMMENT", "GRANT", "REVOKE");

    private final DbBrowseService dbBrowseService;
    private final PhysicalSqlGateway physicalSqlGateway;
    private final WriteSettingService writeSettingService;
    private final WriteFenceLocator fenceLocator;
    private final WriteRowRules rowRules;
    private final SqlExecutor sqlExecutor;
    private final ObjectProvider<QueryGuardGateService> queryGuardGate;
    private final WriteAuditLine auditLine;
    private final DbSourceService dbSourceService;

    /**
     * 받은 쓰기 하나.
     *
     * @param sql            agent 가 보낸 그대로
     * @param postProcessed  돌 문장이고 분해하는 문장이다
     * @param readOnlyRow    그렇게 가른 SX-C3 의 줄 — 0 은 줄을 가리지 않았다
     * @param readOnlyReason 읽기 전용 판정이 쓰기라고 본 까닭
     * @param nameRefusal    이름 해소가 거절한 까닭(EXPRESSION() 호출, schema 없이 둘 이상에 맞는 테이블 이름) — 없으면 null
     * @param routeRefusal   소스 판정이 거절한 까닭 — 거절하지 않았으면 null
     * @param severalSources {@code routeRefusal} 이 여러 DB Source 를 짚어서인가
     */
    public record Write(DbSource connection, String userId, Long versionId, String sql,
                        PhysicalSqlGateway.PostProcessedWrite postProcessed, int readOnlyRow, String readOnlyReason,
                        String nameRefusal, String routeRefusal, boolean severalSources) {

        String dialect() {
            return connection.resolveDialect();
        }

        public String formatted() {
            return postProcessed.sql();
        }

        public WriteBreakdown breakdown() {
            return postProcessed.breakdown();
        }

        public List<ExecutionRewrite> rewrites() {
            return postProcessed.rewrites();
        }
    }

    /** 거절한 SX-C6 의 줄 — 0 은 표의 줄이 아닌 거절이다. */
    public enum Refusal {
        WRITES_OFF(1), NAMES(2), SEVERAL_SOURCES(3), FENCED(4), ACCESS_DENIED(4), NO_ONE_TO_ASK(5), CANNOT_RUN(0);

        private final int row;

        Refusal(int row) {
            this.row = row;
        }

        public int row() {
            return row;
        }
    }

    /** 이 호출이 무엇을 할 수 있는가. */
    public enum Mode {
        /** 사람에게 물을 수 있다 — 콘솔의 카드, MCP client 의 elicitation. */
        ASK,
        /** 물을 사람이 없다 — 카드를 그릴 화면이 없는 turn. */
        NO_ONE_TO_ASK,
        /** 사람이 승인한 호출 — 카드의 [적용], MCP 의 승인한 답. */
        APPROVED
    }

    /**
     * 셋 중 하나만 차 있다.
     *
     * @param message 거절이면 agent 에게 가는 까닭, 물음이면 agent 에게 하는 말
     */
    public record Response(Refusal refusal, String message, Ask ask, SqlExecutor.WriteRun run) {

        public boolean refused() {
            return refusal != null;
        }

        /** 거절이 Access Rule 의 판정이면 읽기와 같은 정책 응답의 등급, 아니면 null. */
        public String grade() {
            return refusal == Refusal.ACCESS_DENIED ? AccessDenialGrade.ACCESS_COLUMN_DENIED : null;
        }
    }

    /**
     * @param writeBreakdown QB-C12 의 wire — 문장마다 바깥 효과·권한·못 읽은 조각이 먼저 온다
     * @param note           사람이 승인하기 전에 알아야 하는 한계(정의를 스스로 commit 하는 방언). 없으면 null
     */
    public record Ask(Map<String, Object> writeBreakdown, List<String> targets, String note) {
    }

    /**
     * 읽기 전용이 아닌 문장이면 그 쓰기. 읽기·판정하지 못한 문장·문서 함수는 empty — 읽기 길이 지금처럼 돌거나 거절한다.
     *
     * <p>판정은 먼저 기본 DB Source 의 방언으로, 쓰기로 읽히면 문장이 짚은 DB Source 의 방언으로 다시 한다 — 다른 소스의 방언으로만
     * 읽히는 조회가 기본 방언에서 못 읽혀 사람에게 물어지면 안 된다.
     */
    public Optional<Write> recognize(DbSource conn, String userId, Long versionId, String sql) {
        if (conn == null || sql == null || sql.isBlank() || DocumentFunctions.mentions(sql)) {
            return Optional.empty();
        }
        String formatted = GoldSqlTemplateResolver.resolveWithTrace(SqlText.stripStatementTerminator(sql)).sql();
        SqlReadOnlyGuard.Verdict first = physicalSqlGateway.verdictFor(formatted, conn);
        if (!first.write()) {
            return Optional.empty();
        }
        Long resolvedVersion = versionId;
        DbSource target = conn;
        String nameRefusal = null;
        SqlAnalysisService analysis = null;
        String routeRefusal = null;
        boolean severalSources = false;
        try {
            resolvedVersion = dbBrowseService.resolvedVersionId(conn, userId, versionId);
            SemanticSqlGateway.Rewritten route = dbBrowseService.writeRoute(conn, userId, formatted, resolvedVersion);
            if (route.rejected()) {
                routeRefusal = route.rejectReason();
                severalSources = route.route() != null && route.route().rejected();
                if (route.expressionRejection() != null) {
                    nameRefusal = route.expressionRejection().message();
                }
            } else {
                if (route.connection() != null) {
                    target = route.connection();
                }
                analysis = route.target() == null ? null : route.target().sqlAnalysis();
            }
        } catch (RuntimeException e) {
            // 소스를 못 가렸으면 부른 자리의 DB Source 에 남기지 않고 거절한다 — 풀지 못한 이름이 다른 소스의 같은 이름 테이블에
            // 닿아 엉뚱한 데이터를 쓸 수 있다.
            log.info("쓰기 문장의 소스 판정 실패 — 거절한다: {}", e.toString());
            routeRefusal = "the DB Source it runs on could not be decided ("
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ").";
        }
        SqlReadOnlyGuard.Verdict verdict = first;
        if (!Objects.equals(target.getId(), conn.getId())
                && !Objects.equals(target.resolveDialect(), conn.resolveDialect())) {
            verdict = physicalSqlGateway.verdictFor(formatted, target);
            if (!verdict.write()) {
                return Optional.empty();
            }
        }
        // 사람이 보는 분해·울타리·추정·실행이 모두 후처리를 마친 같은 문장을 본다.
        PhysicalSqlGateway.PostProcessedWrite postProcessed = physicalSqlGateway.postProcessWrite(sql, target, analysis);
        if (nameRefusal == null) {
            nameRefusal = postProcessed.nameRefusal();
        }
        return Optional.of(new Write(target, userId, resolvedVersion, sql, postProcessed, verdict.row(),
                verdict.reason(), nameRefusal, routeRefusal, severalSources));
    }

    /**
     * SX-C6 를 처음부터 — 거절이면 그 줄, 아니면 {@code mode} 대로 묻거나 돈다. 받은 쓰기마다 Audit Log 한 줄을 남긴다.
     *
     * @param actor 거절·물음의 행위자는 청한 사람, 승인한 호출의 행위자는 승인한 사람이다
     */
    public Response respond(Write write, Mode mode, String actor) {
        return respond(write, mode, actor, WriteTrail.NONE);
    }

    /** @param trail 줄이 함께 남기는 출처 — 물은 길, 저장한 쓰기면 그 endpoint */
    public Response respond(Write write, Mode mode, String actor, WriteTrail trail) {
        Response refused = refusal(write, mode != Mode.NO_ONE_TO_ASK, actor, trail);
        if (refused != null) {
            return refused;
        }
        if (mode == Mode.APPROVED) {
            String target = targetOf(write.connection());
            SqlExecutor.WriteRun run;
            try {
                run = run(write);
            } catch (RuntimeException e) {
                // 연결·transport 의 실패도 승인한 쓰기의 결과다 — 줄 없이 사라지면 무엇이 돌았는지 물을 곳이 없다.
                auditLine.failed(actor, target, write.connection().getDbType(), write.sql(), write.rewrites(),
                        write.readOnlyRow(), write.readOnlyReason(), e, trail);
                throw e;
            }
            auditLine.ran(actor, target, write.connection().getDbType(), write.sql(), write.rewrites(),
                    write.readOnlyRow(), write.readOnlyReason(), run, trail);
            return new Response(null, run.committed() ? ranMessage(write, run) : failedMessage(write, run), null, run);
        }
        Ask ask = askFor(write, actor, trail);
        return new Response(null, askMessage(ask), ask, null);
    }

    /**
     * SX-C6 의 거절 줄(1~5행)을 처음부터 — 거절이면 그 줄을 남기고 응답을, 아니면 null 을 돌려준다.
     *
     * @param canAsk 이 호출에서 사람에게 물을 수 있는가. 승인한 호출은 참이다
     */
    public Response refusal(Write write, boolean canAsk, String actor, WriteTrail trail) {
        Judgment judgment = judge(write);
        if (judgment == null && !canAsk) {
            judgment = new Judgment(Refusal.NO_ONE_TO_ASK, "Not run — this statement is not read-only, and it runs "
                    + "only after a person approves it; no person can be asked here. Nothing was written.");
        }
        if (judgment == null) {
            return null;
        }
        auditLine.refused(actor, targetOf(write.connection()), write.sql(), write.readOnlyRow(),
                write.readOnlyReason(), judgment.refusal().row(), judgment.message(), trail);
        return new Response(judgment.refusal(), judgment.message(), null, null);
    }

    /** 사람에게 묻는 재료(Query Breakdown·규모)를 짓고 물음의 줄을 남긴다. 거절 판정은 부른 쪽이 먼저 했다. */
    public Ask askFor(Write write, String actor, WriteTrail trail) {
        Ask ask = ask(write);
        auditLine.asked(actor, targetOf(write.connection()), write.sql(), write.readOnlyRow(), write.readOnlyReason(),
                ask.writeBreakdown(), trail);
        return ask;
    }

    /** 저장한 쓰기를 만들 때의 승인 — 아무것도 돌지 않는다. */
    public void approvedToSave(Write write, String actor, WriteTrail trail) {
        auditLine.approvedToSave(actor, targetOf(write.connection()), write.sql(), write.readOnlyRow(),
                write.readOnlyReason(), trail);
    }

    /**
     * 사람이 물음을 거절했다 — 아무것도 돌지 않고, 그 까닭과 함께 한 줄이 남는다.
     *
     * @param connection 부른 자리의 DB Source — 줄의 대상은 물을 때처럼 문장이 짚은 DB Source 다. null 이면 대상 없이 남는다
     */
    public void declined(String decidedBy, DbSource connection, String sql, String reason) {
        declined(decidedBy, connection, sql, reason, WriteTrail.NONE);
    }

    public void declined(String decidedBy, DbSource connection, String sql, String reason, WriteTrail trail) {
        DbSource target = connection;
        Write judged = null;
        if (connection != null) {
            try {
                judged = recognize(connection, decidedBy, null, sql).orElse(null);
                target = judged == null ? connection : judged.connection();
            } catch (RuntimeException e) {
                // 거절의 줄은 대상을 못 가려도 남는다 — 부른 자리의 DB Source 로 적는다.
                log.info("거절한 쓰기의 대상 판정 실패 — 부른 자리의 DB Source 로 남긴다: {}", e.toString());
            }
        }
        auditLine.declined(decidedBy, target == null ? null : targetOf(target), sql,
                judged == null ? 0 : judged.readOnlyRow(), judged == null ? null : judged.readOnlyReason(), reason,
                trail);
    }

    /** 쓰기가 꺼진 거절이 SX-C3 의 까닭 곁에 말하는 것 — 읽는 쪽이 어느 문장이 막혔는지가 아니라 스위치를 알게 한다. */
    public static final String WRITES_OFF_SENTENCE = "writes are off on this DB Source; only a System Admin can turn them on";

    /** SX-C6 의 거절 하나와 agent 에게 가는 그 까닭. */
    record Judgment(Refusal refusal, String message) {
    }

    /** @return 거절 — 없으면 null */
    Judgment judge(Write write) {
        if (!writeSettingService.opens(write.connection().getId())) {
            // 읽기 전용 판정의 까닭만으로는 쓰기가 이 DB Source 에서 꺼진 것인지 알 수 없다 — 꺼졌다는 것과 켜는 사람을 함께 말한다.
            return new Judgment(Refusal.WRITES_OFF, "Not run — this statement is not read-only, and "
                    + WRITES_OFF_SENTENCE + ". Read-only check: "
                    + write.readOnlyReason() + " Nothing was written.");
        }
        if (write.nameRefusal() != null) {
            return new Judgment(Refusal.NAMES, "Not run — this statement is not read-only, and its names could not "
                    + "be resolved: " + write.nameRefusal() + ". Nothing was written.");
        }
        if (write.routeRefusal() != null) {
            return write.severalSources()
                    ? new Judgment(Refusal.SEVERAL_SOURCES, "Not run — this statement is not read-only and touches "
                            + "tables on more than one DB Source. Such a statement runs whole on one DB Source and is "
                            + "never split. Nothing was written.")
                    : new Judgment(Refusal.CANNOT_RUN, "Not run — this statement is not read-only, and "
                            + write.routeRefusal() + " Nothing was written.");
        }
        WriteBreakdown breakdown = write.breakdown();
        WriteFenceLocator.Fence fence = fenceOf(write);
        if (fence.fenced()) {
            String why = !breakdown.tablesKnown() || fence.unreadable()
                    ? "the tables it touches could not all be read, and this DB Source has tables with an Access "
                            + "Rule, Masking or an Encryption / Decryption Key Name"
                    : "it touches a table with an Access Rule that cannot be judged on a write (a relation or "
                            + "unconditional column rule), Masking or an Encryption / Decryption Key Name ("
                            + String.join(", ", fence.names()) + ")";
            return new Judgment(Refusal.FENCED, "Not run — this statement is not read-only, and " + why
                    + ". Such a statement may not touch those tables, read or written. Nothing was written.");
        }
        // 요청자의 Request Attribute 는 판정할 때마다 읽는다 — 저장한 쓰기를 부르는 사람은 만든 사람이 아니다.
        WriteAccessJudge.Verdict access = WriteAccessJudge.judge(fence.rules(), breakdown, write.dialect(),
                RequestAttributeContext.current());
        if (access.refused()) {
            // 닫힌 테이블의 이름은 싣지 않는다 — 이름이 모델의 맥락을 거쳐 답에 실리면 그런 테이블이 있다고 알린다.
            String why = access.tableClosed()
                    ? "it touches a table that an Access Rule closes to this requester"
                    : access.unreadable()
                            ? "it could not be read well enough to tell whether it uses a column an Access Rule hides "
                                    + "from this requester"
                            : "it uses columns an Access Rule hides from this requester (" + String.join(", ", access.hidden())
                                    + ")";
            return new Judgment(Refusal.ACCESS_DENIED, "Not run — this statement is not read-only, and " + why
                    + ". Nothing was written.");
        }
        if (breakdown.statements().stream().anyMatch(
                s -> WriteBreakdown.controlsTransaction(s.sql(), write.dialect()))) {
            // 쓰기는 이미 한 transaction 에서 돈다 — 그 안의 COMMIT·ROLLBACK·BEGIN 은 앞 문장만 따로 확정하거나 되돌려, 뒤 문장이
            // 실패해도 "아무것도 쓰지 않았다" 가 거짓이 된다.
            return new Judgment(Refusal.CANNOT_RUN, "Not run — this statement is not read-only, and it holds a "
                    + "transaction statement (COMMIT, ROLLBACK, BEGIN, START TRANSACTION, SAVEPOINT, …). A write "
                    + "already runs in one transaction that commits whole or not at all, and such a statement would "
                    + "break that. Send the write without it. Nothing was written.");
        }
        if (sqlExecutor.leavesSubject(write.connection(),
                breakdown.statements().stream().map(WriteBreakdown.Statement::sql).toList())) {
            return new Judgment(Refusal.CANNOT_RUN, "Not run — this DB Source runs a write as the person who approves "
                    + "it, and this one holds a statement that could change who it runs as (SET ROLE in any spelling, "
                    + "set_config, a setting this server does not know, DO, CALL, EXECUTE, a definition whose body is code) "
                    + "or that could not be read. Send the write without it. Nothing was written.");
        }
        WriteRowRules.Held held = hold(write, fence);
        if (held != null && held.refusal() != null) {
            return new Judgment(Refusal.FENCED, "Not run — this statement is not read-only, and " + held.refusal()
                    + ". Nothing was written.");
        }
        // 트랜잭션을 이 연결에서 쥘 수 있는 transport 만 돈다 — 물은 뒤에 못 돈다고 말하면 사람의 승인이 헛것이 된다.
        if (!write.connection().supports(DbTransport.Operation.WRITE_TRANSACTION)) {
            return new Judgment(Refusal.CANNOT_RUN, "Not run — this statement is not read-only, and this DB "
                    + "Source's connection cannot run one in a single transaction. Nothing was written.");
        }
        return null;
    }

    /** 행 규칙이 선 테이블에 닿으면 그 규칙 안에 가둔 문장들, 닿지 않으면 null. */
    private WriteRowRules.Held hold(Write write, WriteFenceLocator.Fence fence) {
        return fence.rowRuled().isEmpty() ? null : rowRules.hold(write.connection(), write.userId(),
                write.breakdown().statements(), fence.rowRuled(), RequestAttributeContext.current());
    }

    private WriteFenceLocator.Fence fenceOf(Write write) {
        return fenceLocator.locate(write.connection().getId(), write.breakdown().touchedTables(),
                write.breakdown().tablesKnown());
    }

    Ask ask(Write write) {
        WriteBreakdown breakdown = write.breakdown();
        List<String> rowRuled = fenceOf(write).rowRuled();
        Map<String, Object> wire = factsFirst(breakdown.toWire());
        // 계획 요청은 통째로 읽힌 한 문장에만 서므로 scale 은 첫 문장의 것이다.
        // 행 규칙이 선 테이블이면 추정을 싣지 않는다 — 규칙을 끼우기 전 문장의 추정은 이 사람이 볼 수 없는 행까지 센다.
        if (rowRuled.isEmpty()) {
            estimate(write).ifPresent(scale -> statementsOf(wire).get(0).put("scale", scale));
        }
        Set<String> targets = new LinkedHashSet<>();
        breakdown.statements().forEach(s -> targets.addAll(s.targets()));
        return new Ask(wire, List.copyOf(targets), note(definitionNote(write), rowRuled));
    }

    private static String note(String definition, List<String> rowRuled) {
        if (rowRuled.isEmpty()) {
            return definition;
        }
        String rows = "An Access Rule limits the rows of " + String.join(", ", rowRuled) + ": it changes only rows this "
                + "person may see, and if it would leave a row they may not see, the whole write is rolled back.";
        return definition == null ? rows : definition + " " + rows;
    }

    // 사람이 먼저 보는 것은 바깥 효과·권한·못 읽은 조각이다 — 문장마다 그 셋을 앞에 둔다.
    @SuppressWarnings("unchecked")
    private static Map<String, Object> factsFirst(Map<String, Object> wire) {
        List<Map<String, Object>> ordered = new ArrayList<>();
        for (Object entry : (List<Object>) wire.getOrDefault("statements", List.of())) {
            Map<String, Object> statement = (Map<String, Object>) entry;
            Map<String, Object> first = new LinkedHashMap<>();
            for (String key : List.of("outside_effects", "permission", "raw")) {
                if (statement.containsKey(key)) {
                    first.put(key, statement.get(key));
                }
            }
            statement.forEach(first::putIfAbsent);
            ordered.add(first);
        }
        Map<String, Object> out = new LinkedHashMap<>(wire);
        out.put("statements", ordered);
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> statementsOf(Map<String, Object> wire) {
        return (List<Map<String, Object>>) wire.get("statements");
    }

    /** 계획 요청 하나 — 실패하거나 방언이 행 수를 주지 않으면 empty. 쓰기를 실행하지 않는다. */
    Optional<Long> estimate(Write write) {
        DbSource conn = write.connection();
        Optional<ExecutableSql> plan = physicalSqlGateway.writePlan(write.postProcessed());
        if (plan.isEmpty()) {
            return Optional.empty();
        }
        try {
            QueryGuardGateService.Admission admission = QueryGuardGateService.admit(queryGuardGate.getIfAvailable(),
                    plan.get(), conn, write.userId(), null, QueryGuardGateService.Stage.BLOCK);
            if (admission.blocked()) {
                return Optional.empty();
            }
            SqlResult result = admission.run(clearance -> sqlExecutor.execute(plan.get(), conn, "write-plan",
                    write.userId(), clearance));
            return scaleOf(result);
        } catch (RuntimeException e) {
            String dbRefusal = DbRefusalText.loggableShape(e);
            log.info("쓰기 문장의 계획 요청 실패 — scale 없이 묻는다: {}", dbRefusal != null ? dbRefusal : e.toString());
            return Optional.empty();
        }
    }

    /** PostgreSQL 은 JSON 계획의 행 추정(쓰기 노드는 그 아래 노드의 것), MySQL 은 {@code rows} 열의 최댓값. */
    static Optional<Long> scaleOf(SqlResult result) {
        if (result == null || result.isEmpty()) {
            return Optional.empty();
        }
        int rowsAt = result.indexOf("rows");
        if (rowsAt >= 0) {
            Long max = null;
            for (Object[] row : result.rows()) {
                if (row[rowsAt] instanceof Number n) {
                    max = max == null ? n.longValue() : Math.max(max, n.longValue());
                }
            }
            return Optional.ofNullable(max);
        }
        try {
            JsonNode plan = JsonMappers.DEFAULT.readTree(String.valueOf(result.rows().get(0)[0])).path(0).path("Plan");
            while ("ModifyTable".equals(plan.path("Node Type").asText()) && plan.path("Plans").path(0).isObject()) {
                plan = plan.path("Plans").path(0);
            }
            return plan.path("Plan Rows").isNumber() ? Optional.of(plan.path("Plan Rows").asLong()) : Optional.empty();
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private String definitionNote(Write write) {
        boolean defines = write.breakdown().statements().stream().anyMatch(s -> s.action() != null
                && DEFINITION_VERBS.contains(s.action().split(" ")[0].toUpperCase(Locale.ROOT)));
        if (!defines || !DEFINITIONS_COMMIT_ON_THEIR_OWN.contains(write.dialect())) {
            return null;
        }
        return "This DB Source commits a definition (CREATE, ALTER, DROP, TRUNCATE, GRANT, …) on its own, so if a "
                + "statement fails, a definition that ran before it is not rolled back.";
    }

    SqlExecutor.WriteRun run(Write write) {
        Exemption approved = Exemption.because("사람이 승인한 쓰기 — 그 사람이 Query Breakdown 과 추정 규모를 보고 승인했고, "
                + "정의에는 판정할 계획이 없다. 실행 시간 상한은 그대로 걸린다.");
        WriteFenceLocator.Fence fence = fenceOf(write);
        WriteRowRules.Held held = hold(write, fence);
        if (fence.fenced() || (held != null && held.refusal() != null)) {
            // 판정과 실행 사이에 규칙이 바뀌었다 — 옛 판정으로 돌지 않는다.
            throw new IllegalStateException("The Access Rules changed while this write was approved. Nothing was written.");
        }
        if (held == null) {
            return sqlExecutor.executeWrites(physicalSqlGateway.approvedWrite(write.postProcessed()), write.connection(),
                    write.userId(), approved);
        }
        Set<Integer> answersRows = new LinkedHashSet<>();
        for (int at = 0; at < held.statements().size(); at++) {
            if (held.statements().get(at).answersRows()) {
                answersRows.add(at);
            }
        }
        return sqlExecutor.executeWrites(physicalSqlGateway.approvedWrite(write.postProcessed(), held.statements()),
                answersRows, write.connection(), write.userId(), approved);
    }

    private static String askMessage(Ask ask) {
        StringBuilder sb = new StringBuilder("Not run yet — this statement is not read-only, so it runs only when a "
                + "person approves it. writeBreakdown holds what it would do, effects outside the DB, permission changes "
                + "and parts that could not be read first");
        sb.append('.');
        if (ask.note() != null) {
            sb.append(' ').append(ask.note());
        }
        sb.append(" The person is now asked to approve or decline it, and only their approval runs it, as them — you "
                + "cannot. Do not call again to run it and do not ask for agreement in words: tell them what it does "
                + "and that they decide on it there. What they chose, and what came of it, comes back to you; do not "
                + "report it as done before then.");
        return sb.toString();
    }

    private static String ranMessage(Write write, SqlExecutor.WriteRun run) {
        return "Approved and run as " + write.userId() + "; " + run.rowsChanged().size()
                + (run.rowsChanged().size() == 1 ? " statement" : " statements") + " committed in one transaction.";
    }

    private String failedMessage(Write write, SqlExecutor.WriteRun run) {
        String note = definitionNote(write);
        if (run.error() instanceof SqlExecutor.RowsChangedOverCap over) {
            return "Approved, but statement " + (run.failedAt() + 1) + " brought the rows changed to " + over.changed()
                    + ", past this DB Source's result row cap of " + over.cap() + " — the transaction was rolled back"
                    + (note != null ? "; " + note : ", so nothing was written.")
                    + " Narrow the conditions so this write changes at most " + over.cap()
                    + " rows in total, or split the change into separate writes, each approved and held to the cap on"
                    + " its own — more statements in one write count toward the same cap.";
        }
        if (run.error() instanceof JdbcSubjectSession.SubjectChanged) {
            return "Approved, but the server stopped at statement " + (run.failedAt() + 1) + ": " + run.error().getMessage()
                    + " — the transaction was rolled back" + (note != null ? "; " + note : ", so nothing was written.");
        }
        if (run.error() instanceof SqlExecutor.RowOutsideRule) {
            return "Approved, but statement " + (run.failedAt() + 1) + " would leave a row this person may not see by the "
                    + "table's Access Rule — the transaction was rolled back" + (note != null ? "; " + note
                    : ", so nothing was written.");
        }
        WriteErrorKind kind = WriteErrorKind.of(run.error(), write.connection().getDbType());
        return "Approved, but the DB refused statement " + (run.failedAt() + 1) + " (" + kind.wire() + "): "
                + run.error().getMessage() + " — the transaction was rolled back"
                + (note != null ? "; " + note : ", so nothing was written.");
    }

    // 줄의 대상 라벨도 전 카탈로그가 정한다 — 한 DB Source 만 놓고 만들면 겹치는 좌표를 못 가른다.
    private String targetOf(DbSource connection) {
        return dbSourceService.labelsByConnectionId().get(connection.getId());
    }
}
