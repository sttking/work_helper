package com.daquv.quvi.service.report;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — `ReportDataStorageService` ↔ real H2 + `quvi_text_store` JPA
 *          contract (dataset 영속화 + namespace 분리).
 *          잠그는 invariant:
 *            (1) Field name scheme: `ds:<idx>:meta` + `ds:<idx>:cols` + `ds:<idx>:row:<rowIdx>`.
 *                textStore 의 vendor-neutral chunking 위에 dataset namespace 를 얹는다.
 *            (2) overwrite semantic: 같은 reportId 에 두 번째 saveDatasets 호출은 *기존
 *                rows 까지 모두 교체* (`row:3` 같은 stale 잔류 방지)
 *            (3) numeric ordering — row 는 `row:0..row:N` *숫자* 순서로 페치 (sort by string
 *                이면 `row:10` 이 `row:2` 보다 앞에 옴).
 *            (4) size cap — 상한을 넘는 요청 size 는 상한으로 clamp (OOM + payload 보호)
 *            (5) 미존재 dataset → empty result + totalRows=0 (404 대신 empty page)
 *            (6) `deleteByReport` 가 모든 CUSTOM_REPORT_DATA row 삭제
 *            (7) datasets list 안 null slot 은 skip — idx 만 비워둠
 *            (8) <b>durable store 포맷 version tolerant read</b> — 신 포맷(positional {@code [...]} +
 *                {@code ds:N:cols} 헤더)과 배포 이전 구 포맷(row-object {@code {...}}, 헤더 슬롯 없음)을
 *                모두 읽어낸다.
 *            (9) 행·열을 직렬화하지 못하면 빈 칸으로 대신 저장하지 않고 저장이 실패한다 — 앞 스냅샷이 그대로 남고,
 *                열어 둔 행 칸에는 그 batch 의 행이 하나도 들지 않는다.
 *           (10) 칸 하나만 바꿔 쓰는 저장은 그 칸의 이전 행을 남기지 않고, 다른 칸(접두가 겹치는 idx 포함)은 건드리지 않는다.
 *                앞 실행의 고지는 전량 재기입처럼 걷힌다.
 *
 *          캐리어 이행: {@link DatasetInfo#getRawData()} 는 {@link SqlResult}, page 응답은
 *          {@code columns}(헤더) + {@code rows}(positional {@code Object[]}). page 값 조회는 컬럼명으로
 *          인덱스를 해석한다({@link #cell}).
 *
 * Rule: CR-I10
 */
class ReportDataStorageServiceIntegrationTest extends BaseIntegrationTest {

    private static final String ENTITY_TYPE = TextStoreEntityType.CUSTOM_REPORT_DATA.code();

    private static final List<ColumnHeader> KV_COLS = List.of(
            new ColumnHeader("k", ColumnType.VARCHAR),
            new ColumnHeader("v", ColumnType.INTEGER));

    @Autowired
    private ReportDataStorageService storage;

    @Autowired
    private TextStoreRepository textStoreRepository;

    @Autowired
    private TextStoreService textStoreService;

    @Autowired
    private ReportRepository reportRepository;

    private static final Long REPORT_ID = 42_000L;

    @BeforeEach
    void cleanSlate() {
        textStoreRepository.deleteByEntityTypeAndEntityId(ENTITY_TYPE, String.valueOf(REPORT_ID));
    }

    @Test
    @DisplayName("saveDatasets persists per-dataset meta + each row as ds:N:row:M fields")
    void saveDatasets_writesMetaAndRows() {
        DatasetInfo ds0 = newDataset("first", List.<Object[]>of(row("a", 1), row("a", 2)));
        DatasetInfo ds1 = newDataset("second", List.<Object[]>of(row("b", 10)));

        storage.saveDatasets(REPORT_ID, List.of(ds0, ds1));

        Map<String, String> stored = textStoreService.readBatchMultiField(
                        TextStoreEntityType.CUSTOM_REPORT_DATA, List.of(String.valueOf(REPORT_ID)),
                        List.of("ds:0:meta", "ds:0:row:0", "ds:0:row:1", "ds:1:meta", "ds:1:row:0"))
                .getOrDefault(String.valueOf(REPORT_ID), Map.of());
        assertThat(stored).containsKeys("ds:0:meta", "ds:0:row:0", "ds:0:row:1", "ds:1:meta", "ds:1:row:0");
    }

    @Test
    @DisplayName("saveDatasets second invocation overwrites prior rows")
    void saveDatasets_overwritesOnSecondCall() {
        storage.saveDatasets(REPORT_ID, List.of(
                newDataset("first", List.<Object[]>of(row("x", 1), row("x", 2), row("x", 3)))));
        storage.saveDatasets(REPORT_ID, List.of(
                newDataset("first", List.<Object[]>of(row("y", 100)))));

        ReportDatasetPageDto page = storage.getDatasetPage(REPORT_ID, 0, 0, 100);
        assertThat(page.getRows()).hasSize(1);
        assertThat(cell(page, 0, "k")).isEqualTo("y");
        assertThat(page.getTotalRows()).isEqualTo(1);
    }

    @Test
    @DisplayName("getDatasetPage returns rows in numeric (row:0..row:N) order with a size cap")
    void getDatasetPage_numericOrderingAndSizeCap() {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 15; i++) rows.add(row("idx", i));
        storage.saveDatasets(REPORT_ID, List.of(newDataset("ord", rows)));

        ReportDatasetPageDto pageFirst = storage.getDatasetPage(REPORT_ID, 0, 0, 10);
        assertThat(pageFirst.getRows()).hasSize(10);
        // numeric ordering: row:0..row:9 — "v" 값이 0..9 순서
        for (int i = 0; i < 10; i++) {
            assertThat(((Number) cell(pageFirst, i, "v")).intValue()).isEqualTo(i);
        }

        ReportDatasetPageDto pageSecond = storage.getDatasetPage(REPORT_ID, 0, 1, 10);
        assertThat(pageSecond.getRows()).hasSize(5);
        for (int i = 0; i < 5; i++) {
            assertThat(((Number) cell(pageSecond, i, "v")).intValue()).isEqualTo(10 + i);
        }

        // size cap — 상한을 넘는 요청은 상한으로 깎인다
        ReportDatasetPageDto huge = storage.getDatasetPage(
                REPORT_ID, 0, 0, ReportDataStorageService.MAX_PAGE_SIZE + 1);
        assertThat(huge.getSize()).isEqualTo(ReportDataStorageService.MAX_PAGE_SIZE);
    }

    @Test
    @DisplayName("getDatasetPage past the last row returns an empty page")
    void getDatasetPage_pastTheEndIsEmpty() {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 15; i++) rows.add(row("idx", i));
        storage.saveDatasets(REPORT_ID, List.of(newDataset("ord", rows)));

        ReportDatasetPageDto page = storage.getDatasetPage(REPORT_ID, 0, 2, 10);

        assertThat(page.getRows()).isEmpty();
        assertThat(page.getTotalRows()).isEqualTo(15);
    }

    @Test
    @DisplayName("getDatasetPage on missing dataset returns empty result with rowCount=0")
    void getDatasetPage_missingIdx() {
        storage.saveDatasets(REPORT_ID, List.of(newDataset("only", List.<Object[]>of(row("a", 1)))));

        ReportDatasetPageDto missing = storage.getDatasetPage(REPORT_ID, 5, 0, 100);
        assertThat(missing.getRows()).isEmpty();
        assertThat(missing.getTotalRows()).isEqualTo(0);
    }

    @Test
    @DisplayName("deleteByReport removes all CUSTOM_REPORT_DATA rows for the report")
    void deleteByReport_clearsAll() {
        storage.saveDatasets(REPORT_ID, List.of(newDataset("a", List.<Object[]>of(row("x", 1), row("x", 2)))));
        storage.deleteByReport(REPORT_ID);

        ReportDatasetPageDto page = storage.getDatasetPage(REPORT_ID, 0, 0, 100);
        assertThat(page.getRows()).isEmpty();
        assertThat(page.getTotalRows()).isEqualTo(0);
    }

    @Test
    @DisplayName("saveDatasets handles null slot in middle of list (skips that idx)")
    void saveDatasets_nullSlotSkipped() {
        DatasetInfo ds0 = newDataset("first", List.<Object[]>of(row("a", 1)));
        DatasetInfo ds2 = newDataset("third", List.<Object[]>of(row("c", 3)));
        List<DatasetInfo> datasets = new ArrayList<>();
        datasets.add(ds0);
        datasets.add(null);
        datasets.add(ds2);

        storage.saveDatasets(REPORT_ID, datasets);

        ReportDatasetPageDto page0 = storage.getDatasetPage(REPORT_ID, 0, 0, 100);
        ReportDatasetPageDto page1 = storage.getDatasetPage(REPORT_ID, 1, 0, 100);
        ReportDatasetPageDto page2 = storage.getDatasetPage(REPORT_ID, 2, 0, 100);
        assertThat(page0.getRows()).hasSize(1);
        assertThat(page1.getRows()).isEmpty();
        assertThat(page2.getRows()).hasSize(1);
    }

    @Test
    @DisplayName("saveDatasetSlots 는 준 칸만 바꿔 쓰고 다른 칸의 행은 그대로 둔다")
    void saveDatasetSlots_replacesOnlyTheGivenSlot() {
        // 스냅샷 시각은 보고서 행에 적힌다 — 행이 있는 보고서여야 한다.
        Long reportId = reportRepository.save(
                Report.builder().userId("user1").universeId(1L).title("r").build()).getReportId();
        List<DatasetInfo> datasets = new ArrayList<>();
        for (int i = 0; i <= 10; i++) {
            datasets.add(i == 1 || i == 10 ? null : newDataset("ds" + i, List.<Object[]>of(row("k" + i, i))));
        }
        datasets.set(1, newDataset("old", List.<Object[]>of(row("x", 1), row("x", 2), row("x", 3))));
        datasets.set(10, newDataset("ten", List.<Object[]>of(row("t", 10), row("t", 11))));
        storage.saveDatasets(reportId, datasets);
        storage.saveOwnerNotices(reportId, List.of("앞 실행의 고지"));

        storage.saveDatasetSlots(reportId, Map.of(1, newDataset("new", List.<Object[]>of(row("y", 100)))));

        ReportDatasetPageDto page1 = storage.getDatasetPage(reportId, 1, 0, 100);
        assertThat(page1.getRows()).hasSize(1);
        assertThat(page1.getTotalRows()).isEqualTo(1);
        assertThat(cell(page1, 0, "k")).isEqualTo("y");
        ReportDatasetPageDto page10 = storage.getDatasetPage(reportId, 10, 0, 100);
        assertThat(page10.getRows()).hasSize(2);
        assertThat(cell(page10, 0, "k")).isEqualTo("t");
        assertThat(cell(storage.getDatasetPage(reportId, 0, 0, 100), 0, "k")).isEqualTo("k0");
        assertThat(storage.presentDatasetIndices(reportId)).hasSize(11);
        assertThat(storage.readOwnerNotices(reportId)).isEmpty();
        assertThat(storage.snapshotWrittenAt(reportId)).isNotNull();
    }

    @Test
    @DisplayName("저장된 idx 를 찾는 스캔은 ds:N:meta 이름만 받고 행 이름은 받지 않는다")
    void presentDatasetIndices_readsMetaNamesOnly() {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 12; i++) rows.add(row("r", i));
        List<DatasetInfo> datasets = new ArrayList<>();
        datasets.add(newDataset("first", rows));
        datasets.add(null);
        datasets.add(newDataset("third", List.<Object[]>of(row("c", 3))));
        storage.saveDatasets(REPORT_ID, datasets);

        assertThat(textStoreRepository.findFieldNamesWithPrefixAndSuffix(
                ENTITY_TYPE, String.valueOf(REPORT_ID), "ds:", ":meta"))
                .containsExactlyInAnyOrder("ds:0:meta", "ds:2:meta");
        assertThat(storage.presentDatasetIndices(REPORT_ID)).containsExactlyInAnyOrder(0, 2);
    }

    @Test
    @DisplayName("초안의 문서만 둔 draft 도 소유자·쓰기 시각을 가져 소유 확인과 정리가 행 있는 draft 와 같다")
    void draftView_roundTripsAndIsSweptLikeRows() {
        String draftId = "draft-view-it";
        String view = "{\"html_css\":\"" + "x".repeat(50_000) + "\"}";
        storage.saveDraftView(draftId, "u1", view);

        assertThat(storage.readDraftView(draftId)).isEqualTo(view);
        assertThat(storage.readDraftOwner(draftId)).isEqualTo("u1");
        assertThat(storage.draftsToSweep(Instant.now().plusSeconds(60), 100)).contains(draftId);

        storage.deleteByDraft(draftId);
        assertThat(storage.readDraftView(draftId)).isNull();
    }

    /**
     * Purpose: invariant — 저장 포맷 version tolerant read. 배포 이전에 저장된 <b>구 포맷</b>(행이
     * row-object {@code {...}} JSON, {@code ds:N:cols} 헤더 슬롯 없음)을 헤더 슬롯 없이도 읽어내야 한다
     * — 첫 구-행 keySet 에서 컬럼 순서를 유도하고 positional page 로 접는다(타입 OTHER). 라이브 경로의
     * 라이브 경로의 금지 패턴이 아니라 이미 영속된 바이트의 하위호환 읽기다.
     */
    @Test
    @DisplayName("legacy {..} row-object 포맷(헤더 슬롯 없음)도 positional page 로 tolerant read")
    void getDatasetPage_legacyObjectRows_toleratedWithoutColsSlot() {
        // ds:0:cols 슬롯 없이 구 포맷 행(row-object)을 직접 적재 — 배포 이전 저장분 재현.
        Map<String, String> legacy = new LinkedHashMap<>();
        legacy.put("ds:0:meta", "{\"idx\":0,\"label\":\"legacy\",\"rowCount\":2}");
        legacy.put("ds:0:row:0", "{\"k\":\"a\",\"v\":1}");
        legacy.put("ds:0:row:1", "{\"k\":\"b\",\"v\":2}");
        textStoreService.insertBatchFields(
                TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(REPORT_ID), legacy);

        ReportDatasetPageDto page = storage.getDatasetPage(REPORT_ID, 0, 0, 100);

        // 헤더는 첫 구-행 keySet 에서 유도(k, v), 값은 positional 로 접힌다.
        assertThat(page.getColumns()).extracting(ColumnHeader::name).containsExactly("k", "v");
        assertThat(page.getRows()).hasSize(2);
        assertThat(cell(page, 0, "k")).isEqualTo("a");
        assertThat(((Number) cell(page, 0, "v")).intValue()).isEqualTo(1);
        assertThat(cell(page, 1, "k")).isEqualTo("b");
        assertThat(page.getTotalRows()).isEqualTo(2);
    }

    @Test
    @DisplayName("직렬화할 수 없는 행은 빈 칸으로 저장되지 않고 저장 실패로 올라 앞 스냅샷을 남긴다")
    void unserializableRowFailsTheSaveInsteadOfStoringAnEmptyRow() {
        storage.saveDatasets(REPORT_ID, List.of(newDataset("before", List.<Object[]>of(row("a", 1)))));
        List<Object[]> rows = List.of(row("b", 2), new Object[]{"c", new Unserializable()});

        assertThatThrownBy(() -> storage.saveDatasets(REPORT_ID, List.of(newDataset("after", rows))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ds:0:row:1");
        ReportDatasetPageDto page = storage.getDatasetPage(REPORT_ID, 0, 0, 100);
        assertThat(page.getTotalRows()).isEqualTo(1);
        assertThat(cell(page, 0, "k")).isEqualTo("a");

        String ref = storage.openRows();
        assertThatThrownBy(() -> storage.appendRows(ref, 0, rows))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("row:1");
        assertThat(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS, ref, "row:0")).isNull();
    }

    private static final class Unserializable {
        public String getValue() {
            throw new UnsupportedOperationException("not serializable");
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private DatasetInfo newDataset(String label, List<Object[]> rows) {
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel(label);
        ds.setRows(new SqlResult(KV_COLS, rows), null);
        ds.setColumnMetadata("[]");
        return ds;
    }

    /** positional 행 — 컬럼 [k(VARCHAR), v(INTEGER)] 에 대응하는 값 배열. */
    private static Object[] row(String k, int v) {
        return new Object[]{k, v};
    }

    /** page 의 (rowIdx, 컬럼명) 셀 값 — 컬럼명을 헤더에서 인덱스로 해석(case-insensitive). */
    private static Object cell(ReportDatasetPageDto page, int rowIdx, String colName) {
        List<ColumnHeader> cols = page.getColumns();
        int idx = -1;
        for (int i = 0; i < cols.size(); i++) {
            if (colName.equalsIgnoreCase(cols.get(i).name())) {
                idx = i;
                break;
            }
        }
        Object[] r = page.getRows().get(rowIdx);
        return (idx >= 0 && idx < r.length) ? r[idx] : null;
    }
}
