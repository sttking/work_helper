package com.daquv.quvi.service.report;

import com.daquv.quvi.service.canvas.CanvasRenderer;
import com.daquv.quvi.service.canvas.CanvasElementIds;
import com.daquv.quvi.service.canvas.CanvasVirtualFs;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.dto.report.ReportRefreshResponse;
import com.daquv.quvi.dto.canvas.CanvasRenderPreviewRequest;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.savedsql.SavedSqlDetailResponse;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationQueryExecutor.FederationException;
import com.daquv.quvi.service.sql.access.AccessNotices;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.util.Hashes;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.util.concurrent.Striped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.Lock;
import java.util.function.Function;
import java.util.function.Supplier;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReportService {

    /**
     * 질문이 비어 있는 chip 의 최후 이름. 정상 경로에서는 자연어 질문이 이름이 된다({@link #chipLabel}).
     *
     * <p>값이 화면의 flat 합성({@code datasets.js load})과 같아야 한다 — 이건 사용자에게 그대로
     * 보이는 이름이라 {@code "default"} 같은 센티널을 쓰면 화면이 그것을 "이름 없음"으로 해석해
     * 되돌리고({@code healChipLabel}), 되돌릴 질문도 없으면 라벨이 빈 채로 그려진다.
     */
    private static final String FALLBACK_CHIP_LABEL = "데이터셋 1";

    // 화면은 첫 열람에 dataset 마다 /rows 를 나란히 부른다 — 줄 세우지 않으면 요청마다 SQL 을 다 돌리고
    // 같은 칸을 동시에 지우고 써서 한쪽이 실패한다. 채우는 동안 잡고 있으므로 stripe 가 겹치면 남의 채움을
    // 기다리게 되어 폭을 넉넉히 두고, 쓰지 않는 stripe 는 만들지 않는다. 이 process 안에서만 유효하다.
    private static final Striped<Lock> VIEWER_FILL_LOCKS = Striped.lazyWeakLock(1024);

    private final SavedSqlBindingService savedSqlBindingService;
    private final ReportCrudService crudService;
    private final ReportDataStorageService dataStorageService;
    private final CanvasRenderer templateRenderer;
    private final ObjectMapper objectMapper;
    private final ReportWorkflowTracker workflowTracker;
    private final ReportSavedSqlCoordinator savedSqlCoordinator;
    private final ReportDatasetSource reportDatasetSource;
    private final RefreshPolicyStore refreshPolicyStore;
    // 첨부 표 조인/단일 첨부 표 SQL 도 chat 과 동일한 federation 라우팅으로 재실행하는 공유 실행기.
    private final ReportDatasetRunner datasetRunner;
    // 그 턴이 다룬 보고서의 좌표를 발화 기록에 — 운영자 발화 상세가 그 턴에서 보고서로 건너가는 길이다.
    private final ReportDocumentRecorder documentRecorder;
    private final ReportDatasetMasker datasetMasker;
    // 대화 첨부 표에서 온 데이터셋은 SQL 을 다시 돌릴 곳이 없다 — 출처 turn 의 행을 쓴다.
    private final ReportAttachmentRows attachmentRows;

    // pre-save lazy fetch endpoint의 draft 소유권 검증.
    public void verifyDraftOwnership(String draftId, String userId) {
        if (draftId == null || draftId.isBlank() || userId == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        String owner = dataStorageService.readDraftOwner(draftId);
        if (owner == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        if (!userId.equals(owner)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
    }

    /**
     * 대리 편집의 신원 — 게이트는 부른 사람의 역할로 지나고, <b>그 뒤는 소유자 자리에 앉는다.</b>
     * bookmark·text_store·저장되는 행이 전부 소유자 축이라 여기서 한 번 바꿔 두면 아래 사슬이
     * 갈리지 않는다. 부른 사람이 누구인지는 workflow 가 따로 기록한다.
     *
     * <p>저장 전(reportId 없음) 보고서는 아직 주인이 부른 사람 자신이라 바꿀 것이 없다.
     */
    private ReportActor ownerIdentity(Long reportId, ReportActor actor) {
        if (reportId == null) {
            return ReportActor.owner(actor.userId());
        }
        // 보고서의 Universe 로 앉는다 — 소유자의 지금 Universe 로 다시 묻으면, 소유자가 옮겨 갔거나 계정이 없는 보고서는
        // 운영자가 게이트를 지나 열었는데도 갱신·저장에서 없는 것이 된다.
        return ReportActor.ownerOf(crudService.requireWritable(reportId, actor));
    }

    /**
     * Saved SQL 을 만들지 않는 저장 입구가 SQL 있는 dataset 을 들이지 않게 한다 — 첨부 표만 예외.
     *
     * <p>계약: 저장 전에 부른다. 거절이면 아무것도 쓰이지 않는다. 이미 저장된 보고서의 갱신은 이 검사 밖이다.
     */
    public void requireBookmarkedDatasets(ReportSaveRequest request, String userId) {
        List<DatasetInfo> datasets = parseDatasetsJson(request.getDatasetsJson(), "draftId=" + request.getDraftId());
        // "[]" 는 null 이 아닌 빈 목록이다 — dataset 이 없으면 저장이 flat SQL 로 되돌아가므로 같이 검사한다.
        if (datasets == null || datasets.isEmpty()) {
            DatasetInfo flat = new DatasetInfo();
            flat.setSqlQuery(request.getSqlQuery());
            flat.setBookmarkId(request.getBookmarkId());
            flat.setSourceWorkflowId(request.getSourceWorkflowId());
            flat.setSourceIndex(request.getSourceIndex());
            datasets = List.of(flat);
        }
        for (DatasetInfo ds : datasets) {
            if (ds == null || ds.getBookmarkId() != null
                    || ds.getSqlQuery() == null || ds.getSqlQuery().isBlank()) {
                continue;
            }
            if (!attachmentRows.isAttachment(ds, userId)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "SQL 이 있는 데이터는 Saved SQL 로 저장해야 합니다.");
            }
        }
    }

    public CompletableFuture<Map<String, Object>> saveWithBookmark(
            ReportSaveRequest request, String userId) {
        final String workflowId = UUID.randomUUID().toString();
        Function<String, CompletableFuture<Map<String, Object>>> work =
                nodeId -> doSaveWithBookmark(request, userId, nodeId, workflowId);
        return workflowTracker.runAsync(workflowId, userId,
                "REPORT_SAVE: " + truncate(request.getTitle(), 200),
                "SaveReport", work).thenApply(result -> withWorkflowId(result, workflowId));
    }

    // 이 호출이 연 workflow 행 — 화면이 VOC 와 디버그 표시에 쓴다(갱신 응답과 같은 자리).
    private static Map<String, Object> withWorkflowId(Map<String, Object> result, String workflowId) {
        Map<String, Object> out = new LinkedHashMap<>(result);
        out.put("workflowId", workflowId);
        return out;
    }

    private CompletableFuture<Map<String, Object>> doSaveWithBookmark(
            ReportSaveRequest request, String userId, String nodeId,
            String workflowId) {
        List<DatasetInfo> datasets = parseDatasetsJson(request.getDatasetsJson(), "draftId=" + request.getDraftId());
        boolean isMulti = datasets != null && datasets.size() > 1;

        String sql = request.getSqlQuery();
        if (!isMulti && (sql == null || sql.isBlank())) {
            requireBookmarkedDatasets(request, userId);
            var saved = crudService.save(request, userId);
            documentRecorder.recordSubject(workflowId, saved.getReportId());
            return CompletableFuture.completedFuture(
                    Map.of("reportId", saved.getReportId(), "title", saved.getTitle()));
        }

        if (isMulti) {
            markAttachmentDatasets(datasets, userId);
            return saveWithBookmarkMulti(request, userId, datasets, nodeId, workflowId);
        }

        DatasetInfo source = new DatasetInfo();
        source.setSqlQuery(sql);
        source.setUserQuestion(request.getUserQuestion());
        source.setSourceWorkflowId(request.getSourceWorkflowId());
        source.setSourceIndex(request.getSourceIndex());
        source.setSourceSqlEdited(request.getSourceSqlEdited());
        // chip 하나도 datasetsJson 에 선언(Data Endpoint 출처·사람이 고친 템플릿)을 실어 온다.
        if (datasets != null && datasets.size() == 1 && datasets.get(0) != null) {
            DatasetInfo carried = datasets.get(0);
            source.setEndpointId(carried.getEndpointId());
            source.setSqlTemplate(carried.getSqlTemplate());
            source.setParametersJson(carried.getParametersJson());
        }
        boolean attachment = attachmentRows.isAttachment(source, userId);
        // Saved SQL 을 만들면 endpoint 출처를 비운다 — 초안의 행을 옮길지는 그 출처로 판정하므로 먼저 둔다.
        List<String> endpointIds = Collections.singletonList(source.getEndpointId());
        // Saved SQL 을 만들지 못하면 보고서 저장 실패로 전파 — silent fallback (인라인 SQL만) 금지.
        // 첨부 표 SQL 은 다시 실행할 문장이 아니라 bookmark 를 만들지 않는다.
        CompletableFuture<Long> bookmarked = attachment
                ? CompletableFuture.completedFuture(null)
                : savedSqlCoordinator.createFor(source, userId);
        return bookmarked
                .thenApply(bookmarkId -> {
                    request.setBookmarkId(bookmarkId);
                    // 선언으로 만들었으면 chip 의 문장이 기본값으로 채운 문장으로 바뀌었다.
                    String boundSql = source.getSqlQuery();
                    request.setSqlQuery(boundSql);

                    // 단일 dataApi 도 datasetsJson(1-element) 으로 표현한다 — 멀티 경로(saveWithBookmarkMulti)
                    // 와 저장 형태를 통일한다. ⛔ 단일 보고서만 flat 필드(sqlQuery/columnMetadata +
                    // entity user_question/bookmark_id)에 저장하는 형태로 되돌리지 말 것 — read 경로가
                    // single-chip fallback 에 의존하게 된다.
                    DatasetInfo singleDs = new DatasetInfo();
                    singleDs.setSqlQuery(boundSql);
                    singleDs.setUserQuestion(request.getUserQuestion());
                    singleDs.setLabel(chipLabel(request.getUserQuestion()));
                    singleDs.setBookmarkId(bookmarkId);
                    singleDs.setColumnMetadata(request.getColumnMetadata());
                    singleDs.setSourceWorkflowId(request.getSourceWorkflowId());
                    singleDs.setSourceSqlEdited(request.getSourceSqlEdited());
                    singleDs.setSourceIndex(request.getSourceIndex());
                    singleDs.setFromAttachment(attachment ? Boolean.TRUE : null);
                    request.setDatasetsJson(toDatasetsJson(List.of(singleDs)));

                    var saved = discardOnFailure(bookmarkId == null ? List.of() : List.of(bookmarkId), userId,
                            () -> crudService.save(request, userId));
                    documentRecorder.recordSubject(workflowId, saved.getReportId());

                    // save는 dataset storage 갱신 채널 — text_store에 영속화 후 페이지가 read-only 재사용.
                    persistDatasetStorage(saved.getReportId(),
                            List.of(singleDs), endpointIds, userId, request.getDraftId(), workflowId);

                    // 화면은 응답의 datasetsJson 으로만 chip 에 bookmarkId 를 단다 — 빠지면 새로고침 전까지 chip SQL
                    // 대화상자가 Saved SQL 을 못 불러 파라미터 표가 사라지고, 다음 저장이 그 chip 의 Saved SQL 을 다시 만든다.
                    return saveResult(saved.getReportId(), saved.getTitle(), request.getDatasetsJson());
                });
    }

    private CompletableFuture<Map<String, Object>> saveWithBookmarkMulti(
            ReportSaveRequest request, String userId,
            List<DatasetInfo> datasets, String nodeId, String workflowId) {

        List<String> endpointIds = endpointIdsOf(datasets);
        // 어느 dataset 이든 Saved SQL 을 만들지 못하면 전체 저장 실패 — per-dataset / 전체 fallback 모두 금지.
        return savedSqlCoordinator.coordinateForSave(datasets, userId)
                .thenApply(trail -> {
                    String updatedDatasetsJson = toDatasetsJson(datasets);
                    request.setDatasetsJson(updatedDatasetsJson);
                    // 삭제된 chip 자리(null)가 낀 목록도 온다 — 번호가 자리로 정해져 당겨 채우지 않는다.
                    Long primaryBookmarkId = datasets.stream()
                            .filter(Objects::nonNull)
                            .map(DatasetInfo::getBookmarkId)
                            .filter(Objects::nonNull)
                            .findFirst().orElse(null);
                    request.setBookmarkId(primaryBookmarkId);
                    var saved = discardOnFailure(trail.created(), userId, () -> crudService.save(request, userId));
                    documentRecorder.recordSubject(workflowId, saved.getReportId());

                    persistDatasetStorage(saved.getReportId(), datasets, endpointIds, userId,
                            request.getDraftId(), workflowId);

                    return saveResult(saved.getReportId(), saved.getTitle(), updatedDatasetsJson);
                });
    }

    // 저장이 거절되면 방금 만든 Saved SQL 은 아무 보고서에도 달리지 않은 채 남는다 — 같이 거둔다.
    private <T> T discardOnFailure(List<Long> made, String userId, Supplier<T> write) {
        try {
            return write.get();
        } catch (RuntimeException e) {
            savedSqlCoordinator.discard(made, userId, null);
            throw e;
        }
    }

    /**
     * 저장되는 datasetsJson 의 첨부 표시를 서버 판정으로 다시 세운다 — 화면이 보낸 값은 버린다. Saved SQL 을
     * 만들기 전에 불러야 한다: 그쪽이 이 표시를 보고 첨부 chip 을 건너뛴다(다시 실행할 문장이 아니다).
     */
    private void markAttachmentDatasets(List<DatasetInfo> datasets, String userId) {
        for (DatasetInfo ds : datasets) {
            if (ds == null) continue;
            boolean attachment = attachmentRows.isAttachment(ds, userId);
            ds.setFromAttachment(attachment ? Boolean.TRUE : null);
            if (attachment) ds.setBookmarkId(null);
        }
    }

    private static Map<String, Object> saveResult(Long reportId, String title, String datasetsJson) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("reportId", reportId);
        result.put("title", title);
        if (datasetsJson != null) result.put("datasetsJson", datasetsJson);
        return result;
    }

    private static ReportCrudService.SaveOrigin originOf(boolean delegated) {
        return delegated ? ReportCrudService.SaveOrigin.DELEGATED : ReportCrudService.SaveOrigin.OWNER;
    }

    // 실패는 warn + 진행 — save는 성공 처리, refresh로 복구 가능.
    private void persistDatasetStorage(Long reportId, List<DatasetInfo> datasets, List<String> endpointIds,
                                       String userId, String draftId, String workflowId) {
        if (reportId == null || datasets == null || datasets.isEmpty()) return;

        if (tryMigrateFromDraft(reportId, datasets, endpointIds, draftId, userId, workflowId)) {
            return;
        }

        try {
            // 실패를 0행 칸으로 굳히지 않는다 — 비워 두면 보고서가 "아직 저장된 데이터 없음" 과 갱신으로 열려 실패 사유를 볼 수 있다.
            List<DatasetInfo> toStore = new ArrayList<>(datasets);
            for (int i = 0; i < datasets.size(); i++) {
                DatasetInfo ds = datasets.get(i);
                if (ds == null) continue;
                if (!executeForDataset(ds, userId, workflowId)) toStore.set(i, null);
            }
            dataStorageService.saveDatasets(reportId, toStore);
        } catch (Exception e) {
            log.warn("[save] dataset storage 영속화 실패 — refresh 으로 복구 가능 (reportId={})", reportId, e);
        }

        if (draftId != null && !draftId.isBlank()) {
            deleteOwnDraft(draftId, userId);
        }
    }

    // 요청 본문이 든 draft id 는 믿지 않는다 — 8자리 hex 라 남의 것을 맞힐 수 있고, 맞히면 그 사람의 행이 내 보고서에
    // 들어오고 그 사람의 draft 가 지워진다. 판정은 저장된 소유자 하나다(verifyDraftOwnership 과 같다).
    private boolean ownsDraft(String draftId, String userId) {
        if (draftId == null || draftId.isBlank() || userId == null) return false;
        try {
            return userId.equals(dataStorageService.readDraftOwner(draftId));
        } catch (Exception e) {
            log.warn("draft 소유자 조회 실패 - draftId={}: {}", draftId, e.toString());
            return false;
        }
    }

    /** 저장하지 않을 초안을 지금 거둔다 — 그 사람의 것일 때만. 남은 것은 저장 없이 떠난 초안의 정리가 거둔다. */
    public void discardDraft(String draftId, String userId) {
        deleteOwnDraft(draftId, userId);
    }

    private void deleteOwnDraft(String draftId, String userId) {
        if (!ownsDraft(draftId, userId)) {
            log.warn("남의 draft 는 지우지 않는다 - draftId={}", draftId);
            return;
        }
        try {
            dataStorageService.deleteByDraft(draftId);
        } catch (Exception e) {
            log.warn("draft storage cleanup 실패 - draftId={}: {}", draftId, e.toString());
        }
    }

    /**
     * @param endpointIds 데이터셋마다 그것을 낸 Data Endpoint(없으면 null) — Saved SQL 을 만들며 데이터셋에서 비워지므로 그 전에 읽어 둔 것
     */
    private boolean tryMigrateFromDraft(Long reportId, List<DatasetInfo> datasets, List<String> endpointIds,
                                         String draftId, String userId, String workflowId) {
        if (draftId == null || draftId.isBlank()) return false;
        if (!adoptableDraft(draftId)) return false;
        if (!ownsDraft(draftId, userId)) return false;
        List<DatasetInfo> draftDatasets;
        try {
            draftDatasets = dataStorageService.getAllDatasetsByDraft(draftId);
        } catch (Exception e) {
            log.warn("draft storage 조회 실패, SQL 재실행 fallback: {}", e.toString());
            return false;
        }
        if (draftDatasets == null || draftDatasets.isEmpty() || draftDatasets.size() != datasets.size()) {
            return false;
        }
        Instant draftRan = dataStorageService.draftWrittenAt(draftId);
        List<Integer> rerun = new ArrayList<>();
        for (int i = 0; i < datasets.size(); i++) {
            DatasetInfo input = datasets.get(i);
            if (input != null && endpointChangedSince(endpointIds, i, draftRan, userId)) {
                rerun.add(i);
                continue;
            }
            DatasetInfo wf = draftDatasets.get(i);
            // 초안을 채울 때 읽지 못한 칸은 비어 있다 — 옮기지 않고 호출자가 다시 돌린다.
            if (input == null || wf == null || wf.getRawData() == null) {
                return false;
            }
            input.adoptRows(wf);
        }
        List<DatasetInfo> toStore = new ArrayList<>(datasets);
        for (int i : rerun) {
            if (!executeForDataset(datasets.get(i), userId, workflowId)) toStore.set(i, null);
        }
        try {
            dataStorageService.saveDatasets(reportId, toStore);
            dataStorageService.deleteByDraft(draftId);
            log.info("dataset 마이그레이션 완료: draftId={} → reportId={}, count={}",
                    draftId, reportId, datasets.size());
            return true;
        } catch (Exception e) {
            log.warn("draft → report 마이그레이션 실패, SQL 재실행 fallback: {}",
                    e.toString());
            return false;
        }
    }

    private static List<String> endpointIdsOf(List<DatasetInfo> datasets) {
        return datasets.stream().map(ds -> ds == null ? null : ds.getEndpointId()).toList();
    }

    // 저장은 Data Endpoint 의 지금 SQL 을 복사한다 — 초안이 돈 뒤에 endpoint 를 고쳤으면 초안의 행은 그 SQL 의 것이 아니라 다시 돌린다.
    // 초안이 언제 돌았는지 모르면 다시 돈다: 옮긴 행이 SQL 과 갈려 다음 갱신까지 다른 숫자를 보이는 쪽이 더 나쁘다.
    private boolean endpointChangedSince(List<String> endpointIds, int idx, Instant draftRan, String userId) {
        String endpointId = endpointIds != null && idx < endpointIds.size() ? endpointIds.get(idx) : null;
        if (endpointId == null) return false;
        Optional<Instant> updated;
        try {
            updated = savedSqlCoordinator.endpointUpdatedAt(endpointId, userId);
        } catch (RuntimeException e) {
            log.warn("[save] Data Endpoint 수정 시각을 읽지 못해 다시 돌린다 (endpointId={}): {}", endpointId, e.toString());
            return true;
        }
        boolean changed = updated.isPresent() && (draftRan == null || updated.get().isAfter(draftRan));
        if (changed) {
            log.info("[save] 초안 뒤에 고친 Data Endpoint 의 dataset 은 옮기지 않고 다시 돌린다 (endpointId={})", endpointId);
        }
        return changed;
    }

    public CompletableFuture<Map<String, Object>> updateWithBookmark(
            Long reportId, ReportSaveRequest request, String userId) {
        return updateWithBookmark(reportId, request, userId, false);
    }

    public CompletableFuture<Map<String, Object>> updateWithBookmark(
            Long reportId, ReportSaveRequest request, String actorId, boolean operator) {
        return updateWithBookmark(reportId, request, actorId, operator, false);
    }

    /**
     * 보고서를 이 초안으로 바꾼다 — 정의는 갱신처럼 쓰고(Report Version 이 남는다), 행은 처음 저장처럼 초안의 것을 옮겨 정식 스냅샷을
     * 통째로 다시 쓴다. 에이전트가 자기 Trigger 의 앞 보고서를 덮어쓰는 길이다.
     */
    public CompletableFuture<Map<String, Object>> replaceWithBookmark(
            Long reportId, ReportSaveRequest request, String userId) {
        return updateWithBookmark(reportId, request, userId, false, true);
    }

    private CompletableFuture<Map<String, Object>> updateWithBookmark(
            Long reportId, ReportSaveRequest request, String actorId, boolean operator, boolean replace) {
        final ReportActor actor = new ReportActor(actorId, operator);
        final ReportActor ownerSeat = ownerIdentity(reportId, actor);
        final String userId = ownerSeat.userId();
        final boolean delegated = !Objects.equals(userId, actorId);
        final String workflowId = UUID.randomUUID().toString();
        Function<String, CompletableFuture<Map<String, Object>>> work = nodeId -> {
            documentRecorder.recordSubject(workflowId, reportId);
            return doUpdateWithBookmark(reportId, request, ownerSeat, actor, delegated, replace, nodeId, workflowId);
        };
        return workflowTracker.runAsync(workflowId, actorId,
                "REPORT_UPDATE: reportId=" + reportId,
                "UpdateReport", work).thenApply(result -> withWorkflowId(result, workflowId));
    }

    private CompletableFuture<Map<String, Object>> doUpdateWithBookmark(
            Long reportId, ReportSaveRequest request, ReportActor ownerSeat, ReportActor actor, boolean delegated,
            boolean replace, String nodeId, String workflowId) {
        final String userId = ownerSeat.userId();
        List<DatasetInfo> listed = parseDatasetsJson(request.getDatasetsJson(), "reportId=" + reportId);

        // single-dataset의 bookmarkId는 entity에 보존 — request.bookmarkId가 null이어도 update가 entity 값 유지.
        if (listed == null || listed.isEmpty()) {
            ReportDetailResponse stored = null;
            // datasetsJson 미동봉 update 가 기존 datasetsJson 을 null 로 덮어쓰지 않도록 보존.
            // writeTextFields 는 request 값을 무조건 write 하므로, blank 면 기존 저장 값을 다시 실어준다.
            if (request.getDatasetsJson() == null || request.getDatasetsJson().isBlank()) {
                stored = crudService.getDetail(reportId, ownerSeat);
                String existing = stored.getDatasetsJson();
                if (existing != null && !existing.isBlank()) {
                    request.setDatasetsJson(existing);
                }
            }
            listed = unlistedFlatDataset(request, reportId, ownerSeat, stored);
        }
        final List<DatasetInfo> datasets = listed;
        if (datasets == null || datasets.isEmpty()) {
            var updated = crudService.update(reportId, request, ownerSeat, originOf(delegated));
            applyEditedRows(reportId, request.getEditDraftIdsJson(), ownerSeat, actor.userId(), null, null,
                    delegated, workflowId);
            return CompletableFuture.completedFuture(Map.<String, Object>of(
                    "reportId", updated.getReportId(),
                    "title", updated.getTitle()));
        }

        markAttachmentDatasets(datasets, userId);
        List<String> endpointIds = endpointIdsOf(datasets);
        return savedSqlCoordinator.coordinateForUpdate(datasets, userId, ownerSeat.universeId())
                .thenApply(trail -> {
                    String updatedDatasetsJson = toDatasetsJson(datasets);
                    request.setDatasetsJson(updatedDatasetsJson);
                    if (request.getBookmarkId() == null || trail.abandoned().contains(request.getBookmarkId())) {
                        Long primaryBookmarkId = datasets.stream()
                                .filter(Objects::nonNull)
                                .map(DatasetInfo::getBookmarkId)
                                .filter(Objects::nonNull)
                                .findFirst().orElse(null);
                        if (primaryBookmarkId != null) request.setBookmarkId(primaryBookmarkId);
                    }
                    var updated = discardOnFailure(trail.created(), userId,
                            () -> crudService.update(reportId, request, ownerSeat,
                                    originOf(delegated)));
                    // 새 Saved SQL 이 달린 뒤에야 버린 옛 것을 지운다 — 저장이 거절되면 저장된 보고서는 옛 것을 계속 쓴다.
                    savedSqlCoordinator.discard(trail.abandoned(), userId, reportId);
                    if (replace) {
                        // 바꾸는 목록은 0번부터 다시 센다 — 갱신처럼 빈 칸만 채우면 앞 보고서의 행이 같은 번호의 새 데이터셋 아래 남는다.
                        persistDatasetStorage(reportId, datasets, endpointIds, userId, request.getDraftId(), workflowId);
                    } else {
                        applyEditedRows(reportId, request.getEditDraftIdsJson(), ownerSeat, actor.userId(), datasets,
                                endpointIds, delegated, workflowId);
                    }
                    return saveResult(updated.getReportId(), updated.getTitle(), updatedDatasetsJson);
                });
    }

    // 목록 없이 flat 문장만 남은 갱신 — 그대로 두면 writer 가 그 문장을 보고서의 Saved SQL 참조와 묶어 1-element 목록으로
    // 올리고, 보고서에 Saved SQL 이 없으면 inline SQL 이 binding 으로 남는다. 목록을 실어 온 갱신과 같은 조정을 타게
    // chip 하나로 세운다. 읽을 수 없는 목록은 빈 목록이 아니다 — 건드리지 않고 writer 가 거절하게 둔다.
    private List<DatasetInfo> unlistedFlatDataset(ReportSaveRequest request, Long reportId,
                                                  ReportActor ownerSeat, ReportDetailResponse stored) {
        String sql = request.getSqlQuery();
        if (sql == null || sql.isBlank()) return null;
        String listJson = request.getDatasetsJson();
        if (listJson != null && !listJson.isBlank()) {
            List<DatasetInfo> listed = parseDatasetsJson(listJson, "reportId=" + reportId);
            if (listed == null || !listed.isEmpty()) return null;
        }
        Long bookmarkId = request.getBookmarkId();
        if (bookmarkId == null) {
            bookmarkId = (stored != null ? stored : crudService.getDetail(reportId, ownerSeat)).getBookmarkId();
        }
        DatasetInfo flat = new DatasetInfo();
        flat.setSqlQuery(sql);
        flat.setUserQuestion(request.getUserQuestion());
        flat.setLabel(chipLabel(request.getUserQuestion()));
        flat.setBookmarkId(bookmarkId);
        flat.setColumnMetadata(request.getColumnMetadata());
        flat.setSourceWorkflowId(request.getSourceWorkflowId());
        flat.setSourceSqlEdited(request.getSourceSqlEdited());
        flat.setSourceIndex(request.getSourceIndex());
        return List.of(flat);
    }

    /**
     * 저장이 데이터를 어떻게 맞추는가 — 자기 보고서면 검사 때 이미 돈 행을 옮기고(재실행 없음),
     * <b>대리 편집이면 소유자 신원으로 다시 돌린다.</b>
     *
     * <p>대리인이 본 행은 대리인 권한으로 조회된 것이라 소유자의 칸에 앉힐 수 없다 — 앉히면
     * 소유자가 자기 권한으로는 못 볼 숫자를 자기 보고서에서 보게 된다. 재실행 비용은 대리 저장에만
     * 붙고, 실패해도 저장은 이미 커밋됐다(소유자가 refresh 로 복구한다).
     *
     * <p>대리 저장은 {@link #materializeMissingSlots} 를 타지 않는다 — 소유자 신원 재실행이 모든
     * chip 을 다시 돌려 빈 슬롯까지 같이 채우기 때문에, 따로 채우면 같은 SQL 을 두 번 돌린다.
     */
    private void applyEditedRows(Long reportId, String editDraftIdsJson, ReportActor ownerSeat, String actorId,
                                 List<DatasetInfo> datasets, List<String> endpointIds, boolean delegated,
                                 String workflowId) {
        final String ownerId = ownerSeat.userId();
        if (!delegated) {
            applyEditDraftSnapshots(reportId, editDraftIdsJson, ownerId, datasets, endpointIds);
            if (datasets != null && !datasets.isEmpty()) {
                materializeMissingSlots(reportId, datasets, ownerId, workflowId);
                dropDeletedSlots(reportId, datasets);
            }
            return;
        }
        discardEditDrafts(parseEditDraftIds(editDraftIdsJson), actorId);
        try {
            doRefresh(reportId, ownerId, workflowId, crudService.getDetail(reportId, ownerSeat), null,
                    ownerSeat.universeId());
        } catch (Exception e) {
            log.warn("[save] 대리 저장의 소유자 재실행 실패 — 소유자의 refresh 로 복구 가능 (reportId={})", reportId, e);
        }
    }

    /**
     * 스냅샷에 행이 없는 chip(이번 저장에서 "보고서에 추가" 된 것)만 실행해 정식 스냅샷에 채운다.
     * 편집 draft 에 행이 있던 chip 은 {@link #applyEditDraftSnapshots} 가 이미 옮겨 놓아 여기선
     * 건너뛴다 — 이것은 곧장 저장한 chip 의 자리다. 없으면 "최신 데이터로 갱신" 을 한 번 더
     * 눌러야 행이 생긴다. 이미 행이 있는 chip 은 재실행하지 않는다 — 저장이 기존 숫자를 바꾸면 안 된다.
     *
     * <p>best-effort: 실패해도 저장 자체는 이미 커밋됐고 refresh 로 복구된다.
     */
    private void materializeMissingSlots(Long reportId, List<DatasetInfo> datasets,
                                         String userId, String workflowId) {
        try {
            // 어느 슬롯이 비었나만 보면 되므로 행은 읽지 않는다 — getAllDatasets 는 모든 chip 의
            // 모든 행을 역직렬화하는 읽기라, 채울 게 없는 평범한 저장이 그 값을 치르면 안 된다.
            Set<Integer> present = dataStorageService.presentDatasetIndices(reportId);
            List<Integer> filled = new ArrayList<>();
            for (int i = 0; i < datasets.size(); i++) {
                DatasetInfo ds = datasets.get(i);
                if (ds == null || present.contains(i)) continue;
                // 실패를 0행 슬롯으로 굳히지 않는다 — 비워 두면 다음 저장·refresh 가 다시 시도한다.
                if (!executeForDataset(ds, userId, workflowId)) continue;
                filled.add(i);
            }
            if (filled.isEmpty()) return;

            // saveDatasets 는 전량 재기입이라 기존 슬롯의 행이 손에 있어야 한다 — 실제로 쓸 때만 읽는다.
            List<DatasetInfo> stored = new ArrayList<>(dataStorageService.getAllDatasets(reportId));
            for (int i : filled) {
                while (stored.size() <= i) stored.add(null);
                stored.set(i, datasets.get(i));
            }
            dataStorageService.saveDatasets(reportId, stored);
        } catch (Exception e) {
            log.warn("[save] 추가 dataset 스냅샷 생성 실패 — refresh 로 복구 가능 (reportId={})", reportId, e);
        }
    }

    /**
     * 목록에서 지운 칸(null)의 정식 스냅샷 행을 걷는다. 앞의 두 단계는 지운 칸을 건드리지 않아(빈 칸 채우기는 목록을 통째로
     * 다시 쓰며 그대로 싣는다), 확인에서 "비어 그려진다" 고 한 자리가 다음 갱신까지 지운 데이터를 그리고, 결과 파일에도 실린다.
     *
     * <p>best-effort: 실패해도 저장은 이미 커밋됐고 갱신이 다시 쓴다.
     */
    private void dropDeletedSlots(Long reportId, List<DatasetInfo> datasets) {
        try {
            Set<Integer> present = dataStorageService.presentDatasetIndices(reportId);
            boolean stale = present.stream().anyMatch(i -> i >= datasets.size() || datasets.get(i) == null);
            if (!stale) return;
            List<DatasetInfo> stored = new ArrayList<>(dataStorageService.getAllDatasets(reportId));
            for (int i = 0; i < stored.size(); i++) {
                if (i >= datasets.size() || datasets.get(i) == null) stored.set(i, null);
            }
            dataStorageService.saveDatasets(reportId, stored);
        } catch (Exception e) {
            log.warn("[save] 지운 dataset 스냅샷 정리 실패 — refresh 로 복구 가능 (reportId={}): {}",
                    reportId, e.toString());
        }
    }

    /** 옮기지 않기로 한 편집 draft 를 치운다 — 남겨 두면 스크래치가 계정 수명만큼 쌓인다. */
    private void discardEditDrafts(Map<String, String> draftIdsByIdx, String draftOwnerId) {
        for (String draftId : draftIdsByIdx.values()) {
            if (draftId == null || draftId.isBlank()) continue;
            deleteOwnDraft(draftId, draftOwnerId);
        }
    }

    /**
     * chip SQL 수정으로 편집 draft 에 쌓인 행을 보고서 정식 스냅샷의 해당 슬롯으로 옮긴다.
     *
     * <p>이 단계가 없으면 datasetsJson 의 SQL 만 새것으로 바뀌고 화면이 읽는 데이터는 옛것으로
     * 남는다 — update 경로는 원래 스냅샷을 건드리지 않기 때문이다. 여기서 옮기므로 <b>SQL 재실행
     * 없이</b> 저장이 끝난다(검사 때 이미 한 번 돌았다).
     *
     * <p>스냅샷 쓰기가 사용자 명시 액션(save)의 경계 안에서만 일어난다는 점에서 정합적이다
     * — 검사 단계는 draft 에만 쓰고 정식 스냅샷은 손대지 않는다.
     *
     * <p>저장 전 추가된 chip(편집 draft 에 적재된 것)은 정식 스냅샷에 슬롯이 없다 — 저장된
     * {@code datasets} 에 그 idx 가 살아 있을 때만 슬롯을 새로 만든다. null 이면 기존 슬롯만 옮긴다.
     *
     * <p>best-effort: 실패해도 저장 자체는 이미 커밋됐다. 사용자는 refresh 로 복구할 수 있고,
     * 그때는 새 SQL 로 다시 실행되므로 결과가 같다.
     */
    private void applyEditDraftSnapshots(Long reportId, String editDraftIdsJson, String userId,
                                         List<DatasetInfo> datasets, List<String> endpointIds) {
        Map<String, String> byIdx = parseEditDraftIds(editDraftIdsJson);
        if (byIdx.isEmpty()) return;

        try {
            // 옮기는 칸만 읽고 쓴다 — 목록 전체를 다시 쓰면 chip 하나를 고친 저장이 모든 chip 의 행을 치른다.
            Set<Integer> present = dataStorageService.presentDatasetIndices(reportId);
            Map<Integer, DatasetInfo> changed = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : byIdx.entrySet()) {
                String draftId = e.getValue();
                if (draftId == null || draftId.isBlank()) continue;
                int idx;
                try {
                    idx = Integer.parseInt(e.getKey());
                } catch (NumberFormatException nfe) {
                    continue;
                }
                if (idx < 0) continue;
                boolean hasSlot = present.contains(idx);
                boolean added = !hasSlot && datasets != null && idx < datasets.size() && datasets.get(idx) != null;
                if (!hasSlot && !added) continue;
                // 옮기지 않은 새 칸은 뒤의 빈 칸 채우기가 지금 SQL 로 돌린다.
                if (added && endpointChangedSince(endpointIds, idx, dataStorageService.draftWrittenAt(draftId), userId)) {
                    continue;
                }

                verifyDraftOwnership(draftId, userId);
                List<DatasetInfo> draft = dataStorageService.getAllDatasetsByDraft(draftId);
                if (draft == null || idx >= draft.size() || draft.get(idx) == null) continue;
                DatasetInfo edited = draft.get(idx);
                if (edited.getRawData() == null) continue;

                DatasetInfo target = added ? datasets.get(idx) : dataStorageService.getDataset(reportId, idx);
                if (target == null) continue;
                target.adoptRows(edited);
                if (edited.getColumnMetadata() != null) {
                    target.setColumnMetadata(edited.getColumnMetadata());
                }
                changed.put(idx, target);
            }
            if (!changed.isEmpty()) {
                dataStorageService.saveDatasetSlots(reportId, changed);
            }
        } catch (Exception e) {
            log.warn("[save] 편집 draft 스냅샷 이관 실패 — refresh 로 복구 가능 (reportId={}): {}",
                    reportId, e.getMessage());
        } finally {
            discardEditDrafts(byIdx, userId);
        }
    }

    /**
     * chip 이 물고 있는 저장 SQL 한 벌. <b>bookmark 축이 아니라 보고서 축으로 연다</b> — bookmark 는
     * 소유자의 것이라 대리 편집·공유에서는 부른 사람 이름으로 찾을 수 없다(찾으면 그게 더 넓은 구멍이다).
     * 게이트는 보고서이고, 조회는 소유자 신원으로 한다.
     */
    public SavedSqlDetailResponse datasetBookmark(Long reportId, int datasetIdx, String actorId,
                                                     boolean operator) {
        // 읽기 게이트다 — 보고서를 읽는 사람은 이미 실행 문장을 받고, 템플릿은 같은 문장에 자리를 표시한 것이다.
        // 쓰기 폭으로 좁히면 읽기로만 연 사람의 데이터셋 창이 템플릿·파라미터 표를 못 그린다.
        ReportActor ownerSeat = ReportActor.ownerOf(
                crudService.requireVisible(reportId, new ReportActor(actorId, operator)));
        String ownerId = ownerSeat.userId();
        DatasetInfo ds = resolveDatasetInfo(crudService.getDetail(reportId, ownerSeat), datasetIdx);
        Long bookmarkId = ds == null ? null : ds.getBookmarkId();
        if (bookmarkId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 칩에는 Saved SQL 이 없습니다.");
        }
        return savedSqlBindingService.getBookmark(bookmarkId, ownerId);
    }

    /**
     * iframe 이 페이지 단위로 가져가는 행 — 어느 칸에서 읽을지를 여기서 가른다.
     *
     * <p>게이트도 겸한다: {@link ReportCrudService#requireVisible} 를 지나지 못하면 없는 것으로
     * 떨어진다. 사람 칸을 채우는 일은 이미 채워져 있으면 no-op 이라, 페이지가 여럿이어도 SQL 은
     * 첫 페이지에서 한 번만 돈다.
     */
    public ReportDatasetPageDto datasetPageFor(Long reportId, String userId, int datasetIdx,
                                                      int page, int size, boolean operator) {
        Report report = crudService.requireVisible(reportId, new ReportActor(userId, operator));
        // 게이트의 운영자 여부와 Masking 의 운영자 여부는 같은 사람을 묻지만 근거가 다르다 —
        // 가리는 판정은 언제나 보는 사람의 역할로 선다.
        boolean viewerIsOperator = datasetMasker.isOperator(userId);
        if (!crudService.needsViewerExecution(report, userId)) {
            return datasetMasker.forViewer(
                    dataStorageService.getDatasetPage(reportId, datasetIdx, page, size), viewerIsOperator);
        }
        ensureViewerSnapshot(report, userId, operator);
        return datasetMasker.forViewer(
                dataStorageService.getDatasetPageForViewer(reportId, userId, datasetIdx, page, size),
                viewerIsOperator);
    }

    /**
     * 보고서를 파일 하나로 조립할 재료 — 화면이 받는 문서와 고지, 그 사람이 화면에서 받을 dataset 응답 전부(번호 → 본문).
     * 지워진 칸은 없다. 저장소가 비어 화면이 아직 그릴 것이 없으면 {@code html} 이 null 이다. 고지가 없으면 {@code notices} 는 빈 목록이다.
     *
     * <p>dataset 의 행은 응답을 쓰는 동안 page 마다 읽힌다({@link ReportExportDataset}) — 돌려받은 값을 응답 stream 에 바로 직렬화한다.
     */
    public ReportExportParts exportParts(Long reportId, String userId, boolean operator) {
        ReportDetailResponse detail = getDetailRendered(reportId, userId, operator);
        Map<String, ReportExportDataset> datasets = new LinkedHashMap<>();
        List<ReportDataStorageService.DatasetSummary> stored = storedSummariesFor(reportId, userId, operator);
        for (int idx = 0; stored != null && idx < stored.size(); idx++) {
            if (stored.get(idx) == null) {
                continue;
            }
            int datasetIdx = idx;
            // 한 행짜리 page 로 게이트·보는 사람 칸 채우기·헤더를 응답을 쓰기 전에 끝낸다 — 쓰는 도중에 실패하면 거절을 상태 코드로
            // 말할 수 없고 받는 쪽에는 끊긴 본문만 간다.
            ReportDatasetPageDto head = datasetPageFor(reportId, userId, datasetIdx, 0, 1, operator);
            datasets.put(String.valueOf(idx), new ReportExportDataset(head,
                    page -> datasetPageFor(reportId, userId, datasetIdx, page, EXPORT_PAGE_SIZE, operator)));
        }
        // 고지는 화면이 여는 것과 같은 판정이다 — 파일에서 *** 컬럼이 까닭 없이 보이면 고장으로 읽힌다.
        return new ReportExportParts(detail.getTitle(), detail.getHtmlTemplate(),
                detail.getNotices() == null ? List.of() : detail.getNotices(), datasets);
    }

    /** @param endpointId 이 dataset 을 낸 Data Endpoint. 그렇지 않으면 null */
    public record DraftDataset(String sql, String question, String endpointId) {
    }

    /**
     * 파일 하나로 합친 HTML 을 저장 전 보고서 초안으로 만든다 — 화면이 「새 보고서」와 같은 길(`createNew`)로 열고, 저장은 사람이
     * 보고서 저장으로 한다. {@code datasets} 의 행은 {@code firstIndex}
     * 번부터 초안 칸에 앉는다 — 열린 보고서 위에 여는 초안은 그 보고서의 dataset 뒤 번호를 쓴다.
     *
     * <p>돌려주는 part 에는 문서가 없다 — 문서와 화면 코드는 초안 칸에 두고 {@code view_draft_id} 만 싣는다. 화면은
     * {@link #draftView} 로 받아 간다. {@code userId} 가 없으면 받아 갈 사람이 없어 던진다.
     */
    public Map<String, Object> draftOf(String indexHtml, String title, String userId, List<DraftDataset> datasets,
                                       int firstIndex) {
        return draftOf(indexHtml, Map.of(), title, userId, datasets, firstIndex);
    }

    /**
     * @param parts {@code index.html} 옆에 서는 보고서 파일({@code styles.css}·{@code data/*.js}·{@code ui/*.js}) — 저장된 보고서를
     *              작업 공간에서 고쳐 다시 연 초안은 이것이 있어야 그 모양으로 선다. 그 밖의 경로는 쓰지 않는다
     */
    public Map<String, Object> draftOf(String indexHtml, Map<String, String> parts, String title, String userId,
                                       List<DraftDataset> datasets, int firstIndex) {
        CanvasVirtualFs vfs = CanvasVirtualFs.empty();
        vfs.write("index.html", indexHtml);
        if (parts != null) {
            parts.forEach((path, body) -> {
                if (isReportPart(path) && body != null) {
                    vfs.write(path, body);
                }
            });
        }
        CanvasElementIds.stampIndex(vfs);
        Map<String, Object> report = new LinkedHashMap<>();
        String draftId = newDraftId();
        // 문서는 답의 frame 에 싣지 않는다 — 화면이 저장할 때 돌려보내는 정본이라, frame 이 커져 잘리면 답과 함께 잃는다.
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("html_css", templateRenderer.renderVfsLazy(vfs, "draft", draftId));
        view.put("template_source", vfs.serialize());
        // 문서가 dataset 을 읽으면 그 행은 이 초안 칸에서 온다 — 칸이 비면 저장 전 화면이 빈 행으로 그려진다. 저장은 draft_id 로
        // 이 행을 그대로 옮긴다(SQL 을 다시 돌리지 않는다).
        if (userId != null && datasets != null && !datasets.isEmpty()) {
            try {
                List<DatasetInfo> rows = new ArrayList<>();
                for (int i = 0; i < firstIndex; i++) {
                    rows.add(null);
                }
                List<Map<String, Object>> failed = new ArrayList<>();
                List<String> notices = new ArrayList<>();
                for (int i = 0; i < datasets.size(); i++) {
                    DraftDataset d = datasets.get(i);
                    DatasetInfo ds = new DatasetInfo();
                    ds.setSqlQuery(d.sql());
                    ds.setUserQuestion(d.question());
                    ds.setEndpointId(d.endpointId());
                    DatasetExecution exec = executeForDataset(ds, userId, userId, null);
                    if (exec.ok()) {
                        rows.add(ds);
                        continue;
                    }
                    // 실패를 0행 칸으로 굳히지 않는다 — 저장은 빈 칸을 옮기지 않고 그 SQL 을 다시 돌린다. 왜 비었는지는 답과 화면이 말한다.
                    rows.add(null);
                    Map<String, Object> f = new LinkedHashMap<>();
                    f.put("dataset_index", firstIndex + i);
                    f.put("endpoint_id", d.endpointId());
                    f.put("question", d.question());
                    f.put("refusal", exec.refusal());
                    failed.add(f);
                    notices.add(unreadDraftDatasetNotice(firstIndex + i, d.question(), exec.refusal()));
                }
                dataStorageService.saveDatasetsByDraft(draftId, userId, rows);
                report.put("draft_id", draftId);
                if (!failed.isEmpty()) {
                    report.put("failed_datasets", failed);
                    view.put("notices", notices);
                }
            } catch (RuntimeException e) {
                log.warn("[draft] Canvas 초안의 dataset 을 채우지 못했다 (draftId={}): {}", draftId, e.toString());
            }
        }
        // 행을 쓴 뒤에 둔다 — 행 쓰기는 초안 칸을 비우고 쓴다.
        try {
            dataStorageService.saveDraftView(draftId, userId, objectMapper.writeValueAsString(view));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("초안의 문서를 직렬화하지 못했다", e);
        }
        report.put("view_draft_id", draftId);
        report.put("suggested_title", title);
        return report;
    }

    /**
     * 답이 연 저장 전 초안의 문서({@code html_css})와 화면 코드({@code template_source}) — 그 초안의 주인만 읽는다.
     *
     * @throws BusinessException NOT_FOUND — 없는 초안이거나 문서가 이미 거둬졌다 · NOT_AUTHORIZED — 남의 초안이다
     */
    public Map<String, Object> draftView(String draftId, String userId) {
        verifyDraftOwnership(draftId, userId);
        String raw = dataStorageService.readDraftView(draftId);
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        Map<String, Object> view;
        try {
            view = objectMapper.readValue(raw, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("초안의 문서를 읽지 못했다 (draftId=" + draftId + ")", e);
        }
        // 고지는 읽는 때의 Masking 으로 판정한다 — 문서와 함께 굳혀 두면 그 뒤에 켠 Masking 이 고지 없이 *** 로 보인다.
        if (datasetMasker.masksAnythingIn(dataStorageService.getDatasetSummariesByDraft(draftId),
                datasetMasker.isOperator(userId))) {
            List<Object> notices = view.get("notices") instanceof List<?> stored ? new ArrayList<>(stored) : new ArrayList<>();
            notices.add(MASKED_COLUMNS_NOTICE);
            view.put("notices", notices);
        }
        return view;
    }

    private static String unreadDraftDatasetNotice(int datasetIndex, String question, String refusal) {
        String name = question != null && !question.isBlank()
                ? "「" + question.strip() + "」" : "데이터셋 " + (datasetIndex + 1);
        return refusal != null
                ? "※ " + name + " 은(는) 실행이 거절되어 비어 보입니다 — " + refusal
                : "※ " + name + " 의 데이터를 읽지 못해 비어 보입니다. 저장하면 다시 실행합니다.";
    }

    /** 방금 실행한 행(저장 전)이 이 사람에게 가려지면 서는 고지 — 가려지지 않으면 빈 목록. */
    public List<String> maskedColumnsNotices(List<DatasetInfo> datasets, String userId) {
        return datasetMasker.masksAnything(datasets, datasetMasker.isOperator(userId))
                ? List.of(MASKED_COLUMNS_NOTICE) : List.of();
    }

    /** 보고서 조립이 {@code index.html} 옆에서 읽는 경로 — {@code CanvasRenderer} 가 붙이는 그대로다. */
    public static boolean isReportPart(String path) {
        return "styles.css".equals(path)
                || (path != null && path.endsWith(".js") && (path.startsWith("data/") || path.startsWith("ui/")));
    }

    /**
     * 저장된 보고서의 view spec 파일 — 열람 권한(소유·공유, 운영자는 범위 전체)을 지난 사람에게만 열리고 행은 없다.
     *
     * @throws RuntimeException 없는 보고서이거나 이 사람이 볼 수 없다
     */
    public ReportViewSpec viewSpec(Long reportId, String userId) {
        // 화면이 여는 폭과 같아야 한다 — 채팅 도구만 일반 사용자 폭이면 운영자의 대리 편집이 Orchestrator 에서 끊긴다.
        ReportDetailResponse detail = crudService.getDetail(
                reportId, new ReportActor(userId, datasetMasker.isOperator(userId)));
        List<DatasetInfo> chips = parseDatasetsJson(detail.getDatasetsJson(), "reportId=" + reportId);
        // 화면의 chip 줄과 같은 셈이다 — 지운 자리도 번호를 지키고, datasetsJson 이 없는 옛 보고서는 dataset 하나다.
        int slots = chips == null || chips.isEmpty() ? 1 : chips.size();
        return new ReportViewSpec(detail.getTitle(), CanvasVirtualFs.fromSerialized(detail.getTemplateSource()).snapshot(), slots);
    }

    /** @param datasetSlots dataset 자리 수 — 지운 자리도 센다 */
    public record ReportViewSpec(String title, Map<String, String> files, int datasetSlots) {
    }

    // 함정: web_quvi 는 title·html·notices 를 먼저 읽어 응답 머리와 문서를 정한 뒤 datasets 를 받는 대로 흘린다 — 순서를 바꾸면 문서 없이 행부터 온다.
    @JsonPropertyOrder({"title", "html", "notices", "datasets"})
    public record ReportExportParts(String title, String html, List<String> notices,
                                    Map<String, ReportExportDataset> datasets) {
    }

    // 화면이 묻는 page 크기 — 저장소가 page 크기를 줄여 답해도 같은 page 번호 경로를 넘긴다.
    private static final int EXPORT_PAGE_SIZE = 64_000;

    /** pre-save draft 의 행 — 소유자만 읽지만 소유자도 사람이다: 같은 Masking 을 지난다. */
    public ReportDatasetPageDto draftDatasetPageFor(String draftId, String userId, int datasetIdx,
                                                           int page, int size) {
        verifyDraftOwnership(draftId, userId);
        return datasetMasker.forViewer(
                dataStorageService.getDatasetPageByDraft(draftId, datasetIdx, page, size),
                datasetMasker.isOperator(userId));
    }

    /**
     * 이 사람에게 보여줄 저장된 행. 남이 연 공유 보고서면 그 사람 칸이고(없으면 이 자리에서 한 번
     * 채운다), 그 밖에는 소유자의 canonical 스냅샷이다.
     *
     * <p>저장된 행을 읽는 자리는 전부 여기를 지난다 — 한 곳에서만 갈라야 어느 표면은 여는 사람
     * 권한으로, 어느 표면은 소유자 권한으로 보이는 상태가 생기지 않는다.
     */
    private List<DatasetInfo> storedDatasetsFor(Long reportId, String userId, boolean operator) {
        Report report = crudService.requireVisible(reportId, new ReportActor(userId, operator));
        if (!crudService.needsViewerExecution(report, userId)) {
            return dataStorageService.getAllDatasets(reportId);
        }
        ensureViewerSnapshot(report, userId, operator);
        return dataStorageService.getAllDatasetsForViewer(reportId, userId);
    }

    /**
     * {@link #storedDatasetsFor} 와 같은 칸을 같은 게이트로 열되 행은 읽지 않는다 — 열 때마다 모든 chip 의 행을 역직렬화하는 값을
     * 치르지 않고 "어느 칸이 있나·비었나·가리나"만 판정하는 자리가 쓴다. 행은 화면이 /rows 로 page 마다 다시 읽는다.
     */
    private List<ReportDataStorageService.DatasetSummary> storedSummariesFor(Long reportId, String userId,
                                                                             boolean operator) {
        Report report = crudService.requireVisible(reportId, new ReportActor(userId, operator));
        if (!crudService.needsViewerExecution(report, userId)) {
            return dataStorageService.getDatasetSummaries(reportId);
        }
        ensureViewerSnapshot(report, userId, operator);
        return dataStorageService.getDatasetSummariesForViewer(reportId, userId);
    }

    /**
     * 공유 보고서를 여는 사람의 칸을 <b>한 번만</b> 채운다 — 이미 지금 문장의 행이 들어 있으면
     * 아무것도 하지 않는다. 화면은 행이 많으면 {@code /rows} 를 페이지마다 부르므로, 요청마다
     * 돌리면 SQL 이 N 번 돌고 페이지끼리 다른 시점의 데이터가 섞인다.
     *
     * <p><b>실행이 실패해도 소유자 스냅샷으로 떨어지지 않는다.</b> 소유자 경로({@code doRefresh})는
     * 빈 결과일 때 기존 스냅샷을 보존하지만, 여기서 같은 일을 하면 여는 사람이
     * 자기 권한으로는 못 볼 행을 보게 된다 — 이 기능이 막으려는 바로 그것이다. 실패한 dataset 은
     * 빈 채로 두고, 하나도 못 돌았으면 오류로 세운다(빈 보고서와 고장 난 보고서를 가른다).
     *
     * <p>문장을 푸는 것은 <b>소유자 신원</b>으로 한다(bookmark 와 실행 좌표는 소유자의 것이다).
     * 도는 것만 여는 사람 신원이다 — 셰이핑이 걸리는 자리가 거기다.
     */
    public void ensureViewerSnapshot(Report report, String viewerUserId, boolean operator) {
        Long reportId = report.getReportId();
        // 바깥 게이트(requireVisible)와 같은 폭이어야 한다 — 다르면 게이트를 지난 운영자가 여기서 없는 보고서를 만난다.
        ReportDetailResponse detail = crudService.getDatasetFields(reportId, new ReportActor(viewerUserId, operator));
        String stamp = srcStampOf(detail);
        if (dataStorageService.hasFreshViewerSnapshot(reportId, viewerUserId, stamp)) {
            return;
        }
        Lock fill = VIEWER_FILL_LOCKS.get(reportId + ":" + viewerUserId);
        fill.lock();
        try {
            // 기다리는 사이 앞 요청이 채웠으면 그것을 읽는다.
            if (dataStorageService.hasFreshViewerSnapshot(reportId, viewerUserId, stamp)) {
                return;
            }
            fillViewerSnapshot(report, viewerUserId, detail, stamp);
        } finally {
            fill.unlock();
        }
    }

    private void fillViewerSnapshot(Report report, String viewerUserId, ReportDetailResponse detail, String stamp) {
        Long reportId = report.getReportId();
        List<DatasetInfo> datasets = datasetsForExecution(detail);
        if (datasets.isEmpty()) {
            return;
        }

        String workflowId = UUID.randomUUID().toString();
        int ran = 0;
        boolean anyShaped = false;
        Set<String> distortion = new HashSet<>();
        String refusal = null;
        for (DatasetInfo ds : datasets) {
            if (ds == null) continue;
            // 보고서의 Universe 에서 푼다 — 소유자의 지금 Universe 로 풀면 소유자가 옮겨 간 뒤 갱신과 다른 소스에서 돈다.
            DatasetExecution exec = executeForDataset(ds, report.getUserId(), viewerUserId, report.getUniverseId(),
                    workflowId);
            if (refusal == null) refusal = exec.refusal();
            if (exec.ok()) {
                ran++;
                anyShaped |= exec.accessApplied();
                distortion.addAll(exec.distortionContexts());
            } else {
                // 소유자 스냅샷으로 되돌리지 않는다 — 빈 채로 둔다.
                log.warn("[viewer-exec] dataset 실행 실패 — 빈 결과로 둔다 (reportId={}, viewer={}, label={})",
                        reportId, viewerUserId, ds.getLabel());
            }
        }
        if (ran == 0) {
            // 거절이면 다시 해도 같다 — "잠시 후 다시" 가 아니라 그 사유를 보인다.
            throw new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED, refusal != null
                    ? "공유된 보고서를 내 권한으로 조회하지 못했습니다 — " + refusal
                    : "공유된 보고서를 내 권한으로 조회하지 못했습니다. 잠시 후 다시 시도해 주세요.");
        }
        // 고지는 "이 범위에 규칙이 있나" 가 아니라 "이번 문장에 걸렸나" 로 선다 — 규칙이 있어도
        // 문장이 그 semantic table 을 안 건드리면 안 걸리고, 그때 뜨는 각주는 아무 뜻이 없다.
        dataStorageService.saveDatasetsForViewer(reportId, viewerUserId, stamp,
                AccessNotices.build(anyShaped, distortion), datasets);
    }

    /**
     * 이 행이 어느 문장에서 나왔는지의 지문. 소유자가 chip SQL 을 고치거나 dataset 을 지우면
     * 달라지고, 그러면 읽는 쪽이 사람 칸을 버리고 다시 채운다 — 무효화를 쓰는 자리마다(save·
     * chip 삭제·SQL 편집·refresh) 호출하는 대신 읽는 자리 한 곳에서 판정하려는 것이다.
     */
    private String srcStampOf(ReportDetailResponse detail) {
        String src = detail.getDatasetsJson();
        if (src == null || src.isBlank()) {
            src = String.valueOf(detail.getSqlQuery()) + "|" + detail.getBookmarkId();
        }
        return Hashes.sha256Hex(src, 16);
    }

    /** datasetsJson 이 없는 옛 단일-dataset 보고서를 실행 가능한 모양으로 편다({@link #doRefresh} 와 같다). */
    private List<DatasetInfo> datasetsForExecution(ReportDetailResponse detail) {
        List<DatasetInfo> datasets = parseDatasetsJson(detail.getDatasetsJson(), "reportId=" + detail.getReportId());
        if (datasets != null && !datasets.isEmpty()) {
            return datasets;
        }
        if (detail.getSqlQuery() == null || detail.getSqlQuery().isBlank()) {
            return List.of();
        }
        List<DatasetInfo> one = new ArrayList<>();
        one.add(flatSingle(detail));
        return one;
    }

    /** 남이 올린 공유 보고서를 열었을 때 화면 상단에 서는 문장. 셰이핑 고지는 그 뒤에 붙는다. */
    static final String SHARED_VIEW_NOTICE =
            "※ 다른 사용자가 공유한 보고서입니다. 표시된 데이터는 회원님의 조회 권한으로 다시 실행한 결과이며, 보고서를 수정할 수 없습니다.";
    private static final String MASKED_COLUMNS_NOTICE =
            "※ Masking 이 설정된 컬럼의 값은 *** 로 표시됩니다. 그 컬럼에서 계산된 값도 함께 가려질 수 있습니다.";

    /**
     * 같은 화면을 <b>고칠 수 있는 사람</b>이 열었을 때(운영자의 대리 편집). 데이터의 출처는 같지만
     * "수정할 수 없다"가 거짓이라, 그 절만 뺀 짝을 따로 둔다 — 문장이 화면과 어긋나면 사용자는 둘 중
     * 어느 쪽이 참인지 눌러 봐야 안다.
     */
    static final String SHARED_VIEW_NOTICE_WRITABLE =
            "※ 다른 사용자가 공유한 보고서입니다. 표시된 데이터는 회원님의 조회 권한으로 다시 실행한 결과입니다.";

    // SQL 재실행 없음 — 최신성 갱신은 사용자 명시 refresh의 책임.
    // 예외는 남이 연 공유 보고서다: 그때는 저장된 행이 소유자 권한으로 조회된 것이라 쓸 수 없어,
    // 여는 사람 칸을 (한 번) 채우고 그것을 읽는다.
    public ReportDetailResponse getDetailRendered(Long reportId, String userId) {
        return getDetailRendered(reportId, userId, false);
    }

    public ReportDetailResponse getDetailRendered(Long reportId, String userId,
                                                       boolean operator) {
        ReportDetailResponse detail = crudService.getDetail(reportId, new ReportActor(userId, operator));
        detail.setAutoRefreshEnabled(refreshPolicyStore.readReportPolicy(reportId).isEnabled());
        List<ReportDataStorageService.DatasetSummary> stored = storedSummariesFor(reportId, userId, operator);
        if (stored == null || stored.isEmpty()) {
            // storage 비어 있음 — 클라이언트가 refresh 안내를 띄우도록 명시적으로 null.
            detail.setHtmlTemplate(null);
            return detail;
        }
        Instant writtenAt = detail.getAccess().reexecuted()
                ? dataStorageService.viewerSnapshotWrittenAt(reportId, userId)
                : dataStorageService.snapshotWrittenAt(reportId);
        detail.setRefreshedAt(screenTime(writtenAt));
        // 다시 조회한 결과가 통째로 0행이면 화면이 그 사실을 말해야 한다 — 빈 표만 그리면
        // 사용자가 보고서가 고장 난 것으로 읽는다.
        detail.setEmptyForViewer(detail.getAccess().reexecuted() && stored.stream().filter(Objects::nonNull)
                .allMatch(d -> d.rowCount() == 0));
        List<String> notices = noticesFor(reportId, userId, detail, stored);
        if (!notices.isEmpty()) {
            detail.setNotices(notices);
        }
        try {
            CanvasVirtualFs vfs = CanvasVirtualFs.fromSerialized(detail.getTemplateSource());
            String renderedHtml = templateRenderer.renderVfsLazy(
                    vfs, "report", String.valueOf(reportId));
            detail.setHtmlTemplate(renderedHtml);
        } catch (Exception e) {
            log.warn("[getDetailRendered] lazy render 실패 (reportId={})", reportId, e);
            detail.setHtmlTemplate(null);
        }
        return detail;
    }

    // 보는 사람에게 보이는 행의 고지 — 열 때와 갱신으로 다시 그릴 때가 같은 판정이어야 한다. 갱신은 지금 켜진 Masking 으로 다시
    // 가리므로, 연 때의 고지를 두면 처음 가려진 컬럼이 고지 없이 *** 로 보이고 끈 뒤에도 고지가 남는다.
    private List<String> noticesFor(Long reportId, String userId, ReportDetailResponse detail,
                                    List<ReportDataStorageService.DatasetSummary> stored) {
        List<String> notices = new ArrayList<>();
        if (detail.getAccess().reexecuted()) {
            notices.add(detail.getAccess().writable() ? SHARED_VIEW_NOTICE_WRITABLE : SHARED_VIEW_NOTICE);
            // 셰이핑 고지는 실행 시점에 기록해 둔 것을 그대로 싣는다 — 두 번째 열람부터는 실행이
            // 없어 여기서 다시 알아낼 수 없고, 알아내려면 규칙 엔진이 한 번 더 돈다.
            notices.addAll(dataStorageService.readViewerNotices(reportId, userId));
        } else {
            // 소유자 스냅샷도 소유자 권한으로 좁혀진 행일 수 있다 — 갱신이 기록해 둔 고지를 싣는다.
            notices.addAll(dataStorageService.readOwnerNotices(reportId));
        }
        // 가려진 컬럼은 조용히 비지 않는다 — 차트가 비거나 표가 *** 인 이유를 화면이 말해야 고장으로 읽히지 않는다.
        if (stored != null && datasetMasker.masksAnythingIn(stored, datasetMasker.isOperator(userId))) {
            notices.add(MASKED_COLUMNS_NOTICE);
        }
        return notices;
    }

    public ReportRefreshResponse refresh(Long reportId, String userId) {
        return refresh(reportId, userId, false);
    }

    /** 데이터 없이 태어난 보고서(복사·import)의 초기 snapshot 을 채운다 — 실패해도 생성은 이미 끝났으니 경고만 남긴다. */
    public void refreshQuietly(Long reportId, String userId) {
        try {
            refresh(reportId, userId);
        } catch (Exception e) {
            log.warn("Auto-refresh after creation failed (reportId={})", reportId, e);
        }
    }

    /**
     * 갱신은 canonical snapshot 을 덮는다 — 그래서 <b>도는 신원은 언제나 소유자</b>다. 운영자가 대신
     * 눌러도 저장되는 행은 소유자가 자기 권한으로 볼 수 있는 것이어야 하며, 아니면 대리 갱신 한 번이
     * 권한 셰이핑을 우회하는 통로가 된다. 누가 눌렀는지는 workflow 가 기록한다.
     *
     * <p>공유만으로는 여전히 못 누른다 — 남의 공유물을 갱신하려는 사람은 복사해 가서 자기 것을
     * 갱신한다.
     */
    public ReportRefreshResponse refresh(Long reportId, String actorId, boolean operator) {
        final ReportActor actor = new ReportActor(actorId, operator);
        final ReportActor ownerSeat = ownerIdentity(reportId, actor);
        final String ownerId = ownerSeat.userId();
        var detail = crudService.getDetail(reportId, ownerSeat);

        final String workflowId = UUID.randomUUID().toString();
        // 갱신은 소유자로 돌지만 고지는 누른 사람의 화면 것이다. 그 사람이 자기 칸(다시 실행한 행)을 보는 보고서면 이 갱신이 그 칸을
        // 그리지 않으니 고지도 건드리지 않는다.
        Boolean noticeViewerIsOperator = crudService.needsViewerExecution(
                crudService.requireVisible(reportId, actor), actorId)
                ? null : datasetMasker.isOperator(actorId);
        return workflowTracker.runSync(workflowId, actorId,
                "REPORT_REFRESH: reportId=" + reportId,
                "RefreshReport",
                nodeId -> {
                    documentRecorder.recordSubject(workflowId, reportId);
                    return doRefresh(reportId, ownerId, workflowId, detail, noticeViewerIsOperator,
                            ownerSeat.universeId());
                });
    }

    private static LocalDateTime screenTime(Instant at) {
        return at == null ? null : LocalDateTime.ofInstant(at, ZoneId.systemDefault());
    }

    private static DatasetInfo slotOf(List<DatasetInfo> stored, int idx) {
        return stored != null && idx < stored.size() ? stored.get(idx) : null;
    }

    private ReportRefreshResponse doRefresh(Long reportId, String userId, String workflowId,
                                                    ReportDetailResponse detail) {
        return doRefresh(reportId, userId, workflowId, detail, null);
    }

    /**
     * @param noticeViewerIsOperator 갱신한 화면에 실을 고지의 열람자가 운영자인가. null 이면 고지를 싣지 않는다(화면이 연 때의 것을 둔다)
     */
    private ReportRefreshResponse doRefresh(Long reportId, String userId, String workflowId,
                                            ReportDetailResponse detail, Boolean noticeViewerIsOperator) {
        return doRefresh(reportId, userId, workflowId, detail, noticeViewerIsOperator, null);
    }

    /**
     * @param universeId 보고서의 Universe. null 이면 소유자의 지금 Universe 로 좌표를 푼다
     */
    private ReportRefreshResponse doRefresh(Long reportId, String userId, String workflowId,
                                            ReportDetailResponse detail, Boolean noticeViewerIsOperator,
                                            Long universeId) {

        List<DatasetInfo> datasets = parseDatasetsJson(detail.getDatasetsJson(), "reportId=" + reportId);
        if (datasets == null || datasets.isEmpty()) {
            datasets = new ArrayList<>();
            datasets.add(flatSingle(detail));
        }

        // 실행 실패/빈 결과 시 0행으로 덮어쓰지 않도록 기존 스냅샷을 보존한다.
        // 성공 경로에선 prior 스냅샷(최대 수만 행)을 읽지 않도록 실패 시에만 lazy 로드한다.
        List<DatasetInfo> existing = null;
        // 앞 스냅샷이 없는 칸이 실패·거절되면 그 칸은 쓰지 않는다 — 0행 칸이 생기면 가져오기·복사 직후 처음 여는 화면이
        // "아직 저장된 데이터 없음" 과 그 갱신 대신 갱신된 빈 보고서로 보이고, 실패 사유를 볼 길이 없다.
        List<DatasetInfo> toStore = new ArrayList<>(datasets);
        // 거절된 dataset 의 사유 — 화면이 갱신 결과로 알린다. 거절은 옛 스냅샷으로 되돌리지 않는다: 지금은 보지 못할 행일 수 있다.
        Map<Integer, String> refusals = new HashMap<>();
        Set<Integer> failedIdx = new HashSet<>();
        Set<Integer> keptIdx = new HashSet<>();
        // 이번 실행으로 달라진 칸이 있는가 — 새 결과를 얻었거나, 거절되어 옛 행을 비웠다.
        boolean snapshotChanged = false;
        // 소유자의 행도 소유자 권한으로 셰이핑된다 — 여는 사람 칸과 같이 고지를 행 곁에 남긴다.
        boolean anyShaped = false;
        Set<String> distortion = new HashSet<>();

        for (int i = 0; i < datasets.size(); i++) {
            DatasetInfo ds = datasets.get(i);
            if (ds == null) continue;
            reportDatasetSource.repairCoordinate(ds, userId, universeId);
            // bookmark/인라인 SQL 모두 federation 단일 경로로 재실행 — refresh 가
            // federation(첨부 표 조인) SQL 을 main DB 로 직행시키던 구멍을 닫는다.
            DatasetExecution exec = executeForDataset(ds, userId, userId, universeId, workflowId);
            boolean ok = exec.ok();
            if (!ok) failedIdx.add(i);
            if (ok) {
                anyShaped |= exec.accessApplied();
                distortion.addAll(exec.distortionContexts());
            }
            if (exec.refusal() != null) {
                refusals.put(i, exec.refusal());
                if (existing == null) existing = dataStorageService.getAllDatasets(reportId);
                if (slotOf(existing, i) == null) toStore.set(i, null);
                else snapshotChanged = true;
                continue;
            }
            boolean fresh = ok && ds.getRawData() != null && !ds.getRawData().isEmpty();
            // 셰이핑이 걸려 빈 결과는 지금의 Access Rules 로 볼 수 있는 전부다 — 더 넓던 때의 옛 스냅샷으로 되돌리면
            // 좁힌 규칙이 이미 저장한 보고서에 닿지 않는다.
            if (!fresh && !exec.accessApplied()) {
                if (existing == null) existing = dataStorageService.getAllDatasets(reportId);
                DatasetInfo prior = slotOf(existing, i);
                if (prior != null && prior.getRawData() != null && !prior.getRawData().isEmpty()) {
                    log.warn("[refresh] '{}' 실행 결과 없음 — 기존 스냅샷({}행) 보존", ds.getLabel(), prior.totalRows());
                    ds.adoptRows(prior);
                    keptIdx.add(i);
                } else if (prior == null && !ok) {
                    toStore.set(i, null);
                }
            }
            if (ok && !keptIdx.contains(i)) snapshotChanged = true;
        }

        // detail 진입의 read-only 재사용 버퍼. 다음 refresh가 자동 overwrite.
        List<String> ownerNotices;
        LocalDateTime refreshedAt;
        if (snapshotChanged) {
            dataStorageService.saveDatasets(reportId, toStore);
            ownerNotices = AccessNotices.build(anyShaped, distortion);
            dataStorageService.saveOwnerNotices(reportId, ownerNotices);
            refreshedAt = LocalDateTime.now();
        } else {
            dataStorageService.saveKeptDatasets(reportId, toStore);
            ownerNotices = dataStorageService.readOwnerNotices(reportId);
            refreshedAt = screenTime(dataStorageService.snapshotWrittenAt(reportId));
        }
        // 소유자가 숫자를 새로 떠 왔다 — 사람 칸도 함께 버린다. 문장 지문(_src)은 SQL 이 바뀔 때만
        // 달라져서, 같은 문장을 다시 돌린 이 경우를 못 잡는다.
        dataStorageService.deleteViewerSnapshots(reportId);

        CanvasVirtualFs vfs = CanvasVirtualFs.fromSerialized(detail.getTemplateSource());
        String renderedHtml = templateRenderer.renderVfsLazy(vfs, "report", String.valueOf(reportId));

        List<ReportRefreshResponse.DatasetMeta> datasetMetas = new ArrayList<>();
        for (int i = 0; i < datasets.size(); i++) {
            DatasetInfo ds = datasets.get(i);
            if (ds == null) continue;
            int rowCount = ds.totalRows();
            datasetMetas.add(ReportRefreshResponse.DatasetMeta.builder()
                    .idx(i)
                    .label(ds.getLabel())
                    .userQuestion(ds.getUserQuestion())
                    .rowCount(rowCount)
                    .refusal(refusals.get(i))
                    .failed(failedIdx.contains(i))
                    .keptEarlierRows(keptIdx.contains(i))
                    .accessRules(ds.getAccessRules())
                    .build());
        }

        return ReportRefreshResponse.builder()
                .reportId(detail.getReportId())
                .title(detail.getTitle())
                .userQuestion(detail.getUserQuestion())
                .sqlQuery(detail.getSqlQuery())
                .htmlTemplate(renderedHtml)
                .columnMetadata(detail.getColumnMetadata())
                .templateSource(detail.getTemplateSource())
                .datasetsJson(detail.getDatasetsJson())
                .formatFieldsJson(detail.getFormatFieldsJson())
                .bookmarkId(detail.getBookmarkId())
                .workflowId(workflowId)
                .createdAt(detail.getCreatedAt())
                .updatedAt(detail.getUpdatedAt())
                .refreshedAt(refreshedAt)
                .datasets(datasetMetas)
                // 갱신은 지금의 Masking 으로 다시 가린다 — 연 때 받은 고지를 두면 처음 가려진 컬럼이 고지 없이 *** 로 보이고, 끈 뒤에도
                // 고지가 남는다. 방금 쓴 행으로 연 때와 같은 판정을 한다.
                .notices(noticeViewerIsOperator == null ? null
                        : refreshNotices(ownerNotices, datasets, noticeViewerIsOperator))
                .build();
    }

    private List<String> refreshNotices(List<String> ownerNotices, List<DatasetInfo> datasets, boolean viewerIsOperator) {
        List<String> notices = new ArrayList<>(ownerNotices == null ? List.of() : ownerNotices);
        if (datasetMasker.masksAnything(datasets, viewerIsOperator)) {
            notices.add(MASKED_COLUMNS_NOTICE);
        }
        return notices;
    }

    // datasetIdx → DatasetInfo. multi-chip 은 datasetsJson 슬롯, single-chip(legacy)은 flat field 합성
    // package-private: 같은 패키지의 ReportSqlEditService 가 chip SQL 수정 검사에서 재사용한다.
    DatasetInfo resolveDatasetInfo(ReportDetailResponse detail, int datasetIdx) {
        List<DatasetInfo> datasets = parseDatasetsJson(detail.getDatasetsJson(), "reportId=" + detail.getReportId());
        if (datasets != null && !datasets.isEmpty()) {
            if (datasetIdx < 0 || datasetIdx >= datasets.size()) return null;
            return datasets.get(datasetIdx);
        }
        if (datasetIdx != 0) return null;
        return flatSingle(detail);
    }

    // datasetsJson 이 없는 옛 보고서의 flat 필드를 chip 1개로 합성한다. 갱신·열람·SQL 수정이 모두 이것을 쓴다 —
    // 필드를 한 곳에만 더하면 그 경로에서만 chip 이 조용히 달라진다.
    private static DatasetInfo flatSingle(ReportDetailResponse detail) {
        DatasetInfo single = new DatasetInfo();
        single.setLabel(chipLabel(detail.getUserQuestion()));
        single.setUserQuestion(detail.getUserQuestion());
        single.setSqlQuery(detail.getSqlQuery());
        single.setColumnMetadata(detail.getColumnMetadata());
        single.setBookmarkId(detail.getBookmarkId());
        return single;
    }

    /**
     * chip 표시 이름. <b>자연어 질문이 곧 이름</b>이다 — 화면의 flat 합성({@code datasets.js load})과
     * {@link #resolveDatasetInfo} 의 legacy 합성이 이미 쓰는 규칙이고, multi-chip 저장은 클라이언트가
     * 보낸 같은 값을 그대로 영속화한다. 여기서만 {@code "default"} 를 박아 넣던 탓에 <b>단일 chip 으로
     * 첫 저장된 보고서만</b> 이름이 {@code default} 로 굳었고(재진입 시 datasetsJson 을 읽는 순간
     * 드러남), 이후 chip 을 늘려도 0번 칩에 그대로 남아 전파됐다. 그 {@code default} 는 최후값에서도
     * 걷었다 — {@link #FALLBACK_CHIP_LABEL} 참조.
     *
     * <p>질문이 비어 있을 때만 {@link #FALLBACK_CHIP_LABEL} — 이름 없는 칩을 만들지 않기 위한 최후값이다.
     *
     * <p>public 인 이유는 chip 을 만드는 자리가 여기 말고도 있기 때문이다 — flat 승격
     * ({@code ReportCrudService})과 백필({@code ReportDatasetsJsonBackfill}). 규칙을
     * 복제하면 위 증상이 그 경로에서 그대로 재생산된다.
     */
    public static String chipLabel(String userQuestion) {
        return (userQuestion != null && !userQuestion.isBlank())
                ? userQuestion.trim() : FALLBACK_CHIP_LABEL;
    }

    // stateless 렌더 — DB 저장이나 LLM 호출 없음.
    public Map<String, Object> renderPreview(CanvasRenderPreviewRequest request, String userId,
                                             boolean operator) {
        String template = request.getTemplateSource();
        if (template == null || template.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "templateSource가 비어 있습니다.");
        }
        CanvasVirtualFs vfs = CanvasVirtualFs.fromSerialized(template);

        if (request.getReportId() != null) {
            // 저장된 보고서의 스냅샷을 읽는다 — reportId 를 요청 본문으로 받는 경로라 게이트가
            // 컨트롤러가 아니라 여기 선다.
            List<ReportDataStorageService.DatasetSummary> stored =
                    storedSummariesFor(request.getReportId(), userId, operator);
            if (stored != null && !stored.isEmpty()) {
                String renderedHtml = templateRenderer.renderVfsLazy(
                        vfs, "report", String.valueOf(request.getReportId()));
                return Map.of("htmlCss", renderedHtml, "templateSource", template);
            }
            // storage 비어 있음 — request payload로 fallback (아래)
        }

        // preview-only draft handle — 모달 외부의 stateless 렌더라 호출별로 새로 만들고
        // 곧장 cleanup 가능. 사용자 명시 save 흐름과 충돌 안 함.
        List<DatasetInfo> datasets = parseDatasetsJson(request.getDatasetsJson(), "reportId=" + request.getReportId());
        if (datasets == null || datasets.isEmpty()) {
            datasets = List.of(buildSingleDatasetFromRequest(request));
        }
        // 이 행은 브라우저가 보낸 것이다 — 저장이 옮기지 못하게 미리보기 전용 접두로 둔다(tryMigrateFromDraft 가 거른다).
        String previewDraftId = PREVIEW_DRAFT_PREFIX + UUID.randomUUID().toString().substring(0, 8);
        dataStorageService.saveDatasetsByDraft(previewDraftId, userId, datasets);
        String renderedHtml = templateRenderer.renderVfsLazy(vfs, "draft", previewDraftId);
        return Map.of(
                "htmlCss", renderedHtml,
                "templateSource", template,
                "previewDraftId", previewDraftId
        );
    }

    private DatasetInfo buildSingleDatasetFromRequest(CanvasRenderPreviewRequest request) {
        SqlResult rawData = RenderPreviewRows.parse(request.getRawDataJson(), objectMapper);
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel(null);
        ds.setColumnMetadata(null);
        ds.setRows(rawData, null);
        return ds;
    }

    // ===== 파싱/유틸 =====

    /** 렌더 미리보기가 브라우저의 행을 싣는 draft 칸의 접두 — 저장이 이 칸을 옮기지 않는다. */
    static final String PREVIEW_DRAFT_PREFIX = "preview-";

    // 데이터는 바인딩 실행에서만 생긴다 — 렌더 미리보기의 칸은 브라우저가 보낸 행이라 정식 스냅샷이 될 수 없다. 저장은 SQL 을 다시 돌린다.
    static boolean adoptableDraft(String draftId) {
        return draftId != null && !draftId.isBlank() && !draftId.startsWith(PREVIEW_DRAFT_PREFIX);
    }

    private static String newDraftId() {
        // workflowId 와 구분 위한 가독 prefix — quvi_workflow row 와는 무관 (frontend 측 식별자).
        return "draft-" + UUID.randomUUID().toString().substring(0, 8);
    }

    // 실패는 null 이라 부른 쪽이 chip 하나로 펴서 조용히 넘어간다 — 망가진 행을 찾을 단서는 이 log 의 owner 뿐이다.
    private List<DatasetInfo> parseDatasetsJson(String datasetsJson, String owner) {
        if (datasetsJson == null || datasetsJson.isBlank()) return null;
        try {
            return objectMapper.readValue(datasetsJson, new TypeReference<>() {});
        } catch (Exception e) {
            log.warn("datasetsJson 파싱 실패 ({}): {}", owner, e.toString());
            return null;
        }
    }

    private Map<String, String> parseEditDraftIds(String editDraftIdsJson) {
        if (editDraftIdsJson == null || editDraftIdsJson.isBlank()) return Map.of();
        try {
            Map<String, String> m = objectMapper.readValue(editDraftIdsJson,
                    new TypeReference<Map<String, String>>() {});
            return m != null ? m : Map.of();
        } catch (Exception e) {
            log.warn("editDraftIdsJson 파싱 실패 — 편집 draft 없이 진행: {}", e.getMessage());
            return Map.of();
        }
    }

    /**
     * dataset 1건을 실행해 rawData 를 채운다. bookmark 든 인라인 SQL 이든 <b>federation</b>
     * 단일 경로로 수렴한다 — bookmark 면 날짜 바인딩한 SQL 을 {@code executeShapedStreaming}
     * 로 돌려야 federation(첨부 표 조인) 리포트가 main DB 직행으로 깨지지 않는다
     * (첨부 표 컬럼이 원본 DB 로 직행해 실패한다). 실패/거부는
     * {@code rawData=[]} 로 두고 false 반환 — 호출자(refresh)가 기존 스냅샷 보존 여부를 판단한다.
     *
     * @return 실행이 성공해 fresh rawData 로 갱신했으면 true (정상 0행 포함), 실패/미실행이면 false
     */
    private boolean executeForDataset(DatasetInfo ds, String userId, String workflowId) {
        return executeForDataset(ds, userId, userId, workflowId).ok();
    }

    /**
     * 실행 1회의 결과 — 돌았는가와, 그 행에 권한 셰이핑이 실제로 걸렸는가.
     *
     * <p>셰이핑 사실을 여기까지 끌고 오는 이유: 여는 사람 권한으로 다시 돌린 자리의 고지는 "이
     * 범위에 규칙이 있나" 가 아니라 "이번 문장에 걸렸나" 로 서야 참이다. 규칙이 있어도 문장이 그
     * semantic table 을 안 건드리면 안 걸린다.
     *
     * <p>{@code refusal} 은 관문 거부나 실행 주체 전환 실패의 사유다 — 일시적 실행 실패면 null 이다.
     */
    private record DatasetExecution(boolean ok, boolean accessApplied, Set<String> distortionContexts,
                                    String refusal) {
        DatasetExecution(boolean ok, boolean accessApplied, Set<String> distortionContexts) {
            this(ok, accessApplied, distortionContexts, null);
        }

        static DatasetExecution failed() {
            return failed(null);
        }

        static DatasetExecution failed(String refusal) {
            return new DatasetExecution(false, false, Set.of(), refusal);
        }
    }

    // 거절은 사람이 고칠 사유다 — 로그에만 두면 화면은 일반 실패나 옛 스냅샷만 보인다. HTTP status 로 가르지 않는다:
    // SQL_EXECUTION_FAILED(422) 가 타임아웃·끊김 같은 일시적 실패도 감싸, 그것까지 거절로 보면 갱신이 옛 스냅샷을 지운다.
    static String refusalOf(Exception e) {
        return e instanceof RefusedBeforeExecutionException refusal ? refusal.getMessage() : null;
    }

    /**
     * 문장과 실행 좌표는 {@code ownerUserId} 로 풀고, 도는 것은 {@code executingUserId} 로 한다.
     *
     * <p>둘이 갈리는 자리는 공유 보고서를 남이 열 때 하나뿐이다. bookmark 와 접속 좌표는 소유자의
     * 것이라 여는 사람 신원으로는 찾을 수 없고(그 조회는 소유자 검사를 통과 못 한다), 반대로
     * 셰이핑은 여는 사람 신원으로 걸려야 한다 — 그래서 두 축을 따로 받는다. 공유가 옮기는 것은
     * 보는 눈이지 실행 좌표가 아니다.
     */
    private DatasetExecution executeForDataset(DatasetInfo ds, String ownerUserId,
                                                String executingUserId, String workflowId) {
        return executeForDataset(ds, ownerUserId, executingUserId, null, workflowId);
    }

    // universeId 는 보고서의 Universe 다 — Saved SQL 이 없는 데이터셋의 좌표와 문장을 풀 Semantic Layer 를 정한다. Saved SQL 이 있으면
    // 좌표는 그 행이 정한다(그 행도 보고서의 Universe 에 만들어진다). null 이면 실행하는 사람이 소유자이고 그 사람의 Universe 로 푼다.
    private DatasetExecution executeForDataset(DatasetInfo ds, String ownerUserId, String executingUserId,
                                                Long universeId, String workflowId) {
        if (ds == null) return DatasetExecution.failed();
        // 첨부 표 데이터셋은 어느 경로(생성·수정·저장·갱신·공유 열람)에서 불려도 여기서 끝난다 — 그 표는
        // session 과 함께 사라져, 실행하면 고객 DB 로 가서 없는 표가 되고 빈 데이터로 굳는다.
        Optional<FederationQueryExecutor.ShapedExecution> attached;
        try {
            attached = attachmentRows.executionFor(ds, ownerUserId);
        } catch (Exception e) {
            // 판정하지 못했으면 실행도 하지 않는다 — 실패로 두면 갱신은 옛 스냅샷을 지키고 다음 시도가 다시 판정한다.
            log.warn("[report-exec] 출처 turn 판정 실패 — 실행하지 않는다 (workflowId={}, index={}): {}",
                    ds.getSourceWorkflowId(), ds.getSourceIndex(), e.toString());
            ds.setRows(SqlResult.empty(List.of()), null);
            return DatasetExecution.failed();
        }
        if (attached.isPresent()) {
            ds.setRows(attached.get().rows(), null);
            ReportDatasetMasker.record(ds, attached.get());
            ds.setFromAttachment(true);
            return new DatasetExecution(true, false, Set.of());
        }
        try {
            String sqlToRun = boundSql(ds, ownerUserId);
            if (sqlToRun == null || sqlToRun.isBlank()) {
                ds.setRows(SqlResult.empty(List.of()), null);
                return DatasetExecution.failed();
            }
            var dbcOpt = reportDatasetSource.target(ds, ownerUserId, universeId);
            if (dbcOpt.isEmpty()) {
                log.warn("[report-exec] 실행 좌표를 정할 수 없다 (user={}, bookmarkId={})",
                        ownerUserId, ds.getBookmarkId());
                ds.setRows(SqlResult.empty(List.of()), null);
                return DatasetExecution.failed();
            }
            ReportDatasetRunner.Run run = datasetRunner.run(sqlToRun, dbcOpt.get(), universeId, workflowId,
                    executingUserId);
            run.applyTo(ds);
            return new DatasetExecution(true, run.exec().accessApplied(), run.exec().distortionContexts());
        } catch (Exception e) {
            logExecutionFailure(ds, e);
            ds.setRows(SqlResult.empty(List.of()), null);
            return DatasetExecution.failed(refusalOf(e));
        }
    }

    // DB 거부 원문은 문장 조각과 조건 값을 되풀이하고 stack 은 cause 의 메시지까지 찍는다 — 거부면 원인 type·SQLState·길이와 던진
    // 자리만 남긴다. 그 밖의 실패는 어디서 났는지가 stack 에만 있어 예외를 그대로 싣는다.
    private static void logExecutionFailure(DatasetInfo ds, Exception e) {
        Integer sqlLength = ds.getSqlQuery() != null ? ds.getSqlQuery().length() : null;
        if (!carriesDbRefusalText(e)) {
            log.warn("[report-exec] dataset 실행 실패 (sqlLength={}, bookmarkId={})", sqlLength, ds.getBookmarkId(), e);
            return;
        }
        SQLException sqlError = null;
        StringJoiner causes = new StringJoiner("<");
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            causes.add(t.getClass().getSimpleName());
            if (sqlError == null && t instanceof SQLException se) {
                sqlError = se;
            }
        }
        StackTraceElement[] stack = e.getStackTrace();
        log.warn("[report-exec] dataset 실행 실패 (sqlLength={}, bookmarkId={}): DB 거부 원문 생략 (chars={}, sqlState={}, causes={}, at={})",
                sqlLength, ds.getBookmarkId(), e.getMessage() == null ? 0 : e.getMessage().length(),
                sqlError == null ? null : sqlError.getSQLState(), causes, stack.length == 0 ? null : stack[0]);
    }

    private static boolean carriesDbRefusalText(Exception e) {
        // 소스가 갈린 문장은 조각의 DB 거부를 cause 없이 메시지에만 실은 INVALID_INPUT 으로 올린다 — 같은 모양의 다른 거절과 가를 수 없다.
        if (e instanceof BusinessException be && be.getExceptionMessage() == ExceptionMessage.INVALID_INPUT
                && !(e instanceof RefusedBeforeExecutionException)) {
            return true;
        }
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof StatementRefusedException
                    || (t instanceof BusinessException be && be.getExceptionMessage() == ExceptionMessage.PROXY_QUERY_FAILED)
                    || (t instanceof FederationException fe && fe.getKind() == FederationException.Kind.ASSEMBLY_FAILED)) {
                return true;
            }
        }
        return false;
    }

    // 파라미터는 기본값으로 채운다 — 파라미터가 없으면 문장 그대로다.
    private String boundSql(DatasetInfo ds, String userId) {
        return (ds.getBookmarkId() != null)
                ? savedSqlBindingService.resolveBoundSql(ds.getBookmarkId(), userId)
                : ds.getSqlQuery();
    }

    // 못 직렬화하면 던진다 — 빈 문자열로 떨어지면 저장 경로가 그것을 datasetsJson 에 그대로 써서 보고서의 chip 이 모두 사라지는데
    // 로그도 없고 사용자에게는 성공으로 보인다.
    private String toDatasetsJson(Object obj) {
        if (obj == null) return "";
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR, "datasetsJson 직렬화 실패: " + e.getMessage());
        }
    }

    private String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

}
