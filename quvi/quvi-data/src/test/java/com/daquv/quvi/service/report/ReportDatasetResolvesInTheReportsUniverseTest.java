package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.canvas.CanvasRenderer;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.user.UserRoleService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Saved SQL 이 없는 보고서 데이터셋은 소유자가 다른 Universe 로 옮겨 간 뒤에도 갱신과 같은 보고서의
 * Universe 에서 좌표를 푼다. 공유 열람자의 재실행도, 자동 갱신이 소스별 상한에 세는 좌표도 그렇다 — 소유자의 지금 Universe 로
 * 풀면 한 보고서가 누가 열었느냐에 따라 다른 Universe 의 소스에서 돈다. 운영자의 대리 갱신은 소유자로 돌지만 문장은 보고서의
 * Universe 의 Semantic Layer 로 푼다.
 *
 * Rule: UNI-C15
 */
class ReportDatasetResolvesInTheReportsUniverseTest {

    private static final String OWNER = "owner1";
    private static final String VIEWER = "viewer1";
    private static final String OPERATOR = "operator1";
    private static final long REPORT_ID = 77L;
    private static final long REPORT_UNIVERSE = 10L;
    private static final long OWNER_NOW_UNIVERSE = 20L;
    private static final long REPORT_BINDING = 101L;
    private static final long OWNER_NOW_BINDING = 201L;
    private static final String SQL = "SELECT * FROM SALES";

    private final DbSource reportSource = DbSource.builder().id(1L).build();
    private final DbSource ownerNowSource = DbSource.builder().id(2L).build();

    private DbSourceService connections;
    private ReportDatasetSource datasetSource;

    @BeforeEach
    void setUp() {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(OWNER)).thenReturn(OWNER_NOW_UNIVERSE);
        StatementSourcePlanner planner = mock(StatementSourcePlanner.class);
        when(planner.deriveBinding(SQL, OWNER, REPORT_UNIVERSE)).thenReturn(REPORT_BINDING);
        when(planner.deriveBinding(SQL, OWNER, OWNER_NOW_UNIVERSE)).thenReturn(OWNER_NOW_BINDING);
        connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(OWNER, REPORT_UNIVERSE, REPORT_BINDING)).thenReturn(Optional.of(reportSource));
        when(connections.dbSourceForTurn(OWNER, OWNER_NOW_BINDING)).thenReturn(Optional.of(ownerNowSource));
        datasetSource = new ReportDatasetSource(mock(Nl2sqlResultStorageService.class), settings,
                mock(UniverseService.class), planner, connections, mock(SavedSqlBindingService.class),
                mock(ObjectProvider.class));
    }

    @Test
    void viewerReexecutionRunsWhereTheReportRefreshes() throws Exception {
        ReportCrudService crudService = mock(ReportCrudService.class);
        ReportDataStorageService store = mock(ReportDataStorageService.class);
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);
        ReportService service = new ReportService(
                mock(SavedSqlBindingService.class), crudService, store,
                mock(CanvasRenderer.class), new ObjectMapper(), mock(ReportWorkflowTracker.class),
                mock(ReportSavedSqlCoordinator.class), datasetSource,
                mock(RefreshPolicyStore.class), ReportRunnerStubs.runnerOver(executor, store),
                mock(ReportDocumentRecorder.class),
                new ReportDatasetMasker(mock(UserRoleService.class)),
                mock(ReportAttachmentRows.class));

        when(crudService.getDatasetFields(REPORT_ID, ReportActor.owner(VIEWER))).thenReturn(
                ReportDetailResponse.builder()
                        .reportId(REPORT_ID)
                        .datasetsJson(new ObjectMapper().writeValueAsString(List.of(inlineDataset())))
                        .build());
        // 어느 소스에서 돌았는지를 행에 싣는다 — 열람자 칸에 남는 값이 곧 돈 자리다.
        when(executor.executeShapedStreaming(eq(SQL), any(), any(), anyString(), eq(VIEWER), anyInt(), any()))
                .thenAnswer(inv -> {
                    DbSource ranOn = inv.getArgument(1);
                    SqlResult rows = new SqlResult(List.of(new ColumnHeader("source", ColumnType.VARCHAR)),
                            List.<Object[]>of(new Object[]{String.valueOf(ranOn.getId())}));
                    return ReportRunnerStubs.streams(
                            new FederationQueryExecutor.ShapedExecution(rows, false, Set.of())).answer(inv);
                });
        AtomicReference<List<DatasetInfo>> viewerRows = new AtomicReference<>();
        doAnswer(inv -> {
            viewerRows.set(inv.getArgument(4));
            return null;
        }).when(store).saveDatasetsForViewer(eq(REPORT_ID), eq(VIEWER), anyString(), any(), any());

        service.ensureViewerSnapshot(report(), VIEWER, false);

        assertThat(firstColumnValues(viewerRows.get()))
                .as("열람자는 보고서의 Universe 에 서 있다 — 소유자가 지금 선 Universe 의 소스에서 돈 행을 보면 안 된다")
                .containsExactly(String.valueOf(reportSource.getId()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void proxyRefreshReadsTheReportsSemanticLayerNotTheOwnersNewUniverse() throws Exception {
        ReportCrudService crudService = mock(ReportCrudService.class);
        ReportDataStorageService store = mock(ReportDataStorageService.class);
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);
        ReportWorkflowTracker tracker = mock(ReportWorkflowTracker.class);
        ReportService service = new ReportService(
                mock(SavedSqlBindingService.class), crudService, store,
                mock(CanvasRenderer.class), new ObjectMapper(), tracker,
                mock(ReportSavedSqlCoordinator.class), datasetSource,
                mock(RefreshPolicyStore.class), ReportRunnerStubs.runnerOver(executor, store),
                mock(ReportDocumentRecorder.class),
                new ReportDatasetMasker(mock(UserRoleService.class)),
                mock(ReportAttachmentRows.class));
        Report report = report();
        when(crudService.requireWritable(REPORT_ID, ReportActor.operator(OPERATOR))).thenReturn(report);
        when(crudService.getDetail(REPORT_ID, ReportActor.ownerOf(report))).thenReturn(
                ReportDetailResponse.builder()
                        .reportId(REPORT_ID)
                        .datasetsJson(new ObjectMapper().writeValueAsString(List.of(inlineDataset())))
                        .build());
        when(tracker.runSync(anyString(), anyString(), anyString(), anyString(), any()))
                .thenAnswer(inv -> ((Function<String, Object>) inv.getArgument(4)).apply("node-1"));
        AtomicReference<Long> readIn = new AtomicReference<>();
        when(executor.executeShapedStreaming(eq(SQL), any(), any(), anyString(), eq(OWNER), anyInt(), any()))
                .thenAnswer(inv -> {
                    readIn.set(inv.getArgument(2));
                    return ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(
                            SqlResult.empty(List.of()), false, Set.of())).answer(inv);
                });

        service.refresh(REPORT_ID, OPERATOR, true);

        assertThat(readIn.get())
                .as("소유자로 돌아도 문장은 보고서의 Universe 의 Semantic Layer 로 푼다 — 소유자가 옮겨 간 Universe 가 같은 DB Source"
                        + " 를 묶었어도 그쪽 Semantic Layer 를 읽으면 안 된다")
                .isEqualTo(REPORT_UNIVERSE);
    }

    @Test
    void autoRefreshCountsTheSourceOfTheReportsUniverse() {
        TextStoreService textStore = mock(TextStoreService.class);
        ReportRefreshTargetResolver resolver = new ReportRefreshTargetResolver(datasetSource, textStore);

        assertThat(resolver.resolve(report(), inlineDataset()))
                .as("소스별 상한은 갱신이 SQL 을 실제로 보내는 소스에 센다")
                .contains(reportSource);
    }

    private static DatasetInfo inlineDataset() {
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel("dataset");
        ds.setSqlQuery(SQL);
        return ds;
    }

    private static Report report() {
        Report report = Report.builder().userId(OWNER).universeId(REPORT_UNIVERSE).title("r").build();
        ReflectionTestUtils.setField(report, "reportId", REPORT_ID);
        return report;
    }

    private static List<String> firstColumnValues(List<DatasetInfo> datasets) {
        List<String> out = new ArrayList<>();
        if (datasets == null) return out;
        for (DatasetInfo ds : datasets) {
            if (ds == null || ds.getRawData() == null) continue;
            for (Object[] row : ds.getRawData().rows()) {
                out.add(String.valueOf(row[0]));
            }
        }
        return out;
    }
}
