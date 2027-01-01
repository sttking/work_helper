package com.daquv.quvi.service.report;

import com.daquv.quvi.service.canvas.CanvasRenderer;
import com.daquv.quvi.dto.canvas.CanvasRenderPreviewRequest;
import com.daquv.quvi.dto.report.ReportAccessView;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.dto.report.ReportRefreshResponse;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `ReportService.getDetailRendered` 의 lazy render 분기
 *          — 페이지 진입(detail) 은 storage 의 마지막
 *          snapshot 을 read-only 로 재사용하며 binding execution 을 다시 트리거하지 않는다.
 *          응답 HTML 은 view spec + lazy-fetch override script 만 포함하고 dataset rows 는
 *          inline 으로 박지 않는다.
 *            (1) storage 에 데이터 있음 → `templateRenderer.renderVfsLazy` 로 lazy-fetch
 *                override 가 박힌 HTML 생성
 *            (2) storage 비어있음 → `htmlTemplate = null` + render 호출 안 함 (불필요한 비용
 *                + 빈 dataset 으로 render 시 발생할 frontend 에러 방지)
 *          분기 깨지면 페이지 진입마다 binding execution 재실행 → BigQuery 비용 폭주 + refresh
 *          버튼의 UX 의미 손상 (본문 인용).
 *
 * Rule: CR-C4, CR-C28, CR-I2, CR-I20, CR-I24
 */
@ExtendWith(MockitoExtension.class)
public class ReportServiceTest {

    private static final ReportAccessView OWN = new ReportAccessView(false, null, true, true, null, null, false);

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
    @Mock private ReportAttachmentRows attachmentRows;

    private final UserRoleService roles = mock(UserRoleService.class);

    private ReportService service;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        service = new ReportService(
                savedSqlBindingService, crudService, dataStorageService,
                templateRenderer, objectMapper, workflowTracker, savedSqlCoordinator,
                ReportDatasetSourceStubs.defaultingTo(dbConnectionService, savedSqlBindingService),
                refreshPolicyStore, ReportRunnerStubs.runnerOver(federationQueryExecutor, dataStorageService),
                documentRecorder,
                new ReportDatasetMasker(roles),
                attachmentRows);
        // getDetailRendered 가 액션 바의 자동 갱신 표시용 플래그를 채우려고 정책을 읽는다 —
        // 이 테스트가 보는 것은 렌더 분기라 정책은 "꺼짐" 기본값이면 된다.
        lenient().when(refreshPolicyStore.readReportPolicy(any()))
                .thenReturn(new ReportRefreshPolicy());
    }

    // ===== viewSpec — Orchestrator 의 보고서 읽기는 화면과 같은 열람 폭이다 =====

    @Test
    @DisplayName("viewSpec: 운영자(Universe Admin)는 열람 게이트를 operator=true 로 지난다 — 남의 보고서도 읽힌다")
    void viewSpec_operatorReadsWithOperatorGate() {
        when(roles.rolesOfUserId("admin1")).thenReturn(Set.of(QuviRole.UNIVERSE_ADMIN));
        ReportDetailResponse detail = ReportDetailResponse.builder()
                .reportId(136L).title("남의 보고서")
                .templateSource("{\"index.html\":\"<html/>\"}")
                .build();
        when(crudService.getDetail(136L, ReportActor.operator("admin1"))).thenReturn(detail);

        ReportService.ReportViewSpec spec = service.viewSpec(136L, "admin1");

        assertThat(spec.title()).isEqualTo("남의 보고서");
        assertThat(spec.files()).containsKey("index.html");
        verify(crudService, never()).getDetail(136L, ReportActor.owner("admin1"));
    }

    @Test
    @DisplayName("viewSpec: 일반 사용자는 열람 게이트를 operator=false 로 지난다 — 운영자 폭이 새지 않는다")
    void viewSpec_regularUserReadsWithoutOperatorGate() {
        when(roles.rolesOfUserId("u1")).thenReturn(Set.of());
        ReportDetailResponse detail = ReportDetailResponse.builder()
                .reportId(7L).title("내 보고서")
                .templateSource("{\"index.html\":\"<html/>\"}")
                .build();
        when(crudService.getDetail(7L, ReportActor.owner("u1"))).thenReturn(detail);

        ReportService.ReportViewSpec spec = service.viewSpec(7L, "u1");

        assertThat(spec.title()).isEqualTo("내 보고서");
        verify(crudService, never()).getDetail(7L, ReportActor.operator("u1"));
    }

    // ===== getDetailRendered — lazy render (모든 응답 경로 통일 후) =====

    @Test
    @DisplayName("getDetailRendered storage 있음 → templateRenderer.renderVfsLazy 로 lazy HTML 채움")
    void getDetailRendered_withStorage_rendersLazy() {
        Long reportId = 42L;
        ReportDetailResponse detail = ReportDetailResponse.builder()
                .reportId(reportId)
                .templateSource("{\"index.html\":\"<html/>\"}")
                .access(OWN)
                .build();
        when(crudService.getDetail(reportId, ReportActor.owner("u1"))).thenReturn(detail);

        when(dataStorageService.getDatasetSummaries(reportId)).thenReturn(List.of(summaryOf(1)));

        when(templateRenderer.renderVfsLazy(any(), eq("report"), eq("42")))
                .thenReturn("<rendered/>");

        ReportDetailResponse result = service.getDetailRendered(reportId, "u1");

        assertThat(result.getHtmlTemplate()).isEqualTo("<rendered/>");
        // 열 때는 칸이 있는지·비었는지·가리는지만 본다 — 모든 chip 의 행을 역직렬화하지 않는다.
        verify(dataStorageService, never()).getAllDatasets(any());
    }

    private static ReportDataStorageService.DatasetSummary summaryOf(int rowCount) {
        return new ReportDataStorageService.DatasetSummary(rowCount, Map.of(), Map.of());
    }

    @Test
    @DisplayName("exportParts 는 화면의 page 경로를 끝까지 흘린다 — 돌려줄 때 행을 모아 두지 않고, page 수로 자르지 않는다")
    void exportParts_streamsEveryPageOnlyWhileTheResponseIsWritten() throws Exception {
        Long reportId = 42L;
        when(crudService.getDetail(reportId, ReportActor.owner("u1"))).thenReturn(ReportDetailResponse.builder()
                .reportId(reportId).title("큰 보고서").templateSource("{\"index.html\":\"<html/>\"}")
                .access(OWN).build());
        when(dataStorageService.getDatasetSummaries(reportId)).thenReturn(List.of(summaryOf(0)));
        // 화면이 멈추던 25 page 보다 많다.
        int pages = 30;
        List<Integer> sizesRead = new ArrayList<>();
        when(dataStorageService.getDatasetPage(eq(reportId), eq(0), anyInt(), anyInt())).thenAnswer(inv -> {
            int page = inv.getArgument(2);
            int size = inv.getArgument(3);
            sizesRead.add(size);
            List<Object[]> rows = page < pages ? List.<Object[]>of(new Object[]{page + 1}) : List.of();
            return ReportDatasetPageDto.builder().reportId(reportId).label("big")
                    .columns(List.of(new ColumnHeader("k", ColumnType.INTEGER)))
                    .rows(rows).totalRows(pages).build();
        });

        ReportService.ReportExportParts parts = service.exportParts(reportId, "u1", false);

        assertThat(sizesRead).containsExactly(1);

        String json = new ObjectMapper().writeValueAsString(parts);
        assertThat(json.indexOf("\"title\"")).isLessThan(json.indexOf("\"html\""));
        assertThat(json.indexOf("\"html\"")).isLessThan(json.indexOf("\"notices\""));
        assertThat(json.indexOf("\"notices\"")).isLessThan(json.indexOf("\"datasets\""));
        JsonNode body = new ObjectMapper().readTree(json).path("datasets").path("0");
        assertThat(body.path("data")).hasSize(pages);
        assertThat(body.path("data").get(pages - 1).path("k").asInt()).isEqualTo(pages);
        assertThat(body.path("meta").path("row_count").asInt()).isEqualTo(pages);
        assertThat(body.path("meta").path("columns").get(0).path("type").asText()).isEqualTo("number");
        assertThat(body.path("meta").path("agg").path("k").path("sum").asDouble()).isEqualTo(465.0);
        assertThat(body.path("label").asText()).isEqualTo("big");
    }

    @Test
    @DisplayName("getDetailRendered storage 비어 있음 → htmlTemplate null + render 호출 없음")
    void getDetailRendered_noStorage_nullsHtmlTemplate() {
        Long reportId = 42L;
        ReportDetailResponse detail = ReportDetailResponse.builder()
                .reportId(reportId)
                .templateSource("{\"index.html\":\"<html/>\"}")
                .build();
        when(crudService.getDetail(reportId, ReportActor.owner("u1"))).thenReturn(detail);
        when(dataStorageService.getDatasetSummaries(reportId)).thenReturn(List.of());

        ReportDetailResponse result = service.getDetailRendered(reportId, "u1");

        assertThat(result.getHtmlTemplate()).isNull();
        verify(templateRenderer, never()).renderVfsLazy(any(), any(), any());
    }

    // ===== refresh — bookmark 실행도 federation 경로 + fail-safe 스냅샷 =====
    // Purpose: incident — 2026-06-19 첨부 표 조인 리포트 refresh 가 bookmark 를 main DB 로 직행 실행해
    //          (savedSqlBindingService.execute → sqlExecutor) 첨부 표의 한글 컬럼이 BigQuery 에서
    //          "Illegal input character" 로 깨지고, 실패했는데도 0행으로 스냅샷을 덮어써 보고서
    //          데이터가 사라졌다. refresh 가 (1) bookmark 를 executeShapedStreaming(federation) 로 재실행하고
    //          (2) 실행 결과가 없으면 기존 스냅샷을 보존하는지(0행 덮어쓰기 금지) 잠근다.

    @SuppressWarnings("unchecked")
    private void stubRunSyncInvokesWork() {
        when(workflowTracker.runSync(anyString(), anyString(), anyString(), anyString(), any()))
                .thenAnswer(inv -> ((Function<String, Object>) inv.getArgument(4)).apply("node-1"));
    }

    @Test
    @DisplayName("렌더 미리보기가 브라우저 행을 실은 칸은 저장이 정식 스냅샷으로 옮기지 않는다 — 데이터는 바인딩 실행에서만 생긴다")
    void renderPreviewRows_areNeverAdoptedBySave() {
        CanvasRenderPreviewRequest request = new CanvasRenderPreviewRequest();
        request.setTemplateSource("{\"index.html\":\"<html/>\"}");
        request.setRawDataJson("[{\"k\":1}]");
        when(templateRenderer.renderVfsLazy(any(), eq("draft"), anyString())).thenReturn("<rendered/>");

        String previewDraftId = (String) service.renderPreview(request, "qv_demo", false).get("previewDraftId");

        assertThat(ReportService.adoptableDraft(previewDraftId)).isFalse();
        assertThat(ReportService.adoptableDraft("draft-1a2b3c4d")).as("실행으로 채운 초안 칸은 옮긴다").isTrue();
    }

    private static String datasetsJsonWithBookmark(long bookmarkId) throws Exception {
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel("default");
        ds.setBookmarkId(bookmarkId);
        ds.setSqlQuery("SELECT p.lot_no, e.담당자 FROM main p LEFT JOIN note e ON p.lot_no = e.lot_no");
        return new ObjectMapper().writeValueAsString(List.of(ds));
    }

    private static String datasetsJsonInline() throws Exception {
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel("default");
        ds.setSqlQuery("SELECT 1");
        return new ObjectMapper().writeValueAsString(List.of(ds));
    }

    @Test
    @DisplayName("incident 2026-08-21 — 인라인 dataset 은 만들 때와 같은 기본 좌표로 다시 돈다")
    void refresh_inlineDataset_usesTheSameDefaultCoordinateAsGenerate() throws Exception {
        Long reportId = 23L;
        String user = "qv_demo";
        ReportDetailResponse detail = ReportDetailResponse.builder()
                .reportId(reportId)
                .templateSource("{\"index.html\":\"<html/>\"}")
                .datasetsJson(datasetsJsonInline())
                .build();
        when(crudService.getDetail(reportId, ReportActor.owner(user))).thenReturn(detail);
        Report owner = ownedBy(user);
        when(crudService.requireWritable(reportId, ReportActor.owner(user))).thenReturn(owner);
        stubRunSyncInvokesWork();

        DbSource dbc = mock(DbSource.class);
        // 생성이 쓰는 규칙. 실행만 "유일할 때만 답하는" 해석을 쓰면 소스를 여럿 든 범위에서 보고서가
        // 만들어지기는 하고 갱신만 조용히 빈 표가 된다 — 실패가 아니라 침묵으로 나타난다.
        when(dbConnectionService.defaultDbSourceForTurn(user)).thenReturn(Optional.of(dbc));
        SqlResult fresh = new SqlResult(
                List.of(new ColumnHeader("c", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"x"}));
        when(federationQueryExecutor.executeShapedStreaming(eq("SELECT 1"), eq(dbc), any(), anyString(), eq(user), anyInt(), any()))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(fresh, false, Set.of())));
        when(templateRenderer.renderVfsLazy(any(), eq("report"), eq("23"))).thenReturn("<rendered/>");

        service.refresh(reportId, user);

        ArgumentCaptor<List<DatasetInfo>> cap = ArgumentCaptor.forClass(List.class);
        verify(dataStorageService).saveDatasets(eq(reportId), cap.capture());
        assertThat(cap.getValue().get(0).getRawData().rowCount())
                .as("좌표 규칙이 생성과 실행에서 갈리면 같은 보고서가 만들 때만 채워진다")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("공유 보고서를 남이 다시 돌려도 Saved SQL 이 없는 dataset 은 소유자의 좌표에서 돈다 — 여는 사람의 몫은 실행뿐이다")
    void viewerRerun_datasetWithoutSavedSql_runsOnTheOwnersCoordinate() throws Exception {
        Long reportId = 24L;
        String owner = "owner1";
        String viewer = "viewer1";
        ReportDetailResponse detail = ReportDetailResponse.builder()
                .reportId(reportId)
                .datasetsJson(datasetsJsonInline())
                .build();
        when(crudService.getDatasetFields(reportId, ReportActor.owner(viewer))).thenReturn(detail);
        Report report = ownedBy(owner);
        when(report.getReportId()).thenReturn(reportId);

        DbSource ownersSource = mock(DbSource.class);
        DbSource viewersSource = mock(DbSource.class);
        when(dbConnectionService.defaultDbSourceForTurn(owner)).thenReturn(Optional.of(ownersSource));
        // 여는 사람의 기본 좌표가 소유자와 다르다 — 그 좌표로 돌면 같은 보고서가 여는 사람마다 다른 DB Source 를 읽는다.
        lenient().when(dbConnectionService.defaultDbSourceForTurn(viewer)).thenReturn(Optional.of(viewersSource));
        SqlResult fresh = new SqlResult(
                List.of(new ColumnHeader("c", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"x"}));
        when(federationQueryExecutor.executeShapedStreaming(eq("SELECT 1"), eq(ownersSource), any(), anyString(), eq(viewer),
                anyInt(), any()))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(fresh, false, Set.of())));

        service.ensureViewerSnapshot(report, viewer, false);

        ArgumentCaptor<List<DatasetInfo>> cap = ArgumentCaptor.forClass(List.class);
        verify(dataStorageService).saveDatasetsForViewer(eq(reportId), eq(viewer), anyString(), any(), cap.capture());
        assertThat(cap.getValue().get(0).getRawData().rowCount())
                .as("소유자의 좌표에서 여는 사람 신원으로 돈 행이 그 사람 칸에 실린다")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("refresh: 다시 가린 행에 가려진 컬럼이 있으면 응답이 Masking 고지를 싣는다 — 화면은 연 때의 고지를 이것으로 바꾼다")
    void refresh_carriesTheMaskingNoticeOfTheRowsItJustWrote() throws Exception {
        Long reportId = 23L;
        String user = "qv_demo";
        ReportDetailResponse detail = ReportDetailResponse.builder()
                .reportId(reportId)
                .templateSource("{\"index.html\":\"<html/>\"}")
                .datasetsJson(datasetsJsonWithBookmark(700L))
                .build();
        when(crudService.getDetail(reportId, ReportActor.owner(user))).thenReturn(detail);
        Report owner = ownedBy(user);
        when(crudService.requireWritable(reportId, ReportActor.owner(user))).thenReturn(owner);
        when(crudService.requireVisible(reportId, ReportActor.owner(user))).thenReturn(owner);
        stubRunSyncInvokesWork();
        DbSource dbc = mock(DbSource.class);
        when(savedSqlBindingService.resolveExecutionTarget(700L, user)).thenReturn(dbc);
        when(savedSqlBindingService.resolveBoundSql(700L, user)).thenReturn("BOUND_SQL");
        SqlResult fresh = new SqlResult(List.of(new ColumnHeader("ssn", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"900101-1234567"}));
        when(federationQueryExecutor.executeShapedStreaming(eq("BOUND_SQL"), eq(dbc), any(), anyString(), eq(user), anyInt(), any()))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(fresh, false, Set.of(),
                        Map.of(0, MaskFormat.FULL), Map.of(0, MaskFormat.FULL))));
        when(templateRenderer.renderVfsLazy(any(), eq("report"), eq("23"))).thenReturn("<rendered/>");

        ReportRefreshResponse response = service.refresh(reportId, user);

        assertThat(response.getNotices()).anyMatch(n -> n.contains("Masking"));
    }

    @Test
    @DisplayName("refresh: bookmark 첨부 표 조인 dataset 은 mainDB 직행이 아니라 executeShapedStreaming 으로 재실행한다")
    void refresh_ekJoinBookmark_routesEkAware() throws Exception {
        Long reportId = 23L;
        String user = "qv_demo";
        ReportDetailResponse detail = ReportDetailResponse.builder()
                .reportId(reportId)
                .templateSource("{\"index.html\":\"<html/>\"}")
                .datasetsJson(datasetsJsonWithBookmark(700L))
                .build();
        when(crudService.getDetail(reportId, ReportActor.owner(user))).thenReturn(detail);
        Report owner = ownedBy(user);
        when(crudService.requireWritable(reportId, ReportActor.owner(user))).thenReturn(owner);
        stubRunSyncInvokesWork();

        DbSource dbc = mock(DbSource.class);
        // bookmark 기반 dataset 은 그 bookmark 가 저장 시점에 남긴 좌표로 간다 — 보는 사람의 연결이 아니다.
        when(savedSqlBindingService.resolveExecutionTarget(700L, user)).thenReturn(dbc);
        when(savedSqlBindingService.resolveBoundSql(700L, user)).thenReturn("BOUND_SQL");
        SqlResult fresh = new SqlResult(
                List.of(new ColumnHeader("lot_no", ColumnType.VARCHAR),
                        new ColumnHeader("담당자", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"A", "김"}, new Object[]{"B", "이"}));
        when(federationQueryExecutor.executeShapedStreaming(eq("BOUND_SQL"), eq(dbc), any(), anyString(), eq(user), anyInt(), any()))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(fresh, false, Set.of())));
        when(templateRenderer.renderVfsLazy(any(), eq("report"), eq("23"))).thenReturn("<rendered/>");

        service.refresh(reportId, user);

        // 버그 경로였던 "main DB 직행 bookmark 실행" 은 표면 자체가 없어졌다 — 저장물을 대신
        // 실행하는 자리는 바인딩된 SQL 을 받아 자기 실행 경로로 간다.
        // 성공 경로에선 prior 스냅샷을 읽지 않는다(lazy)
        verify(dataStorageService, never()).getAllDatasets(reportId);
        // 저장된 스냅샷 = federation 경로 재실행 결과(2행)
        ArgumentCaptor<List<DatasetInfo>> cap = ArgumentCaptor.forClass(List.class);
        verify(dataStorageService).saveDatasets(eq(reportId), cap.capture());
        assertThat(cap.getValue().get(0).getRawData().rowCount()).isEqualTo(2);
    }

    // 기간 정책이 걷힌 뒤에도 그 실험 키(periodMode)는 저장된 dataset 목록에 남아 있다 — 남은 키는 아무것도
    // 옮기지 않고, 그 dataset 은 작성한 문장 그대로 돈다(파라미터가 없으면 고정이다).
    @Test
    @DisplayName("refresh: 기간 모드를 골라 두었던 dataset 도 작성한 문장 그대로 돈다")
    void refresh_aDatasetThatChoseAPeriodModeRunsItsStatementAsWritten() throws Exception {
        Long reportId = 23L;
        String user = "qv_demo";
        String written = "SELECT ym, SUM(qty) AS qty FROM stock WHERE ym >= '2025-12' AND ym <= '2026-07' GROUP BY ym";
        ReportDetailResponse detail = ReportDetailResponse.builder()
                .reportId(reportId)
                .templateSource("{\"index.html\":\"<html/>\"}")
                .datasetsJson("[{\"label\":\"장기 재고\",\"bookmarkId\":700,\"sqlQuery\":\"" + written
                        + "\",\"periodMode\":\"ROLLING\"}]")
                .build();
        when(crudService.getDetail(reportId, ReportActor.owner(user))).thenReturn(detail);
        Report owner = ownedBy(user);
        when(crudService.requireWritable(reportId, ReportActor.owner(user))).thenReturn(owner);
        stubRunSyncInvokesWork();
        DbSource dbc = mock(DbSource.class);
        when(savedSqlBindingService.resolveExecutionTarget(700L, user)).thenReturn(dbc);
        when(savedSqlBindingService.resolveBoundSql(700L, user)).thenReturn(written);
        SqlResult rows = new SqlResult(List.of(new ColumnHeader("ym", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"2026-07"}));
        when(federationQueryExecutor.executeShapedStreaming(eq(written), eq(dbc), any(), anyString(), eq(user), anyInt(), any()))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(rows, false, Set.of())));
        when(templateRenderer.renderVfsLazy(any(), eq("report"), eq("23"))).thenReturn("<rendered/>");

        service.refresh(reportId, user);

        ArgumentCaptor<List<DatasetInfo>> cap = ArgumentCaptor.forClass(List.class);
        verify(dataStorageService).saveDatasets(eq(reportId), cap.capture());
        assertThat(cap.getValue().get(0).getRawData().rowCount())
                .as("옮긴 문장이 나갔다면 작성한 문장의 결과가 실리지 않는다")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("refresh: 재실행 실패 시 기존 스냅샷을 보존한다(0행으로 덮어쓰지 않음)")
    void refresh_executionFails_preservesExistingSnapshot() throws Exception {
        Long reportId = 23L;
        String user = "qv_demo";
        ReportDetailResponse detail = ReportDetailResponse.builder()
                .reportId(reportId)
                .templateSource("{\"index.html\":\"<html/>\"}")
                .datasetsJson(datasetsJsonWithBookmark(700L))
                .build();
        when(crudService.getDetail(reportId, ReportActor.owner(user))).thenReturn(detail);
        Report owner = ownedBy(user);
        when(crudService.requireWritable(reportId, ReportActor.owner(user))).thenReturn(owner);
        stubRunSyncInvokesWork();

        DbSource dbc = mock(DbSource.class);
        // bookmark 기반 dataset 은 그 bookmark 가 저장 시점에 남긴 좌표로 간다 — 보는 사람의 연결이 아니다.
        when(savedSqlBindingService.resolveExecutionTarget(700L, user)).thenReturn(dbc);
        when(savedSqlBindingService.resolveBoundSql(700L, user)).thenReturn("BOUND_SQL");
        when(federationQueryExecutor.executeShapedStreaming(eq("BOUND_SQL"), eq(dbc), any(), anyString(), eq(user), anyInt(), any()))
                .thenThrow(new RuntimeException("substrate_join_failed"));
        // 기존 정상 스냅샷(2행)
        DatasetInfo prior = new DatasetInfo();
        prior.setLabel("default");
        prior.setRows(new SqlResult(
                List.of(new ColumnHeader("lot_no", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"A"}, new Object[]{"B"})), null);
        when(dataStorageService.getAllDatasets(reportId)).thenReturn(List.of(prior));
        when(templateRenderer.renderVfsLazy(any(), eq("report"), eq("23"))).thenReturn("<rendered/>");

        Instant earlier = Instant.parse("2026-01-02T03:04:05Z");
        when(dataStorageService.snapshotWrittenAt(reportId)).thenReturn(earlier);

        ReportRefreshResponse response = service.refresh(reportId, user);

        // 실패했어도 기존 2행을 보존해 저장 — 0행으로 파괴하지 않음
        ArgumentCaptor<List<DatasetInfo>> cap = ArgumentCaptor.forClass(List.class);
        verify(dataStorageService).saveKeptDatasets(eq(reportId), cap.capture());
        assertThat(cap.getValue().get(0).getRawData().rowCount()).isEqualTo(2);
        assertThat(response.getRefreshedAt())
                .as("새 행이 하나도 없으면 옛 행을 지금 조회한 것으로 보이지 않는다")
                .isEqualTo(LocalDateTime.ofInstant(earlier, ZoneId.systemDefault()));
        assertThat(response.getDatasets()).singleElement().satisfies(meta -> {
            assertThat(meta.isFailed()).isTrue();
            assertThat(meta.isKeptEarlierRows()).isTrue();
        });
    }

    // 잠그는 주장: 첨부 표인지 판정하지 못한 dataset 은 SQL 로 돌지 않는다 — 첨부 표 문장이 고객 DB 로 가면 없는 표라
    // 빈 데이터로 굳는다. 실패로 남아 옛 스냅샷을 지킨다.
    @Test
    @DisplayName("refresh: 출처 turn 판정이 실패하면 SQL 을 돌리지 않고 기존 스냅샷을 보존한다")
    void refresh_attachmentJudgementFails_doesNotRunSql() throws Exception {
        Long reportId = 24L;
        String user = "qv_demo";
        ReportDetailResponse detail = ReportDetailResponse.builder()
                .reportId(reportId)
                .templateSource("{\"index.html\":\"<html/>\"}")
                .datasetsJson(datasetsJsonWithBookmark(700L))
                .build();
        when(crudService.getDetail(reportId, ReportActor.owner(user))).thenReturn(detail);
        Report owner = ownedBy(user);
        when(crudService.requireWritable(reportId, ReportActor.owner(user))).thenReturn(owner);
        stubRunSyncInvokesWork();
        when(attachmentRows.executionFor(any(), eq(user))).thenThrow(new RuntimeException("text_store timeout"));
        DatasetInfo prior = new DatasetInfo();
        prior.setLabel("default");
        prior.setRows(new SqlResult(
                List.of(new ColumnHeader("month", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"2026-08"}, new Object[]{"2026-09"})), null);
        when(dataStorageService.getAllDatasets(reportId)).thenReturn(List.of(prior));
        when(templateRenderer.renderVfsLazy(any(), eq("report"), eq("24"))).thenReturn("<rendered/>");

        service.refresh(reportId, user);

        verify(federationQueryExecutor, never())
                .executeShapedStreaming(anyString(), any(), any(), anyString(), anyString(), anyInt(), any());
        ArgumentCaptor<List<DatasetInfo>> cap = ArgumentCaptor.forClass(List.class);
        verify(dataStorageService).saveKeptDatasets(eq(reportId), cap.capture());
        assertThat(cap.getValue().get(0).getRawData().rowCount()).isEqualTo(2);
    }

    // 잠그는 주장: 다시 돌린 문장은 그때의 Access Rules 로 셰이핑되고, 그 결과가 0행이면 0행이 스냅샷이다 —
    // 좁아진 규칙이 이미 저장한 보고서에도 닿는다. 실패 시 옛 스냅샷 보존은 셰이핑된 빈 결과까지 덮지 않는다.
    @Test
    @DisplayName("refresh: 셰이핑이 걸려 0행이 된 재실행은 옛 스냅샷으로 되돌리지 않는다 — 좁아진 규칙이 저장된 보고서에 닿는다")
    void refresh_shapedEmptyResult_replacesExistingSnapshot() throws Exception {
        Long reportId = 23L;
        String user = "qv_demo";
        ReportDetailResponse detail = ReportDetailResponse.builder()
                .reportId(reportId)
                .templateSource("{\"index.html\":\"<html/>\"}")
                .datasetsJson(datasetsJsonWithBookmark(700L))
                .build();
        when(crudService.getDetail(reportId, ReportActor.owner(user))).thenReturn(detail);
        Report owner = ownedBy(user);
        when(crudService.requireWritable(reportId, ReportActor.owner(user))).thenReturn(owner);
        stubRunSyncInvokesWork();
        DbSource dbc = mock(DbSource.class);
        when(savedSqlBindingService.resolveExecutionTarget(700L, user)).thenReturn(dbc);
        when(savedSqlBindingService.resolveBoundSql(700L, user)).thenReturn("BOUND_SQL");
        SqlResult narrowed = new SqlResult(List.of(new ColumnHeader("lot_no", ColumnType.VARCHAR)), List.of());
        when(federationQueryExecutor.executeShapedStreaming(eq("BOUND_SQL"), eq(dbc), any(), anyString(), eq(user), anyInt(), any()))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(narrowed, true, Set.of())));
        // 넓던 규칙 아래에서 저장된 2행
        DatasetInfo prior = new DatasetInfo();
        prior.setLabel("default");
        prior.setRows(new SqlResult(
                List.of(new ColumnHeader("lot_no", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"A"}, new Object[]{"B"})), null);
        lenient().when(dataStorageService.getAllDatasets(reportId)).thenReturn(List.of(prior));
        when(templateRenderer.renderVfsLazy(any(), eq("report"), eq("23"))).thenReturn("<rendered/>");

        service.refresh(reportId, user);

        ArgumentCaptor<List<DatasetInfo>> cap = ArgumentCaptor.forClass(List.class);
        verify(dataStorageService).saveDatasets(eq(reportId), cap.capture());
        assertThat(cap.getValue().get(0).getRawData().rowCount())
                .as("지금 권한으로 볼 수 있는 것은 0행이다 — 옛 규칙의 행이 남으면 좁힌 규칙이 보고서에 닿지 않는다")
                .isZero();
    }

    // 잠그는 주장: 앞 스냅샷이 없는 칸(가져오기·복사 직후의 첫 갱신)이 실패하거나 거절되면 그 칸은 쓰지 않는다 — storage 가
    // 빈 채로 남아야 처음 여는 화면이 "아직 저장된 데이터 없음" 과 그 갱신을 보이고, 0행 칸이면 갱신된 빈 보고서로 열린다.
    @Test
    @DisplayName("refresh: 앞 스냅샷이 없는 dataset 이 실패하면 0행 칸을 쓰지 않는다 — 처음 열면 저장된 데이터가 없는 보고서다")
    void refresh_failureWithoutPriorSnapshot_leavesTheSlotUnwritten() throws Exception {
        Long reportId = 25L;
        String user = "qv_demo";
        stubFirstRefreshOfBookmark(reportId, user);
        when(federationQueryExecutor.executeShapedStreaming(eq("BOUND_SQL"), any(), any(), anyString(), eq(user), anyInt(), any()))
                .thenThrow(new RuntimeException("relation \"sales\" does not exist"));

        service.refresh(reportId, user);

        ArgumentCaptor<List<DatasetInfo>> cap = ArgumentCaptor.forClass(List.class);
        verify(dataStorageService).saveKeptDatasets(eq(reportId), cap.capture());
        assertThat(cap.getValue()).hasSize(1).containsOnlyNulls();
    }

    @Test
    @DisplayName("refresh: 앞 스냅샷이 없는 dataset 이 거절되면 칸을 쓰지 않고 사유는 갱신 결과에 싣는다")
    void refresh_refusalWithoutPriorSnapshot_leavesTheSlotUnwrittenAndCarriesTheReason() throws Exception {
        Long reportId = 26L;
        String user = "qv_demo";
        stubFirstRefreshOfBookmark(reportId, user);
        when(federationQueryExecutor.executeShapedStreaming(eq("BOUND_SQL"), any(), any(), anyString(), eq(user), anyInt(), any()))
                .thenThrow(new RefusedBeforeExecutionException(ExceptionMessage.NOT_AUTHORIZED, "이 표를 읽을 권한이 없습니다"));

        ReportRefreshResponse response = service.refresh(reportId, user);

        ArgumentCaptor<List<DatasetInfo>> cap = ArgumentCaptor.forClass(List.class);
        verify(dataStorageService).saveKeptDatasets(eq(reportId), cap.capture());
        assertThat(cap.getValue()).hasSize(1).containsOnlyNulls();
        assertThat(response.getDatasets()).singleElement()
                .satisfies(meta -> assertThat(meta.getRefusal()).isEqualTo("이 표를 읽을 권한이 없습니다"));
    }

    // 잠그는 주장: 던지지 않고 끝난 실행 실패도 갱신 결과에 실패로 실린다 — 자동 갱신이 이것으로 성공과 가른다.
    @Test
    @DisplayName("refresh: dataset 실행이 일시적으로 실패하면 던지지 않고 그 dataset 을 실패로 싣는다")
    void refresh_transientFailureIsReportedOnTheDataset() throws Exception {
        Long reportId = 27L;
        String user = "qv_demo";
        stubFirstRefreshOfBookmark(reportId, user);
        when(federationQueryExecutor.executeShapedStreaming(eq("BOUND_SQL"), any(), any(), anyString(), eq(user), anyInt(), any()))
                .thenThrow(new RuntimeException("connection reset"));

        ReportRefreshResponse response = service.refresh(reportId, user);

        assertThat(response.getDatasets()).singleElement().satisfies(meta -> {
            assertThat(meta.isFailed()).isTrue();
            assertThat(meta.getRefusal()).isNull();
        });
    }

    // 잠그는 주장: 성공했으나 0행이라 옛 행을 둔 dataset 은 실패가 아니어도 그렇다고 실리고, 스냅샷 시각은 새 행을 얻은 dataset 이
    // 하나라도 있을 때만 옮긴다.
    @Test
    @DisplayName("refresh: 0행으로 끝나 옛 행을 둔 dataset 을 응답이 알리고, 새 행이 하나도 없으면 갱신 시각을 옮기지 않는다")
    void refresh_emptyResultKeepsEarlierRowsAndSaysSo() throws Exception {
        Long reportId = 28L;
        String user = "qv_demo";
        stubFirstRefreshOfBookmark(reportId, user);
        when(dataStorageService.getAllDatasets(reportId)).thenReturn(List.of(oneRow()));
        when(federationQueryExecutor.executeShapedStreaming(eq("BOUND_SQL"), any(), any(), anyString(), eq(user), anyInt(), any()))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(noRows(), false, Set.of())));
        Instant earlier = Instant.parse("2026-01-02T03:04:05Z");
        when(dataStorageService.snapshotWrittenAt(reportId)).thenReturn(earlier);

        ReportRefreshResponse response = service.refresh(reportId, user);

        assertThat(response.getDatasets()).singleElement().satisfies(meta -> {
            assertThat(meta.isFailed()).isFalse();
            assertThat(meta.isKeptEarlierRows()).isTrue();
            assertThat(meta.getRowCount()).isEqualTo(1);
        });
        assertThat(response.getRefreshedAt()).isEqualTo(LocalDateTime.ofInstant(earlier, ZoneId.systemDefault()));
    }

    @Test
    @DisplayName("refresh: 한 dataset 만 새 행을 얻으면 갱신 시각은 옮기고, 옛 행을 둔 dataset 만 그렇다고 싣는다")
    void refresh_oneDatasetWithNewRowsMovesTheTimeAndMarksOnlyTheKeptOne() throws Exception {
        Long reportId = 29L;
        String user = "qv_demo";
        stubFirstRefreshOfBookmark(reportId, user);
        when(crudService.getDetail(reportId, ReportActor.owner(user))).thenReturn(ReportDetailResponse.builder()
                .reportId(reportId)
                .templateSource("{\"index.html\":\"<html/>\"}")
                .datasetsJson("[{\"label\":\"a\",\"bookmarkId\":700},{\"label\":\"b\",\"bookmarkId\":700}]")
                .build());
        when(dataStorageService.getAllDatasets(reportId)).thenReturn(List.of(oneRow(), oneRow()));
        when(federationQueryExecutor.executeShapedStreaming(eq("BOUND_SQL"), any(), any(), anyString(), eq(user), anyInt(), any()))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(
                        oneRow().getRawData(), false, Set.of())))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(noRows(), false, Set.of())));
        LocalDateTime before = LocalDateTime.now();

        ReportRefreshResponse response = service.refresh(reportId, user);

        assertThat(response.getRefreshedAt()).isAfterOrEqualTo(before);
        assertThat(response.getDatasets()).extracting(ReportRefreshResponse.DatasetMeta::isKeptEarlierRows)
                .containsExactly(false, true);
    }

    private static DatasetInfo oneRow() {
        DatasetInfo ds = new DatasetInfo();
        ds.setRows(new SqlResult(List.of(new ColumnHeader("month", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"2026-08"})), null);
        return ds;
    }

    private static SqlResult noRows() {
        return new SqlResult(List.of(new ColumnHeader("month", ColumnType.VARCHAR)), List.of());
    }

    private void stubFirstRefreshOfBookmark(Long reportId, String user) throws Exception {
        ReportDetailResponse detail = ReportDetailResponse.builder()
                .reportId(reportId)
                .templateSource("{\"index.html\":\"<html/>\"}")
                .datasetsJson(datasetsJsonWithBookmark(700L))
                .build();
        when(crudService.getDetail(reportId, ReportActor.owner(user))).thenReturn(detail);
        Report owner = ownedBy(user);
        when(crudService.requireWritable(reportId, ReportActor.owner(user))).thenReturn(owner);
        stubRunSyncInvokesWork();
        DbSource dbc = mock(DbSource.class);
        when(savedSqlBindingService.resolveExecutionTarget(700L, user)).thenReturn(dbc);
        when(savedSqlBindingService.resolveBoundSql(700L, user)).thenReturn("BOUND_SQL");
        when(dataStorageService.getAllDatasets(reportId)).thenReturn(List.of());
        when(templateRenderer.renderVfsLazy(any(), eq("report"), eq(String.valueOf(reportId)))).thenReturn("<rendered/>");
    }

    // ===== resolveRefineImageBudget — 조회 표면은 설정 미비에 던지지 않는다 =====

    // ===== 저장 입구 — bookmark 없는 SQL dataset 은 들이지 않는다 (invariant) =====
    // 잠그는 주장: SQL 이 있는데 bookmark 가 없는 비첨부 dataset 은 저장 입구에서 거절된다.

    @Test
    @DisplayName("requireBookmarkedDatasets: flat SQL 만 있고 bookmark 가 없으면 거절한다")
    void requireBookmarkedDatasets_flatSqlWithoutBookmark_rejected() {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setSqlQuery("SELECT 1");

        assertThatThrownBy(() -> service.requireBookmarkedDatasets(request, "u1"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("requireBookmarkedDatasets: datasetsJson 에 bookmark 없는 SQL chip 이 있으면 거절한다")
    void requireBookmarkedDatasets_datasetWithoutBookmark_rejected() {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setDatasetsJson("[{\"sqlQuery\":\"SELECT 1\",\"bookmarkId\":7},"
                + "{\"sqlQuery\":\"SELECT 2\"}]");

        assertThatThrownBy(() -> service.requireBookmarkedDatasets(request, "u1"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("requireBookmarkedDatasets: datasetsJson 이 빈 목록이어도 flat SQL 에 bookmark 가 없으면 거절한다")
    void requireBookmarkedDatasets_emptyDatasetsWithFlatSql_rejected() {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setSqlQuery("SELECT 1");
        request.setDatasetsJson("[]");

        assertThatThrownBy(() -> service.requireBookmarkedDatasets(request, "u1"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("requireBookmarkedDatasets: 첨부 표 dataset 은 bookmark 없이도 통과한다")
    void requireBookmarkedDatasets_attachmentDataset_allowed() {
        when(attachmentRows.isAttachment(any(), eq("u1"))).thenReturn(true);
        ReportSaveRequest request = new ReportSaveRequest();
        request.setDatasetsJson("[{\"sqlQuery\":\"SELECT * FROM t\","
                + "\"sourceWorkflowId\":\"w\",\"sourceIndex\":0}]");

        service.requireBookmarkedDatasets(request, "u1");
    }

    @Test
    @DisplayName("requireBookmarkedDatasets: bookmark 가 있거나 SQL 이 없는 dataset 은 통과한다")
    void requireBookmarkedDatasets_bookmarkedOrSqlLess_allowed() {
        ReportSaveRequest bookmarked = new ReportSaveRequest();
        bookmarked.setSqlQuery("SELECT 1");
        bookmarked.setBookmarkId(7L);
        service.requireBookmarkedDatasets(bookmarked, "u1");

        ReportSaveRequest sqlLess = new ReportSaveRequest();
        sqlLess.setDatasetsJson("[{\"label\":\"빈 chip\"}]");
        service.requireBookmarkedDatasets(sqlLess, "u1");
    }

    // 잠그는 주장: 갱신에 dataset 목록이 비어 flat 문장만 남아도 그 문장은 Saved SQL 을 거쳐 binding 이 된다 —
    // Saved SQL 없는 inline SQL 로 저장되지 않는다.

    @Test
    @DisplayName("update: 빈 목록(\"[]\")에 flat SQL 만 실린 갱신도 그 문장의 Saved SQL 을 만들어 binding 으로 저장한다")
    void update_emptyListWithFlatSql_bindsThroughSavedSql() throws Exception {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("재고");
        request.setUserQuestion("4월 재고");
        request.setSqlQuery("SELECT 1");
        request.setDatasetsJson("[]");
        ReportDetailResponse stored = ReportDetailResponse.builder().reportId(5L).build();
        List<DatasetInfo> coordinated = stubFlatUpdate(5L, stored);

        Map<String, Object> result = service.updateWithBookmark(5L, request, "u1").join();

        assertThat(coordinated).singleElement().satisfies(ds -> {
            assertThat(ds.getSqlQuery()).isEqualTo("SELECT 1");
            assertThat(ds.getUserQuestion()).isEqualTo("4월 재고");
        });
        assertThat(request.getBookmarkId()).isEqualTo(42L);
        JsonNode written = new ObjectMapper().readTree(request.getDatasetsJson());
        assertThat(written).hasSize(1);
        assertThat(written.get(0).get("sqlQuery").asText()).isEqualTo("SELECT 1");
        assertThat(written.get(0).get("bookmarkId").asLong()).isEqualTo(42L);
        assertThat(result.get("datasetsJson")).isEqualTo(request.getDatasetsJson());
    }

    @Test
    @DisplayName("update: 목록 없이 flat SQL 만 실린 갱신은 저장된 목록이 비었으면 보고서의 Saved SQL 을 그 문장과 맞춰 본다")
    void update_noListOverEmptyStoredList_checksTheReportsSavedSql() {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("재고");
        request.setSqlQuery("SELECT 1");
        ReportDetailResponse stored = ReportDetailResponse.builder().reportId(5L).bookmarkId(3L).build();
        List<DatasetInfo> coordinated = stubFlatUpdate(5L, stored);

        service.updateWithBookmark(5L, request, "u1").join();

        assertThat(coordinated).singleElement().satisfies(ds -> {
            assertThat(ds.getSqlQuery()).isEqualTo("SELECT 1");
            assertThat(ds.getBookmarkId()).isEqualTo(3L);
        });
    }

    // 조정의 대역 — Saved SQL 이 없는 chip 에는 42 를 만들어 달고, 있는 것은 문장과 맞는다고 보고 둔다.
    private List<DatasetInfo> stubFlatUpdate(Long reportId, ReportDetailResponse stored) {
        when(workflowTracker.runAsync(any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    Function<String, CompletableFuture<Map<String, Object>>> work = inv.getArgument(4);
                    return work.apply("node-1");
                });
        Report owned = ownedBy("u1");
        when(crudService.requireWritable(reportId, ReportActor.owner("u1"))).thenReturn(owned);
        ReportActor seat = ReportActor.ownerOf(owned);
        when(crudService.getDetail(reportId, seat)).thenReturn(stored);
        List<DatasetInfo> coordinated = new ArrayList<>();
        when(savedSqlCoordinator.coordinateForUpdate(any(), eq("u1"), any())).thenAnswer(inv -> {
            List<DatasetInfo> datasets = inv.getArgument(0);
            coordinated.addAll(datasets);
            ReportSavedSqlCoordinator.Trail trail = new ReportSavedSqlCoordinator.Trail();
            if (datasets.get(0).getBookmarkId() == null) {
                datasets.get(0).setBookmarkId(42L);
                trail.created().add(42L);
            }
            return CompletableFuture.completedFuture(trail);
        });
        Report updated = mock(Report.class);
        when(updated.getReportId()).thenReturn(reportId);
        when(updated.getTitle()).thenReturn("재고");
        when(crudService.update(eq(reportId), any(), eq(seat), any())).thenReturn(updated);
        lenient().when(dataStorageService.presentDatasetIndices(reportId)).thenReturn(Set.of(0));
        return coordinated;
    }

    @Test
    @DisplayName("refreshQuietly: 초기 갱신이 실패해도 예외를 밖으로 내지 않는다 — 복사·import 는 이미 끝난 생성이다")
    void refreshQuietly_swallowsRefreshFailure() {
        when(crudService.requireWritable(9L, new ReportActor("u1", false)))
                .thenThrow(new IllegalStateException("boom"));

        service.refreshQuietly(9L, "u1");

        verify(crudService).requireWritable(9L, new ReportActor("u1", false));
    }

    /**
     * 게이트가 돌려주는 것 — 그 뒤의 소유 축은 전부 이 소유자다.
     *
     * <p>⛔ {@code when(...).thenReturn(ownedBy(u))} 로 부르지 말 것 — 이 안에서 또 스텁을 하므로
     * 바깥 {@code when} 이 끝나기 전에 끼어들어 UnfinishedStubbing 이 된다. 먼저 만들어 넘긴다.
     */
    private static Report ownedBy(String userId) {
        Report report = mock(Report.class);
        when(report.getUserId()).thenReturn(userId);
        lenient().when(report.getUniverseId()).thenReturn(null);
        return report;
    }

    // 어느 실행의 행이 실렸는지를 가른다 — 값이 같은 다른 실행의 행은 같은 것으로 치지 않는다.
    private static int sameRow(Object[] a, Object[] b) {
        return a == b ? 0 : 1;
    }
}
