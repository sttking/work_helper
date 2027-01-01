package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.report.ReportDataStorageService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: refactor-safety — 보고서 datasetsJson 백필이 무엇을 쓰고 무엇을 그대로 두는가. dry-run 은 아무것도 쓰지 않고,
 * dataApi 가 둘 이상인 보고서는 수동 검토로 남기며, 이미 채워진 datasetsJson 은 덮어쓰지 않는다. 꺼져 있으면 아무 일도 없다.
 */
class ReportDatasetsJsonBackfillTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Map<String, String> store = new HashMap<>();
    private final List<Report> reports = new ArrayList<>();
    private final Map<Long, List<DatasetInfo>> storedDatasets = new HashMap<>();

    private ReportRepository reportRepository;
    private ReportDataStorageService dataStorageService;
    private TextStoreService textStoreService;

    @BeforeEach
    void setUp() {
        reportRepository = mock(ReportRepository.class);
        when(reportRepository.findAll()).thenReturn(reports);

        dataStorageService = mock(ReportDataStorageService.class);
        when(dataStorageService.getAllDatasets(anyLong()))
                .thenAnswer(inv -> storedDatasets.getOrDefault(inv.<Long>getArgument(0), List.of()));

        // text_store 를 맵 하나로 대신한다 — 결과는 맵의 상태로 본다.
        textStoreService = mock(TextStoreService.class);
        when(textStoreService.read(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(inv -> store.get(key(inv.getArgument(1), inv.getArgument(2))));
        doAnswer(inv -> store.put(key(inv.getArgument(1), inv.getArgument(2)), inv.getArgument(3)))
                .when(textStoreService).write(any(TextStoreEntityType.class), anyString(), anyString(), anyString());
    }

    @Test
    void disabledRunnerWritesNothing() {
        report(1L, null);
        store.put(key("1", "sqlQuery"), "SELECT 1");

        backfill(false, false).run(null);

        assertThat(store).doesNotContainKey(key("1", "datasetsJson"));
    }

    @Test
    void dryRunLeavesDatasetsJsonUnwritten() {
        report(1L, 7L);
        store.put(key("1", "sqlQuery"), "SELECT 1");
        store.put(key("1", "userQuestion"), "매출 합계");

        backfill(true, true).run(null);

        assertThat(store).doesNotContainKey(key("1", "datasetsJson"));
    }

    @Test
    void flatSingleDataApiBecomesOneElementDatasetsJson() throws Exception {
        report(1L, 7L);
        store.put(key("1", "sqlQuery"), "SELECT 1");
        store.put(key("1", "userQuestion"), "매출 합계");

        backfill(true, false).run(null);

        List<DatasetInfo> written = datasetsJson("1");
        assertThat(written).hasSize(1);
        assertThat(written.get(0).getSqlQuery()).isEqualTo("SELECT 1");
        assertThat(written.get(0).getUserQuestion()).isEqualTo("매출 합계");
        assertThat(written.get(0).getBookmarkId()).isEqualTo(7L);
    }

    @Test
    void reportWithTwoDataApisIsLeftForManualReview() {
        report(1L, null);
        store.put(key("1", "sqlQuery"), "SELECT 1");
        storedDatasets.put(1L, List.of(dataset("a"), dataset("b")));

        backfill(true, false).run(null);

        assertThat(store).doesNotContainKey(key("1", "datasetsJson"));
    }

    @Test
    void existingDatasetsJsonIsNotOverwritten() {
        report(1L, 7L);
        store.put(key("1", "sqlQuery"), "SELECT 1");
        String existing = "[{\"label\":\"kept\",\"sqlQuery\":\"SELECT 2\"}]";
        store.put(key("1", "datasetsJson"), existing);

        backfill(true, false).run(null);

        assertThat(store.get(key("1", "datasetsJson"))).isEqualTo(existing);
    }

    private ReportDatasetsJsonBackfill backfill(boolean enabled, boolean dryRun) {
        return new ReportDatasetsJsonBackfill(reportRepository, dataStorageService, textStoreService, MAPPER,
                enabled, dryRun);
    }

    private void report(Long reportId, Long bookmarkId) {
        Report report = mock(Report.class);
        when(report.getReportId()).thenReturn(reportId);
        when(report.getBookmarkId()).thenReturn(bookmarkId);
        reports.add(report);
    }

    private static DatasetInfo dataset(String label) {
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel(label);
        return ds;
    }

    private List<DatasetInfo> datasetsJson(String reportId) throws Exception {
        String json = store.get(key(reportId, "datasetsJson"));
        assertThat(json).isNotNull();
        return MAPPER.readValue(json, new TypeReference<>() {});
    }

    private static String key(String entityId, String field) {
        return entityId + "/" + field;
    }
}
