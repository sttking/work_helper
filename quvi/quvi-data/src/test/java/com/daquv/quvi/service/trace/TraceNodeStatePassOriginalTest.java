package com.daquv.quvi.service.trace;

import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.service.workflow.TurnRecords;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.GenerationRepository;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.SignalEventRepository;
import com.daquv.quvi.repository.TraceQueryRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceStore;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.service.sql.mask.MaskingExceptionsForTest;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import com.daquv.quvi.service.workflow.WorkflowSpawnRecorder;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.util.JsonMappers;

/**
 * Purpose: invariant — Trace 의 agent 실행 상태는 원본을 암호화해 남기는 기록이라, Console 묶음에서 원본 예외를 받은 사람에게는
 * Hide from everyone 값까지 원본으로 나간다. 예외가 원본이 아니면 그 turn 이 가린 값으로 가린 채 나간다.
 *
 * Rule: DM-O13
 */
@Isolated("Masking Exception 의 정적 연결을 바꾼다")
@ExtendWith(MockitoExtension.class)
class TraceNodeStatePassOriginalTest {

    private static final String OWNER = "owner";
    private static final String WORKFLOW_ID = "wf-001";
    private static final String NODE_ID = "node-001";
    private static final String SSN = "9001011234567";
    private static final String STATE = "{\"toolHistory\":[{\"toolResponse\":\"" + SSN + "\"}]}";

    @Mock private TraceQueryRepository traceQueryRepository;
    @Mock private SessionRepository sessionRepository;
    @Mock private WorkflowRepository workflowRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private AnalysisEvidenceStore analysisEvidenceStore;
    @Mock private SettingService settingService;
    @Mock private UniverseService universeService;
    @Mock private NodeRepository nodeRepository;
    @Mock private SignalEventRepository signalEventRepository;
    @Mock private Nl2sqlResultStorageService nl2sqlResultStorageService;
    @Mock private ReportRepository reportRepository;
    @Mock private WorkflowSpawnRecorder workflowSpawnRecorder;

    @InjectMocks private TraceReadService traceReadService;

    @BeforeEach
    void setUp() throws Exception {
        TurnUniverseResolver resolver =
                new TurnUniverseResolver(workflowRepository, sessionRepository, analysisEvidenceStore,
                        settingService);
        ReflectionTestUtils.setField(traceReadService, "turnUniverseResolver", resolver);
        ReflectionTestUtils.setField(traceReadService, "turnAccess",
                new TurnAccess(settingService, resolver, workflowRepository));
        // 키 없는 cipher 는 평문 passthrough — 여기서 보는 것은 봉투가 아니라 어느 판정으로 내느냐다.
        ReflectionTestUtils.setField(traceReadService, "workflowTraceReader", new WorkflowTraceReader(
                nodeRepository, textStoreService, new StoredValueCipher(SecretCipher.disabled()), new MaskedValueRegistry(),
                mock(GenerationRepository.class),
                new TurnRecords(textStoreService, new StoredValueCipher(SecretCipher.disabled()))));
        Workflow workflow = Workflow.builder().workflowId(WORKFLOW_ID).userId(OWNER)
                .workflowStart(LocalDateTime.of(2026, 1, 1, 10, 0)).workflowStatus(WorkflowStatus.completed).build();
        lenient().when(workflowRepository.findByWorkflowId(WORKFLOW_ID)).thenReturn(Optional.of(workflow));
        lenient().when(settingService.universeIdOf(OWNER)).thenReturn(null);
        when(nodeRepository.findById(NODE_ID))
                .thenReturn(Optional.of(Node.builder().nodeId(NODE_ID).workflow(workflow).build()));
        when(textStoreService.read(TextStoreEntityType.NODE, NODE_ID, WorkflowTraceReader.NODE_STATE_FIELD))
                .thenReturn(STATE);
        // 그 turn 이 Hide from everyone 으로 가린 값 — 운영자 판정도 이것은 가린다.
        lenient().when(textStoreService.read(TextStoreEntityType.WORKFLOW, WORKFLOW_ID, WorkflowTraceReader.MASK_VALUES_FIELD))
                .thenReturn(JsonMappers.DEFAULT.writeValueAsString(
                        new WorkflowTraceReader.MaskValues(Map.of(SSN, "***"), Map.of(), false, Map.of())));
    }

    @Test
    void anOriginalExceptionOnTheConsoleShowsTheStateInTheOriginal_hideFromEveryoneIncluded() throws Exception {
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) ->
                group == AdminScreenGroup.CONSOLE ? MaskingView.ORIGINAL : MaskingView.CUSTOMER)) {
            assertThat(traceReadService.nodeState(OWNER, Set.of(QuviRole.AUDITOR), WORKFLOW_ID, NODE_ID))
                    .isEqualTo(STATE);
        }
    }

    @Test
    void withoutAnOriginalExceptionTheStateStaysMasked() throws Exception {
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) -> MaskingView.OPERATOR)) {
            assertThat(traceReadService.nodeState(OWNER, Set.of(QuviRole.AUDITOR), WORKFLOW_ID, NODE_ID))
                    .doesNotContain(SSN);
        }
    }
}
