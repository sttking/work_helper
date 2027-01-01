package com.daquv.quvi.service.trace;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.trace.TraceErrorSpikeDto;
import com.daquv.quvi.dto.trace.TraceFilter;
import com.daquv.quvi.dto.trace.TraceScope;
import com.daquv.quvi.dto.trace.TraceSessionDetailDto;
import com.daquv.quvi.dto.trace.TraceSessionDto;
import com.daquv.quvi.dto.trace.TraceWorkflowDto;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.SessionStatus;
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
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceStore;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceRecorder;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import com.daquv.quvi.service.workflow.SupportCallRecorder;
import com.daquv.quvi.service.workflow.WorkflowSpawnRecorder;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.service.workflow.TurnAssemblyRecord;
import com.daquv.quvi.service.workflow.TurnRecords;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 발화 이력의 범위 판정. System Admin 은 서 있는 자리와 상관없이 모든 Universe 의 발화를
 *          보고(목록·요약·상세·session·대화 기록 모두), 그 밖의 운영자는 자기가 서 있는 Universe 의 발화만, 그 밖의
 *          행위자는 자기 발화만 본다. 요청이 Universe 를 골라 보내도 범위는 바뀌지 않는다. 자기 Universe 를 못 푸는
 *          운영자는 아무것도 못 본다 — "모르면 전부"로 새면 남의 회사 발화가 보인다.
 *
 *          session 상세는 자기 발화 예외가 없다: session 은 여러 사람의 발화가 섞일 수 있는 묶음이라
 *          운영자만 연다. 발화가 내놓은 결과 본문도 실행 개요와 같은 자로 열린다 — 본문이 더
 *          느슨하면 개요를 막은 의미가 없다. 목록 위 요약도 같은 자를 쓴다 — 건수만 세는
 *          자리라도 범위가 새면 남의 회사 운영 상황이 숫자로 보인다. 그 턴이 내놓은 보고서의
 *          좌표와 문서도 같다 — 제목만이라도 범위 밖으로 새면 안 된다.
 *
 *          발화의 Universe 는 그 turn 이 답한 Universe 다 — 행위자의 지금 배정이 아니다. 배정이 옮겨져도
 *          지난 발화는 옛 Universe 의 운영자에게 남는다. Universe 가 적히지 않은 옛 발화는 session 의 것,
 *          그것도 없으면 행위자의 지금 배정으로 푼다(목록과 같은 순서).
 *          session 의 대화 기록에는 발화 경계가 없어 발화별로 거를 수 없으므로, session 을 연 Universe 에 서 있고 모든
 *          발화가 거기서 답한 운영자에게만 통째로 열린다.
 *
 *          상세가 되짚는 다른 turn(Support Call 의 대상, 하위 발화의 부모)도 같은 자로 판정한다 — 상세를 열 수
 *          있어도 볼 수 없는 turn 은 가리키지 않는다.
 *
 *          남의 발화를 읽는 역할이 없는 사람에게는 없는 session·발화와 열 수 없는 session·발화가 같은 거절로 보인다 —
 *          둘이 갈리면 id 가 있는지가 드러난다.
 *
 * Rule: AR-A6, AR-I1, TR-C7, TR-C8, MSF-C3, TR-I7, TR-I9, TR-I16, TR-I22
 */
@ExtendWith(MockitoExtension.class)
class TraceReadServiceAccessTest {

    private static final Set<QuviRole> SYSTEM_ADMIN = Set.of(QuviRole.SYSTEM_ADMIN);
    private static final Set<QuviRole> UNIVERSE_ADMIN = Set.of(QuviRole.UNIVERSE_ADMIN);
    private static final Set<QuviRole> NO_ROLE = Set.of();

    private static final Long UNIVERSE_MINE = 11L;
    private static final Long UNIVERSE_THEIRS = 22L;

    private static final String REQUESTER = "requester";
    private static final String OWNER = "owner";
    private static final String WORKFLOW_ID = "wf-001";

    @Mock private TraceQueryRepository traceQueryRepository;
    @Mock private SessionRepository sessionRepository;
    @Mock private WorkflowRepository workflowRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private AnalysisEvidenceStore analysisEvidenceStore;
    @Mock private SettingService settingService;
    @Mock private UniverseService universeService;
    @Mock private WorkflowTraceReader workflowTraceReader;
    @Mock private SignalEventRepository signalEventRepository;
    @Mock private Nl2sqlResultStorageService nl2sqlResultStorageService;
    @Mock private ReportRepository reportRepository;
    @Mock private WorkflowSpawnRecorder workflowSpawnRecorder;
    @Mock private SupportCallRecorder supportCallRecorder;
    @Mock private UserRoleService userRoleService;
    @Mock private TurnAssemblyRecord turnAssemblyRecord;
    @Mock private TurnRecords turnRecords;

    @InjectMocks private TraceReadService traceReadService;

    private Workflow ownersWorkflow;

    @BeforeEach
    void setUp() {
        // 발화의 Universe 는 실물이 푼다 — 그 판정이 이 test 가 잠그는 것이다.
        TurnUniverseResolver resolver =
                new TurnUniverseResolver(workflowRepository, sessionRepository, analysisEvidenceStore,
                        settingService);
        ReflectionTestUtils.setField(traceReadService, "turnUniverseResolver", resolver);
        ReflectionTestUtils.setField(traceReadService, "turnAccess",
                new TurnAccess(settingService, resolver, workflowRepository));
        // 범위 해석이 배포 기본 범위를 묻는다 — 안 정한 배포가 기본값이다.
        lenient().when(settingService.deploymentDefaultUniverseId()).thenReturn(null);
        ownersWorkflow = Workflow.builder()
                .workflowId(WORKFLOW_ID)
                .userId(OWNER)
                .workflowStart(LocalDateTime.of(2026, 1, 1, 10, 0))
                .workflowStatus(WorkflowStatus.completed)
                .build();
        lenient().when(workflowRepository.findByWorkflowId(WORKFLOW_ID))
                .thenReturn(Optional.of(ownersWorkflow));
        lenient().when(workflowTraceReader.nodesOf(WORKFLOW_ID)).thenReturn(List.of());
    }

    // ── 발화 상세 ──

    @Test
    @DisplayName("System Admin 은 다른 Universe 에 서 있어도 그 Universe 의 발화를 연다")
    void systemAdminReadsEveryUniverse() {
        lenient().when(settingService.universeIdOf(OWNER)).thenReturn(UNIVERSE_THEIRS);
        lenient().when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);

        assertThat(traceReadService.workflowTrace(REQUESTER, SYSTEM_ADMIN, WORKFLOW_ID).workflowId())
                .isEqualTo(WORKFLOW_ID);
        traceReadService.workflowResult(REQUESTER, SYSTEM_ADMIN, WORKFLOW_ID);
    }

    @Test
    @DisplayName("Universe Admin 은 같은 Universe 의 발화만 본다")
    void universeAdminSeesOwnUniverseOnly() {
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        when(settingService.universeIdOf(OWNER)).thenReturn(UNIVERSE_MINE);

        assertThat(traceReadService.workflowTrace(REQUESTER, UNIVERSE_ADMIN, WORKFLOW_ID).workflowId())
                .isEqualTo(WORKFLOW_ID);
    }

    @Test
    @DisplayName("Universe Admin 이라도 다른 Universe 면 못 본다")
    void universeAdminCannotCrossUniverse() {
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        when(settingService.universeIdOf(OWNER)).thenReturn(UNIVERSE_THEIRS);

        assertThatThrownBy(() -> traceReadService.workflowTrace(REQUESTER, UNIVERSE_ADMIN, WORKFLOW_ID))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("자기 Universe 를 못 푸는 Universe Admin 은 아무것도 못 본다")
    void universeAdminWithoutUniverseSeesNothing() {
        when(settingService.universeIdOf(REQUESTER)).thenReturn(null);

        assertThatThrownBy(() -> traceReadService.workflowTrace(REQUESTER, UNIVERSE_ADMIN, WORKFLOW_ID))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("그 밖의 행위자는 자기 발화만 본다")
    void othersSeeOnlyTheirOwn() {
        assertThatThrownBy(() -> traceReadService.workflowTrace(REQUESTER, NO_ROLE, WORKFLOW_ID))
                .isInstanceOf(BusinessException.class);
        assertThat(traceReadService.workflowTrace(OWNER, NO_ROLE, WORKFLOW_ID).workflowId())
                .isEqualTo(WORKFLOW_ID);
    }

    @Test
    @DisplayName("남의 발화를 읽는 역할이 없으면 없는 발화도 남의 발화와 같은 거절이다 — 운영자에게는 없는 것으로 남는다")
    void missingTurnLooksLikeSomeoneElsesToNonReaders() {
        when(workflowRepository.findByWorkflowId("wf-none")).thenReturn(Optional.empty());

        for (String workflowId : List.of(WORKFLOW_ID, "wf-none")) {
            assertThatThrownBy(() -> traceReadService.workflowTrace(REQUESTER, NO_ROLE, workflowId))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
        }
        assertThatThrownBy(() -> traceReadService.workflowTrace(REQUESTER, UNIVERSE_ADMIN, "wf-none"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_FOUND));
    }

    @Test
    @DisplayName("결과 본문도 실행 개요와 같은 범위로 열린다")
    void resultFollowsTheSameScopeAsTheTrace() {
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        when(settingService.universeIdOf(OWNER)).thenReturn(UNIVERSE_THEIRS);

        assertThatThrownBy(() -> traceReadService.workflowResult(REQUESTER, UNIVERSE_ADMIN, WORKFLOW_ID))
                .isInstanceOf(BusinessException.class);
        verify(nl2sqlResultStorageService, never()).readItemIndex(any());
    }

    @Test
    @DisplayName("그 턴이 만든 보고서로 가는 손잡이도 실행 개요와 같은 범위로 열린다")
    void reportHandleFollowsTheSameScopeAsTheTrace() {
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        when(settingService.universeIdOf(OWNER)).thenReturn(UNIVERSE_THEIRS);

        assertThatThrownBy(() -> traceReadService.workflowReport(REQUESTER, UNIVERSE_ADMIN, WORKFLOW_ID))
                .isInstanceOf(BusinessException.class);
        verify(reportRepository, never()).findById(any());
    }

    @Test
    @DisplayName("발화는 답한 Universe 의 Universe Admin 에게 열린다 — 행위자가 옮겨 가도")
    void answeredUniverseOutlivesReassignment() {
        ownersWorkflow.setUniverseId(UNIVERSE_MINE);
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);

        assertThat(traceReadService.workflowTrace(REQUESTER, UNIVERSE_ADMIN, WORKFLOW_ID).workflowId())
                .isEqualTo(WORKFLOW_ID);
    }

    @Test
    @DisplayName("행위자가 옮겨 간 Universe 의 Universe Admin 은 지난 발화를 못 연다")
    void newUniverseCannotOpenEarlierTurns() {
        ownersWorkflow.setUniverseId(UNIVERSE_MINE);
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_THEIRS);

        assertThatThrownBy(() -> traceReadService.workflowTrace(REQUESTER, UNIVERSE_ADMIN, WORKFLOW_ID))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("Universe 가 적히지 않은 옛 발화는 session 의 Universe 로 푼다")
    void legacyTurnFallsBackToSession() {
        ownersWorkflow.setSessionId("sess-legacy");
        when(sessionRepository.findBySessionId("sess-legacy")).thenReturn(Optional.of(Session.builder()
                .sessionId("sess-legacy").userId(OWNER).universeId(UNIVERSE_MINE)
                .sessionStart(LocalDateTime.of(2026, 1, 1, 10, 0)).sessionStatus(SessionStatus.active)
                .build()));
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);

        assertThat(traceReadService.workflowTrace(REQUESTER, UNIVERSE_ADMIN, WORKFLOW_ID).workflowId())
                .isEqualTo(WORKFLOW_ID);
    }

    @Test
    @DisplayName("session 없이 들어온 옛 발화는 분석 근거 기록의 Universe 로 푼다")
    void legacySessionlessTurnFallsBackToItsRecord() {
        when(analysisEvidenceStore.tags(WORKFLOW_ID))
                .thenReturn(List.of(AnalysisEvidenceRecorder.universeTag(UNIVERSE_MINE), "C:NL2SQL"));
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);

        assertThat(traceReadService.workflowTrace(REQUESTER, UNIVERSE_ADMIN, WORKFLOW_ID).workflowId())
                .isEqualTo(WORKFLOW_ID);
    }

    @Test
    @DisplayName("Support Call 의 상세는 요청자가 볼 수 없는 대상 turn 을 가리키지 않는다")
    void supportCallPointsBackOnlyAtASubjectTheViewerCanSee() {
        ownersWorkflow.setUniverseId(UNIVERSE_THEIRS);
        Workflow call = Workflow.builder().workflowId("call-1").userId(REQUESTER).universeId(UNIVERSE_MINE)
                .workflowStart(LocalDateTime.of(2026, 1, 1, 11, 0)).workflowStatus(WorkflowStatus.completed).build();
        when(workflowRepository.findByWorkflowId("call-1")).thenReturn(Optional.of(call));
        when(supportCallRecorder.subjectOf("call-1"))
                .thenReturn(Optional.of(new SupportCallRecorder.Subject(WORKFLOW_ID, SupportCallRecorder.Relation.ABOUT)));

        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        assertThat(traceReadService.workflowTrace(REQUESTER, UNIVERSE_ADMIN, "call-1").supportOf()).isNull();

        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_THEIRS);
        assertThat(traceReadService.workflowTrace(REQUESTER, UNIVERSE_ADMIN, "call-1").supportOf().workflowId())
                .isEqualTo(WORKFLOW_ID);
    }

    @Test
    @DisplayName("하위 발화의 상세는 요청자가 볼 수 없는 부모 turn 을 가리키지 않는다")
    void childPointsBackOnlyAtAParentTheViewerCanSee() {
        ownersWorkflow.setUniverseId(UNIVERSE_THEIRS);
        Workflow child = Workflow.builder().workflowId("child-1").userId(REQUESTER).universeId(UNIVERSE_MINE)
                .workflowStart(LocalDateTime.of(2026, 1, 1, 11, 0)).workflowStatus(WorkflowStatus.completed).build();
        when(workflowRepository.findByWorkflowId("child-1")).thenReturn(Optional.of(child));
        when(workflowSpawnRecorder.parentOf("child-1")).thenReturn(Optional.of(WORKFLOW_ID));

        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        assertThat(traceReadService.workflowTrace(REQUESTER, UNIVERSE_ADMIN, "child-1").parent()).isNull();

        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_THEIRS);
        assertThat(traceReadService.workflowTrace(REQUESTER, UNIVERSE_ADMIN, "child-1").parent().workflowId())
                .isEqualTo(WORKFLOW_ID);
    }

    // ── session 상세 ──

    @Test
    @DisplayName("대화 도중 배정이 옮겨진 session — Universe Admin 은 자기 Universe 에서 답한 발화만 본다")
    void sessionDetailShowsOnlyTurnsAnsweredInMyUniverse() {
        when(sessionRepository.findBySessionId("sess-moved")).thenReturn(Optional.of(Session.builder()
                .sessionId("sess-moved").userId(OWNER).universeId(UNIVERSE_MINE)
                .sessionStart(LocalDateTime.of(2026, 1, 1, 10, 0)).sessionStatus(SessionStatus.active)
                .build()));
        Workflow before = Workflow.builder().workflowId("wf-before").sessionId("sess-moved").userId(OWNER)
                .universeId(UNIVERSE_MINE).workflowStart(LocalDateTime.of(2026, 1, 1, 10, 0))
                .workflowStatus(WorkflowStatus.completed).build();
        Workflow after = Workflow.builder().workflowId("wf-after").sessionId("sess-moved").userId(OWNER)
                .universeId(UNIVERSE_THEIRS).workflowStart(LocalDateTime.of(2026, 1, 1, 11, 0))
                .workflowStatus(WorkflowStatus.completed).build();
        when(workflowRepository.findBySessionIdOrderByWorkflowStartAsc("sess-moved")).thenReturn(List.of(before, after));

        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_THEIRS);
        TraceSessionDetailDto theirs = traceReadService.sessionDetail(REQUESTER, UNIVERSE_ADMIN, "sess-moved");
        assertThat(theirs.workflows()).extracting(TraceWorkflowDto::workflowId).containsExactly("wf-after");

        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        TraceSessionDetailDto mine = traceReadService.sessionDetail(REQUESTER, UNIVERSE_ADMIN, "sess-moved");
        assertThat(mine.workflows()).extracting(TraceWorkflowDto::workflowId).containsExactly("wf-before");
    }

    @Test
    @DisplayName("System Admin 에게는 다른 Universe 의 session 도, 배정이 옮겨진 session 의 대화 기록도 통째로 열린다")
    void systemAdminOpensEverySessionWhole() {
        when(sessionRepository.findBySessionId("sess-moved")).thenReturn(Optional.of(Session.builder()
                .sessionId("sess-moved").userId(OWNER).universeId(UNIVERSE_THEIRS)
                .sessionStart(LocalDateTime.of(2026, 1, 1, 10, 0)).sessionStatus(SessionStatus.active)
                .build()));
        Workflow before = Workflow.builder().workflowId("wf-before").sessionId("sess-moved").userId(OWNER)
                .universeId(UNIVERSE_THEIRS).workflowStart(LocalDateTime.of(2026, 1, 1, 10, 0))
                .workflowStatus(WorkflowStatus.completed).build();
        Workflow after = Workflow.builder().workflowId("wf-after").sessionId("sess-moved").userId(OWNER)
                .universeId(33L).workflowStart(LocalDateTime.of(2026, 1, 1, 11, 0))
                .workflowStatus(WorkflowStatus.completed).build();
        when(workflowRepository.findBySessionIdOrderByWorkflowStartAsc("sess-moved")).thenReturn(List.of(before, after));
        when(textStoreService.read(any(), any(), any())).thenReturn("first question");
        lenient().when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);

        TraceSessionDetailDto detail = traceReadService.sessionDetail(REQUESTER, SYSTEM_ADMIN, "sess-moved");
        assertThat(detail.workflows()).extracting(TraceWorkflowDto::workflowId).containsExactly("wf-before", "wf-after");
        assertThat(detail.session().sessionQuestion()).isEqualTo("first question");
        traceReadService.requireWholeSession(REQUESTER, SYSTEM_ADMIN, "sess-moved");
    }

    @Test
    @DisplayName("대화 도중 배정이 옮겨진 session 의 대화 기록은 어느 쪽 Universe Admin 에게도 통째로 열리지 않는다")
    void conversationOfAMovedSessionOpensToNeitherUniverse() {
        when(sessionRepository.findBySessionId("sess-moved")).thenReturn(Optional.of(Session.builder()
                .sessionId("sess-moved").userId(OWNER).universeId(UNIVERSE_MINE)
                .sessionStart(LocalDateTime.of(2026, 1, 1, 10, 0)).sessionStatus(SessionStatus.active)
                .build()));
        Workflow before = Workflow.builder().workflowId("wf-before").sessionId("sess-moved").userId(OWNER)
                .universeId(UNIVERSE_MINE).workflowStart(LocalDateTime.of(2026, 1, 1, 10, 0))
                .workflowStatus(WorkflowStatus.completed).build();
        Workflow after = Workflow.builder().workflowId("wf-after").sessionId("sess-moved").userId(OWNER)
                .universeId(UNIVERSE_THEIRS).workflowStart(LocalDateTime.of(2026, 1, 1, 11, 0))
                .workflowStatus(WorkflowStatus.completed).build();
        when(workflowRepository.findBySessionIdOrderByWorkflowStartAsc("sess-moved")).thenReturn(List.of(before, after));

        // 연 Universe 의 운영자 — 뒤 발화는 다른 Universe 에서 답했다.
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        assertThatThrownBy(() -> traceReadService.requireWholeSession(REQUESTER, UNIVERSE_ADMIN, "sess-moved"))
                .isInstanceOf(BusinessException.class);

        // 뒤 발화를 답한 Universe 의 운영자 — 첫 질문과 앞 발화는 남의 것이다.
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_THEIRS);
        assertThatThrownBy(() -> traceReadService.requireWholeSession(REQUESTER, UNIVERSE_ADMIN, "sess-moved"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("모든 발화가 연 Universe 에서 답한 session 의 대화 기록은 그 Universe Admin 에게 열린다")
    void conversationOpensWhenEveryTurnAnsweredHere() {
        when(sessionRepository.findBySessionId("sess-001")).thenReturn(Optional.of(Session.builder()
                .sessionId("sess-001").userId(OWNER).universeId(UNIVERSE_MINE)
                .sessionStart(LocalDateTime.of(2026, 1, 1, 10, 0)).sessionStatus(SessionStatus.active)
                .build()));
        Workflow turn = Workflow.builder().workflowId("wf-1").sessionId("sess-001").userId(OWNER)
                .universeId(UNIVERSE_MINE).workflowStart(LocalDateTime.of(2026, 1, 1, 10, 0))
                .workflowStatus(WorkflowStatus.completed).build();
        when(workflowRepository.findBySessionIdOrderByWorkflowStartAsc("sess-001")).thenReturn(List.of(turn));
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);

        traceReadService.requireWholeSession(REQUESTER, UNIVERSE_ADMIN, "sess-001");
    }

    @Test
    @DisplayName("대화 기록은 session 상세를 여는 역할 모두에게 같은 판정으로 열린다 — SL Editor·Auditor 도")
    void conversationOpensToEveryDetailReader() {
        when(sessionRepository.findBySessionId("sess-001")).thenReturn(Optional.of(Session.builder()
                .sessionId("sess-001").userId(OWNER).universeId(UNIVERSE_MINE)
                .sessionStart(LocalDateTime.of(2026, 1, 1, 10, 0)).sessionStatus(SessionStatus.active)
                .build()));
        Workflow turn = Workflow.builder().workflowId("wf-1").sessionId("sess-001").userId(OWNER)
                .universeId(UNIVERSE_MINE).workflowStart(LocalDateTime.of(2026, 1, 1, 10, 0))
                .workflowStatus(WorkflowStatus.completed).build();
        when(workflowRepository.findBySessionIdOrderByWorkflowStartAsc("sess-001")).thenReturn(List.of(turn));
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);

        for (QuviRole role : TraceReadService.OTHERS_READERS) {
            traceReadService.requireWholeSession(REQUESTER, Set.of(role), "sess-001");
        }
    }

    @Test
    @DisplayName("session 의 대화 기록은 소유자 본인이어도 운영자가 아니면 안 열리고, 없는 session 과 같은 거절이다")
    void conversationIsOperatorOnly() {
        lenient().when(sessionRepository.findBySessionId("sess-001")).thenReturn(Optional.of(Session.builder()
                .sessionId("sess-001").userId(OWNER).universeId(UNIVERSE_MINE)
                .sessionStart(LocalDateTime.of(2026, 1, 1, 10, 0)).sessionStatus(SessionStatus.active)
                .build()));
        lenient().when(sessionRepository.findBySessionId("sess-none")).thenReturn(Optional.empty());

        for (String sessionId : List.of("sess-001", "sess-none")) {
            assertThatThrownBy(() -> traceReadService.requireWholeSession(OWNER, NO_ROLE, sessionId))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
        }
    }

    @Test
    @DisplayName("자기 Universe 에서 답한 발화가 하나도 없는 남의 session 은 안 열린다")
    void foreignSessionWithoutMyTurnsStaysClosed() {
        when(sessionRepository.findBySessionId("sess-001")).thenReturn(Optional.of(Session.builder()
                .sessionId("sess-001").userId(OWNER).universeId(UNIVERSE_THEIRS)
                .sessionStart(LocalDateTime.of(2026, 1, 1, 10, 0)).sessionStatus(SessionStatus.active)
                .build()));
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);

        assertThatThrownBy(() -> traceReadService.sessionDetail(REQUESTER, UNIVERSE_ADMIN, "sess-001"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("session 상세는 session 을 연 Universe 의 Universe Admin 에게 열린다 — 행위자가 옮겨 가도")
    void sessionDetailFollowsSessionUniverse() {
        when(sessionRepository.findBySessionId("sess-001")).thenReturn(Optional.of(Session.builder()
                .sessionId("sess-001")
                .userId(OWNER)
                .universeId(UNIVERSE_MINE)
                .sessionStart(LocalDateTime.of(2026, 1, 1, 10, 0))
                .sessionStatus(SessionStatus.active)
                .build()));
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);

        assertThat(traceReadService.sessionDetail(REQUESTER, UNIVERSE_ADMIN, "sess-001")).isNotNull();
    }

    @Test
    @DisplayName("session 상세는 소유자 본인이어도 운영자가 아니면 안 열리고, 없는 session 과 같은 거절이다")
    void sessionDetailIsOperatorOnly() {
        lenient().when(sessionRepository.findBySessionId("sess-001")).thenReturn(Optional.of(Session.builder()
                .sessionId("sess-001")
                .userId(OWNER)
                .universeId(UNIVERSE_MINE)
                .sessionStart(LocalDateTime.of(2026, 1, 1, 10, 0))
                .sessionStatus(SessionStatus.active)
                .build()));
        lenient().when(sessionRepository.findBySessionId("sess-none")).thenReturn(Optional.empty());

        for (String sessionId : List.of("sess-001", "sess-none")) {
            assertThatThrownBy(() -> traceReadService.sessionDetail(OWNER, NO_ROLE, sessionId))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
        }
    }

    // ── 목록 ──

    @Test
    @DisplayName("목록은 운영자만 연다")
    void listingIsOperatorOnly() {
        TraceFilter filter = new TraceFilter(null, null, null, null, null, null, false);

        assertThatThrownBy(() -> traceReadService.listWorkflows(REQUESTER, NO_ROLE, filter, 0, 20))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("Support Call type 을 단 화면 목록은 질의 없이 비고, agent 의 목록만 type 으로 Support Call 을 고른다")
    void supportCallByTypeIsOpenedOnlyToAgentListing() {
        TraceFilter supportCalls = new TraceFilter(null, null, null, null, null, WorkflowType.SUPPORT_CALL, false);
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        when(userRoleService.rolesOfUserId(REQUESTER)).thenReturn(UNIVERSE_ADMIN);
        when(traceQueryRepository.findWorkflows(any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new TraceQueryRepository.Paged<>(List.of(), 0));

        assertThat(traceReadService.listWorkflows(REQUESTER, UNIVERSE_ADMIN, supportCalls, 0, 20).content())
                .isEmpty();
        verify(traceQueryRepository, never()).findWorkflows(any(), any(), any(), anyInt(), anyInt());

        traceReadService.listWorkflowsForAgent(REQUESTER, supportCalls, 0, 20);
        verify(traceQueryRepository).findWorkflows(any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("목록은 Universe Admin 에게 자기 Universe 로 거르고, System Admin 에게는 거르지 않는다")
    void listingScopeFollowsRole() {
        TraceFilter filter = new TraceFilter(null, null, null, null, null, null, false);
        when(traceQueryRepository.findWorkflows(any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new TraceQueryRepository.Paged<>(List.of(), 0));
        lenient().when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);

        traceReadService.listWorkflows(REQUESTER, SYSTEM_ADMIN, filter, 0, 20);
        traceReadService.listWorkflows(REQUESTER, UNIVERSE_ADMIN, filter, 0, 20);

        ArgumentCaptor<TraceScope> scope = ArgumentCaptor.forClass(TraceScope.class);
        verify(traceQueryRepository, times(2))
                .findWorkflows(any(), scope.capture(), any(), anyInt(), anyInt());
        assertThat(scope.getAllValues().get(0).isAll()).isTrue();
        assertThat(scope.getAllValues().get(1).universeId()).isEqualTo(UNIVERSE_MINE);
    }

    @Test
    @DisplayName("session 목록도 상세처럼 첫 질문을 연 Universe 의 운영자와 System Admin 에게만 보인다 — 옮겨 온 발화로 선 session 은 질문 없이 선다")
    void sessionListWithholdsTheFirstQuestionOfASessionOpenedElsewhere() {
        Session openedHere = Session.builder().sessionId("sess-here").userId(OWNER).universeId(UNIVERSE_MINE)
                .sessionStart(LocalDateTime.of(2026, 1, 1, 10, 0)).sessionStatus(SessionStatus.active).build();
        Session movedHere = Session.builder().sessionId("sess-moved").userId(OWNER).universeId(UNIVERSE_THEIRS)
                .sessionStart(LocalDateTime.of(2026, 1, 1, 11, 0)).sessionStatus(SessionStatus.active).build();
        when(traceQueryRepository.findSessions(any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new TraceQueryRepository.Paged<>(List.of(openedHere, movedHere), 2));
        when(textStoreService.readBatch(any(), any(), any()))
                .thenReturn(Map.of("sess-here", "here question", "sess-moved", "moved question"));
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        TraceFilter filter = new TraceFilter(null, null, null, null, null, null, false);

        assertThat(traceReadService.listSessions(REQUESTER, UNIVERSE_ADMIN, filter, 0, 20).content())
                .extracting(TraceSessionDto::sessionId, TraceSessionDto::sessionQuestion)
                .containsExactly(tuple("sess-here", "here question"), tuple("sess-moved", null));
        assertThat(traceReadService.listSessions(REQUESTER, SYSTEM_ADMIN, filter, 0, 20).content())
                .extracting(TraceSessionDto::sessionQuestion)
                .containsExactly("here question", "moved question");
    }

    // ── 요약 ──

    @Test
    @DisplayName("요약은 목록과 같은 범위로 센다")
    void summaryCountsWithinTheSameScopeAsTheListing() {
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        when(traceQueryRepository.countSince(any(), any(), any(), anyBoolean())).thenReturn(3L);

        traceReadService.summary(REQUESTER, UNIVERSE_ADMIN, "1h");

        ArgumentCaptor<TraceScope> scope = ArgumentCaptor.forClass(TraceScope.class);
        verify(traceQueryRepository, times(3))
                .countSince(any(), scope.capture(), any(), anyBoolean());
        assertThat(scope.getAllValues()).extracting(TraceScope::universeId)
                .containsOnly(UNIVERSE_MINE);
    }

    @Test
    @DisplayName("System Admin 의 요약은 목록처럼 모든 Universe 를 센다")
    void systemAdminSummaryCountsEveryUniverse() {
        lenient().when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        when(traceQueryRepository.countSince(any(), any(), any(), anyBoolean())).thenReturn(9L);

        traceReadService.summary(REQUESTER, SYSTEM_ADMIN, "10m");

        ArgumentCaptor<TraceScope> scope = ArgumentCaptor.forClass(TraceScope.class);
        verify(traceQueryRepository, times(3))
                .countSince(any(), scope.capture(), any(), anyBoolean());
        assertThat(scope.getAllValues()).allMatch(TraceScope::isAll);
    }

    @Test
    @DisplayName("자기 Universe 를 못 푸는 Universe Admin 의 요약은 질의 없이 0 이다")
    void summaryIsZeroForUniverseAdminWithoutUniverse() {
        when(settingService.universeIdOf(REQUESTER)).thenReturn(null);

        assertThat(traceReadService.summary(REQUESTER, UNIVERSE_ADMIN, "1h").turns()).isZero();
        verify(traceQueryRepository, never()).countSince(any(), any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("모르는 창 값은 화면을 비우지 않고 기본 창으로 떨어진다")
    void unknownWindowFallsBackInsteadOfEmptying() {
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        when(traceQueryRepository.countSince(any(), any(), any(), anyBoolean())).thenReturn(1L);

        assertThat(traceReadService.summary(REQUESTER, UNIVERSE_ADMIN, "지난주").since()).isEqualTo("10m");
    }

    @Test
    @DisplayName("지금 터지는 중인가의 판정은 한 곳이 내고, 화면 진입과 agent 진입이 같은 답을 읽는다")
    void errorSpikeIsJudgedOnceForBothOutlets() {
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        when(userRoleService.rolesOfUserId(REQUESTER)).thenReturn(UNIVERSE_ADMIN);
        when(traceQueryRepository.countSince(any(), any(), eq(WorkflowStatus.error), eq(false)))
                .thenReturn(4L, 4L, 5L, 5L);

        assertThat(traceReadService.errorSpike(REQUESTER, UNIVERSE_ADMIN).alerting()).isFalse();
        assertThat(traceReadService.errorSpikeForAgent(REQUESTER).alerting()).isFalse();
        TraceErrorSpikeDto screen = traceReadService.errorSpike(REQUESTER, UNIVERSE_ADMIN);
        assertThat(screen.alerting()).isTrue();
        assertThat(traceReadService.errorSpikeForAgent(REQUESTER)).isEqualTo(screen);
        assertThat(screen.window()).isEqualTo("5m");
        assertThat(screen.threshold()).isEqualTo(5);
    }

    @Test
    @DisplayName("Trace 메뉴의 점은 물을 때마다 실패 건수 질의 하나만 돌린다 — 열린 admin 탭마다 1분에 한 번 묻는다")
    void errorSpikeRunsOnlyTheErrorCount() {
        when(settingService.universeIdOf(REQUESTER)).thenReturn(UNIVERSE_MINE);
        when(traceQueryRepository.countSince(any(), any(), eq(WorkflowStatus.error), eq(false))).thenReturn(5L);

        assertThat(traceReadService.errorSpike(REQUESTER, UNIVERSE_ADMIN).errors()).isEqualTo(5L);
        verify(traceQueryRepository, times(1)).countSince(any(), any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("자기 Universe 를 못 푸는 Universe Admin 의 점은 질의 없이 꺼져 있다")
    void errorSpikeIsZeroForUniverseAdminWithoutUniverse() {
        when(settingService.universeIdOf(REQUESTER)).thenReturn(null);

        assertThat(traceReadService.errorSpike(REQUESTER, UNIVERSE_ADMIN).alerting()).isFalse();
        verify(traceQueryRepository, never()).countSince(any(), any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("자기 Universe 를 못 푸는 Universe Admin 의 목록은 질의 없이 비어 있고, 다른 화면에 넘길 범위도 없다")
    void universeAdminWithoutUniverseGetsEmptyListing() {
        TraceFilter filter = new TraceFilter(null, null, null, null, null, null, false);
        when(settingService.universeIdOf(REQUESTER)).thenReturn(null);

        assertThat(traceReadService.listWorkflows(REQUESTER, UNIVERSE_ADMIN, filter, 0, 20).content())
                .isEmpty();
        assertThat(traceReadService.listSessions(REQUESTER, UNIVERSE_ADMIN, filter, 0, 20).content())
                .isEmpty();
        assertThat(traceReadService.readScope(REQUESTER, UNIVERSE_ADMIN)).isEmpty();
        verify(traceQueryRepository, never())
                .findWorkflows(any(), any(), any(), anyInt(), anyInt());
        verify(traceQueryRepository, never())
                .findSessions(any(), any(), any(), anyInt(), anyInt());
    }
}
