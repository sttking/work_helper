package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.EditSettingAreasArgs;
import com.daquv.quvi.agent.tool.dto.QueryGuardButtonArgs;
import com.daquv.quvi.agent.tool.settings.QueryGuardSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingEdit;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.controller.QueryGuardPoolController;
import com.daquv.quvi.controller.QueryGuardScheduleController;
import com.daquv.quvi.controller.QueryGuardSimilarityController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import org.springframework.http.ResponseEntity;

/**
 * EditResources area queryGuard 의 버튼 — Safe Pool 을 바꾸고(직접 등록·강등·재실측 요청·삭제), 고객 DB 에 SQL 을 던지고(시험 실측·Bench
 * 적재·야간 cycle), 도는 것을 끊는 확인 카드. 첫 호출은 화면이 거절할 것을 미리 거절하고 카드만 세우며, 카드를 누른 사람의 호출이
 * Query Guard 화면과 같은 컨트롤러로 한다. 범위 판정은 컨트롤러가 누른 사람의 신원으로 다시 잰다. 모두 DB Source 의 행이라 Branch 밖이다.
 */
public class QueryGuardButtons implements SettingAreaPart {

    static final String AREA = "queryGuard";
    static final String INJECT = "inject";
    static final String DEMOTE = "demote";
    static final String REQUEUE = "requeue";
    static final String TRIAL_RUN = "trialRun";
    static final String LOAD_BENCH = "loadBench";
    static final String CANCEL = "cancel";
    // dbConnectionId 를 찾는 곳 — Universe Admin 이 읽는 곳이어야 한다. 읽지 못하는 영역(dbSources)을 가리키면 agent 가 배포 전체
    // DB Source 이력의 'db:<번호>' 를 id 로 고른다.
    static final String CONNECTION_FROM = "the dbConnectionId of a row of ReadResources area queryGuard (without view)";
    // 카드가 지은 취소 토큰의 머리 — op cancel 은 이것으로 시험 실측과 Bench 적재 중 무엇을 끊을지 가른다.
    private static final String TRIAL_RUN_ID = "trial-";
    private static final String BENCH_LOAD_ID = "bench-";
    // 카드 한 장이 보이는 줄 — 일괄 등록·삭제는 수백 건일 수 있어 나머지는 수로만 말한다.
    private static final int SHOWN_ROWS = 20;
    private static final int PREVIEW_CHARS = 160;

    private final QueryGuardPoolController pool;
    private final QueryGuardSimilarityController similarity;
    private final QueryGuardScheduleController schedule;
    private final QueryGuardSqlLifecycleService lifecycle;
    private final UniverseScopeGuard scopeGuard;
    private final DbSourceService dbSources;

    public QueryGuardButtons(QueryGuardPoolController pool, QueryGuardSimilarityController similarity,
                             QueryGuardScheduleController schedule, QueryGuardSqlLifecycleService lifecycle,
                             UniverseScopeGuard scopeGuard, DbSourceService dbSources) {
        this.pool = pool;
        this.similarity = similarity;
        this.schedule = schedule;
        this.lifecycle = lifecycle;
        this.scopeGuard = scopeGuard;
        this.dbSources = dbSources;
    }

    @Override
    public String area() {
        return AREA;
    }

    @Override
    public List<SettingAction> buttons() {
        SettingField connection = SettingField.required("dbConnectionId", "integer").note("A DB Source of this "
                + "person's Universe — dbConnectionId from ReadUniverses view sources");
        SettingField sqlRow = SettingField.required("id", "string").note("id of a SQL from view sqls");
        SettingField note = SettingField.of("note", "string").note("The reason, recorded with the state change");
        SettingField sqls = SettingField.of("sqls", "array").note("SQL texts as the operator gave them or as read from a "
                + "file they uploaded, one statement each");
        SettingField sqlIds = SettingField.of("sqlIds", "array").note("ids from view sqls or benchCandidates");
        return List.of(
                new SettingAction(INJECT, "Register sqls into the Safe Pool of dbConnectionId without measuring them, "
                        + "so the gate lets them and SQL similar to them through (a SQL already there stays one row; a "
                        + "blocked one is promoted). The card shows each SQL with its state now and after.",
                        List.of(connection, sqls.requiredOnAdd())),
                new SettingAction(DEMOTE, "Declare the SQL slow: it goes to BLOCKED without a measurement. Rejected for "
                        + "a SQL already BLOCKED.", List.of(sqlRow, note)),
                new SettingAction(REQUEUE, "Ask the nightly cycle to measure a BLOCKED SQL again; it becomes SAFE only if "
                        + "that measurement passes. Rejected for a SQL that is not BLOCKED.", List.of(sqlRow, note)),
                new SettingAction(SettingEdit.DELETE, "Delete sqlIds with their whole history, irreversibly (to correct "
                        + "a state, demote or requeue instead).", List.of(sqlIds.requiredOnAdd())),
                new SettingAction(TRIAL_RUN, "Run a pool SQL (id; recorded on it as a trial measurement) or sql (nothing "
                        + "recorded) once on the customer DB of dbConnectionId under the measurement cap, returning the "
                        + "elapsed time. The card returns the runId op cancel takes.",
                        List.of(connection, SettingField.of("id", "string").note("id of a SQL from view sqls, instead of "
                                + "sql"), SettingField.of("sql", "string").note("A SQL not in the pool, instead of id"))),
                new SettingAction(LOAD_BENCH, "Replace the DB Source's Bench test set with pool sqlIds and new sqls, for "
                        + "view benchProbe; the live gate does not change. The card returns the runId view benchLoad and "
                        + "op cancel take.", List.of(connection, sqlIds, sqls)),
                new SettingAction(SettingEdit.RUN, "Start a full Query Guard cycle now, or resume a paused one, outside "
                        + "the nightly window: it measures pool SQL of every taking-part DB Source on its customer DB. "
                        + "Rejected while a cycle runs.", List.of()),
                new SettingAction(CANCEL, "With runId, stop the trial run or Bench load whose card returned it; without "
                        + "runId, abort the cycle's measurement on dbConnectionId, or on every DB Source without it.",
                        List.of(SettingField.of("dbConnectionId", "integer").note("Required with runId"),
                                SettingField.of("runId", "string").note("The runId in a trialRun or loadBench card's "
                                        + "response"))));
    }

    @Override
    public String press(ToolState state, String toolName, EditSettingAreasArgs args, Long universeId) {
        QueryGuardButtonArgs a = bind(args.values(), QueryGuardButtonArgs.class);
        Long sqlId;
        try {
            sqlId = args.id() == null || args.id().isBlank() ? null : Long.valueOf(args.id().strip());
        } catch (NumberFormatException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "id `" + args.id() + "` is not a SQL id — ids "
                    + "from ReadResources area queryGuard, view sqls");
        }
        boolean apply = state.confirms(args.confirm());
        return switch (args.op()) {
            case INJECT -> inject(state, toolName, a, apply);
            case DEMOTE -> demote(state, toolName, sqlId, a, apply);
            case REQUEUE -> requeue(state, toolName, sqlId, a, apply);
            case SettingEdit.DELETE -> delete(state, toolName, a, apply);
            case TRIAL_RUN -> trialRun(state, toolName, sqlId, a, apply);
            case LOAD_BENCH -> loadBench(state, toolName, a, apply);
            case SettingEdit.RUN -> runCycle(state, toolName, apply);
            default -> cancel(state, toolName, a, apply);
        };
    }

    private String inject(ToolState state, String toolName, QueryGuardButtonArgs args, boolean apply) {
        Long connId = args.dbConnectionId();
        List<String> sqls = args.sqls() == null ? List.of()
                : args.sqls().stream().filter(s -> s != null && !s.isBlank()).map(String::strip).toList();
        if (connId == null || sqls.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "values.dbConnectionId and values.sqls (at least one non-blank SQL) are required");
        }
        if (apply) {
            Map<String, Object> body = new HashMap<>();
            body.put("dbConnectionId", connId);
            Object result;
            if (sqls.size() == 1) {
                body.put("sql", sqls.get(0));
                result = dataOf(pool.injectSafe(body));
            } else {
                body.put("sqls", sqls);
                result = dataOf(pool.injectSafeBulk(body));
            }
            return applied("Registered into the Safe Pool of DB Source " + connId + ".", result);
        }
        scopeGuard.requireConnection(connId);
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        // 이미 Pool 에 있는지는 등록이 가린다 — 카드가 아는 것처럼 「(없음)」으로 보이지 않는다.
        CardValue unknown = CardValue.word("value.queryGuard.notLookedUp");
        sqls.stream().limit(SHOWN_ROWS).forEach(s -> changes.add(ConfirmRequiredData.Change.named(preview(s), unknown,
                state(QueryGuardSqlState.SAFE))));
        more(changes, sqls.size(), unknown, state(QueryGuardSqlState.SAFE));
        String source = QueryGuardSettingArea.dbSourceName(dbSources, connId);
        return card(state, toolName, INJECT, null, values("dbConnectionId", connId, "sqls", sqls),
                List.of("DB Source " + source), changes,
                CardSpeech.of(Said.of("lead.queryGuard.inject", "n", sqls.size(), "id", source),
                                Said.of("effect.queryGuard.inject"))
                        .forAgent("A SQL already in the pool answers ALREADY_SAFE; op demote or delete undoes it."));
    }

    private String demote(ToolState state, String toolName, Long sqlId, QueryGuardButtonArgs args,
                          boolean apply) {
        QueryGuardSql row = ownRow(sqlId);
        if (row == null) {
            return noRow(sqlId);
        }
        if (apply) {
            pool.demote(row.getId(), noteBody(args.note()));
            return applied("SQL " + row.getId() + " declared slow and moved to BLOCKED.", null);
        }
        if (row.getState() == QueryGuardSqlState.BLOCKED) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "SQL " + row.getId() + " is already BLOCKED.");
        }
        return card(state, toolName, DEMOTE, row.getId(), values("note", text(args.note())),
                List.of("SQL " + row.getId()), moved(row, QueryGuardSqlState.BLOCKED, args.note()),
                CardSpeech.of(Said.of("lead.queryGuard.demote", "id", row.getId()),
                        Said.of("effect.queryGuard.demote")));
    }

    private String requeue(ToolState state, String toolName, Long sqlId, QueryGuardButtonArgs args,
                           boolean apply) {
        QueryGuardSql row = ownRow(sqlId);
        if (row == null) {
            return noRow(sqlId);
        }
        if (apply) {
            pool.requeue(row.getId(), noteBody(args.note()));
            return applied("SQL " + row.getId() + " moved to CANDIDATE; the nightly cycle measures it.", null);
        }
        if (row.getState() != QueryGuardSqlState.BLOCKED) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "Only a BLOCKED SQL can be requeued; SQL "
                    + row.getId() + " is " + row.getState() + ".");
        }
        return card(state, toolName, REQUEUE, row.getId(), values("note", text(args.note())),
                List.of("SQL " + row.getId()), moved(row, QueryGuardSqlState.CANDIDATE, args.note()),
                CardSpeech.of(Said.of("lead.queryGuard.requeue", "id", row.getId()),
                        Said.of("effect.queryGuard.requeue")));
    }

    private String delete(ToolState state, String toolName, QueryGuardButtonArgs args, boolean apply) {
        List<Long> ids = args.sqlIds() == null ? List.of() : args.sqlIds().stream().distinct().toList();
        if (ids.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "values.sqlIds is required — at least one, from "
                    + "ReadResources area queryGuard, view sqls");
        }
        if (apply) {
            Object result = ids.size() == 1 ? dataOf(pool.delete(ids.get(0)))
                    : dataOf(pool.deleteBulk(Map.of("ids", ids)));
            return applied("Deleted from Query Guard with their history.", result);
        }
        List<QueryGuardSql> rows = new ArrayList<>();
        for (Long id : ids) {
            QueryGuardSql row = ownRow(id);
            if (row == null) {
                return noRow(id);
            }
            rows.add(row);
        }
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        CardValue deleted = CardValue.word("value.deleted");
        rows.stream().limit(SHOWN_ROWS).forEach(r -> changes.add(ConfirmRequiredData.Change.named(
                Said.of("item.queryGuard.sqlRow", "id", r.getId(), "sql", preview(lifecycle.readSql(r.getId()))),
                state(r.getState()), deleted)));
        more(changes, rows.size(), CardValue.word("value.varies"), deleted);
        return card(state, toolName, SettingEdit.DELETE, null, values("sqlIds", ids),
                ids.stream().map(id -> "SQL " + id).toList(), changes,
                CardSpeech.of(Said.of("lead.queryGuard.delete", "n", ids.size()),
                        Said.of("effect.queryGuard.delete")));
    }

    private String trialRun(ToolState state, String toolName, Long sqlId, QueryGuardButtonArgs args,
                            boolean apply) {
        Long connId = args.dbConnectionId();
        String sql = text(args.sql());
        if (connId == null || (sql == null) == (sqlId == null)) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "values.dbConnectionId and exactly one of id (a pool SQL) or values.sql are required");
        }
        if (apply) {
            Map<String, Object> body = new HashMap<>();
            body.put("dbConnectionId", connId);
            body.put("sqlId", sqlId);
            body.put("sql", sql);
            body.put("runId", args.runId());
            return applied("Trial run finished on DB Source " + connId + ".", dataOf(similarity.trialRun(body)));
        }
        scopeGuard.requireConnection(connId);
        String shown = sql;
        if (sqlId != null) {
            QueryGuardSql row = ownRow(sqlId);
            if (row == null) {
                return noRow(sqlId);
            }
            if (!connId.equals(row.getDbConnectionId())) {
                return otherConnection(row, connId);
            }
            shown = lifecycle.readSql(row.getId());
        }
        String runId = TRIAL_RUN_ID + UUID.randomUUID();
        String source = QueryGuardSettingArea.dbSourceName(dbSources, connId);
        return card(state, toolName, TRIAL_RUN, sqlId, values("dbConnectionId", connId, "sql", sql, "runId", runId),
                List.of("DB Source " + source),
                List.of(ConfirmRequiredData.Change.named(preview(shown), CardValue.word("value.notRunning"),
                        CardValue.word("value.queryGuard.runOnceCapped"))),
                CardSpeech.of(Said.of("lead.queryGuard.trialRun", "id", source),
                                Said.all(Said.of("effect.queryGuard.trialRun"), Said.of(sqlId != null
                                        ? "effect.queryGuard.trialRun.recorded"
                                        : "effect.queryGuard.trialRun.notRecorded")))
                        .forAgent("While it runs, op cancel with runId " + runId + " stops it."));
    }

    private String loadBench(ToolState state, String toolName, QueryGuardButtonArgs args, boolean apply) {
        Long connId = args.dbConnectionId();
        List<Long> ids = args.sqlIds() == null ? List.of() : args.sqlIds().stream().distinct().toList();
        List<String> sqls = args.sqls() == null ? List.of()
                : args.sqls().stream().filter(s -> s != null && !s.isBlank()).map(String::strip).toList();
        if (connId == null || (ids.isEmpty() && sqls.isEmpty())) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "values.dbConnectionId and at least one of values.sqlIds (pool SQL) or values.sqls (new SQL) are "
                            + "required");
        }
        if (apply) {
            List<Map<String, Object>> items = new ArrayList<>();
            ids.forEach(id -> items.add(Map.of("id", id)));
            for (int i = 0; i < sqls.size(); i++) {
                // 풀 밖 항목의 id 는 집합 안에서만 쓰는 이름표다 — 화면의 추가 항목처럼 음수로 풀 id 와 겹치지 않게 한다.
                items.add(Map.of("id", -(long) (i + 1), "sql", sqls.get(i)));
            }
            Map<String, Object> body = new HashMap<>();
            body.put("dbConnectionId", connId);
            body.put("items", items);
            body.put("runId", args.runId());
            return applied("Bench test set loaded for DB Source " + connId + ".", dataOf(similarity.benchLoadSet(body)));
        }
        scopeGuard.requireConnection(connId);
        for (Long id : ids) {
            QueryGuardSql row = ownRow(id);
            if (row == null) {
                return noRow(id);
            }
            if (!connId.equals(row.getDbConnectionId())) {
                return otherConnection(row, connId);
            }
        }
        String runId = BENCH_LOAD_ID + UUID.randomUUID();
        String source = QueryGuardSettingArea.dbSourceName(dbSources, connId);
        return card(state, toolName, LOAD_BENCH, null, values("dbConnectionId", connId,
                        "sqlIds", ids.isEmpty() ? null : ids, "sqls", sqls.isEmpty() ? null : sqls, "runId", runId),
                List.of("DB Source " + source),
                List.of(ConfirmRequiredData.Change.named(Said.of("item.queryGuard.benchSet"),
                        CardValue.word("value.queryGuard.currentBenchSet"),
                        CardValue.word("value.queryGuard.benchSet", "pool", ids.size(), "new", sqls.size()))),
                CardSpeech.of(Said.of("lead.queryGuard.loadBench", "id", source),
                                Said.of("effect.queryGuard.loadBench"))
                        .forAgent("View benchProbe searches the set. ReadResources area queryGuard, view benchLoad "
                                + "with runId " + runId + " follows the load; op cancel with that runId stops it and keeps "
                                + "the previous set."));
    }

    private String runCycle(ToolState state, String toolName, boolean apply) {
        if (apply) {
            return applied("Query Guard cycle started in the background; read it with ReadResources area queryGuard, "
                    + "view cycle.", dataOf(schedule.runFull()));
        }
        Map<String, Object> now = dataOf(schedule.getSchedule());
        if (now != null && Boolean.TRUE.equals(now.get("isRunning"))) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "A Query Guard cycle is already running; "
                    + "read it with ReadResources area queryGuard, view schedule.");
        }
        boolean paused = now != null && Boolean.TRUE.equals(now.get("isPaused"));
        return card(state, toolName, SettingEdit.RUN, null, null, List.of("Query Guard cycle"),
                List.of(ConfirmRequiredData.Change.named(Said.of("item.queryGuard.cycle"),
                        CardValue.word(paused ? "value.paused" : "value.idle"), CardValue.word("value.running"))),
                CardSpeech.of(Said.of(paused ? "lead.queryGuard.run.resume" : "lead.queryGuard.run"),
                                Said.of("effect.queryGuard.run"))
                        .forAgent("op cancel without runId stops the measuring."));
    }

    private String cancel(ToolState state, String toolName, QueryGuardButtonArgs args, boolean apply) {
        Long connId = args.dbConnectionId();
        String runId = text(args.runId());
        if (runId == null) {
            return cancelMeasurement(state, toolName, connId, apply);
        }
        if (connId == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "values.dbConnectionId is required with values.runId");
        }
        if (runId.startsWith(TRIAL_RUN_ID)) {
            return cancelTrialRun(state, toolName, connId, runId, apply);
        }
        if (runId.startsWith(BENCH_LOAD_ID)) {
            return cancelBenchLoad(state, toolName, connId, runId, apply);
        }
        return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "runId `" + runId + "` is not one a trialRun or "
                + "loadBench card returned; omit it to stop the cycle's measurement.");
    }

    private String cancelTrialRun(ToolState state, String toolName, Long connId, String runId, boolean apply) {
        if (apply) {
            return applied(null, dataOf(similarity.cancelTrialRun(Map.of("dbConnectionId", connId, "runId", runId))));
        }
        scopeGuard.requireConnection(connId);
        String source = QueryGuardSettingArea.dbSourceName(dbSources, connId);
        return card(state, toolName, CANCEL, null, values("dbConnectionId", connId, "runId", runId),
                List.of("DB Source " + source),
                List.of(ConfirmRequiredData.Change.named(Said.of("item.queryGuard.trialRun", "runId", runId),
                        CardValue.word("value.running"), CardValue.word("value.cancelled"))),
                CardSpeech.of(Said.of("lead.queryGuard.cancel.trialRun", "id", source),
                                Said.of("effect.queryGuard.cancel.trialRun"))
                        .forAgent("cancelled false in the result means this server is not running it, not that it "
                                + "stopped."));
    }

    private String cancelBenchLoad(ToolState state, String toolName, Long connId, String runId,
                                   boolean apply) {
        if (apply) {
            return applied(null, dataOf(similarity.benchLoadCancel(Map.of("dbConnectionId", connId, "runId", runId))));
        }
        scopeGuard.requireConnection(connId);
        String source = QueryGuardSettingArea.dbSourceName(dbSources, connId);
        return card(state, toolName, CANCEL, null, values("dbConnectionId", connId, "runId", runId),
                List.of("DB Source " + source),
                List.of(ConfirmRequiredData.Change.named(Said.of("item.queryGuard.benchLoad", "runId", runId),
                        CardValue.word("value.loading"), CardValue.word("value.cancelled"))),
                CardSpeech.of(Said.of("lead.queryGuard.cancel.benchLoad", "id", source),
                                Said.of("effect.queryGuard.cancel.benchLoad"))
                        .forAgent("known false in the result means the cancel is only reserved."));
    }

    private String cancelMeasurement(ToolState state, String toolName, Long connId, boolean apply) {
        if (apply) {
            return applied(null, dataOf(schedule.cancelExecute(connId)));
        }
        if (connId != null) {
            scopeGuard.requireConnection(connId);
        }
        Said target = connId == null ? Said.of("target.everyDbSource")
                : Said.of("target.dbSource", "id", QueryGuardSettingArea.dbSourceName(dbSources, connId));
        return card(state, toolName, CANCEL, null, values("dbConnectionId", connId), List.of(target.english()),
                List.of(ConfirmRequiredData.Change.named(Said.of("item.queryGuard.measurement", "target", target),
                        CardValue.word("value.running"), CardValue.word("value.cancelled"))),
                CardSpeech.of(Said.of("lead.queryGuard.cancel", "target", target),
                                Said.of("effect.queryGuard.cancel"))
                        .forAgent("cancelRequested false in the result means nothing was measuring there on this "
                                + "server."));
    }

    // 카드는 EditResources 의 인자로 선다 — 누르면 같은 area·op 로 이 버튼에 돌아온다.
    private String card(ToolState state, String toolName, String op, Long sqlId, Map<String, Object> values,
                        List<String> targets, List<ConfirmRequiredData.Change> changes, CardSpeech speech) {
        EditSettingAreasArgs args = new EditSettingAreasArgs(null, AREA, op, sqlId == null ? null : String.valueOf(sqlId),
                values == null || values.isEmpty() ? null : values, null);
        return ToolResponse.success(ConfirmRequiredData.forQueryGuard(targets, changes, speech, state, toolName, args));
    }

    // 정수로 읽히지 않는 dbConnectionId 는 Java 형 변환 오류 대신 어디서 찾는지 말하며 거절한다.
    static <T> T bind(Map<String, Object> given, Class<T> type) {
        if (given != null && given.get("dbConnectionId") instanceof String raw && !raw.strip().matches("[0-9]+")) {
            // 'db:<번호>' 는 Resources Version 의 항목 키다 — 번호로 읽어 주면 이 Universe 밖의 DB Source 를 집어 권한 거절로 끝날 수 있다.
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "dbConnectionId `" + raw + "` is not a "
                    + "dbConnectionId: give the whole number, " + CONNECTION_FROM
                    + (raw.strip().startsWith("db:") ? ". `db:<number>` is an item key of the Resources Version "
                    + "history of the whole deployment, and its DB Source need not be one of this Universe" : ""));
        }
        return ReadToolResponse.bind(given, type);
    }

    static Long connection(String view, Long dbConnectionId) {
        if (dbConnectionId == null) {
            throw new ReadToolResponse.Rejected(ToolResponse.MISSING_ARGUMENT, "view " + view + " needs dbConnectionId: "
                    + CONNECTION_FROM);
        }
        return dbConnectionId;
    }

    // 빈 칸은 싣지 않는다 — 카드의 인자는 누를 때 그대로 돌아와 values 로 읽힌다.
    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i + 1] != null) {
                out.put((String) pairs[i], pairs[i + 1]);
            }
        }
        return out;
    }

    private static String applied(String message, Object result) {
        Map<String, Object> data = new LinkedHashMap<>();
        if (message != null) {
            data.put("message", message);
        }
        if (result != null) {
            data.put("result", result);
        }
        return ToolResponse.success(data);
    }

    // 행의 DB Source 로 범위를 잰다 — 남의 Universe 의 행이면 BusinessException 이 응답이 된다.
    private QueryGuardSql ownRow(Long sqlId) {
        if (sqlId == null) {
            return null;
        }
        QueryGuardSql row = lifecycle.findById(sqlId);
        if (row != null) {
            scopeGuard.requireConnection(row.getDbConnectionId());
        }
        return row;
    }

    private static String noRow(Long sqlId) {
        return sqlId == null
                ? ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "id is required — a SQL id from ReadResources area "
                        + "queryGuard, view sqls")
                : ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No Query Guard SQL has id " + sqlId
                        + " — ids from ReadResources area queryGuard, view sqls");
    }

    private static String otherConnection(QueryGuardSql row, Long connId) {
        return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "SQL " + row.getId() + " belongs to DB Source "
                + row.getDbConnectionId() + ", not " + connId + ".");
    }

    private static void more(List<ConfirmRequiredData.Change> changes, int total, CardValue from, CardValue to) {
        if (total > SHOWN_ROWS) {
            changes.add(ConfirmRequiredData.Change.named(Said.of("item.more", "n", total - SHOWN_ROWS), from, to));
        }
    }

    // SQL 의 상태가 옮겨 가는 줄 — 적은 까닭은 상태 변경과 함께 기록되므로 카드에도 선다.
    private List<ConfirmRequiredData.Change> moved(QueryGuardSql row, QueryGuardSqlState to, String note) {
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        changes.add(ConfirmRequiredData.Change.named(preview(lifecycle.readSql(row.getId())), state(row.getState()),
                state(to)));
        if (text(note) != null) {
            changes.add(ConfirmRequiredData.Change.named("note", Said.of("item.queryGuard.note"), null, text(note)));
        }
        return changes;
    }

    private static CardValue state(QueryGuardSqlState state) {
        return CardValue.code("queryGuardState", state);
    }

    private static Map<String, Object> noteBody(String note) {
        Map<String, Object> body = new HashMap<>();
        String n = text(note);
        if (n != null) {
            body.put("note", n);
        }
        return body;
    }

    private static Said preview(String sql) {
        if (sql == null) {
            return Said.of("value.queryGuard.sqlUnavailable");
        }
        String flat = sql.replaceAll("\\s+", " ").strip();
        return Said.data(flat.length() <= PREVIEW_CHARS ? flat : flat.substring(0, PREVIEW_CHARS) + "…");
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
