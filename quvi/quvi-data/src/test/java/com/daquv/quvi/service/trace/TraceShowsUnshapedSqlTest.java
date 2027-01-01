package com.daquv.quvi.service.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.trace.TraceResultDto;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.SignalEventRepository;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.TraceQueryRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceStore;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService.ItemIndexEntry;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import com.daquv.quvi.service.workflow.WorkflowProfileRecorder;
import com.daquv.quvi.service.workflow.WorkflowSpawnRecorder;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;

/**
 * Purpose: invariant — Trace 의 결과 항목과 실행 판독은 셰이핑 전 본문만 내보낸다. 셰이핑본에는 주입된 규칙식·권한
 *          테이블·Request Attribute 값이 담겨 운영자와 열람자에게 새므로, 실행문을 읽는 경로를 타지 않는다.
 *
 * Rule: AS-I9
 */
@ExtendWith(MockitoExtension.class)
class TraceShowsUnshapedSqlTest {

    private static final String OWNER = "owner";
    private static final String WORKFLOW_ID = "wf-001";
    private static final String UNSHAPED = "SELECT * FROM orders";
    private static final String SHAPED = "SELECT * FROM (SELECT * FROM orders WHERE region = 'KR-SEOUL') orders";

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

    private Workflow workflow;

    @BeforeEach
    void setUp() {
        TurnUniverseResolver resolver =
                new TurnUniverseResolver(workflowRepository, sessionRepository, analysisEvidenceStore,
                        settingService);
        ReflectionTestUtils.setField(traceReadService, "turnUniverseResolver", resolver);
        ReflectionTestUtils.setField(traceReadService, "turnAccess",
                new TurnAccess(settingService, resolver, workflowRepository));
        workflow = Workflow.builder().workflowId(WORKFLOW_ID).userId(OWNER)
                .workflowStart(LocalDateTime.of(2026, 1, 1, 10, 0)).workflowStatus(WorkflowStatus.completed).build();
        lenient().when(workflowRepository.findByWorkflowId(WORKFLOW_ID)).thenReturn(Optional.of(workflow));
        when(nl2sqlResultStorageService.readItemIndex(WORKFLOW_ID))
                .thenReturn(List.of(new ItemIndexEntry(0, true, false, null, false, null, null)));
        lenient().when(nl2sqlResultStorageService.readCanonicalSql(WORKFLOW_ID, 0)).thenReturn(UNSHAPED);
        lenient().when(nl2sqlResultStorageService.readExecutableSql(WORKFLOW_ID, 0)).thenReturn(SHAPED);
    }

    @Test
    @DisplayName("결과 항목의 SQL 은 셰이핑 전 본문이다")
    void resultItemCarriesTheUnshapedSql() {
        TraceResultDto result = traceReadService.workflowResult(OWNER, Set.<QuviRole>of(), WORKFLOW_ID);

        assertThat(result.sqls()).extracting(TraceResultDto.Item::sql).containsExactly(UNSHAPED);
    }

    @Test
    @DisplayName("실행 판독은 셰이핑 전 본문으로 시도와 결과 항목을 짝짓는다")
    void readingPairsAttemptsByTheUnshapedSql() {
        when(workflowTraceReader.workflowText(WORKFLOW_ID, WorkflowProfileRecorder.SQL_ATTEMPTS_FIELD))
                .thenReturn("[{\"sql\":\"" + UNSHAPED + "\",\"execTimeMs\":5,\"rowCount\":1,\"errorMessage\":null}]");

        TraceReading reading = traceReadService.readingOf(workflow, List.of());

        assertThat(reading.attempts()).extracting(TraceReading.AttemptReading::receivedItem).containsExactly(0);
    }
}
