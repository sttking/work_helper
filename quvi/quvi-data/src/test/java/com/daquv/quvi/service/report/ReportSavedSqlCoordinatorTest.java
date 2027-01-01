package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveRequest;
import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveResponse;
import com.daquv.quvi.dto.savedsql.SavedSqlDetailResponse;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.savedsql.FormatFieldResolver;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.federation.federationsql.SequenceComposer;
import com.daquv.quvi.service.mcp.server.McpDataEndpointService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.ObjectProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — `coordinateForUpdate` self-heal (#441 dataset corruption).
 *          chip 의 `bookmarkId` 가 reference 하는 SavedSql 의 `originalSql / originalQuestion`
 *          이 chip 자신의 `sqlQuery / userQuestion` 과 어긋난 경우 (storage 동기화 race 또는
 *          이전 버그로 인한 dangling reference) — 보수적으로 reset 하고 Saved SQL 을 다시 만든다. 6 분기 모두 잠금:
 *            (1) 일치 → 다시 만들지 않음 (효율)
 *            (2) SQL mismatch (#441) → reset + 다시 만듦
 *            (3) userQuestion mismatch → reset (보조 신호)
 *            (4) bookmark 조회 실패 (orphan reference) → 보수적 reset
 *            (5) bookmarkId null → 새로 만듦 (`getBookmark` 호출 안 함 — orphan 검증 불가)
 *            (6) partial: chip 4개 중 일치 1 / mismatch 2 / fresh 1 → 일치는 skip, 나머지 3은
 *                다시 만듦 (save 3회)
 *          self-heal 깨지면 한 번 corrupt 된 report 가 refresh 마다 같은 잘못된 데이터 반환.
 */
@ExtendWith(MockitoExtension.class)
public class ReportSavedSqlCoordinatorTest {

    @Mock private SavedSqlBindingService savedSqlBindingService;
    @Mock private ReportDatasetSource reportDatasetSource;
    @Mock private FormatFieldResolver formatFieldResolver;
    @Mock private ObjectProvider<McpDataEndpointService> dataEndpoints;

    private ReportSavedSqlCoordinator coordinator;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        coordinator = new ReportSavedSqlCoordinator(savedSqlBindingService, reportDatasetSource, formatFieldResolver,
                objectMapper, dataEndpoints, mock(SequenceComposer.class), mock(Nl2sqlResultStorageService.class));
    }

    // ===== coordinateForUpdate — #173 self-heal =====

    @Test
    @DisplayName("update: bookmark.originalSql ↔ chip.sqlQuery 일치 + originalQuestion 일치 → skip")
    void coordinateForUpdate_consistent_skipsRecreating() {
        DatasetInfo ds = new DatasetInfo();
        ds.setBookmarkId(225L);
        ds.setSqlQuery("SELECT * FROM t WHERE type='원료'");
        ds.setUserQuestion("원료 입고량을 보여줘");

        when(savedSqlBindingService.getBookmark(225L, "u1")).thenReturn(detailResp(225L,
                "SELECT * FROM t WHERE type='원료'", "원료 입고량을 보여줘"));

        coordinator.coordinateForUpdate(List.of(ds), "u1")
                .toCompletableFuture().join();

        assertThat(ds.getBookmarkId()).isEqualTo(225L);
        verify(savedSqlBindingService, never()).save(any(), anyString());
    }

    @Test
    @DisplayName("update: bookmark.originalSql ↔ chip.sqlQuery mismatch (#441 corruption) → reset + 다시 만듦")
    void coordinateForUpdate_sqlMismatch_resetsAndRecreates() {
        // #441 시나리오: chip[3]은 '원료' SQL이지만 bookmarkId 225는 '제품' SQL을 가짐
        DatasetInfo ds = new DatasetInfo();
        ds.setBookmarkId(225L);
        ds.setSqlQuery("SELECT * FROM t WHERE type='원료'");
        ds.setUserQuestion("원료 입고량");

        when(savedSqlBindingService.getBookmark(225L, "u1")).thenReturn(detailResp(225L,
                "SELECT * FROM t WHERE type='제품'", "제품 입고량"));

        stubSave(999L);

        coordinator.coordinateForUpdate(new ArrayList<>(List.of(ds)), "u1")
                .toCompletableFuture().join();

        // mismatch 검출 → bookmarkId reset → 새 bookmark 발급
        assertThat(ds.getBookmarkId()).isEqualTo(999L);
        verify(savedSqlBindingService, times(1)).save(any(), eq("u1"));
    }

    @Test
    @DisplayName("update: sqlQuery는 같지만 userQuestion이 어긋난 경우도 reset (보조 검증)")
    void coordinateForUpdate_userQuestionMismatch_resets() {
        DatasetInfo ds = new DatasetInfo();
        ds.setBookmarkId(225L);
        ds.setSqlQuery("SELECT 1");
        ds.setUserQuestion("질문 A");

        when(savedSqlBindingService.getBookmark(225L, "u1")).thenReturn(detailResp(225L,
                "SELECT 1", "질문 B"));

        stubSave(888L);

        coordinator.coordinateForUpdate(new ArrayList<>(List.of(ds)), "u1")
                .toCompletableFuture().join();

        assertThat(ds.getBookmarkId()).isEqualTo(888L);
    }

    @Test
    @DisplayName("update: bookmark 조회 실패(orphan) → 보수적으로 reset")
    void coordinateForUpdate_bookmarkLookupFails_resets() {
        DatasetInfo ds = new DatasetInfo();
        ds.setBookmarkId(404L);
        ds.setSqlQuery("SELECT 1");
        ds.setUserQuestion("q");

        when(savedSqlBindingService.getBookmark(404L, "u1"))
                .thenThrow(new BusinessException(ExceptionMessage.NOT_FOUND));

        stubSave(777L);

        coordinator.coordinateForUpdate(new ArrayList<>(List.of(ds)), "u1")
                .toCompletableFuture().join();

        assertThat(ds.getBookmarkId()).isEqualTo(777L);
    }

    @Test
    @DisplayName("update: bookmarkId 없는 dataset 은 새로 만듦")
    void coordinateForUpdate_nullBookmarkId_createsFresh() {
        DatasetInfo ds = new DatasetInfo();
        ds.setBookmarkId(null);
        ds.setSqlQuery("SELECT 2");
        ds.setUserQuestion("q2");

        stubSave(555L);

        coordinator.coordinateForUpdate(new ArrayList<>(List.of(ds)), "u1")
                .toCompletableFuture().join();

        assertThat(ds.getBookmarkId()).isEqualTo(555L);
        // getBookmark는 호출되지 않아야 함 (bookmarkId가 없으니 검증할 게 없음)
        verify(savedSqlBindingService, never()).getBookmark(anyLong(), anyString());
    }

    @Test
    @DisplayName("update: chip 4개 중 2개가 mismatch — 그 2개만 다시 만듦, 나머지는 skip")
    void coordinateForUpdate_partialMismatch_recreatesOnlyAffected() {
        DatasetInfo good = new DatasetInfo();
        good.setBookmarkId(100L);
        good.setSqlQuery("SELECT good");
        good.setUserQuestion("정상 질문");

        DatasetInfo corrupted1 = new DatasetInfo();
        corrupted1.setBookmarkId(225L);
        corrupted1.setSqlQuery("SELECT raw");
        corrupted1.setUserQuestion("원료");

        DatasetInfo corrupted2 = new DatasetInfo();
        corrupted2.setBookmarkId(226L);
        corrupted2.setSqlQuery("SELECT product");
        corrupted2.setUserQuestion("제품");

        DatasetInfo fresh = new DatasetInfo();
        fresh.setBookmarkId(null);
        fresh.setSqlQuery("SELECT new");
        fresh.setUserQuestion("새 dataset");

        when(savedSqlBindingService.getBookmark(100L, "u1"))
                .thenReturn(detailResp(100L, "SELECT good", "정상 질문"));
        when(savedSqlBindingService.getBookmark(225L, "u1"))
                .thenReturn(detailResp(225L, "SELECT product", "제품"));  // mismatch
        when(savedSqlBindingService.getBookmark(226L, "u1"))
                .thenReturn(detailResp(226L, "SELECT raw", "원료"));     // mismatch

        stubSave(900L);  // 단순화: 모두 같은 bookmarkId 반환

        coordinator.coordinateForUpdate(
                        new ArrayList<>(List.of(good, corrupted1, corrupted2, fresh)),
                        "u1")
                .toCompletableFuture().join();

        assertThat(good.getBookmarkId()).isEqualTo(100L);          // skip
        assertThat(corrupted1.getBookmarkId()).isEqualTo(900L);    // reset → 다시 만듦
        assertThat(corrupted2.getBookmarkId()).isEqualTo(900L);    // reset → 다시 만듦
        assertThat(fresh.getBookmarkId()).isEqualTo(900L);         // 새로 만듦
        // save가 3회 호출됨 (corrupted1, corrupted2, fresh)
        verify(savedSqlBindingService, times(3)).save(any(), eq("u1"));
    }

    @Test
    @DisplayName("save: 뒤 데이터셋에서 실패하면 앞에서 만든 Saved SQL 을 지우고 실패를 그대로 돌려준다")
    void coordinateForSave_laterDatasetFails_discardsEarlierOnes() {
        DatasetInfo first = new DatasetInfo();
        first.setSqlQuery("SELECT 1");
        DatasetInfo second = new DatasetInfo();
        second.setSqlQuery("SELECT 2");
        when(savedSqlBindingService.save(any(SavedSqlBindingSaveRequest.class), anyString()))
                .thenReturn(new SavedSqlBindingSaveResponse(11L, "SELECT 1", null))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT));

        assertThatThrownBy(() -> coordinator.coordinateForSave(List.of(first, second), "u1").join())
                .hasRootCauseInstanceOf(BusinessException.class);

        verify(savedSqlBindingService).deleteInternal(11L, "u1", null);
    }

    @Test
    @DisplayName("save: 성공하면 만든 id 를 trail 에 담아 주고 아무것도 지우지 않는다")
    void coordinateForSave_success_reportsCreatedIds() {
        DatasetInfo ds = new DatasetInfo();
        ds.setSqlQuery("SELECT 1");
        stubSave(11L);

        ReportSavedSqlCoordinator.Trail trail = coordinator.coordinateForSave(List.of(ds), "u1").join();

        assertThat(trail.created()).containsExactly(11L);
        verify(savedSqlBindingService, never()).deleteInternal(any(), anyString(), any());
    }

    @Test
    @DisplayName("update: self-heal 이 chip 에서 떼어 낸 옛 id 는 trail 의 abandoned 로 돌려주되 지우지는 않는다")
    void coordinateForUpdate_selfHeal_reportsAbandonedWithoutDeleting() {
        DatasetInfo ds = new DatasetInfo();
        ds.setBookmarkId(225L);
        ds.setSqlQuery("SELECT 1");
        ds.setUserQuestion("q");
        when(savedSqlBindingService.getBookmark(225L, "u1")).thenReturn(detailResp(225L, "SELECT 2", "q"));
        stubSave(999L);

        ReportSavedSqlCoordinator.Trail trail = coordinator.coordinateForUpdate(new ArrayList<>(List.of(ds)), "u1").join();

        assertThat(trail.created()).containsExactly(999L);
        assertThat(trail.abandoned()).containsExactly(225L);
        // 저장된 보고서는 보고서 저장이 끝나기 전까지 옛 id 를 쓴다 — 지우는 건 호출자가 저장한 뒤에 한다.
        verify(savedSqlBindingService, never()).deleteInternal(any(), anyString(), any());
    }

    @Test
    @DisplayName("update: 다른 chip 이 그대로 쥔 id 는 abandoned 에 남지 않는다")
    void coordinateForUpdate_idStillHeldByAnotherChip_isNotAbandoned() {
        DatasetInfo stale = new DatasetInfo();
        stale.setBookmarkId(225L);
        stale.setSqlQuery("SELECT 1");
        stale.setUserQuestion("q");
        DatasetInfo holder = new DatasetInfo();
        holder.setBookmarkId(225L);
        holder.setSqlQuery("SELECT 2");
        holder.setUserQuestion("q2");
        // 첫 chip 은 어긋나고(SELECT 2 를 가짐) 둘째는 맞다.
        when(savedSqlBindingService.getBookmark(225L, "u1")).thenReturn(detailResp(225L, "SELECT 2", "q2"));
        stubSave(999L);

        ReportSavedSqlCoordinator.Trail trail =
                coordinator.coordinateForUpdate(new ArrayList<>(List.of(stale, holder)), "u1").join();

        assertThat(trail.abandoned()).isEmpty();
    }

    // ===== helpers =====

    private SavedSqlDetailResponse detailResp(Long id, String originalSql, String originalQuestion) {
        return new SavedSqlDetailResponse(
                id, "u1",
                originalSql, originalSql,
                null, originalQuestion,
                null, null);
    }

    /** Saved SQL 을 만들면 {@code returnedBookmarkId} 를 발급한다. */
    private void stubSave(long returnedBookmarkId) {
        when(savedSqlBindingService.save(any(SavedSqlBindingSaveRequest.class), anyString()))
                .thenReturn(new SavedSqlBindingSaveResponse(returnedBookmarkId, "SELECT 1", null));
    }
}
