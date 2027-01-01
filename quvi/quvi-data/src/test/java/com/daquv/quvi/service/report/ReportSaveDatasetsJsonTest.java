package com.daquv.quvi.service.report;

import com.daquv.quvi.service.report.ReportCrudService.SaveOrigin;
import com.daquv.quvi.service.canvas.CanvasRenderer;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 단일 dataApi 보고서가 datasetsJson 없이 flat 필드에만 저장돼
 *          read 경로(single-chip fallback)·refresh 가 flat 컬럼에 의존하게 된 회귀 방지.
 *          (2026-05-29 운영 진단: report 39/43 등 13건이 datasetsJson 누락 — 생성 경로
 *          미기록 + update wipe 양쪽이 원인.)
 *          (2026-11-02 테스트서버: 단일 chip 저장 응답에 datasetsJson 이 없어 chip 에 bookmarkId 가 안 달렸다 —
 *          새로고침 전까지 chip SQL 대화상자에 파라미터 표가 없었다.)
 *          잠그는 동작 3가지:
 *            (1) 단일 save 는 그 1개 dataApi 를 1-element datasetsJson 으로 기록한다
 *                (멀티 경로와 저장 형태 통일 — flat-only 저장 금지).
 *            (2) datasetsJson 을 동봉하지 않은 update 는 기존 datasetsJson 을 지우지 않는다.
 *            (3) 단일 save 의 응답은 그 datasetsJson 을 돌려준다 — 화면이 chip 에 bookmarkId 를 다는 유일한 길이다.
 *
 * Rule: CR-I18, CR-I11
 */
@ExtendWith(MockitoExtension.class)
public class ReportSaveDatasetsJsonTest {

    @Mock private SavedSqlBindingService savedSqlBindingService;
    @Mock private ReportCrudService crudService;
    @Mock private ReportDataStorageService dataStorageService;
    @Mock private CanvasRenderer templateRenderer;
    @Mock private ReportWorkflowTracker workflowTracker;
    @Mock private ReportSavedSqlCoordinator savedSqlCoordinator;
    @Mock private DbSourceService dbConnectionService;
    @Mock private RefreshPolicyStore refreshPolicyStore;
    @Mock private FederationQueryExecutor federationQueryExecutor;
    @Mock private ReportDocumentRecorder documentRecorder;

    private ReportService service;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        service = new ReportService(
                savedSqlBindingService, crudService, dataStorageService,
                templateRenderer, objectMapper, workflowTracker, savedSqlCoordinator,
                ReportDatasetSourceStubs.defaultingTo(dbConnectionService),
                refreshPolicyStore, ReportRunnerStubs.runnerOver(federationQueryExecutor, dataStorageService),
                documentRecorder,
                new ReportDatasetMasker(mock(UserRoleService.class)),
                mock(ReportAttachmentRows.class));
    }

    /** runAsync 가 받은 work 를 즉시 실행하도록 stub (workflow lifecycle 은 본 테스트 관심 밖). */
    private void stubRunAsyncToInvokeWork() {
        when(workflowTracker.runAsync(any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    Function<String, CompletableFuture<Map<String, Object>>> work = inv.getArgument(4);
                    return work.apply("node-test");
                });
    }

    @Test
    @DisplayName("단일 save → datasetsJson 이 1-element(sql/bookmark/question 포함)로 채워지고 응답에도 실린다")
    void singleSave_populatesOneElementDatasetsJson() throws Exception {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("재고 보고서");
        request.setUserQuestion("4월 재고 추이");
        request.setSqlQuery("SELECT * FROM stock");
        request.setColumnMetadata("{\"col\":\"qty\"}");
        // datasetsJson 미설정(null) → 단일 dataApi 경로

        stubRunAsyncToInvokeWork();
        when(savedSqlCoordinator.createFor(
                argThat(ds -> "SELECT * FROM stock".equals(ds.getSqlQuery()) && "4월 재고 추이".equals(ds.getUserQuestion())),
                any()))
                .thenReturn(CompletableFuture.completedFuture(99L));
        Report saved = mock(Report.class);
        when(saved.getReportId()).thenReturn(7L);
        when(saved.getTitle()).thenReturn("재고 보고서");
        when(crudService.save(any(), any())).thenReturn(saved);

        Map<String, Object> result = service.saveWithBookmark(request, "u1").join();

        assertThat(request.getDatasetsJson()).isNotBlank();
        assertThat(result.get("datasetsJson")).isEqualTo(request.getDatasetsJson());
        // 이 저장이 연 workflow 행 — 화면이 VOC·디버그 표시에 쓴다. 갱신만 실어 보내던 자리다.
        ArgumentCaptor<String> opened = ArgumentCaptor.forClass(String.class);
        verify(workflowTracker).runAsync(opened.capture(), any(), any(), any(), any());
        assertThat(result.get("workflowId")).isEqualTo(opened.getValue());
        List<DatasetInfo> parsed = objectMapper.readValue(
                request.getDatasetsJson(), new TypeReference<>() {});
        assertThat(parsed).hasSize(1);
        DatasetInfo ds = parsed.get(0);
        assertThat(ds.getSqlQuery()).isEqualTo("SELECT * FROM stock");
        assertThat(ds.getBookmarkId()).isEqualTo(99L);
        assertThat(ds.getUserQuestion()).isEqualTo("4월 재고 추이");
    }

    @Test
    @DisplayName("datasetsJson 미동봉 update → 기존 datasetsJson 을 보존한다 (wipe 금지)")
    void update_withoutDatasetsJson_preservesExisting() {
        Long reportId = 5L;
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("제목만 수정");
        // datasetsJson 미설정(null) → 단일 분기 + 보존 경로

        String existingJson =
                "[{\"label\":\"default\",\"sqlQuery\":\"SELECT 9\",\"bookmarkId\":3}]";
        stubRunAsyncToInvokeWork();
        ReportDetailResponse detail = ReportDetailResponse.builder()
                .reportId(reportId)
                .datasetsJson(existingJson)
                .build();
        when(crudService.getDetail(reportId, new ReportActor("u1", false, 7L))).thenReturn(detail);
        // 저장은 게이트를 먼저 지나고, 그 뒤의 소유 축은 게이트가 돌려준 소유자다.
        Report owned = mock(Report.class);
        when(owned.getUserId()).thenReturn("u1");
        when(owned.getUniverseId()).thenReturn(7L);
        when(crudService.requireWritable(reportId, ReportActor.owner("u1"))).thenReturn(owned);
        Report updated = mock(Report.class);
        when(updated.getReportId()).thenReturn(reportId);
        when(updated.getTitle()).thenReturn("제목만 수정");
        when(crudService.update(eq(reportId), any(), eq(new ReportActor("u1", false, 7L)), eq(SaveOrigin.OWNER)))
                .thenReturn(updated);

        service.updateWithBookmark(reportId, request, "u1").join();

        assertThat(request.getDatasetsJson()).isEqualTo(existingJson);
    }

    @Test
    @DisplayName("datasetsJson 을 직렬화하지 못하면 빈 값을 쓰지 않고 저장을 실패시킨다")
    void singleSave_whenSerializationFails_failsInsteadOfPersistingAnEmptyDatasetsJson() throws Exception {
        ObjectMapper failing = new ObjectMapper() {
            @Override
            public String writeValueAsString(Object value) throws JsonProcessingException {
                throw new JsonProcessingException("boom") {};
            }
        };
        // 같은 stub 들 위에서 직렬화만 실패하게 한다 — 러너 stub 은 test 마다 한 번만 건다.
        ReflectionTestUtils.setField(service, "objectMapper", failing);
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("재고 보고서");
        request.setUserQuestion("4월 재고 추이");
        request.setSqlQuery("SELECT * FROM stock");
        request.setColumnMetadata("{\"col\":\"qty\"}");
        stubRunAsyncToInvokeWork();
        when(savedSqlCoordinator.createFor(any(), any())).thenReturn(CompletableFuture.completedFuture(99L));

        assertThatThrownBy(() -> service.saveWithBookmark(request, "u1").join())
                .hasRootCauseInstanceOf(BusinessException.class);

        verify(crudService, never()).save(any(), any());
    }

    @Test
    @DisplayName("단일 save 가 거절되면 방금 만든 Saved SQL 을 지운다 — 어느 보고서에도 달리지 않은 채 남지 않게")
    void singleSave_rejected_discardsTheSavedSqlJustMade() {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("재고 보고서");
        request.setUserQuestion("4월 재고 추이");
        request.setSqlQuery("SELECT * FROM stock");
        stubRunAsyncToInvokeWork();
        when(savedSqlCoordinator.createFor(any(), any())).thenReturn(CompletableFuture.completedFuture(99L));
        when(crudService.save(any(), any())).thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT));

        assertThatThrownBy(() -> service.saveWithBookmark(request, "u1").join())
                .hasRootCauseInstanceOf(BusinessException.class);

        verify(savedSqlCoordinator).discard(List.of(99L), "u1", null);
    }
}
