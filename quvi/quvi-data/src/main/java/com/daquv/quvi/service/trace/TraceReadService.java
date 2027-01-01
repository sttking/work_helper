package com.daquv.quvi.service.trace;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.dto.nl2sql.SqlAttempt;
import com.daquv.quvi.dto.trace.TraceFilter;
import com.daquv.quvi.dto.trace.TracePage;
import com.daquv.quvi.dto.trace.TraceGenerationDto;
import com.daquv.quvi.dto.trace.TraceReportDto;
import com.daquv.quvi.dto.trace.TraceResultDto;
import com.daquv.quvi.dto.trace.TraceScope;
import com.daquv.quvi.dto.trace.TraceSessionDetailDto;
import com.daquv.quvi.dto.trace.TraceErrorSpikeDto;
import com.daquv.quvi.dto.trace.TraceSummaryDto;
import com.daquv.quvi.dto.trace.TraceSessionDto;
import com.daquv.quvi.dto.trace.WorkflowFailure;
import com.daquv.quvi.dto.trace.WorkflowTraceDto;
import com.daquv.quvi.dto.trace.TraceWorkflowDto;
import com.daquv.quvi.dto.trace.TraceWindow;
import com.daquv.quvi.entity.SignalEvent;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.Generation;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.SignalKind;
import com.daquv.quvi.entity.SignalPolarity;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.SignalEventRepository;
import com.daquv.quvi.repository.TraceQueryRepository;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.ListSort;
import com.daquv.quvi.service.universe.UniverseService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.agent.NodeEffort;
import com.daquv.quvi.service.workflow.WorkflowProfileRecorder;
import com.daquv.quvi.service.workflow.WorkflowService;
import com.daquv.quvi.service.workflow.WorkflowSignalRecorder;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import com.daquv.quvi.service.workflow.GenerationInput;
import com.daquv.quvi.service.workflow.GenerationView;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.service.workflow.AfterTurnNodes;
import com.daquv.quvi.service.workflow.SupportCallRecorder;
import com.daquv.quvi.service.workflow.WorkflowSpawnRecorder;
import com.daquv.quvi.service.workflow.TurnAssemblyRecord;
import com.daquv.quvi.service.workflow.TurnRecords;
import java.util.Collection;
import java.util.Comparator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 운영자 콘솔이 보는 발화 이력의 판독과 <b>범위 판정</b>. 누가 남의 발화를 볼 수 있는지는
 * 여기서만 정한다 — 브라우저 계층이 같은 판정을 따로 들면 두 답이 갈린다.
 *
 * <p>범위 규칙: System Admin 은 모든 Universe 의 발화를 보고, 다른 운영자({@link #OTHERS_READERS})는 자기가 서 있는
 * Universe 안만, 그 밖은 자기 발화만 본다. 분석 근거 모아 보기({@link #readScope})는 System Admin 도 서 있는 Universe
 * 안이다. 목록은 운영자만 연다.
 *
 * <p><b>Universe 를 모르는 운영자는 공집합이다</b> — "모르면 전부"로 새면 남의 회사 발화가 보인다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TraceReadService {

    /** 자기 것이 아닌 발화를 읽는 역할 — 펼친 역할로 잰다. 결과 행을 여는 자리도 같은 자를 쓴다. */
    public static final Set<QuviRole> OTHERS_READERS = TurnAccess.OTHERS_READERS;


    /** session 의 첫 질문. */
    private static final String SESSION_QUESTION_FIELD = "sessionQuestion";

    /**
     * 상세에 펼쳐 놓는 결과 미리보기의 행수. 판정에 필요한 건 "표가 말이 되나" 라 앞부분이면
     * 족하다 — 전량을 실으면 4,000행짜리 답의 상세가 열리지 않는다.
     */
    private static final int RESULT_PREVIEW_ROWS = 10;

    private static final String ERROR_SPIKE_WINDOW = "5m";
    private static final int ERROR_SPIKE_THRESHOLD = 5;

    private final TraceQueryRepository traceQueryRepository;
    private final ReportRepository reportRepository;
    private final SessionRepository sessionRepository;
    private final WorkflowRepository workflowRepository;
    private final UserRoleService userRoleService;
    private final TextStoreService textStoreService;
    private final SettingService settingService;
    private final UniverseService universeService;
    private final WorkflowTraceReader workflowTraceReader;
    private final TurnUniverseResolver turnUniverseResolver;
    private final TurnAccess turnAccess;
    private final SignalEventRepository signalEventRepository;
    private final WorkflowSpawnRecorder workflowSpawnRecorder;
    private final SupportCallRecorder supportCallRecorder;
    private final Nl2sqlResultStorageService nl2sqlResultStorageService;
    private final TurnAssemblyRecord turnAssemblyRecord;
    private final TurnRecords turnRecords;

    // ── 목록 ──

    public TracePage<TraceSessionDto> listSessions(String requesterId, Set<QuviRole> roles,
                                                       TraceFilter filter, int page, int size) {
        return listSessions(requesterId, roles, filter, null, page, size);
    }

    /** {@code sort} 는 요청에 실려 온 {@code 열,방향} 그대로다 — 모르는 값은 최신순. */
    public TracePage<TraceSessionDto> listSessions(String requesterId, Set<QuviRole> roles,
                                                   TraceFilter filter, String sort, int page, int size) {
        ListSort.Resolved<ListSort.Property> resolved = TraceQueryRepository.SESSION_SORT.resolve(sort);
        Optional<TraceScope> visible = listScope(requesterId, roles);
        if (visible.isEmpty()) {
            return TracePage.of(List.of(), page, size, 0, resolved.param());
        }
        TraceScope scope = visible.get();
        TraceQueryRepository.Paged<Session> found =
                traceQueryRepository.findSessions(filter, scope, resolved, page, size);

        List<String> sessionIds = found.content().stream()
                .map(Session::getSessionId).filter(Objects::nonNull).toList();
        Map<String, String> questions = sessionIds.isEmpty() ? Collections.emptyMap()
                : textStoreService.readBatch(TextStoreEntityType.SESSION, sessionIds, SESSION_QUESTION_FIELD);
        Map<Long, String> universeNames = universeService.namesOf(
                found.content().stream().map(Session::getUniverseId).toList());

        // 상세와 같은 규칙 — 첫 질문은 session 을 연 Universe 의 운영자와 System Admin 만 본다. 옮겨 온 발화로 목록에 선
        // session 은 질문 없이 선다.
        List<TraceSessionDto> content = found.content().stream()
                .map(s -> toSessionDto(s,
                        scope.isAll() || scope.universeId().equals(universeOf(s)) ? questions.get(s.getSessionId()) : null,
                        universeNames.get(s.getUniverseId())))
                .toList();
        return TracePage.of(content, page, size, found.total(), resolved.param());
    }

    public TracePage<TraceWorkflowDto> listWorkflows(String requesterId, Set<QuviRole> roles,
                                                         TraceFilter filter, int page, int size) {
        return listWorkflows(requesterId, roles, filter, null, page, size);
    }

    /** {@code sort} 는 요청에 실려 온 {@code 열,방향} 그대로다 — 모르는 값은 최신순. */
    public TracePage<TraceWorkflowDto> listWorkflows(String requesterId, Set<QuviRole> roles,
                                                     TraceFilter filter, String sort, int page, int size) {
        return listWorkflows(requesterId, roles, filter, sort, page, size, false);
    }

    private TracePage<TraceWorkflowDto> listWorkflows(String requesterId, Set<QuviRole> roles,
                                                      TraceFilter filter, String sort, int page, int size,
                                                      boolean supportCallByType) {
        ListSort.Resolved<ListSort.Property> resolved = TraceQueryRepository.WORKFLOW_SORT.resolve(sort);
        Optional<TraceScope> visible = listScope(requesterId, roles);
        // Support Call 은 어느 목록 화면에도 서지 않는다 — type 으로 고르는 길은 agent 의 목록만 연다. 화면 주소에 그 type 이 실려 와도 비운다.
        if (visible.isEmpty() || (!supportCallByType && WorkflowType.SUPPORT_CALL.equals(filter.workflowType()))) {
            return TracePage.of(List.of(), page, size, 0, resolved.param());
        }
        TraceScope scope = visible.get();
        TraceQueryRepository.Paged<Workflow> found =
                traceQueryRepository.findWorkflows(filter, scope, resolved, page, size);
        List<TraceWorkflowDto> content = withChildren(requesterId, roles, toWorkflowDtos(found.content()));
        return TracePage.of(content, page, size, found.total(), resolved.param());
    }

    /**
     * 목록 위에 얹는 한 시간 창의 건수. <b>목록을 거르지 않는다</b> — 거르면 분모가 화면에서
     * 사라져 "18건" 이 1,204건 중인지 25건 중인지 알 수 없게 된다.
     */
    public TraceSummaryDto summary(String requesterId, Set<QuviRole> roles, String since) {
        Optional<TraceScope> visible = listScope(requesterId, roles);
        TraceWindow window = TraceWindow.of(since);
        LocalDateTime from = window.startFrom(LocalDateTime.now());
        if (visible.isEmpty()) {
            return new TraceSummaryDto(window.wire(), from, 0, 0, 0);
        }
        TraceScope scope = visible.get();
        return new TraceSummaryDto(
                window.wire(),
                from,
                traceQueryRepository.countSince(from, scope, null, false),
                traceQueryRepository.countSince(from, scope, WorkflowStatus.error, false),
                traceQueryRepository.countSince(from, scope, null, true));
    }

    /**
     * "지금 터지는 중인가" 의 판정 — Trace 메뉴의 점과 operator tool ListWorkflows 가 같은 답을 읽는 유일한 자리다.
     *
     * <p>창을 짧게 잡는 까닭은 이 질문이 "오늘 문제가 있었나" 가 아니라 <b>"지금 터지는 중인가"</b> 이기 때문이다 — 길게
     * 잡으면 한참 전에 끝난 사고가 점을 계속 켜 두고, 그 상태의 점은 아무에게도 아무것도 시키지 못한다.
     * 임계를 1 이 아니라 여럿으로 두는 까닭: 실패는 상시 조금씩 난다(잘못 물어본 질문·일시적 연결 실패). 한 건마다 켜지는
     * 점은 늘 켜져 있고, 늘 켜진 점은 꺼진 것과 같다.
     */
    public TraceErrorSpikeDto errorSpike(String requesterId, Set<QuviRole> roles) {
        // summary() 를 다시 쓰지 않는다 — 열린 admin 탭마다 1분에 한 번 묻는 자리라, 버릴 건수(전체 턴·표식 붙은 턴) 질의까지 돌면 안 된다.
        Optional<TraceScope> visible = listScope(requesterId, roles);
        long errors = visible.isEmpty() ? 0
                : traceQueryRepository.countSince(TraceWindow.of(ERROR_SPIKE_WINDOW).startFrom(LocalDateTime.now()),
                        visible.get(), WorkflowStatus.error, false);
        return new TraceErrorSpikeDto(errors, errors >= ERROR_SPIKE_THRESHOLD, ERROR_SPIKE_WINDOW, ERROR_SPIKE_THRESHOLD);
    }

    /** agent 진입({@code ListWorkflows} 의 view errorSpike) — 역할을 저장소에서 되짚는 것만 {@link #errorSpike} 와 다르다. */
    public TraceErrorSpikeDto errorSpikeForAgent(String requesterId) {
        return errorSpike(requesterId, userRoleService.rolesOfUserId(requesterId));
    }

    /**
     * agent 진입({@code ListWorkflows} 도구) — 발화 목록의 같은 자리를 탄다.
     *
     * <p>역할을 인자로 받지 않고 저장소에서 되짚는 것이 차이의 전부다: MCP {@code tools/call} 과
     * TUI 루프는 SecurityContext 를 들고 오지 않아 브라우저가 쓰는 {@code AuthContext} 경로가 없다.
     * 범위 판정 자체는 {@link #listWorkflows} 그대로여야 한다 — 화면과 agent 가 다른 발화 집합을
     * 보면 그 둘을 맞춰 보는 사람이 세 번째 판정을 하게 된다.
     */
    public TracePage<TraceWorkflowDto> listWorkflowsForAgent(String requesterId, TraceFilter filter,
                                                            int page, int size) {
        return listWorkflowsForAgent(requesterId, filter, null, page, size);
    }

    /** {@code sort} 는 화면과 같은 {@code 열,방향} 이다 — 모르는 값은 최신순이고 응답의 sort 가 실제로 건 정렬을 말한다. */
    public TracePage<TraceWorkflowDto> listWorkflowsForAgent(String requesterId, TraceFilter filter, String sort,
                                                            int page, int size) {
        return listWorkflows(requesterId, userRoleService.rolesOfUserId(requesterId), filter, sort, page, size, true);
    }

    /**
     * agent 진입({@code GetWorkflowTrace}) — 발화 하나를 열어도 되는지 판정하고 그 행을 돌려준다.
     *
     * <p>판독 결과를 여기서 조립해 주지 않는 것이 요점이다. agent 는 핵심 단계만 추린 압축본을,
     * 화면은 전체를 펼친 형태를 받으므로 <b>표현은 갈려도 된다</b> — 하나여야 하는 것은
     * <b>범위 판정</b>이다. 목록만 범위를 걸고 상세를 열어 두면 workflowId 하나로 남의 Universe
     * 발화가 통째로 읽힌다.
     */
    public Workflow authorizeWorkflowForAgent(String requesterId, String workflowId) {
        return authorizeWorkflow(requesterId, userRoleService.rolesOfUserId(requesterId), workflowId);
    }

    /**
     * agent 진입({@code GetWorkflowTrace}) — 상세 화면이 싣는 부모·하위 발화를 같은 판정으로 준다. 이게 빠지면 화면에서
     * 부모 아래 펼쳐 보이는 하위 발화에 agent 는 id 를 이미 알 때만 닿는다.
     */
    public Spawn spawnForAgent(String requesterId, String workflowId) {
        Set<QuviRole> roles = userRoleService.rolesOfUserId(requesterId);
        return new Spawn(
                workflowSpawnRecorder.parentOf(workflowId).filter(id -> canPointAt(id, requesterId, roles)).orElse(null),
                childrenOf(requesterId, roles, workflowId));
    }

    /** @param parentWorkflowId 요청자가 열 수 있는 부모. 없거나 열 수 없으면 null */
    public record Spawn(String parentWorkflowId, List<WorkflowTraceDto.ChildDto> children) {
    }

    // ── 상세 ──

    public TraceSessionDetailDto sessionDetail(String requesterId, Set<QuviRole> roles, String sessionId) {
        // 역할을 조회보다 먼저 잰다 — 거꾸로면 역할이 없는 사람이 NOT_FOUND 와 NOT_AUTHORIZED 로 sessionId 가 있는지 가린다.
        if (!readsOthers(roles)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
        Session session = sessionRepository.findBySessionId(sessionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        List<Workflow> workflows = workflowRepository.findBySessionIdOrderByWorkflowStartAsc(sessionId);
        String sessionQuestion = textStoreService.read(
                TextStoreEntityType.SESSION, sessionId, SESSION_QUESTION_FIELD);
        // 한 session 의 발화가 서로 다른 Universe 에서 답했을 수 있다(대화 도중 배정이 옮겨진 경우) — System Admin 이 아닌
        // 운영자는 자기 Universe 에서 답한 발화만 본다. 첫 질문은 session 을 연 Universe 의 것이다.
        boolean everywhere = TurnAccess.readsEveryUniverse(roles);
        Long mine = settingService.universeIdOf(requesterId);
        Long opened = universeOf(session);
        workflows = workflows.stream()
                .filter(w -> everywhere || (mine != null && mine.equals(universeIn(w, session, opened))))
                .toList();
        boolean openedHere = everywhere || (mine != null && mine.equals(opened));
        if (!openedHere && workflows.isEmpty()) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
        if (!openedHere) {
            sessionQuestion = null;
        }
        TraceSessionDto dto = toSessionDto(session, sessionQuestion,
                universeService.nameOf(session.getUniverseId()));
        return new TraceSessionDetailDto(dto, toWorkflowDtos(workflows));
    }

    /**
     * session 의 대화 기록(첫 질문부터 사용자에게 보여 준 발화 전부)을 이 사람에게 내줘도 되는가.
     *
     * <p>대화 기록의 행에는 어느 발화의 것인지가 없어서 {@link #sessionDetail} 처럼 발화별로 걸러 줄 수 없다 — 그래서
     * 그 session 을 연 Universe 에 서 있고 모든 발화가 그 Universe 에서 답한 사람과, 모든 Universe 의 발화를 보는 System
     * Admin 에게만 통째로 연다. 하나라도 다른 Universe 에서 답했으면(대화 도중 배정이 옮겨진 경우) 그 Universe 의 발화와
     * 답이 섞여 있다.
     */
    public void requireWholeSession(String requesterId, Set<QuviRole> roles, String sessionId) {
        // session 상세와 같은 역할 표다 — 가림 판정의 운영자(MaskingViewer)로 재면 상세를 여는 SL Editor·Auditor 가
        // 대화 기록에서만 거절되고, 화면은 그 거절을 "대화 없음" 으로 그린다. 조회보다 먼저인 까닭도 session 상세와 같다.
        if (!readsOthers(roles)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
        Session session = sessionRepository.findBySessionId(sessionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (TurnAccess.readsEveryUniverse(roles)) {
            return;
        }
        Long mine = settingService.universeIdOf(requesterId);
        Long opened = universeOf(session);
        boolean whole = mine != null && mine.equals(opened)
                && workflowRepository.findBySessionIdOrderByWorkflowStartAsc(sessionId).stream()
                        .allMatch(w -> mine.equals(universeIn(w, session, opened)));
        if (!whole) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
    }

    public WorkflowTraceDto workflowTrace(String requesterId, Set<QuviRole> roles, String workflowId) {
        Workflow workflow = authorizeWorkflow(requesterId, roles, workflowId);
        List<Node> nodes = workflowTraceReader.nodesOf(workflowId);

        Set<String> withState = workflowTraceReader.nodeIdsWithState(
                nodes.stream().map(Node::getNodeId).toList());
        List<String> generationIds = nodes.stream()
                .flatMap(n -> n.getGenerations().stream())
                .map(Generation::getId).toList();
        Set<String> withPrompt = workflowTraceReader.generationIdsWithPrompt(generationIds);
        Set<String> withOutput = workflowTraceReader.generationIdsWithOutput(generationIds);

        List<WorkflowTraceDto.NodeDto> nodeDtos = nodes.stream()
                .map(n -> new WorkflowTraceDto.NodeDto(
                        n.getNodeId(),
                        n.getNodeName(),
                        n.getNodeStatus() != null ? n.getNodeStatus().name() : null,
                        n.getNodeStart(),
                        n.getNodeEnd(),
                        withState.contains(n.getNodeId()),
                        AfterTurnNodes.is(n.getNodeName()),
                        n.getGenerations().stream()
                                .map(g -> new WorkflowTraceDto.GenerationDto(
                                        g.getId(),
                                        g.getModel(),
                                        g.getTokenUsage(),
                                        g.getGenerationStart(),
                                        g.getGenerationEnd(),
                                        withPrompt.contains(g.getId()),
                                        withOutput.contains(g.getId()),
                                        g.getFailureCategory()))
                                .toList()))
                .toList();

        List<WorkflowTraceDto.ChildDto> children = childrenOf(requesterId, roles, workflowId);
        return new WorkflowTraceDto(
                workflow.getWorkflowId(),
                textStoreService.read(TextStoreEntityType.WORKFLOW, workflowId, WorkflowService.INPUT_QUESTION_FIELD),
                workflow.getWorkflowStart(),
                workflow.getWorkflowEnd(),
                workflow.getWorkflowStatus() != null ? workflow.getWorkflowStatus().name() : null,
                workflow.getWorkflowType(),
                workflowTraceReader.workflowText(workflowId, WorkflowProfileRecorder.PROFILE_FIELD),
                workflowTraceReader.workflowText(workflowId, WorkflowProfileRecorder.SQL_ATTEMPTS_FIELD),
                nodeDtos,
                readingOf(workflow, nodes, children),
                WorkflowFailure.recordedOn(workflow),
                workflowSpawnRecorder.parentOf(workflowId).filter(id -> canPointAt(id, requesterId, roles))
                        .map(WorkflowTraceDto.ParentDto::new).orElse(null),
                children,
                supportCallRecorder.subjectOf(workflowId).filter(s -> canPointAt(s.workflowId(), requesterId, roles))
                        .map(s -> new WorkflowTraceDto.SubjectDto(s.workflowId(), s.relation().name())).orElse(null),
                supportCallsOf(requesterId, roles, workflowId),
                workflow.getEffortPreset(),
                workflow.getClientIp(),
                workflow.getChannel(),
                turnAssemblyRecord.latestNodeSkips(workflowId),
                turnRecords.entries(workflowId).stream()
                        .map(e -> new WorkflowTraceDto.RecordDto(e.field(), e.kind().name(), e.recordedAt())).toList(),
                nodeEffortsOf(workflow));
    }

    /** 그 turn 이 Effort Preset 으로 node 마다 건 생각 수준. 단계 없이 돌았거나 기록 이전의 turn 이면 null. */
    public List<NodeEffort> nodeEffortsOf(Workflow workflow) {
        return workflow.getEffortPreset() == null ? null : turnAssemblyRecord.latestNodeEfforts(workflow.getWorkflowId());
    }

    /**
     * 그 turn 의 실행 기록이 뜻하는 것 — 화면과 agent 가 같은 판독을 받는다. 시도 기록이 없는 turn 은 시도 판독이 비고,
     * 결과 항목을 못 읽어도 나머지 판독은 선다.
     */
    public TraceReading readingOf(Workflow workflow, List<Node> nodes) {
        return readingOf(workflow, nodes, List.of());
    }

    public TraceReading readingOf(Workflow workflow, List<Node> nodes, List<WorkflowTraceDto.ChildDto> children) {
        String workflowId = workflow.getWorkflowId();
        List<TraceReading.Step> steps = nodes.stream()
                .map(n -> new TraceReading.Step(n.getNodeId(), n.getNodeName(),
                        n.getNodeStatus() != null ? n.getNodeStatus().name() : null, n.getNodeStart(), n.getNodeEnd(),
                        n.getGenerations().stream()
                                .map(g -> new TraceReading.Call(g.getId(), g.getGenerationStart())).toList()))
                .toList();
        List<TraceReading.Item> items = nl2sqlResultStorageService.readItemIndex(workflowId).stream()
                .map(e -> new TraceReading.Item(e.i(), e.ok(),
                        nl2sqlResultStorageService.readCanonicalSql(workflowId, e.i()), e.rowCount()))
                .toList();
        LocalDateTime origin = nodes.stream().map(Node::getNodeStart).filter(Objects::nonNull)
                .min(Comparator.naturalOrder()).orElse(workflow.getWorkflowStart());
        if (workflow.getWorkflowStart() != null && (origin == null || workflow.getWorkflowStart().isBefore(origin))) {
            origin = workflow.getWorkflowStart();
        }
        RecordedAttempts recorded = sqlAttemptsOf(workflowId);
        return TraceReading.of(steps, workflow.getWorkflowStatus() == WorkflowStatus.error, origin,
                recorded.attempts(), items,
                children.stream()
                        .map(c -> new TraceReading.SubRun(c.workflowId(), c.workflowStart())).toList(),
                recorded.receivedItems());
    }

    /** @param receivedItems 기록에 적힌 항목 번호. 한 시도라도 {@code receivedItem} 키가 없으면(번호 도입 전 기록) null */
    private record RecordedAttempts(List<SqlAttempt> attempts, List<Integer> receivedItems) {
    }

    private RecordedAttempts sqlAttemptsOf(String workflowId) {
        String raw = workflowTraceReader.workflowText(workflowId, WorkflowProfileRecorder.SQL_ATTEMPTS_FIELD);
        if (raw == null || raw.isBlank()) {
            return new RecordedAttempts(List.of(), null);
        }
        try {
            List<SqlAttempt> attempts = new ArrayList<>();
            List<Integer> received = new ArrayList<>();
            boolean numbered = true;
            for (JsonNode a : JsonMappers.DEFAULT.readTree(raw)) {
                attempts.add(new SqlAttempt(a.path("sql").asText(null),
                        a.path("execTimeMs").isNumber() ? a.path("execTimeMs").asLong() : null,
                        a.path("rowCount").isNumber() ? a.path("rowCount").asInt() : null,
                        a.path("errorMessage").isNull() ? null : a.path("errorMessage").asText(null),
                        endedAtOf(a.path("endedAt"))));
                numbered &= a.has("receivedItem");
                received.add(a.path("receivedItem").isNumber() ? a.path("receivedItem").asInt() : null);
            }
            return new RecordedAttempts(attempts, numbered ? received : null);
        } catch (Exception e) {
            log.debug("sqlAttempts 판독 실패 (시도 판독 생략) - workflowId={}, msg={}", workflowId, e.toString());
            return new RecordedAttempts(List.of(), null);
        }
    }

    private static LocalDateTime endedAtOf(JsonNode node) {
        try {
            String text = node.asText(null);
            return text == null || text.isBlank() ? null : LocalDateTime.parse(text);
        } catch (Exception e) {
            return null;
        }
    }

    /** 요청자가 열 수 있는 것만 — turn 을 열 수 있다고 그 turn 을 대상으로 한 호출까지 따라 열리지 않는다. */
    private List<WorkflowTraceDto.SupportCallDto> supportCallsOf(String requesterId, Set<QuviRole> roles,
                                                                 String workflowId) {
        List<SupportCallRecorder.CallRef> refs = supportCallRecorder.callsOf(workflowId);
        if (refs.isEmpty()) {
            return List.of();
        }
        Map<String, Workflow> byId = workflowRepository.findAllById(
                        refs.stream().map(SupportCallRecorder.CallRef::workflowId).toList()).stream()
                .collect(Collectors.toMap(Workflow::getWorkflowId, w -> w));
        return refs.stream()
                .filter(r -> byId.containsKey(r.workflowId()) && turnAccess.canSee(byId.get(r.workflowId()), requesterId, roles))
                .map(r -> supportCallOf(byId.get(r.workflowId()), r.relation()))
                .sorted(Comparator.comparing(WorkflowTraceDto.SupportCallDto::workflowStart,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    // 상세가 되짚는 다른 turn(부모, Support Call 의 대상)도 여는 것과 같은 판정을 거친다 — 이 기록을 열 수 있다고
    // 그 turn 까지 열리지 않는다. 볼 수 없는 turn 은 id 조차 싣지 않는다.
    private boolean canPointAt(String workflowId, String requesterId, Set<QuviRole> roles) {
        return workflowRepository.findByWorkflowId(workflowId)
                .filter(w -> turnAccess.canSee(w, requesterId, roles)).isPresent();
    }

    private WorkflowTraceDto.SupportCallDto supportCallOf(Workflow call, SupportCallRecorder.Relation relation) {
        List<Node> nodes = workflowTraceReader.nodesOf(call.getWorkflowId());
        Node node = nodes.isEmpty() ? null : nodes.get(0);
        Generation generation = node == null || node.getGenerations().isEmpty() ? null : node.getGenerations().get(0);
        return new WorkflowTraceDto.SupportCallDto(
                call.getWorkflowId(),
                relation.name(),
                node != null ? node.getNodeName() : null,
                call.getWorkflowStatus() != null ? call.getWorkflowStatus().name() : null,
                call.getWorkflowStart(),
                call.getWorkflowEnd(),
                generation != null ? generation.getTokenUsage() : null);
    }

    private List<WorkflowTraceDto.ChildDto> childrenOf(String requesterId, Set<QuviRole> roles, String workflowId) {
        return spawnedChildren(requesterId, roles, List.of(workflowId)).getOrDefault(workflowId, List.of()).stream()
                .map(c -> new WorkflowTraceDto.ChildDto(
                        c.workflow().getWorkflowId(),
                        textStoreService.read(TextStoreEntityType.WORKFLOW, c.workflow().getWorkflowId(),
                                WorkflowService.INPUT_QUESTION_FIELD),
                        c.workflow().getWorkflowStatus() != null ? c.workflow().getWorkflowStatus().name() : null,
                        c.workflow().getWorkflowStart(),
                        c.workflow().getWorkflowEnd()))
                .toList();
    }

    /**
     * 그 발화가 실제로 내놓은 것 — 시도한 SQL 전부와 그 표 앞부분, 사용자가 받은 답변.
     *
     * <p>결과 저장이 없는 턴은 {@code null} 이다. 범위 판정은 다른 발화 판독과 <b>같은 자를 쓴다</b> — 결과 본문이
     * 실행 개요보다 느슨하게 열리면 개요를 막은 의미가 없어진다.
     */
    public TraceResultDto workflowResult(String requesterId, Set<QuviRole> roles, String workflowId) {
        authorizeWorkflow(requesterId, roles, workflowId);
        List<Nl2sqlResultStorageService.ItemIndexEntry> index = nl2sqlResultStorageService.readItemIndex(workflowId);
        // 행은 findTracePage 가 요청 스레드에 세운 Console 묶음으로 같은 판정을 낸다.
        // Trace 는 남는 기록을 읽는 자리라 운영자 판정은 Hide from everyone 만 가린다 — 화면용 운영자 답변본을 쓰면
        // 화면에서만 가리는 값까지 가려진다.
        MaskingView view = MaskingViewer.viewForCurrentScope(AdminScreenGroup.CONSOLE, requesterId, roles);
        String answer = switch (view) {
            case ORIGINAL -> nl2sqlResultStorageService.readOriginalAnswer(workflowId, MaskingViewer.isOperator(roles));
            case OPERATOR -> nl2sqlResultStorageService.readRecordAnswer(workflowId);
            case CUSTOMER -> nl2sqlResultStorageService.readDisplayAnswer(workflowId, false);
        };
        if (index.isEmpty() && (answer == null || answer.isBlank())) {
            return null;
        }
        List<TraceResultDto.Item> items = new ArrayList<>();
        for (Nl2sqlResultStorageService.ItemIndexEntry entry : index) {
            Nl2sqlResultStorageService.ItemMeta meta = nl2sqlResultStorageService.readItemMeta(workflowId, entry.i());
            TraceResultDto.Error error = entry.ok() || meta == null ? null
                    : new TraceResultDto.Error(meta.errorCode(), meta.errorMessage());
            Nl2sqlResultPageDto page = entry.rowCount() == null ? null
                    : nl2sqlResultStorageService.findTracePage(workflowId, entry.i(), 0, RESULT_PREVIEW_ROWS).orElse(null);
            items.add(new TraceResultDto.Item(entry.i(),
                    nl2sqlResultStorageService.readCanonicalSql(workflowId, entry.i()),
                    entry.documentIndex(), entry.loadName(), error, entry.rowCount(),
                    page == null ? List.of() : page.getColumns().stream()
                            .map(c -> new TraceResultDto.Column(c.name(), c.label())).toList(),
                    page == null ? List.of() : previewRows(page.getRows())));
        }
        return new TraceResultDto(answer, items);
    }

    private static List<List<String>> previewRows(List<Object[]> rows) {
        if (rows == null) {
            return List.of();
        }
        List<List<String>> preview = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            List<String> cells = new ArrayList<>(row.length);
            for (Object value : row) {
                cells.add(value == null ? null : cellText(value));
            }
            preview.add(cells);
        }
        return preview;
    }

    // 저장된 결과를 되읽으면 소수는 Double 이 되고, Double 의 기본 표기는 10^7 부터 지수다(8.4078829179E7) —
    // 운영자가 금액을 자릿수로 읽지 못한다. 답변·wire 쪽 mapper 가 BigDecimal 을 펴서 내는 것과 같은 표기로 맞춘다.
    static String cellText(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if ((value instanceof Double || value instanceof Float)
                && Double.isFinite(((Number) value).doubleValue())) {
            return new BigDecimal(value.toString()).toPlainString();
        }
        return String.valueOf(value);
    }

    /**
     * 그 턴이 만들었거나 다룬 보고서의 좌표. 둘 다 없으면 {@code null} 이다(보고서와 무관한 턴).
     *
     * <p>범위 판정은 다른 발화 판독과 <b>같은 자를 쓴다</b>. 산출물이 실행 개요보다 느슨하게
     * 열리면 개요를 막은 의미가 없어진다.
     */
    public TraceReportDto workflowReport(String requesterId, Set<QuviRole> roles, String workflowId) {
        authorizeWorkflow(requesterId, roles, workflowId);
        Workflow turn = workflowRepository.findByWorkflowId(workflowId).orElse(null);
        if (turn == null) {
            return null;
        }
        Report made = reportOf(turn.getMadeReportId());
        if (made != null) {
            return reportHandle(made, true);
        }
        // 만들지는 않았지만 다룬 보고서 — 저장·갱신·SQL 수정처럼 그림 없이 끝나는 턴이 여기 걸린다.
        Report subject = reportOf(turn.getSubjectReportId());
        return subject != null ? reportHandle(subject, false) : null;
    }

    private static TraceReportDto reportHandle(Report report, boolean madeHere) {
        return TraceReportDto.of(report.getReportId(), report.getTitle(),
                report.getCreatedAt(), report.getUpdatedAt(), madeHere);
    }

    private Report reportOf(Long reportId) {
        return reportId == null ? null : reportRepository.findById(reportId).orElse(null);
    }

    public String nodeState(String requesterId, Set<QuviRole> roles, String workflowId, String nodeId) {
        authorizeWorkflow(requesterId, roles, workflowId);
        Node node = workflowTraceReader.nodeById(nodeId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        requireBelongsTo(node, workflowId);
        // 실행 상태는 재개가 되읽는 원본을 암호화해 들고 있다 — 원본 예외면 가리지 않고 내고, 아니면 그 turn 이 가린 값으로 가린다.
        MaskingView view = MaskingViewer.viewForCurrentScope(AdminScreenGroup.CONSOLE, requesterId, roles);
        if (view == MaskingView.ORIGINAL) {
            return workflowTraceReader.originalNodeStateForDisplay(nodeId);
        }
        return workflowTraceReader.nodeStateForDisplay(workflowId, nodeId, view.operatorVerdict());
    }

    /** 그 turn 의 기록 하나 — node state 와 같은 선으로 연다. 그 turn 에 없는 칸이면 NOT_FOUND. */
    public String record(String requesterId, Set<QuviRole> roles, String workflowId, String field) {
        authorizeWorkflow(requesterId, roles, workflowId);
        MaskingView view = MaskingViewer.viewForCurrentScope(AdminScreenGroup.CONSOLE, requesterId, roles);
        String body = view == MaskingView.ORIGINAL
                ? workflowTraceReader.originalRecordForDisplay(workflowId, field)
                : workflowTraceReader.recordForDisplay(workflowId, field, view.operatorVerdict());
        if (body == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        return body;
    }

    public TraceGenerationDto generationTexts(String requesterId, Set<QuviRole> roles,
                                              String workflowId, String generationId, boolean asFields) {
        authorizeWorkflow(requesterId, roles, workflowId);
        Node node = workflowTraceReader.nodeOfGeneration(generationId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        requireBelongsTo(node, workflowId);
        // 저장된 LLM 입출력은 Hide from everyone 만 가려져 있다 — customer 에게는 Hide from users 값까지 읽을 때 마저 가린다.
        // 영속 기록이 되는 묶음(agent turn·MCP 호출)은 모델 쪽으로 나가므로 운영자에게도 마저 가린다 — GetWorkflowTrace 의 LLM 호출 본문과 같다.
        MaskingViewer.Scope scope = MaskingViewer.currentScope();
        boolean toModel = scope != null && scope.persists();
        Map<String, String> maskValues = !toModel && MaskingViewer.viewFor(AdminScreenGroup.CONSOLE, requesterId, roles)
                .operatorVerdict() ? Map.of()
                : workflowTraceReader.maskValuesForDisplay(workflowId, false);
        GenerationView view = workflowTraceReader.viewOf(generationId).forDisplay(maskValues);
        if (!asFields) {
            return new TraceGenerationDto(view.format(), view.promptText(), null, view.output(), view.failure());
        }
        GenerationView previous = workflowTraceReader.previousGenerationId(workflowId, generationId)
                .map(id -> workflowTraceReader.viewOf(id).forDisplay(maskValues)).orElse(null);
        return new TraceGenerationDto(view.format(), null, fieldsJson(view, view.deltaFrom(previous)), view.output(),
                view.failure());
    }

    private static String fieldsJson(GenerationView view, GenerationView.Delta delta) {
        GenerationInput in = view.input();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("format", view.format());
        out.put("systemPrompt", in.systemPrompt());
        out.put("messages", in.messages());
        out.put("tools", in.tools());
        out.put("toolChoice", in.toolChoice());
        out.put("responseFormat", in.responseFormat());
        out.put("delta", delta);
        try {
            return JsonMappers.DEFAULT.writeValueAsString(out);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("generation fields are not serializable", e);
        }
    }

    // ── 범위 판정 ──

    /**
     * 운영자가 서 있는 Universe 하나 — 자기 Universe 를 모르면 empty, 운영자가 아니면 거부. 발화를 읽는 다른 운영
     * 화면(Semantic Layer 항목의 분석 근거 모아 보기)이 이 범위를 쓴다. Trace 의 목록은 System Admin 에게 모든 Universe 로
     * 넓힌다({@link #listScope}).
     */
    public Optional<TraceScope> readScope(String requesterId, Set<QuviRole> roles) {
        if (readsOthers(roles)) {
            return scopeOf(settingService.universeIdOf(requesterId));
        }
        throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
    }

    // Trace 의 목록·건수 — System Admin 은 모든 Universe 의 발화를 본다. 분석 근거 모아 보기는 readScope 그대로다: 한
    // Universe 의 Semantic Layer 항목의 근거라 다른 Universe 의 발화가 섞이면 같은 이름의 남의 항목 근거가 끼어든다.
    private Optional<TraceScope> listScope(String requesterId, Set<QuviRole> roles) {
        return TurnAccess.readsEveryUniverse(roles) ? Optional.of(TraceScope.ALL) : readScope(requesterId, roles);
    }

    private static boolean readsOthers(Set<QuviRole> roles) {
        return TurnAccess.readsOthers(roles);
    }

    /**
     * 범위 하나를 질의가 쓸 모양으로 푼다. 그 범위가 <b>배포 기본 범위</b>면 배정이 빈 행위자의
     * 발화까지 포함한다 — 행위자의 범위를 그렇게 풀어 놓고 발화만 다르게 풀면, 같은 배포 안에서
     * "내 범위인데 안 보이는 발화" 가 생기고 그 누락이 빈 목록으로 보인다.
     */
    private Optional<TraceScope> scopeOf(Long universeId) {
        if (universeId == null) {
            // TraceScope.ALL 로 돌려주지 않는다 — 저장소는 ALL 을 "Universe 로 거르지 않는다" 로 읽으므로, 받는 쪽이
            // 확인을 한 번만 빠뜨려도 Universe 를 모르는 운영자에게 모든 Universe 의 발화가 열린다.
            return Optional.empty();
        }
        return Optional.of(new TraceScope(universeId,
                universeId.equals(settingService.deploymentDefaultUniverseId())));
    }

    /**
     * session 상세는 이걸 쓰지 않는다({@link #sessionDetail}) — session 은 대화 한 묶음이라 그 안에 다른 사람의 발화가
     * 섞일 수 있고, 자기 발화 하나로 묶음 전체가 열려선 안 된다.
     */
    private Workflow authorizeWorkflow(String requesterId, Set<QuviRole> roles, String workflowId) {
        // 남의 발화를 읽는 역할이 없으면 없는 발화도 남의 발화와 같이 거절한다 — 갈라 주면 workflowId 가 있는지 드러난다.
        // 역할을 조회 앞에 둘 수는 없다: 자기 발화는 역할 없이 열린다.
        Workflow workflow = workflowRepository.findByWorkflowId(workflowId)
                .orElseThrow(() -> new BusinessException(
                        readsOthers(roles) ? ExceptionMessage.NOT_FOUND : ExceptionMessage.NOT_AUTHORIZED));
        turnAccess.requireVisible(workflow, requesterId, roles);
        return workflow;
    }

    /** session 상세 안의 발화 — session 은 이미 읽었다. */
    private Long universeIn(Workflow workflow, Session session, Long sessionUniverse) {
        if (workflow.getUniverseId() != null) {
            return workflow.getUniverseId();
        }
        return session.getUniverseId() != null
                ? sessionUniverse : turnUniverseResolver.recordedOrActorUniverse(workflow);
    }

    private Long universeOf(Session session) {
        return session.getUniverseId() != null
                ? session.getUniverseId() : settingService.universeIdOf(session.getUserId());
    }

    /** 권한이 열린 발화의 node 인지 — 다른 발화의 id 를 끼워 넣어 훔쳐보는 길을 막는다. */
    private void requireBelongsTo(Node node, String workflowId) {
        if (node.getWorkflow() == null || !workflowId.equals(node.getWorkflow().getWorkflowId())) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
    }

    // ── 하위 발화 ──

    private record SpawnedChild(Workflow workflow) {}

    /**
     * 부모별 하위 발화, 시작 순. <b>요청자가 열 수 있는 것만</b> 남긴다 — 하위도 다른 발화와 같은 자로 판정한다. 부모를 열 수
     * 있다고 하위가 따라 열리지 않는다(하위는 다른 사람의 것일 수 있다).
     */
    private Map<String, List<SpawnedChild>> spawnedChildren(String requesterId, Set<QuviRole> roles,
                                                            Collection<String> parentIds) {
        Map<String, List<String>> refs = workflowSpawnRecorder.childrenOf(parentIds);
        if (refs.isEmpty()) {
            return Map.of();
        }
        List<String> childIds = refs.values().stream().flatMap(List::stream).toList();
        Map<String, Workflow> byId = workflowRepository.findAllById(childIds).stream()
                .collect(Collectors.toMap(Workflow::getWorkflowId, w -> w));
        Map<String, List<SpawnedChild>> result = new LinkedHashMap<>();
        refs.forEach((parentId, list) -> {
            List<SpawnedChild> kids = list.stream()
                    .map(id -> byId.containsKey(id) && turnAccess.canSee(byId.get(id), requesterId, roles)
                            ? new SpawnedChild(byId.get(id)) : null)
                    .filter(Objects::nonNull)
                    .sorted(Comparator.comparing((SpawnedChild c) -> c.workflow().getWorkflowStart(),
                            Comparator.nullsLast(Comparator.naturalOrder())))
                    .toList();
            if (!kids.isEmpty()) {
                result.put(parentId, kids);
            }
        });
        return result;
    }

    /** 목록의 최상위 발화에 하위 발화를 붙인다. 하위는 최상위에서 빠져 있으니(질의가 거른다) 여기서만 나온다. */
    private List<TraceWorkflowDto> withChildren(String requesterId, Set<QuviRole> roles, List<TraceWorkflowDto> roots) {
        if (roots.isEmpty()) {
            return roots;
        }
        Map<String, List<SpawnedChild>> spawned = spawnedChildren(requesterId, roles,
                roots.stream().map(TraceWorkflowDto::workflowId).toList());
        if (spawned.isEmpty()) {
            return roots;
        }
        Map<String, TraceWorkflowDto> dtoById = toWorkflowDtos(spawned.values().stream().flatMap(List::stream)
                .map(SpawnedChild::workflow).toList()).stream()
                .collect(Collectors.toMap(TraceWorkflowDto::workflowId, d -> d));
        return roots.stream()
                .map(root -> {
                    List<SpawnedChild> kids = spawned.get(root.workflowId());
                    return kids == null ? root : root.withSpawn(null, kids.stream()
                            .map(k -> dtoById.get(k.workflow().getWorkflowId()).withSpawn(root.workflowId(), null))
                            .toList());
                })
                .toList();
    }

    // ── 조립 ──

    private List<TraceWorkflowDto> toWorkflowDtos(List<Workflow> workflows) {
        List<String> ids = workflows.stream()
                .map(Workflow::getWorkflowId).filter(Objects::nonNull).toList();
        Map<String, String> questions = ids.isEmpty() ? Collections.emptyMap()
                : textStoreService.readBatch(TextStoreEntityType.WORKFLOW, ids, WorkflowService.INPUT_QUESTION_FIELD);
        Set<String> edited = editedWorkflowIds(ids);
        return workflows.stream()
                .map(w -> new TraceWorkflowDto(
                        w.getWorkflowId(),
                        w.getWorkflowType(),
                        w.getUserId(),
                        w.getWorkflowStart(),
                        w.getWorkflowEnd(),
                        w.getWorkflowStatus() != null ? w.getWorkflowStatus().name() : null,
                        questions.get(w.getWorkflowId()),
                        signalsOf(w.getSignals(), edited.contains(w.getWorkflowId())),
                        // 사유는 error 로 끝난 발화에만 싣는다.
                        w.getWorkflowStatus() == WorkflowStatus.error ? WorkflowFailure.recordedOn(w) : null,
                        null, null))
                .toList();
    }

    /**
     * 사용자가 우리 문장을 고쳐서 가져간 발화들. <b>턴 종단에 굳힐 수 없는 표식이다</b> —
     * 저장·보고서 등록은 답이 나가고 한참 뒤에 일어난다.
     */
    private Set<String> editedWorkflowIds(List<String> workflowIds) {
        if (workflowIds.isEmpty()) {
            return Set.of();
        }
        return signalEventRepository.findByWorkflowIdIn(workflowIds).stream()
                .filter(e -> isEditedSignal(e.getKind()))
                .map(SignalEvent::getWorkflowId)
                .collect(Collectors.toSet());
    }

    /** 부호가 음수이면서 사용자의 일에서 부수적으로 남은 것. */
    private static boolean isEditedSignal(SignalKind kind) {
        return kind != null && kind.polarity() == SignalPolarity.NEGATIVE && kind.selfBorne();
    }

    private static List<String> signalsOf(String frozen, boolean edited) {
        List<String> signals = new ArrayList<>();
        if (frozen != null && !frozen.isBlank()) {
            for (String code : frozen.split(",")) {
                if (!code.isBlank()) {
                    signals.add(code.trim());
                }
            }
        }
        if (edited) {
            signals.add(WorkflowSignalRecorder.EDITED);
        }
        return signals;
    }

    private static TraceSessionDto toSessionDto(Session s, String question, String universeName) {
        return new TraceSessionDto(
                s.getSessionId(),
                s.getUserId(),
                s.getUniverseId(),
                universeName,
                s.getSessionStart(),
                s.getSessionEnd(),
                question,
                s.getSessionStatus() != null ? s.getSessionStatus().name() : null,
                s.getDeletedAt(),
                s.getDeletedBy());
    }
}
