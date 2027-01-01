package com.daquv.quvi.agent.tool;

import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ListWorkflowsArgs;
import com.daquv.quvi.dto.trace.TraceFilter;
import com.daquv.quvi.dto.trace.TracePage;
import com.daquv.quvi.dto.trace.TraceWorkflowDto;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.analysisintent.AnalysisIntentDecision;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceReadService;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceRecorder;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.util.Strings;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * listWorkflows — 발화(turn)를 조건으로 추려 목록으로 돌려주는 read-only 도구. workflowId 좌표를
 * 얻는 창구다.
 *
 * <p>getWorkflowTrace 는 workflowId 를 이미 손에 쥔 뒤의 도구라, 그 앞 단계 — "지금 누가 어디서
 * 실패하고 있나" — 가 비어 있었다. 사용자가 늘면 실패를 사람이 말해 주기를 기다릴 수 없고, 그렇다고
 * DB 를 따로 조회하면 화면·agent 와 다른 세 번째 판정이 생긴다. 그래서 운영자 화면이 쓰는 판독
 * ({@link TraceReadService})을 그대로 탄다 — 범위 규칙(누가 남의 발화를 보는가)도 같이 따라온다.
 *
 * <p><b>싣는 것은 좌표와 시각과 판정뿐이다.</b> prompt·messages·SQL·결과는 싣지 않는다 — 그건
 * getWorkflowTrace(workflowId) 의 몫이고, 목록의 크기가 발화 본문에 비례하면 안 된다. 질문 원문도
 * 어느 발화인지 알아볼 만큼만 자른다({@link #MAX_QUESTION_CHARS}).
 *
 * <p><b>실패 축은 상태값 하나가 아니다.</b> {@code workflow_status} 가 말하는 것은 터지지 않았다는
 * 사실뿐이라 성공으로 끝난 틀린 답이 걸리지 않는다. 그래서 화면과 같은 재검토 표식(signals)을 행에
 * 함께 싣고 그것만 보는 필터를 둔다 — 표식 어휘는 코드가 이미 고정해 둔 것을 그대로 쓴다.
 *
 * <p><b>모르는 status 는 조용히 무시하지 않고 거절한다.</b> {@link TraceFilter} 는 옛 링크가 목록을
 * 비우지 않도록 미지의 상태값을 버리는데, 그 관대함이 agent 에겐 독이다 — 오타 하나로 "실패만"이
 * "전부"가 되고 호출자는 그 사실을 모른 채 결론을 낸다.
 *
 * <p>view statistics 는 Trace 의 Statistics — 같은 화면의 집계라 이 도구의 view 로 둔다({@link WorkflowStatistics}). view sessions·
 * session·messages·summary 는 Trace 의 Session 목록·상세·대화 기록·건수다({@link WorkflowSessionViews}).
 *
 * <p>{@code item} 은 분석 근거 기록에 그 Semantic Layer 항목이 남은 발화만 남긴다 — 기록 시점의 tag 로 걸어, 오늘의 Semantic
 * Layer 로 다시 풀지 않는다. 항목 하나의 쓰임은 기간을 정하지 않고 묻는 물음이라 창의 기본값·상한을 걸지 않는다(tag 색인이 행을 줄인다).
 */
@Slf4j
public class ListWorkflowsHandler extends AbstractToolHandler<ToolState, ListWorkflowsArgs> {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;
    private static final int DEFAULT_HOURS = 24;
    /** 30일. {@code hours} 의 상한이다. */
    private static final int MAX_HOURS = 24 * 30;
    /**
     * 90일 — 창 자체의 상한이다. 상한이 없으면 한 호출이 발화 이력 전체를 센다(count 질의가 같이 돈다). Trace 화면의 가장 긴 기간
     * 프리셋(90일)이 한 창에 든다.
     */
    private static final int MAX_WINDOW_HOURS = 24 * 90;
    /** 어느 발화인지 알아보는 데 필요한 만큼. 본문은 getWorkflowTrace 가 준다. */
    private static final int MAX_QUESTION_CHARS = 200;

    private static final String WORKFLOWS_VIEW = "workflows";
    private static final String ERROR_SPIKE_VIEW = "errorSpike";
    private static final Set<String> STATISTICS_TAKES = Set.of("view", "startFrom", "startTo", "userId", "channel",
            "type", "excludeStarter", "offset");
    private static final int MAX_QUESTION_CHARS_ASKED = 4000;

    private static final Map<String, String> ITEM_KINDS = Map.of(
            "table", AnalysisEvidenceRecorder.KIND_TABLE,
            "expression", AnalysisEvidenceRecorder.KIND_EXPRESSION,
            "join", AnalysisEvidenceRecorder.KIND_JOIN);
    private static final List<String> ITEM_STAGES = List.of(AnalysisEvidenceReadService.STAGE_USED,
            AnalysisEvidenceReadService.STAGE_CANDIDATE);

    private final TraceReadService traceReadService;
    private final WorkflowStatistics statistics;
    private final WorkflowSessionViews sessionViews;
    private final Clock clock;

    public ListWorkflowsHandler(TraceReadService traceReadService) {
        this(traceReadService, (WorkflowStatistics) null);
    }

    /** @param statistics null 이면 view statistics 를 거절한다 */
    public ListWorkflowsHandler(TraceReadService traceReadService, WorkflowStatistics statistics) {
        this(traceReadService, statistics, null, Clock.systemDefaultZone());
    }

    /** @param sessionViews null 이면 view sessions·session·messages·summary 를 거절하고 행에 신고 표시를 싣지 않는다 */
    public ListWorkflowsHandler(TraceReadService traceReadService, WorkflowStatistics statistics,
                                WorkflowSessionViews sessionViews) {
        this(traceReadService, statistics, sessionViews, Clock.systemDefaultZone());
    }

    /** {@code clock} 의 zone 은 발화 시각이 저장되는 zone 과 같아야 한다 — 창이 그 zone 의 local 시각으로 비교된다. */
    ListWorkflowsHandler(TraceReadService traceReadService, Clock clock) {
        this(traceReadService, null, null, clock);
    }

    ListWorkflowsHandler(TraceReadService traceReadService, WorkflowStatistics statistics,
                         WorkflowSessionViews sessionViews, Clock clock) {
        super(ListWorkflowsArgs.class);
        this.traceReadService = traceReadService;
        this.statistics = statistics;
        this.sessionViews = sessionViews;
        this.clock = clock;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.LIST_WORKFLOWS.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ListWorkflowsArgs args) {
        String view = Strings.stripToNull(args.view());
        if (WorkflowStatistics.VIEW.equals(view)) {
            return statistics(state, args);
        }
        if (ERROR_SPIKE_VIEW.equals(view)) {
            return errorSpike(state);
        }
        if (view != null && WorkflowSessionViews.VIEWS.contains(view)) {
            return sessionView(view, args);
        }
        if (view != null && !WORKFLOWS_VIEW.equals(view)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "view `" + view + "` is not one of ["
                    + WORKFLOWS_VIEW + ", " + WorkflowStatistics.VIEW + ", " + ERROR_SPIKE_VIEW + ", "
                    + String.join(", ", new TreeSet<>(WorkflowSessionViews.VIEWS)) + "]");
        }
        if (args.type() != null || args.excludeStarter() != null || args.offset() != null || args.since() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "type, excludeStarter and offset go only "
                    + "with view " + WorkflowStatistics.VIEW + " (offset also with sessions, session and messages, since "
                    + "with summary); for a Workflow's entry type use workflowType");
        }
        TraceFilter.EvidenceItem item;
        String channel;
        try {
            item = evidenceItem(args.item());
            channel = ReadToolResponse.oneOf("channel", Strings.stripToNull(args.channel()), WorkflowStatistics.CHANNELS);
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        }
        try {
            String userId = state.getUserId();
            if (userId == null) {
                return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "userId is not set in AgentState");
            }

            String status = normalizeStatus(args.status());
            if (status == null && args.status() != null && !args.status().isBlank()) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                        "status '" + args.status() + "' 는 없는 값입니다. 가능한 값: "
                                + Arrays.toString(WorkflowStatus.values()));
            }

            List<String> intents = null;
            if (Strings.stripToNull(args.analysisIntent()) != null) {
                intents = AnalysisIntentDecision.meaningsFor(args.analysisIntent()).orElse(null);
                if (intents == null) {
                    return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                            "analysisIntent '" + args.analysisIntent() + "' 는 없는 값입니다. 가능한 값: "
                                    + AnalysisIntentDecision.filterValues());
                }
            }

            LocalDateTime now = LocalDateTime.now(clock);
            LocalDateTime startFrom;
            LocalDateTime startTo;
            try {
                startTo = parseMoment(args.startTo(), true);
                if (item != null && Strings.stripToNull(args.startFrom()) == null && args.minutes() == null
                        && args.hours() == null) {
                    startFrom = null;
                } else {
                    // 대화 하나를 모을 때는 창의 기본값이 상한이다 — 대화는 며칠에 걸쳐 이어져, 하루로 자르면 앞 turn 이 빠진다
                    Integer hours = args.hours() == null && Strings.stripToNull(args.sessionId()) != null
                            ? Integer.valueOf(MAX_HOURS) : args.hours();
                    startFrom = resolveStartFrom(args.startFrom(), args.minutes(), hours, now);
                }
            } catch (DateTimeParseException e) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                        "시각은 ISO-8601 (2026-09-15 또는 2026-09-15T13:00:00) 로 주세요: " + e.getParsedString());
            }
            // 상한은 hours 만이 아니라 창 자체에 건다 — startFrom=2000-01-01 하나로 이력 전체를 세게 된다.
            // 창의 끝은 startTo 와 지금 중 이른 쪽: 미래의 startTo 에 맞춰 당기면 창이 비어 버린다.
            LocalDateTime windowEnd = startTo != null && startTo.isBefore(now) ? startTo : now;
            LocalDateTime floor = windowEnd.minusHours(MAX_WINDOW_HOURS);
            boolean windowCut = item == null && startFrom.isBefore(floor);
            if (windowCut) {
                startFrom = floor;
            }

            int limit = clamp(args.limit(), DEFAULT_LIMIT, MAX_LIMIT);
            int page = args.page() != null && args.page() > 0 ? args.page() : 0;
            int questionChars = clamp(args.questionChars(), MAX_QUESTION_CHARS, MAX_QUESTION_CHARS_ASKED);
            boolean exactUser = Boolean.TRUE.equals(args.exactUser());
            if (exactUser && Strings.stripToNull(args.userId()) == null) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "exactUser needs userId");
            }

            TraceFilter filter = new TraceFilter(args.userId(), args.question(),
                    startFrom, startTo, status, WorkflowType.current(Strings.stripToNull(args.workflowType())),
                    Boolean.TRUE.equals(args.hasSignal()), exactUser, channel, Strings.stripToNull(args.group()),
                    Strings.stripToNull(args.sessionId()), intents, item);
            TracePage<TraceWorkflowDto> found = traceReadService.listWorkflowsForAgent(userId, filter,
                    Strings.stripToNull(args.sort()), page, limit);

            Set<String> withVoc = sessionViews == null ? null : sessionViews.vocMarks(idsOf(found.content()));
            List<Map<String, Object>> rows = new ArrayList<>(found.content().size());
            for (TraceWorkflowDto dto : found.content()) {
                rows.add(buildRow(dto, questionChars, withVoc));
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("page", page);
            data.put("limit", limit);
            data.put("returnedCount", rows.size());
            // 조건에 맞는 전체 건수 — 페이지가 잘려도 "최근 N시간에 몇 건 실패했나" 는 이 값이 답한다.
            data.put("totalElements", found.totalElements());
            // 실제로 건 정렬 — 모르는 값을 보냈으면 기본 정렬이 돌아오고 여기가 그것을 말한다.
            data.put("sort", found.sort());
            // 실제로 적용된 창을 되싣는다 — hours 와 startFrom 이 함께 왔을 때 어느 쪽이 이겼는지 보이게.
            data.put("startFrom", startFrom);
            data.put("startTo", startTo);
            if (windowCut) {
                data.put("windowCut", "요청한 startFrom 이 " + (MAX_WINDOW_HOURS / 24) + "일 창을 넘어 startFrom 을 위 값으로 "
                        + "당겼다. totalElements 는 이 창 안의 건수다. 더 이전은 startTo 를 옮겨 나눠 부른다.");
            }
            data.put("hasSignal", filter.hasSignal());
            data.put("workflows", rows);
            data.put("note", "새 발화부터 정렬. 다시 봐야 할 발화를 고르는 축이 둘이고 둘 다 봐야 한다. "
                    + "(1) status=error — 실행이 터졌거나 사용자에게 에러 답변을 돌려준 turn. (2) signals — "
                    + "재검토 표식. status 가 말하는 것은 터지지 않았다는 사실뿐이라 성공으로 끝난 틀린 답은 "
                    + "status 로 안 걸리고 표식으로만 걸린다. 표식만 보려면 hasSignal=true. 표식 어휘: "
                    + "no_data(실행했는데 0행) · retry:N(실패하고 다시 쓴 문장이 N개) · blocked(실행 왕복 "
                    + "전에 막힌 문장) · error_answer(Agent 가 에러를 잡아 접었다 — 그냥 터진 것과 조치가 "
                    + "다르다) · not_run:Node(조립됐는데 사유 없이 안 돌았다) · active:상태(turn 이 끝났는데 "
                    + "도는 채로 남았다) · edited(사용자가 이 turn 의 SQL 을 고쳐서 저장·등록했다 — 신고보다 "
                    + "먼저 오는 신호다). waiting 은 되물음(ReQuestion) 뒤 사용자 답을 기다리는 정상 상태이고 "
                    + "canceled 는 사용자가 멈춘 것이라 둘 다 실패가 아니다. workflowType 이 "
                    + "BOT_TEST·EVAL 인 행은 test harness 가, TRIGGER·BOT_TRIGGER 인 행은 사람 없이 "
                    + "Conversation Trigger 가 연 것이지 사용자 발화가 아니다. SUPPORT_CALL 은 turn 밖에서 LLM 을 "
                    + "한 번 부른 기록이라 workflowType=SUPPORT_CALL 로 골라야만 나온다. 사용자 발화는 "
                    + "NL2SQL(chat·API)과 MCP(밖의 agent 가 MCP 로 부른 질문)다. 한 건의 원인은 "
                    + "GetWorkflowTrace(workflowId) 로 내려가 본다. 그 시각의 infra 실패처럼 trace 에 안 남는 "
                    + "것은 GetLog 가 보완한다.");
            return ToolResponse.success(data);
        } catch (BusinessException e) {
            // 범위 판정 거절(운영자 역할 없음·Universe 미설정)은 tool 고장이 아니라 답이다. 그 밖의 업무 예외는 base 가
            // INVALID_ARGUMENT 로 돌려준다 — 모두 NOT_AUTHORIZED 로 뭉치면 고칠 수 있는 인자를 권한 탓으로 읽는다.
            if (e.getHttpStatus() != HttpStatus.FORBIDDEN) {
                throw e;
            }
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, e.getMessage());
        }
    }

    private String sessionView(String view, ListWorkflowsArgs args) {
        if (sessionViews == null) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "view " + view + " is not available on this server.");
        }
        Map<String, Object> given = new LinkedHashMap<>();
        given.put("view", args.view());
        given.put("userId", args.userId());
        given.put("question", args.question());
        given.put("sessionId", args.sessionId());
        given.put("analysisIntent", args.analysisIntent());
        given.put("hours", args.hours());
        given.put("minutes", args.minutes());
        given.put("startFrom", args.startFrom());
        given.put("startTo", args.startTo());
        given.put("status", args.status());
        given.put("workflowType", args.workflowType());
        given.put("hasSignal", args.hasSignal());
        given.put("limit", args.limit());
        given.put("page", args.page());
        given.put("channel", args.channel());
        given.put("type", args.type());
        given.put("excludeStarter", args.excludeStarter());
        given.put("offset", args.offset());
        given.put("item", args.item());
        given.put("sort", args.sort());
        given.put("exactUser", args.exactUser());
        given.put("group", args.group());
        given.put("questionChars", args.questionChars());
        given.put("since", args.since());
        try {
            ReadToolResponse.rejectUntaken(view, given, WorkflowSessionViews.takes(view));
            return switch (view) {
                case WorkflowSessionViews.SESSIONS -> sessionViews.sessions(Strings.stripToNull(args.userId()),
                        Strings.stripToNull(args.question()), parseMoment(args.startFrom(), false),
                        parseMoment(args.startTo(), true), Strings.stripToNull(args.status()),
                        Strings.stripToNull(args.sort()), args.page() != null && args.page() > 0 ? args.page() : 0,
                        clamp(args.limit(), DEFAULT_LIMIT, MAX_LIMIT), args.offset());
                case WorkflowSessionViews.SESSION -> sessionViews.session(Strings.stripToNull(args.sessionId()), args.offset());
                case WorkflowSessionViews.MESSAGES -> sessionViews.messages(Strings.stripToNull(args.sessionId()), args.offset());
                default -> sessionViews.summary(Strings.stripToNull(args.since()));
            };
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        } catch (DateTimeParseException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "Times are ISO-8601 (2026-09-15 or 2026-09-15T13:00:00): " + e.getParsedString());
        }
    }

    private static List<String> idsOf(List<TraceWorkflowDto> rows) {
        List<String> ids = new ArrayList<>();
        for (TraceWorkflowDto row : rows) {
            ids.add(row.workflowId());
            row.children().forEach(child -> ids.add(child.workflowId()));
        }
        return ids;
    }

    // 임계와 창은 TraceReadService 의 것이다 — 여기서 숫자를 다시 쓰면 점과 이 답이 갈린다.
    private String errorSpike(ToolState state) {
        String userId = state.getUserId();
        if (userId == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "userId is not set in AgentState");
        }
        try {
            return ToolResponse.success(traceReadService.errorSpikeForAgent(userId));
        } catch (BusinessException e) {
            if (e.getHttpStatus() != HttpStatus.FORBIDDEN) {
                throw e;
            }
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, e.getMessage());
        }
    }

    private String statistics(ToolState state, ListWorkflowsArgs args) {
        if (statistics == null) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "Statistics are not available on this server.");
        }
        Map<String, Object> given = new LinkedHashMap<>();
        given.put("question", args.question());
        given.put("sessionId", args.sessionId());
        given.put("analysisIntent", args.analysisIntent());
        given.put("hours", args.hours());
        given.put("minutes", args.minutes());
        given.put("status", args.status());
        given.put("workflowType", args.workflowType());
        given.put("hasSignal", args.hasSignal());
        given.put("limit", args.limit());
        given.put("page", args.page());
        given.put("item", args.item());
        given.put("sort", args.sort());
        given.put("exactUser", args.exactUser());
        given.put("group", args.group());
        given.put("questionChars", args.questionChars());
        given.put("since", args.since());
        Set<String> untaken = new TreeSet<>();
        given.forEach((name, value) -> {
            if (value != null) {
                untaken.add(name);
            }
        });
        if (!untaken.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "view " + WorkflowStatistics.VIEW
                    + " does not take " + untaken + "; it takes " + new TreeSet<>(STATISTICS_TAKES));
        }
        return statistics.read(state, args.startFrom(), args.startTo(), args.userId(), WorkflowType.current(args.channel()),
                args.type(), args.excludeStarter(), args.offset());
    }

    /** null 이면 거르지 않는다. 모르는 kind·stage 는 거절한다 — 조용히 버리면 "이 항목이 쓰인 발화" 가 "모든 발화" 가 된다. */
    private static TraceFilter.EvidenceItem evidenceItem(ListWorkflowsArgs.Item item) {
        if (item == null) {
            return null;
        }
        String kind = ReadToolResponse.oneOf("item.kind", Strings.stripToNull(item.kind()),
                List.copyOf(new TreeSet<>(ITEM_KINDS.keySet())));
        String key = Strings.stripToNull(item.key());
        if (kind == null || key == null) {
            throw new ReadToolResponse.Rejected(ToolResponse.MISSING_ARGUMENT, "item needs kind and key");
        }
        String stage = ReadToolResponse.oneOf("item.stage", Strings.stripToNull(item.stage()), ITEM_STAGES);
        return new TraceFilter.EvidenceItem(ITEM_KINDS.get(kind), key, stage);
    }

    private static Map<String, Object> buildRow(TraceWorkflowDto dto, int questionChars, Set<String> withVoc) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("workflowId", dto.workflowId());
        row.put("userId", dto.userId());
        row.put("workflowType", dto.workflowType());
        row.put("startedAt", dto.workflowStart());
        row.put("endedAt", dto.workflowEnd());
        row.put("status", dto.workflowStatus());
        row.put("signals", dto.signals());
        if (dto.failure() != null) {
            row.put("failure", dto.failure());
        }
        if (withVoc != null && withVoc.contains(dto.workflowId())) {
            row.put("hasVoc", true);
        }

        String question = dto.inputQuestion();
        if (question != null && question.length() > questionChars) {
            row.put("question", question.substring(0, questionChars));
            row.put("questionTruncated", true);
        } else {
            row.put("question", question);
        }
        // 하위 발화는 최상위 행에서 빠지므로(화면과 같은 자르기) 부모 행에 싣지 않으면 agent 는 그 id 에 닿지 못한다.
        if (!dto.children().isEmpty()) {
            row.put("subRuns", dto.children().stream().map(child -> buildRow(child, questionChars, withVoc)).toList());
        }
        return row;
    }

    /** {@code startFrom} 이 이기고, 없으면 {@code minutes}, 그도 없으면 {@code hours} 로 지금부터 되짚는다. */
    private static LocalDateTime resolveStartFrom(String startFrom, Integer minutes, Integer hours, LocalDateTime now) {
        LocalDateTime explicit = parseMoment(startFrom, false);
        if (explicit != null) {
            return explicit;
        }
        // agent 는 오늘 날짜만 알고 지금 시각은 모른다 — "지금 실패가 몰리나"(최근 몇 분)는 startFrom 으로 못 짚는다.
        if (minutes != null && minutes > 0) {
            return now.minusMinutes(Math.min(minutes, MAX_HOURS * 60));
        }
        return now.minusHours(clamp(hours, DEFAULT_HOURS, MAX_HOURS));
    }

    /**
     * ISO-8601 local date-time, 또는 날짜만. 날짜만이면 그 날의 경계로 펼친다 — "2026-09-15" 한 날을
     * 보겠다는 요청이 startTo 에서 자정으로 해석되면 그 날이 통째로 빠진다.
     */
    private static LocalDateTime parseMoment(String raw, boolean endOfDay) {
        String trimmed = Strings.stripToNull(raw);
        if (trimmed == null) {
            return null;
        }
        try {
            return LocalDateTime.parse(trimmed);
        } catch (DateTimeParseException e) {
            LocalDate date = LocalDate.parse(trimmed);
            return endOfDay ? date.atTime(23, 59, 59) : date.atStartOfDay();
        }
    }

    /** 미지의 상태값은 null — 호출자가 "안 준 것"과 갈라서 거절한다. */
    private static String normalizeStatus(String raw) {
        String trimmed = Strings.stripToNull(raw);
        if (trimmed == null) {
            return null;
        }
        for (WorkflowStatus s : WorkflowStatus.values()) {
            if (s.name().equalsIgnoreCase(trimmed)) {
                return s.name();
            }
        }
        return null;
    }

    private static int clamp(Integer value, int fallback, int max) {
        if (value == null || value <= 0) {
            return fallback;
        }
        return Math.min(value, max);
    }
}
