package com.daquv.quvi.service.report;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.ReportRowsMarkRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore;
import com.daquv.quvi.service.savedsql.FormatFieldResolver;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.workspace.WorkspaceHtmlData;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 보고서 화면이 실은 값은 그 dataset 이 선언한 파라미터에 맞을 때만 SQL 을 돌리고, 맞지 않는 값(선언에 없는
 * 이름, 범위 밖의 수, 따옴표를 든 글자, 선언이 없는 dataset 의 값)은 아무것도 돌리지 않고 거절된다. 값으로 돈 행은 보는 사람의 값
 * 칸에만 앉고 소유자의 저장된 스냅샷과 보는 사람의 칸은 바뀌지 않는다. 같은 값은 다시 돌지 않고, 다른 값은 칸을 바꿔 쓴다. 읽는
 * 사이 다른 값이 칸을 바꿔 쓰면 그 행을 내지 않고 다시 돈다. 초안에서는 그 dataset 의 Data Endpoint 를 고치면 같은 값도 다시 돈다.
 *
 * Rule: CR-C6, CR-I4, CR-I9
 */
class ReportDatasetValuesTest extends BaseIntegrationTest {

    private static final long REPORT = 9_629_001L;
    private static final String OWNER = "values-owner";
    private static final String VIEWER = "values-viewer";
    private static final String TEMPLATE = "select name, amount from t where branch_cd = '{{branch}}' and amount > {{floor}}";
    private static final String FIELDS = "[{\"fieldName\":\"branch\",\"type\":\"STRING\",\"originalValue\":\"A\",\"maxLength\":4},"
            + "{\"fieldName\":\"floor\",\"type\":\"INTEGER\",\"originalValue\":\"0\",\"min\":0,\"max\":10}]";
    private static final List<ColumnHeader> COLUMNS = List.of(
            new ColumnHeader("name", ColumnType.VARCHAR), new ColumnHeader("amount", ColumnType.INTEGER));

    @Autowired private ReportDataStorageService storage;
    @Autowired private TextStoreService textStore;
    @Autowired private TextStoreRepository textStoreRepository;
    @Autowired private ReportRowsMarkRepository markRepository;
    @Autowired private ReportDataSlots dataSlots;
    @Autowired private ObjectMapper objectMapper;

    private final List<String> ranSql = new ArrayList<>();
    private final McpDataEndpointStore endpoints = mock(McpDataEndpointStore.class);
    private String draftTemplate = TEMPLATE;
    private DatasetInfo dataset;
    private Function<ReportDataStorageService, ReportDatasetValues> valuesOver;
    private ReportDatasetValues values;

    @BeforeEach
    void setUp() {
        dataset = new DatasetInfo();
        dataset.setLabel("sales");
        dataset.setBookmarkId(7L);

        ReportService reportService = mock(ReportService.class);
        when(reportService.resolveDatasetInfo(any(), eq(0))).thenAnswer(i -> dataset);
        ReportCrudService crud = mock(ReportCrudService.class);
        Report report = mock(Report.class);
        when(report.getUserId()).thenReturn(OWNER);
        when(report.getUniverseId()).thenReturn(1L);
        when(crud.requireVisible(eq(REPORT), any())).thenReturn(report);
        when(crud.getDatasetFields(eq(REPORT), any())).thenReturn(
                ReportDetailResponse.builder().reportId(REPORT).datasetsJson("[{\"bookmarkId\":7}]").build());

        FormatFieldResolver resolver = new FormatFieldResolver(objectMapper);
        SavedSqlBindingService bookmarks = mock(SavedSqlBindingService.class);
        when(bookmarks.resolveBoundSql(eq(7L), eq(OWNER), any()))
                .thenAnswer(i -> resolver.resolve(TEMPLATE, FIELDS, i.getArgument(2)));
        when(bookmarks.resolveBoundSql(eq(7L), eq(VIEWER), any()))
                .thenAnswer(i -> resolver.resolve(draftTemplate, FIELDS, i.getArgument(2)));
        ReportDatasetSource source = mock(ReportDatasetSource.class);
        when(source.target(any(), anyString(), any())).thenReturn(Optional.of(mock(DbSource.class)));

        ReportDatasetRunner runner = mock(ReportDatasetRunner.class);
        when(runner.run(anyString(), any(), any(), anyString(), eq(VIEWER))).thenAnswer(i -> {
            String sql = i.getArgument(0);
            ranSql.add(sql);
            ReportDatasetRunner.Run run = mock(ReportDatasetRunner.Run.class);
            doAnswer(a -> {
                a.<DatasetInfo>getArgument(0).setRows(rows(new Object[] {"ran " + ranSql.size(), 2}), null);
                return null;
            }).when(run).applyTo(any());
            return run;
        });
        ReportDatasetMasker masker = mock(ReportDatasetMasker.class);
        when(masker.forViewer(any(ReportDatasetPageDto.class), anyBoolean())).thenAnswer(i -> i.getArgument(0));

        valuesOver = store -> new ReportDatasetValues(reportService, crud, store, bookmarks, source, runner, masker,
                endpoints, objectMapper);
        values = valuesOver.apply(storage);

        DatasetInfo canonical = new DatasetInfo();
        canonical.setLabel("sales");
        canonical.setRows(rows(new Object[] {"saved", 1}), null);
        storage.saveDatasets(REPORT, List.of(canonical));
    }

    @Test
    void aValueOutsideTheDeclarationRunsNothing() {
        List<Map<String, String>> refused = List.of(
                Map.of("region", "x"),
                Map.of("floor", "11"),
                Map.of("floor", "1 or 1=1"),
                Map.of("branch", "A' or '1'='1"),
                Map.of("branch", "ABCDE"));

        for (Map<String, String> sent : refused) {
            assertThatThrownBy(() -> page(sent)).as(sent.toString()).isInstanceOf(BusinessException.class);
        }
        dataset.setBookmarkId(null);
        assertThatThrownBy(() -> page(Map.of("branch", "B")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("declares no parameters");

        assertThat(ranSql).isEmpty();
    }

    @Test
    void aRunWithValuesNeverChangesTheSavedSnapshot_andNewValuesReplaceTheViewersRows() {
        ReportDatasetPageDto first = page(Map.of("branch", "B", "floor", "3"));
        ReportDatasetPageDto again = page(Map.of("floor", "3", "branch", "B"));
        ReportDatasetPageDto other = page(Map.of("branch", "C"));

        assertThat(ranSql).containsExactly(
                "select name, amount from t where branch_cd = 'B' and amount > 3",
                "select name, amount from t where branch_cd = 'C' and amount > 0");
        assertThat(first.getRows().get(0)[0]).isEqualTo("ran 1");
        assertThat(again.getRows().get(0)[0]).isEqualTo("ran 1");
        assertThat(other.getRows().get(0)[0]).isEqualTo("ran 2");
        assertThat(storage.getDatasetPage(REPORT, 0, 0, 10).getRows().get(0)[0]).isEqualTo("saved");
        assertThat(storage.getAllDatasetsForViewer(REPORT, VIEWER)).isEmpty();
    }

    @Test
    void valuesThatReplaceTheSlotWhileItIsRead_neverAnswerTheFirstRequest() {
        AtomicReference<Runnable> whileReading = new AtomicReference<>();
        // 칸이 이 값의 것인지 확인한 뒤 행을 읽기 직전 — 같은 사람의 다른 값 요청이 여기서 칸을 바꿔 쓴다.
        TextStoreService interleaved = mock(TextStoreService.class, i -> {
            if (i.getMethod().getName().equals("readBatchMultiField")
                    && i.getArgument(0) == TextStoreEntityType.CUSTOM_REPORT_DATA_VALUES) {
                Runnable other = whileReading.getAndSet(null);
                if (other != null) {
                    other.run();
                }
            }
            return delegatesTo(textStore).answer(i);
        });
        values = valuesOver.apply(new ReportDataStorageService(interleaved, textStoreRepository, markRepository, dataSlots,
                objectMapper, 10_000));
        page(Map.of("branch", "B"));
        List<Object> others = new ArrayList<>();
        whileReading.set(() -> others.add(page(Map.of("branch", "C")).getRows().get(0)[0]));

        ReportDatasetPageDto asked = page(Map.of("branch", "B"));

        assertThat(others).containsExactly("ran 2");
        assertThat(asked.getRows().get(0)[0]).isEqualTo("ran 3");
        assertThat(ranSql.get(2)).contains("branch_cd = 'B'");
    }

    @Test
    void anEditedDataEndpointMakesTheSameValuesOfADraftRunAgain() throws Exception {
        String draftId = "draft-values01";
        String html = WorkspaceHtmlData.bindToDatasets(
                WorkspaceHtmlData.embed("<html><head></head></html>", Map.of("endpoint-a", Map.of("rows", List.of()))),
                Map.of("endpoint-a", 0));
        storage.saveDraftView(draftId, VIEWER, objectMapper.writeValueAsString(Map.of("template_source", html)));
        Instant created = Instant.parse("2026-12-01T00:00:00Z");
        Map<String, String> sent = Map.of("branch", "B");

        when(endpoints.load("endpoint-a", VIEWER)).thenReturn(Optional.of(endpoint(created, null)));
        values.draftPage(draftId, VIEWER, 0, 0, 10, sent);
        values.draftPage(draftId, VIEWER, 0, 0, 10, sent);
        assertThat(ranSql).hasSize(1);

        draftTemplate = "select name, qty from t where branch_cd = '{{branch}}'";
        when(endpoints.load("endpoint-a", VIEWER)).thenReturn(Optional.of(endpoint(created, created.plusSeconds(60))));
        ReportDatasetPageDto edited = values.draftPage(draftId, VIEWER, 0, 0, 10, sent);
        values.draftPage(draftId, VIEWER, 0, 0, 10, sent);

        assertThat(ranSql).hasSize(2);
        assertThat(ranSql.get(1)).isEqualTo("select name, qty from t where branch_cd = 'B'");
        assertThat(edited.getRows().get(0)[0]).isEqualTo("ran 2");
    }

    private static McpDataEndpointStore.Endpoint endpoint(Instant createdAt, Instant updatedAt) {
        return new McpDataEndpointStore.Endpoint("endpoint-a", VIEWER, "sales", null, 1L, 7L, createdAt, updatedAt);
    }

    private ReportDatasetPageDto page(Map<String, String> sent) {
        return values.reportPage(REPORT, VIEWER, 0, 0, 10, false, sent);
    }

    private static SqlResult rows(Object[] row) {
        List<Object[]> list = new ArrayList<>();
        list.add(row);
        return new SqlResult(COLUMNS, list);
    }
}
