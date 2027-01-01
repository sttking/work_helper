package com.daquv.quvi.service.report;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportDraftRepository;
import com.daquv.quvi.repository.ReportRowsMarkRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Map;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 보고서 실행 결과는 힙 한도를 넘어도 잘리지 않는다. 넘는 행은 저장소로 흘러 전부 남고,
 *          힙에는 앞부분만 든다. 스냅샷을 다시 쓰면 이전 행은 교체되고, 칸을 지우면 그 칸의 행도 정리가 거둔다.
 *          저장되지 못한 실행의 행은 묵기 전에는 거두지 않는다. 저장 없이 떠난 draft 는 유예 시간 뒤 행과 함께 사라진다.
 *          (2026-10-16 보고서 하나가 1,656만 행을 힙에 모아 두 배포가 멈춘 일의 재발 방지)
 *
 * Rule: CR-I24
 */
class ReportResultIsNotTruncatedTest extends BaseIntegrationTest {

    private static final int LIMIT = 3;
    private static final int GRACE_HOURS = 24;
    private static final Duration GRACE = Duration.ofHours(GRACE_HOURS);
    // grace 경계에서 이만큼 안쪽은 남고 바깥쪽은 거둔다. 행 칸 이름의 시각이 초 단위라 1초보다 넉넉히 둔다.
    private static final Duration MARGIN = Duration.ofMinutes(1);
    private static final Long REPORT_ID = 77_000L;
    private static final List<ColumnHeader> COLS = List.of(
            new ColumnHeader("k", ColumnType.VARCHAR), new ColumnHeader("v", ColumnType.INTEGER));

    @Autowired
    private TextStoreService textStoreService;
    @Autowired
    private TextStoreRepository textStoreRepository;
    @Autowired
    private ReportRowsMarkRepository markRepository;
    @Autowired
    private ReportDataSlots slots;
    @Autowired
    private ReportDraftRepository draftRepository;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private EntityManager entityManager;

    // 공유 bean 의 한도를 바꾸면 같은 컨텍스트의 다른 테스트가 영향을 받는다 — 이 테스트만의 인스턴스를 세운다.
    private ReportDataStorageService storage;
    private ReportRowsSweepScheduler sweeper;

    @BeforeEach
    void setUp() {
        storage = new ReportDataStorageService(textStoreService, textStoreRepository, markRepository, slots,
                objectMapper, LIMIT);
        sweeper = new ReportRowsSweepScheduler(storage, GRACE_HOURS);
    }

    @Test
    @DisplayName("한도를 넘는 결과는 전부 저장소에 남고 힙에는 앞부분만 든다")
    void overLimitResultIsKeptWholeOutsideTheHeap() {
        DatasetInfo ds = executed(10, "a");
        assertThat(ds.getRawData().rowCount()).isEqualTo(LIMIT);
        assertThat(ds.totalRows()).isEqualTo(10);

        storage.saveDatasets(REPORT_ID, List.of(ds));

        ReportDatasetPageDto page = storage.getDatasetPage(REPORT_ID, 0, 0, 100);
        assertThat(page.getTotalRows()).isEqualTo(10);
        assertThat(page.getRows()).extracting(r -> r[1]).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8, 9);
        assertThat(page.getColumns()).extracting(ColumnHeader::name).containsExactly("k", "v");

        DatasetInfo reread = storage.getAllDatasets(REPORT_ID).get(0);
        assertThat(reread.getRawData().rowCount()).isEqualTo(LIMIT);
        assertThat(reread.totalRows()).isEqualTo(10);
    }

    @Test
    @DisplayName("행 없는 요약은 전량 읽기와 같은 행 수·가릴 판정을 낸다 — 행이 따로 살아도 meta 의 총수다")
    void summariesAgreeWithTheFullReadWithoutReadingRows() {
        DatasetInfo ds = executed(10, "a");
        ds.setOperatorMask(Map.of());
        ds.setUserMask(Map.of(1, MaskFormat.FULL));
        storage.saveDatasets(REPORT_ID, List.of(ds));

        ReportDataStorageService.DatasetSummary summary = storage.getDatasetSummaries(REPORT_ID).get(0);

        DatasetInfo full = storage.getAllDatasets(REPORT_ID).get(0);
        assertThat(summary.rowCount()).isEqualTo(full.totalRows()).isEqualTo(10);
        assertThat(summary.userMask()).isEqualTo(full.getUserMask());
        assertThat(summary.operatorMask()).isEqualTo(full.getOperatorMask());
        assertThat(storage.getDatasetSummaries(REPORT_ID + 1)).isEmpty();
    }

    @Test
    @DisplayName("한도 아래 결과는 저장소 칸을 따로 만들지 않는다")
    void underLimitResultStaysInline() {
        DatasetInfo ds = executed(LIMIT, "a");
        assertThat(ds.getStoredRows()).isNull();

        storage.saveDatasets(REPORT_ID, List.of(ds));

        assertThat(rowsEntities()).isEmpty();
        assertThat(storage.getDatasetPage(REPORT_ID, 0, 0, 100).getRows()).hasSize(LIMIT);
    }

    @Test
    @DisplayName("다시 저장하면 이전 행은 교체되고, 다시 읽은 그대로 저장하면 행을 옮기지 않는다")
    void resaveReplacesPriorRowsAndKeepsCarriedOnes() {
        storage.saveDatasets(REPORT_ID, List.of(executed(10, "old")));
        List<String> first = rowsEntities();
        assertThat(first).hasSize(1);

        // 갱신이 실패한 dataset 은 이전 스냅샷을 다시 읽어 그대로 저장한다 — 같은 칸을 가리킨다.
        storage.saveDatasets(REPORT_ID, storage.getAllDatasets(REPORT_ID));
        assertThat(rowsEntities()).isEqualTo(first);

        storage.saveDatasets(REPORT_ID, List.of(executed(5, "new")));
        sweeper.sweep();
        assertThat(rowsEntities()).hasSize(1).doesNotContainAnyElementsOf(first);
        ReportDatasetPageDto page = storage.getDatasetPage(REPORT_ID, 0, 0, 100);
        assertThat(page.getRows()).hasSize(5).allSatisfy(r -> assertThat(r[0]).isEqualTo("new"));
    }

    @Test
    @DisplayName("칸 하나만 바꿔 쓰면 그 칸의 이전 행만 거두고 다른 칸의 행은 그대로 둔다")
    void slotSaveReplacesOnlyThatSlotsRows() {
        storage.saveDatasets(REPORT_ID, List.of(executed(10, "keep"), executed(10, "old")));
        String kept = storage.getDataset(REPORT_ID, 0).getStoredRows().ref();

        storage.saveDatasetSlots(REPORT_ID, Map.of(1, executed(5, "new")));
        sweeper.sweep();

        assertThat(storage.getDataset(REPORT_ID, 0).getStoredRows().ref()).isEqualTo(kept);
        assertThat(storage.getDatasetPage(REPORT_ID, 0, 0, 100).getRows())
                .hasSize(10).allSatisfy(r -> assertThat(r[0]).isEqualTo("keep"));
        assertThat(storage.getDatasetPage(REPORT_ID, 1, 0, 100).getRows())
                .hasSize(5).allSatisfy(r -> assertThat(r[0]).isEqualTo("new"));
        assertThat(rowsEntities()).hasSize(2).contains(kept);
    }

    @Test
    @DisplayName("옛 목록을 든 늦은 저장은 이미 버린 행 칸을 되살리지 못한다")
    void staleSaveCannotPointBackAtDroppedRows() {
        storage.saveDatasets(REPORT_ID, List.of(executed(10, "old")));
        List<DatasetInfo> stale = storage.getAllDatasets(REPORT_ID);
        storage.saveDatasets(REPORT_ID, List.of(executed(5, "new")));

        assertThatThrownBy(() -> storage.saveDatasets(REPORT_ID, stale)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("거두는 중인 칸의 행은 다른 칸으로 복사하거나 옮겨 가지 못한다")
    void droppedRowsCannotBeCopiedOrMoved() {
        String draftId = "draft-trunc02";
        storage.saveDatasetsByDraft(draftId, "u1", List.of(executed(7, "d")));
        List<DatasetInfo> fromDraft = storage.getAllDatasetsByDraft(draftId);
        storage.deleteByDraft(draftId);
        assertThatThrownBy(() -> storage.saveDatasets(REPORT_ID, fromDraft)).isInstanceOf(IllegalStateException.class);

        DatasetInfo discarded = executed(10, "x");
        storage.discardRows(discarded.getStoredRows().ref());
        assertThatThrownBy(() -> storage.saveDatasets(REPORT_ID, List.of(discarded)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("초안에서 보고서로 옮기면 행이 함께 가고 초안 쪽은 남지 않는다")
    void draftToReportCarriesTheRows() {
        String draftId = "draft-trunc01";
        storage.saveDatasetsByDraft(draftId, "u1", List.of(executed(7, "d")));

        // 저장이 draft 를 옮기는 걸음 그대로(ReportService#tryMigrateFromDraft) — 요청의 dataset 이 draft 의 행을 넘겨받는다.
        DatasetInfo fromRequest = new DatasetInfo();
        fromRequest.setLabel("d");
        fromRequest.adoptRows(storage.getAllDatasetsByDraft(draftId).get(0));
        storage.saveDatasets(REPORT_ID, List.of(fromRequest));
        storage.deleteByDraft(draftId);
        sweeper.sweep();

        assertThat(storage.getDatasetPage(REPORT_ID, 0, 0, 100).getRows()).hasSize(7);
        assertThat(storage.getAllDatasetsByDraft(draftId)).isEmpty();
        assertThat(rowsEntities()).allSatisfy(id -> assertThat(id).startsWith("R" + REPORT_ID + ":"));
    }

    @Test
    @DisplayName("보고서를 지우면 따로 사는 행도 지워지고, 버린 실행의 행은 남지 않는다")
    void deletingAndDiscardingLeaveNoRows() {
        storage.saveDatasets(REPORT_ID, List.of(executed(10, "a")));
        storage.deleteByReport(REPORT_ID);
        ReportRowSink discarded = feed(10, "x");
        discarded.discard();

        sweeper.sweep();

        assertThat(rowsEntities()).isEmpty();
        assertThat(marks()).isEmpty();
    }

    @Test
    @DisplayName("사용자를 지우면 그 사람 칸이 따로 둔 행도 정리가 거둔다")
    void deletingAViewerAccountLeavesNoRows() {
        storage.saveDatasetsForViewer(REPORT_ID, "viewer-1", "stamp", List.of(), List.of(executed(10, "v")));
        assertThat(rowsEntities()).hasSize(1);

        storage.purgeForUserDeletion("viewer-1");
        sweeper.sweep();

        assertThat(storage.getAllDatasetsForViewer(REPORT_ID, "viewer-1")).isEmpty();
        assertThat(rowsEntities()).isEmpty();
        assertThat(marks()).isEmpty();
    }

    @Test
    @DisplayName("공유를 내리면 모든 사람 칸이 따로 둔 행을 정리가 거두고, 행이 따로 없는 칸은 표지를 남기지 않는다")
    void deletingViewerSnapshotsOfAReportLeavesNoRows() {
        storage.saveDatasetsForViewer(REPORT_ID, "viewer-1", "stamp", List.of(),
                List.of(executed(10, "a"), executed(1, "b"), executed(10, "c")));
        storage.saveDatasetsForViewer(REPORT_ID, "viewer-2", "stamp", List.of(), List.of(executed(1, "d")));
        storage.saveDatasetsForViewer(REPORT_ID, "viewer-3", "stamp", List.of(), List.of(executed(10, "e")));
        storage.saveDatasetsForViewer(REPORT_ID + 1, "viewer-1", "stamp", List.of(), List.of(executed(10, "f")));
        assertThat(rowsEntities()).hasSize(4);

        storage.deleteViewerSnapshots(REPORT_ID);

        assertThat(marks()).hasSize(3);
        sweeper.sweep();
        assertThat(storage.getAllDatasetsForViewer(REPORT_ID, "viewer-1")).isEmpty();
        assertThat(rowsEntities()).hasSize(1).allMatch(id -> id.contains((REPORT_ID + 1) + ":"));
        assertThat(storage.getAllDatasetsForViewer(REPORT_ID + 1, "viewer-1")).hasSize(1);
    }

    @Test
    @DisplayName("실행 중인 칸은 연 지 유예 시간이 지나기 전에는 거두지 않고, 지나면 거둔다")
    void openRowsAreSweptOnlyWhenStale() {
        Instant before = Instant.now();
        feed(10, "inflight");
        Instant after = Instant.now();

        sweeperAt(before.plus(GRACE).minus(MARGIN)).sweep();
        assertThat(rowsEntities()).hasSize(1);

        sweeperAt(after.plus(GRACE).plus(MARGIN)).sweep();
        assertThat(rowsEntities()).isEmpty();
        assertThat(marks()).isEmpty();
    }

    @Test
    @DisplayName("저장 없이 떠난 draft 는 유예 시간 뒤 행 칸과 함께 거두고, 최근에 쓴 draft 는 남긴다")
    void abandonedDraftLapsesWithItsRows() {
        storage.saveDatasetsByDraft("draft-lapse01", "u1", List.of(executed(7, "old")));
        storage.saveDatasetsByDraft("draft-lapse02", "u1", List.of(executed(7, "fresh")));
        // 같은 순간에 쓴 둘 사이에는 경계를 놓을 수 없다 — 둘째를 첫째보다 두 MARGIN 뒤에 쓴 것으로 한다.
        Instant written = storage.draftWrittenAt("draft-lapse01");
        draftRepository.touch("draft-lapse02", "u1",
                LocalDateTime.ofInstant(written.plus(MARGIN.multipliedBy(2)), ZoneOffset.UTC));

        ReportRowsSweepScheduler between = sweeperAt(written.plus(GRACE).plus(MARGIN));
        between.sweep();
        between.sweep();

        assertThat(storage.getAllDatasetsByDraft("draft-lapse01")).isEmpty();
        assertThat(storage.getAllDatasetsByDraft("draft-lapse02")).hasSize(1);
        assertThat(rowsEntities()).hasSize(1).allSatisfy(id -> assertThat(id).startsWith("Ddraft-lapse02:"));
    }

    // 조각 느림·시간 상한은 끈다 — 이 테스트가 보는 것은 유예 경계이고, 붐빈 build 에서 조각이 우연히 느려져 결과가 갈리지 않게.
    private ReportRowsSweepScheduler sweeperAt(Instant now) {
        return new ReportRowsSweepScheduler(storage, GRACE_HOURS, Long.MAX_VALUE, Duration.ofDays(1),
                System::nanoTime, Clock.fixed(now, ZoneOffset.UTC));
    }

    private DatasetInfo executed(int rows, String key) {
        ReportRowSink sink = feed(rows, key);
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel(key);
        ds.setRows(sink.head(COLS), sink.stored());
        return ds;
    }

    // 실행이 흘리는 모양 그대로 — 헤더 한 번, batch 여럿.
    private ReportRowSink feed(int rows, String key) {
        ReportRowSink sink = new ReportRowSink(storage);
        sink.onHeader(COLS);
        List<Object[]> batch = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            batch.add(new Object[]{key, i});
            if (batch.size() == 2) {
                sink.onBatch(batch);
                batch = new ArrayList<>();
            }
        }
        sink.onBatch(batch);
        return sink;
    }

    // 거르지 않는다 — 표시가 다시 행 칸 옆(text_store)에 쓰이면 행 칸이 남지 않았다는 단언이 깨져 드러난다.
    private List<String> rowsEntities() {
        return textStoreService.listEntityIdsByPrefix(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS, "");
    }

    private List<String> marks() {
        return entityManager.createQuery("SELECT m.rowsRef FROM ReportRowsMark m", String.class).getResultList();
    }
}
