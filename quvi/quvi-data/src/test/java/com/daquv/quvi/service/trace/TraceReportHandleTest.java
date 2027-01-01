package com.daquv.quvi.service.trace;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.SignalEventRepository;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.TraceQueryRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 발화 상세가 "이 턴이 어느 보고서를 만들었거나 다뤘나" 를 말하는 규칙.
 *
 *          그림을 안 그리는 보고서 작업(저장·갱신·SQL 수정)도 한 번의 호출이 한 턴으로 서는데,
 *          그 턴들은 <b>다룬</b> 보고서를 가리킨다 — 만든 턴이 따로 있어 보고서 행으로는 못 찾기
 *          때문이다. 만든 것과 다룬 것은 구별해서 내놓는다: 시각이 보고서의 것이라 "이 턴 뒤에
 *          고쳐졌나" 가 다룬 턴에서는 언제나 참이 되어 거짓 경고가 된다.
 *
 *          아무것도 없는 턴에서만 null 이다. 보고서와 무관한 발화에 빈 줄을 세우지 않는다.
 */
@ExtendWith(MockitoExtension.class)
class TraceReportHandleTest {

    private static final String OWNER = "owner";
    private static final Set<QuviRole> NO_ROLE = Set.of();
    private static final String WORKFLOW_ID = "wf-report-001";

    @Mock private TraceQueryRepository traceQueryRepository;
    @Mock private ReportRepository reportRepository;
    @Mock private SessionRepository sessionRepository;
    @Mock private WorkflowRepository workflowRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private SettingService settingService;
    @Mock private UniverseService universeService;
    @Mock private WorkflowTraceReader workflowTraceReader;
    @Mock private SignalEventRepository signalEventRepository;
    @Mock private Nl2sqlResultStorageService nl2sqlResultStorageService;

    @InjectMocks private TraceReadService traceReadService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(traceReadService, "turnAccess",
                new TurnAccess(settingService, mock(TurnUniverseResolver.class), workflowRepository));
        // 턴 쪽 보고서 기록이 없는 턴이 기본이다 — 있는 경우는 그 테스트가 덮어쓴다.
        turn(null, null);
    }

    private void turn(Long madeReportId, Long subjectReportId) {
        lenient().when(workflowRepository.findByWorkflowId(WORKFLOW_ID))
                .thenReturn(Optional.of(Workflow.builder()
                        .workflowId(WORKFLOW_ID)
                        .userId(OWNER)
                        .workflowStart(LocalDateTime.of(2026, 9, 17, 10, 0))
                        .workflowStatus(WorkflowStatus.completed)
                        .madeReportId(madeReportId)
                        .subjectReportId(subjectReportId)
                        .build()));
    }

    @Test
    @DisplayName("만들지도 다루지도 않은 턴은 손잡이가 없다 — 보고서와 무관한 발화에 빈 줄을 세우지 않는다")
    void turnsWithNeitherGiveNothing() {
        assertThat(traceReadService.workflowReport(OWNER, NO_ROLE, WORKFLOW_ID)).isNull();
    }

    @Test
    @DisplayName("그림 없는 작업 턴(저장·갱신)도 자기가 다룬 보고서를 가리킨다 — 만든 턴과는 구별해서")
    void operationTurnsPointAtTheReportTheyTouched() {
        turn(null, 51L);
        when(reportRepository.findById(51L)).thenReturn(Optional.of(reportWithId(51L)));

        var handle = traceReadService.workflowReport(OWNER, NO_ROLE, WORKFLOW_ID);

        assertThat(handle).isNotNull();
        assertThat(handle.reportId()).isEqualTo(51L);
        assertThat(handle.madeHere()).isFalse();
    }

    @Test
    @DisplayName("만든 턴은 턴 쪽 기록으로 선다")
    void theTurnSideRecordSaysWhichReportItMade() {
        turn(51L, 51L);
        when(reportRepository.findById(51L)).thenReturn(Optional.of(reportWithId(51L)));

        var handle = traceReadService.workflowReport(OWNER, NO_ROLE, WORKFLOW_ID);

        assertThat(handle.reportId()).isEqualTo(51L);
        assertThat(handle.madeHere()).isTrue();
    }

    /** reportId 는 시퀀스가 채우는 값이라 테스트에서는 저장된 행을 흉내 내 심는다. */
    private static Report reportWithId(Long reportId) {
        Report report = Report.builder()
                .userId(OWNER).universeId(1L).title("분기 매출").build();
        try {
            var field = Report.class.getDeclaredField("reportId");
            field.setAccessible(true);
            field.set(report, reportId);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return report;
    }
}
