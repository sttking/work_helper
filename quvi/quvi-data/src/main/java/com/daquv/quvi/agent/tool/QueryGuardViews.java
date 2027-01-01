package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.tool.dto.QueryGuardViewArgs;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.controller.QueryGuardGateLogController;
import com.daquv.quvi.controller.QueryGuardPoolController;
import com.daquv.quvi.controller.QueryGuardScheduleController;
import com.daquv.quvi.controller.QueryGuardSimilarityController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ReadResources area queryGuard 의 view — Query Guard 화면이 읽는 것(Safe Pool, 유사도 검색, Bench, Schedule, 판정 로그)을 화면과 같은
 * 컨트롤러로 읽는다. 컨트롤러는 행의 DB Source 가 호출자 Universe 의 것인지 잰다. HTTP 층에만 있는 역할 판정(Universe Admin·System
 * Admin)은 영역의 읽기 역할이 다시 잰다. 유사도 검색과 Bench probe 는 POST 지만 판정만 해 보고 아무것도 남기지 않는다.
 */
public class QueryGuardViews implements SettingAreaPart {

    private static final List<String> STATES = Arrays.stream(QueryGuardSqlState.values()).map(Enum::name).toList();
    // 게이트가 남기는 판정 전부 — RULE_BLOCK 이 빠지면 Guard Rule 이 막은 기록만 거를 수 없다(Verdict Log 의 그 칸, Rules 탭의 막은 건수).
    private static final List<String> VERDICTS = List.of(QueryGuardSqlLifecycleService.VERDICT_PASS,
            QueryGuardSqlLifecycleService.VERDICT_BLOCK, QueryGuardSqlLifecycleService.VERDICT_PASS_IMMATURE,
            QueryGuardSqlLifecycleService.VERDICT_PASS_NO_BASELINE, QueryGuardSqlLifecycleService.VERDICT_RULE_BLOCK);
    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;
    // view 마다 받는 칸 — offset 은 ReadResources 의 것이라 filters 에는 없지만, 잘리지 않는 view 는 받지 않는다.
    private static final Map<String, List<String>> TAKES = new LinkedHashMap<>();

    static {
        TAKES.put("poolSummary", List.of("dbConnectionId"));
        TAKES.put("sqls", List.of("state", "dbConnectionId", "sort", "page", "size", "offset"));
        TAKES.put("sql", List.of("sqlId", "offset"));
        TAKES.put("similarity", List.of("dbConnectionId", "sql", "k", "threshold", "offset"));
        TAKES.put("benchCandidates", List.of("dbConnectionId", "offset"));
        TAKES.put("benchBank", List.of("dbConnectionId"));
        TAKES.put("benchProbe", List.of("dbConnectionId", "sql", "k", "offset"));
        TAKES.put("benchLoad", List.of("dbConnectionId", "runId"));
        TAKES.put("schedule", List.of("offset"));
        TAKES.put("cycles", List.of("page", "size", "offset"));
        TAKES.put("cycle", List.of("runId", "offset"));
        TAKES.put("step", List.of("stepId", "offset"));
        TAKES.put("gateLogs", List.of("dbConnectionId", "verdict", "sort", "page", "size", "offset"));
    }

    private final QueryGuardPoolController pool;
    private final QueryGuardSimilarityController similarity;
    private final QueryGuardScheduleController schedule;
    private final QueryGuardGateLogController gateLogs;

    public QueryGuardViews(QueryGuardPoolController pool, QueryGuardSimilarityController similarity,
                           QueryGuardScheduleController schedule, QueryGuardGateLogController gateLogs) {
        this.pool = pool;
        this.similarity = similarity;
        this.schedule = schedule;
        this.gateLogs = gateLogs;
    }

    @Override
    public String area() {
        return QueryGuardButtons.AREA;
    }

    @Override
    public List<SettingAction> views() {
        return List.of(
                described("poolSummary", "Counts per state and whether the Safe Pool is large enough for the gate to "
                        + "block.", "dbConnectionId"),
                described("sqls", "The SQL in one state (PENDING: judged, not yet measured; SAFE; CANDIDATE; BLOCKED) with "
                        + "their latest measurement and block count, most recently changed first, one page; without "
                        + "dbConnectionId every DB Source of the Universe.", "state"),
                described("sql", "One SQL's text and history: verdicts, measurements, state changes, tuning attempts.",
                        "sqlId"),
                described("similarity", "The gate's verdict for sql against the live Safe Pool, with score and nearest "
                        + "neighbours, judged without running it or recording anything; threshold tries another block "
                        + "threshold for this call only.", "dbConnectionId", "sql"),
                described("benchCandidates", "Pool SQL with measured time, to choose a Bench test set from.",
                        "dbConnectionId"),
                described("benchBank", "What the DB Source's Bench test set holds now (a restart empties it).",
                        "dbConnectionId"),
                described("benchProbe", "Nearest neighbours of sql in that Bench test set (op loadBench fills it), judged "
                        + "without running it or recording anything.", "dbConnectionId", "sql"),
                described("benchLoad", "Progress of a loadBench by its runId (found false: not running on this server, or "
                        + "ended — not a failure).", "dbConnectionId", "runId"),
                described("schedule", "The nightly window, whether a cycle is running or paused, and the current cycle."),
                described("cycles", "Past cycles, newest first, one page."),
                described("cycle", "One cycle's summary and its steps.", "runId"),
                described("step", "One step's detail with its errors.", "stepId"),
                described("gateLogs", "The gate's verdicts on SQL sent to customer DBs, with the user and Workflow, newest "
                        + "first, one page; verdict matches exactly, so PASS leaves out PASS_IMMATURE and "
                        + "PASS_NO_BASELINE, and BLOCK (by similarity) leaves out RULE_BLOCK (by a Guard Rule)."));
    }

    // 한 page 의 view 는 content·totalElements·totalPages 를 돌려준다 — 칸마다 같은 말을 되풀이하지 않게 note 에 한 번 붙인다.
    private static SettingAction described(String name, String note, String... required) {
        List<SettingField> takes = new ArrayList<>();
        for (String f : TAKES.get(name)) {
            if (!"offset".equals(f)) {
                SettingField field = field(f);
                takes.add(Arrays.asList(required).contains(f) ? field.requiredOnAdd() : field);
            }
        }
        boolean paged = TAKES.get(name).contains("page");
        return new SettingAction(name, paged ? note + " Returns content, totalElements and totalPages." : note, takes);
    }

    private static SettingField field(String name) {
        return switch (name) {
            case "dbConnectionId" -> SettingField.of(name, "integer").note("A DB Source of this person's Universe — "
                    + "dbConnectionId from ReadUniverses view sources");
            case "state" -> SettingField.of(name, "string").oneOf(STATES);
            case "sqlId" -> SettingField.of(name, "integer").note("id from view sqls or benchCandidates");
            case "sql" -> SettingField.of(name, "string").note("The SQL to judge, as it would be sent to the "
                    + "customer DB");
            case "k" -> SettingField.of(name, "integer").note("How many nearest neighbours to return, 1 or more");
            case "threshold" -> SettingField.of(name, "number").note("0 to 1, a block threshold to try instead of the "
                    + "DB Source's; never saved");
            case "runId" -> SettingField.of(name, "string").note("view benchLoad: the runId the loadBench card "
                    + "returned; view cycle: runId from view cycles or schedule");
            case "stepId" -> SettingField.of(name, "integer").note("A step's id from view cycle");
            case "verdict" -> SettingField.of(name, "string").oneOf(VERDICTS);
            case "sort" -> SettingField.of(name, "string").note("key,direction — keys for sqls: id, changed, created "
                    + "(default changed,desc); for gateLogs: time, verdict, sql (default time,desc)");
            case "page" -> SettingField.of(name, "integer").note("0-based, default 0");
            case "size" -> SettingField.of(name, "integer").note("Default " + DEFAULT_SIZE + ", 1 to " + MAX_SIZE);
            default -> throw new IllegalStateException(name);
        };
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        QueryGuardViewArgs a = QueryGuardButtons.bind(filters, QueryGuardViewArgs.class);
        ReadToolResponse.rejectUntaken(view, given(a, offset), Set.copyOf(TAKES.get(view)));
        return switch (view) {
            case "poolSummary" -> ReadToolResponse.read(view, null,
                    () -> dataOf(pool.summary(QueryGuardButtons.connection(view, a.dbConnectionId()))));
            case "sqls" -> {
                String s = ReadToolResponse.oneOf("state", ReadToolResponse.require(view, "state", a.state()), STATES);
                yield ReadToolResponse.read(view, offset, () -> dataOf(pool.list(a.dbConnectionId(),
                        QueryGuardSqlState.valueOf(s), a.sort(), page(a.page()), size(a.size()))));
            }
            case "sql" -> {
                Long id = ReadToolResponse.require(view, "sqlId", a.sqlId());
                yield ReadToolResponse.read(view, offset, () -> dataOf(pool.detail(id)));
            }
            case "similarity" -> {
                Map<String, Object> body = connectionBody(view, a.dbConnectionId());
                body.put("sql", ReadToolResponse.require(view, "sql", text(a.sql())));
                body.put("k", a.k());
                body.put("threshold", a.threshold());
                yield ReadToolResponse.read(view, offset, () -> dataOf(similarity.search(body)));
            }
            case "benchCandidates" -> {
                Map<String, Object> body = connectionBody(view, a.dbConnectionId());
                yield ReadToolResponse.read(view, offset, () -> dataOf(similarity.benchPoolCandidates(body)));
            }
            case "benchBank" -> {
                Map<String, Object> body = connectionBody(view, a.dbConnectionId());
                yield ReadToolResponse.read(view, null, () -> dataOf(similarity.benchBankStatus(body)));
            }
            case "benchProbe" -> {
                Map<String, Object> body = connectionBody(view, a.dbConnectionId());
                body.put("sql", ReadToolResponse.require(view, "sql", text(a.sql())));
                body.put("k", a.k());
                yield ReadToolResponse.read(view, offset, () -> dataOf(similarity.benchProbe(body)));
            }
            case "benchLoad" -> {
                Map<String, Object> body = connectionBody(view, a.dbConnectionId());
                body.put("runId", ReadToolResponse.require(view, "runId", text(a.runId())));
                yield ReadToolResponse.read(view, null, () -> dataOf(similarity.benchLoadProgress(body)));
            }
            case "schedule" -> ReadToolResponse.read(view, offset, () -> dataOf(schedule.getSchedule()));
            case "cycles" -> ReadToolResponse.read(view, offset,
                    () -> dataOf(schedule.listCycles(page(a.page()), size(a.size()))));
            case "cycle" -> {
                String runId = ReadToolResponse.require(view, "runId", text(a.runId()));
                yield ReadToolResponse.read(view, offset, () -> {
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("summary", dataOf(schedule.cycleSummary(runId)));
                    out.put("steps", dataOf(schedule.stepsForRun(runId)));
                    return out;
                });
            }
            case "step" -> {
                Long id = ReadToolResponse.require(view, "stepId", a.stepId());
                yield ReadToolResponse.read(view, offset, () -> dataOf(schedule.runDetail(id)));
            }
            default -> {
                String verdict = ReadToolResponse.oneOf("verdict", text(a.verdict()), VERDICTS);
                yield ReadToolResponse.read(view, offset, () -> dataOf(gateLogs.list(a.dbConnectionId(), verdict,
                        a.sort(), page(a.page()), size(a.size()))));
            }
        };
    }

    private static Map<String, Object> given(QueryGuardViewArgs a, Integer offset) {
        Map<String, Object> given = new LinkedHashMap<>();
        given.put("dbConnectionId", a.dbConnectionId());
        given.put("state", a.state());
        given.put("sqlId", a.sqlId());
        given.put("sql", a.sql());
        given.put("k", a.k());
        given.put("threshold", a.threshold());
        given.put("runId", a.runId());
        given.put("stepId", a.stepId());
        given.put("verdict", a.verdict());
        given.put("sort", a.sort());
        given.put("page", a.page());
        given.put("size", a.size());
        given.put("offset", offset);
        return given;
    }

    // 유사도 컨트롤러는 본문의 dbConnectionId 로 범위를 잰다 — 빈 값이면 IllegalArgumentException 이라 여기서 먼저 거절한다.
    private static Map<String, Object> connectionBody(String view, Long dbConnectionId) {
        Map<String, Object> body = new HashMap<>();
        body.put("dbConnectionId", QueryGuardButtons.connection(view, dbConnectionId));
        return body;
    }

    private static int page(Integer page) {
        return page == null || page < 0 ? 0 : page;
    }

    private static int size(Integer size) {
        return size == null || size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
