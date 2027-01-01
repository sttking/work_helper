package com.daquv.quvi.service.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.trace.TraceGenerationDto;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.SignalEventRepository;
import com.daquv.quvi.repository.TraceQueryRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceStore;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.workflow.GenerationInput;
import com.daquv.quvi.service.workflow.GenerationView;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import com.daquv.quvi.service.workflow.WorkflowSpawnRecorder;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;

/**
 * Purpose: invariant — Trace 가 내보내는 답변 글·실행 상태·LLM 입출력은 Universe Admin·System Admin 에게만 운영자 판정으로 나간다.
 *          발화를 읽을 수 있는 Semantic Layer 역할·Auditor 도 Masking 에서는 customer 다 — 읽을 수 있다는 것과 Hide
 *          from users 값을 볼 수 있다는 것은 다른 일이다.
 *
 * Rule: DM-O2
 */
@ExtendWith(MockitoExtension.class)
class TraceMaskingViewerTest {

    private static final String OWNER = "owner";
    private static final String WORKFLOW_ID = "wf-001";
    private static final String NODE_ID = "node-001";
    private static final String GENERATION_ID = "gen-001";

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

    @InjectMocks private TraceReadService traceReadService;

    @BeforeEach
    void setUp() {
        TurnUniverseResolver resolver =
                new TurnUniverseResolver(workflowRepository, sessionRepository, analysisEvidenceStore,
                        settingService);
        ReflectionTestUtils.setField(traceReadService, "turnUniverseResolver", resolver);
        ReflectionTestUtils.setField(traceReadService, "turnAccess",
                new TurnAccess(settingService, resolver, workflowRepository));
        Workflow workflow = Workflow.builder().workflowId(WORKFLOW_ID).userId(OWNER)
                .workflowStart(LocalDateTime.of(2026, 1, 1, 10, 0)).workflowStatus(WorkflowStatus.completed).build();
        lenient().when(workflowRepository.findByWorkflowId(WORKFLOW_ID)).thenReturn(Optional.of(workflow));
        lenient().when(workflowTraceReader.nodeById(NODE_ID))
                .thenReturn(Optional.of(Node.builder().nodeId(NODE_ID).workflow(workflow).build()));
        lenient().when(nl2sqlResultStorageService.readItemIndex(WORKFLOW_ID)).thenReturn(List.of());
        // 운영자에게는 남는 기록의 답변(Hide from everyone 만 가린 것)이 나간다 — 화면용 운영자 답변본이 아니다.
        lenient().when(nl2sqlResultStorageService.readRecordAnswer(WORKFLOW_ID)).thenReturn("홍길동 님의 잔액");
        lenient().when(nl2sqlResultStorageService.readDisplayAnswer(WORKFLOW_ID, false)).thenReturn("*** 님의 잔액");
        lenient().when(workflowTraceReader.nodeStateForDisplay(WORKFLOW_ID, NODE_ID, true)).thenReturn("{\"name\":\"홍길동\"}");
        lenient().when(workflowTraceReader.nodeStateForDisplay(WORKFLOW_ID, NODE_ID, false)).thenReturn("{\"name\":\"***\"}");
        // 저장된 LLM 입출력은 Hide from everyone 만 가린 채라 Hide from users 값은 원본이다.
        lenient().when(workflowTraceReader.nodeOfGeneration(GENERATION_ID))
                .thenReturn(Optional.of(Node.builder().nodeId(NODE_ID).workflow(workflow).build()));
        lenient().when(workflowTraceReader.viewOf(GENERATION_ID)).thenReturn(new GenerationView(GenerationView.STRUCTURED,
                new GenerationInput("고객 조회", List.of(Map.of("role", "tool", "content", "[[\"홍길동\"]]")),
                        List.of(), null, null), "홍길동 님입니다", null, "Error: 홍길동 님 응답을 읽지 못함"));
        lenient().when(workflowTraceReader.previousGenerationId(WORKFLOW_ID, GENERATION_ID)).thenReturn(Optional.empty());
        lenient().when(workflowTraceReader.maskValuesForDisplay(WORKFLOW_ID, false)).thenReturn(Map.of("홍길동", "***"));
    }

    @ParameterizedTest
    @EnumSource(value = QuviRole.class, names = {"SL_EDITOR", "AUDITOR"})
    void readersWhoAreNotOperatorsGetTheCustomerVerdict(QuviRole role) {
        when(settingService.universeIdOf(OWNER)).thenReturn(null);

        assertThat(traceReadService.workflowResult(OWNER, Set.of(role), WORKFLOW_ID).finalAnswer())
                .isEqualTo("*** 님의 잔액");
        assertThat(traceReadService.nodeState(OWNER, Set.of(role), WORKFLOW_ID, NODE_ID)).doesNotContain("홍길동");
        assertThat(generationTexts(role, true)).doesNotContain("홍길동");
        assertThat(generationTexts(role, false)).doesNotContain("홍길동");
    }

    @ParameterizedTest
    @EnumSource(value = QuviRole.class, names = {"SL_EDITOR", "AUDITOR"})
    void llmInputOutputIsWithheldFromCustomersWhenTheMaskedValuesAreUnknown(QuviRole role) {
        when(settingService.universeIdOf(OWNER)).thenReturn(null);
        when(workflowTraceReader.maskValuesForDisplay(WORKFLOW_ID, false)).thenReturn(null);

        assertThat(generationTexts(role, true)).doesNotContain("홍길동").contains(SensitiveMasker.RESTORE_FAILED_MARKER);
    }

    @ParameterizedTest
    @EnumSource(value = QuviRole.class, names = {"UNIVERSE_ADMIN", "SYSTEM_ADMIN"})
    void operatorsGetTheOperatorVerdict(QuviRole role) {
        lenient().when(settingService.universeIdOf(OWNER)).thenReturn(null);

        assertThat(traceReadService.workflowResult(OWNER, Set.of(role), WORKFLOW_ID).finalAnswer())
                .isEqualTo("홍길동 님의 잔액");
        assertThat(traceReadService.nodeState(OWNER, Set.of(role), WORKFLOW_ID, NODE_ID)).contains("홍길동");
        assertThat(generationTexts(role, true)).contains("홍길동");
    }

    /** An LLM call's text read through a model (an agent turn or an MCP call) hides the Hide-from-users values from an operator too. */
    @ParameterizedTest
    @EnumSource(value = QuviRole.class, names = {"UNIVERSE_ADMIN", "SYSTEM_ADMIN"})
    void anOperatorsLlmTextReadThroughAModelIsMaskedAsACustomers(QuviRole role) {
        lenient().when(settingService.universeIdOf(OWNER)).thenReturn(null);

        String text = MaskingViewer.within(new MaskingViewer.Scope(AdminScreenGroup.CONSOLE, true),
                () -> generationTexts(role, true));

        assertThat(text).doesNotContain("홍길동");
    }

    private String generationTexts(QuviRole role, boolean asFields) {
        TraceGenerationDto dto = traceReadService.generationTexts(OWNER, Set.of(role), WORKFLOW_ID, GENERATION_ID, asFields);
        return dto.prompt() + "|" + dto.fields() + "|" + dto.output() + "|" + dto.failure();
    }
}
