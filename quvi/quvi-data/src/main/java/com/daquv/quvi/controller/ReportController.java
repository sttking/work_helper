package com.daquv.quvi.controller;

import com.daquv.quvi.dto.savedsql.SavedSqlDetailResponse;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.report.ChipDeleteImpactDto;
import com.daquv.quvi.dto.report.ReportAutoRefreshEntry;
import com.daquv.quvi.dto.report.ReportAutoRefreshRequest;
import com.daquv.quvi.dto.report.ReportAutoRefreshView;
import com.daquv.quvi.dto.report.ReportFolderAssignRequest;
import com.daquv.quvi.dto.report.ReportFolderOrderRequest;
import com.daquv.quvi.dto.report.ReportFolderSaveRequest;
import com.daquv.quvi.dto.report.ReportFolderView;
import com.daquv.quvi.dto.report.ReportShareCandidate;
import com.daquv.quvi.dto.report.ReportShareTargetsRequest;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.dto.report.ReportImportRequest;
import com.daquv.quvi.dto.report.ReportRefreshResponse;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.dto.report.ReportSummaryResponse;
import com.daquv.quvi.dto.report.ReportDeckLayout;
import com.daquv.quvi.dto.report.ReportSlideLayout;
import com.daquv.quvi.dto.report.ReportSlidePlan;
import com.daquv.quvi.dto.report.SqlEditPreviewRequest;
import com.daquv.quvi.dto.report.SqlEditPreviewResponse;
import com.daquv.quvi.service.report.ReportActor;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.report.ReportDataStorageService;
import com.daquv.quvi.service.report.ReportDatasetValues;
import com.daquv.quvi.service.report.ReportExportImportService;
import com.daquv.quvi.service.report.ReportService;
import com.daquv.quvi.service.report.ReportSqlEditService;
import com.daquv.quvi.service.report.ReportAutoRefreshSettingsService;
import com.daquv.quvi.service.report.ReportFolderService;
import com.daquv.quvi.service.report.ReportPptxWriter;
import com.daquv.quvi.service.report.ReportVersionService;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.util.ContentDispositions;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

@RestController
@RequestMapping("/report")
@RequiredArgsConstructor
public class ReportController {

    private final ReportCrudService reportCrudService;
    private final ReportService reportService;
    private final ReportDatasetValues datasetValues;
    private final ReportExportImportService reportExportImportService;
    private final ReportDataStorageService reportDataStorageService;
    private final ReportSqlEditService reportSqlEditService;
    private final ReportAutoRefreshSettingsService reportAutoRefreshSettingsService;
    private final ReportFolderService reportFolderService;
    private final ReportPptxWriter reportPptxWriter;

    @PostMapping("/save-with-bookmark")
    public CompletableFuture<ResponseEntity<SuccessResponse<Map<String, Object>>>> saveWithBookmark(
            @RequestBody ReportSaveRequest request) {
        String userId = AuthContext.getCurrentUserId();
        return reportService.saveWithBookmark(request, userId)
                .thenApply(result -> ResponseEntity.ok(SuccessResponse.success(result)));
    }

    @PostMapping("/{id}/refresh")
    public ResponseEntity<SuccessResponse<ReportRefreshResponse>> refresh(
            @PathVariable("id") Long id) {
        String userId = AuthContext.getCurrentUserId();
        ReportRefreshResponse response =
                reportService.refresh(id, userId, AuthContext.hasUniverseAdminAccess());
        return ResponseEntity.ok(SuccessResponse.success(response));
    }

    /**
     * Dataset rows lazy-fetch endpoint. iframe 내부의 fetch override 가 postMessage 로
     * parent (web_quvi chat part) 에 dataset 요청을 위임하면, 그쪽이 이 endpoint 로 페이지 단위
     * 조회 후 totalRows 초과 시 자동 페이지네이션해서 iframe 에 합쳐 응답.
     *
     * <p>web_quvi 의 dataset-fetch 큐는 브라우저 하나 안에서만 동시성을 1 로 고정한다 — JVM 에서는
     * 열람자 수만큼 페이지가 동시에 열리므로 page size 와 그쪽의 WebClient max-in-memory-size 는
     * 동시 열람 수와 함께 결정해야 한다. 실제 page 는 요청 size 가 더 커도
     * {@code ReportDataStorageService.MAX_PAGE_SIZE} 행으로 깎이므로 그 값이 기준이다.
     */
    @GetMapping("/{id}/dataset/{idx}/rows")
    public ResponseEntity<SuccessResponse<ReportDatasetPageDto>> getDatasetRows(
            @PathVariable("id") Long id,
            @PathVariable("idx") int idx,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "16000") int size,
            @RequestParam(value = "params", required = false) String params) {
        String userId = AuthContext.getCurrentUserId();
        // 화면이 값을 넣어 읽으면 저장된 행이 아니라 그 값으로 돈 그 사람의 칸이다 — 저장된 스냅샷은 바뀌지 않는다.
        Map<String, String> values = datasetValues.parse(params);
        if (!values.isEmpty()) {
            return ResponseEntity.ok(SuccessResponse.success(datasetValues.reportPage(
                    id, userId, idx, page, size, AuthContext.hasUniverseAdminAccess(), values)));
        }
        // 여기만 소유자가 아니라 "보이는가" 로 묻는다 — Universe 에 공유된 보고서를 남이 열면 본문 iframe 이
        // 이 endpoint 로 행을 가져온다. 공유가 여는 것은 이 읽기 하나이고, 아래 편집 형제들은 전부
        // 소유자 게이트로 남는다. 게이트와 "어느 칸에서 읽는가" 는 한 자리에 둔다.
        ReportDatasetPageDto dto = reportService.datasetPageFor(
                id, userId, idx, page, size, AuthContext.hasUniverseAdminAccess());
        return ResponseEntity.ok(SuccessResponse.success(dto));
    }

    /**
     * chip 상세가 읽는 저장 SQL. {@code /sql-bookmark/{id}} 의 보고서 축 형제다 — 그쪽은 bookmark
     * 소유자로 묻지만, 대리 편집에서 bookmark 의 주인은 부른 사람이 아니다.
     */
    @GetMapping("/{id}/dataset/{idx}/bookmark")
    public ResponseEntity<SuccessResponse<SavedSqlDetailResponse>> getDatasetBookmark(
            @PathVariable("id") Long id, @PathVariable("idx") int idx) {
        String userId = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(reportService.datasetBookmark(
                id, idx, userId, AuthContext.hasUniverseAdminAccess())));
    }

    @GetMapping("/list")
    public ResponseEntity<SuccessResponse<List<ReportSummaryResponse>>> list() {
        List<ReportSummaryResponse> reports = reportCrudService.list(currentActor());
        return ResponseEntity.ok(SuccessResponse.success(reports));
    }

    /**
     * Universe 안 전 소유자의 켜진 자동 갱신 — 운영자 전용. 보고서의 자동 갱신 창은 언제나 "연 보고서 하나" 라,
     * 운영자가 남의 것을 훑고 멈추는 자리는 이 목록이다.
     *
     * <p>⛔ 아래 {@code /{id}} 들보다 <b>위</b>에 있어야 한다.
     */
    @GetMapping("/auto-refresh")
    public ResponseEntity<SuccessResponse<List<ReportAutoRefreshEntry>>> listAutoRefresh() {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(
                reportAutoRefreshSettingsService.listEnabled(AuthContext.getCurrentUserId())));
    }

    /**
     * 목록을 정리하는 폴더 — 부르는 사람 것만 온다. 보고서 목록과 따로 오는 이유는 폴더가 보고서의
     * 속성이 아니라 <b>보는 사람의 것</b>이기 때문이다(ReportFolderService).
     *
     * <p>⛔ 아래 {@code /{id}} 들보다 <b>위</b>에 있어야 한다.
     */
    @GetMapping("/folders")
    public ResponseEntity<SuccessResponse<ReportFolderView>> folders() {
        return ResponseEntity.ok(SuccessResponse.success(
                reportFolderService.viewOf(AuthContext.getCurrentUserId())));
    }

    // 고친 뒤 전부를 돌려준다 — 화면이 목록을 다시 받지 않고 그 자리에서 다시 그린다.
    @PostMapping("/folders")
    public ResponseEntity<SuccessResponse<ReportFolderView>> createFolder(
            @RequestBody ReportFolderSaveRequest request) {
        return ResponseEntity.ok(SuccessResponse.success(
                reportFolderService.create(AuthContext.getCurrentUserId(), request.getName())));
    }

    @PostMapping("/folders/order")
    public ResponseEntity<SuccessResponse<ReportFolderView>> reorderFolders(
            @RequestBody ReportFolderOrderRequest request) {
        return ResponseEntity.ok(SuccessResponse.success(
                reportFolderService.reorderFolders(AuthContext.getCurrentUserId(), request.getFolderIds())));
    }

    @PostMapping("/folders/{folderId}")
    public ResponseEntity<SuccessResponse<ReportFolderView>> renameFolder(
            @PathVariable("folderId") String folderId, @RequestBody ReportFolderSaveRequest request) {
        return ResponseEntity.ok(SuccessResponse.success(
                reportFolderService.rename(AuthContext.getCurrentUserId(), folderId, request.getName())));
    }

    /** 폴더만 지운다 — 안에 있던 보고서는 배치만 풀린다. */
    @PostMapping("/folders/{folderId}/delete")
    public ResponseEntity<SuccessResponse<ReportFolderView>> deleteFolder(
            @PathVariable("folderId") String folderId) {
        return ResponseEntity.ok(SuccessResponse.success(
                reportFolderService.delete(AuthContext.getCurrentUserId(), folderId)));
    }

    /** 보고서를 폴더에 넣는다. 남이 올린 공용 보고서도 <b>내 목록에서만</b> 옮겨진다. */
    @PostMapping("/{id}/folder")
    public ResponseEntity<SuccessResponse<ReportFolderView>> assignFolder(
            @PathVariable("id") Long id, @RequestBody ReportFolderAssignRequest request) {
        return ResponseEntity.ok(SuccessResponse.success(
                reportFolderService.assign(currentActor(), id,
                        request.getFolderId(), request.getReportIds())));
    }

    /** 이 보고서를 Universe 전체에 연다(읽기 전용). Universe Admin·System Admin 만. */
    @PostMapping("/{id}/share")
    public ResponseEntity<SuccessResponse<Void>> share(@PathVariable("id") Long id) {
        reportCrudService.share(id, AuthContext.getCurrentUserId());
        return ResponseEntity.ok(SuccessResponse.success());
    }

    /** 지정 공유에서 고를 수 있는 계정 — 부른 사람이 선 Universe 의 계정 전부(자기 자신 제외). */
    @GetMapping("/share-candidates")
    public ResponseEntity<SuccessResponse<List<ReportShareCandidate>>> shareCandidates() {
        return ResponseEntity.ok(SuccessResponse.success(
                reportCrudService.shareCandidates(AuthContext.getCurrentUserId())));
    }

    /** 지정 공유의 받는 사람 목록. 고칠 수 있는 사람(소유자·운영자)만. */
    @GetMapping("/{id}/share-users")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> shareTargets(@PathVariable("id") Long id) {
        List<String> userIds = reportCrudService.shareTargets(id, currentActor());
        return ResponseEntity.ok(SuccessResponse.success(Map.of("userIds", userIds)));
    }

    /** 지정한 계정에게만 읽기로 연다. 소유자가 한다(운영자는 그 자리에서 대신). 비우면 개인으로 돌아간다. */
    @PostMapping("/{id}/share-users")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> shareToUsers(
            @PathVariable("id") Long id, @RequestBody ReportShareTargetsRequest request) {
        List<String> userIds = reportCrudService.shareToUsers(id, request.getUserIds(), currentActor());
        return ResponseEntity.ok(SuccessResponse.success(Map.of("userIds", userIds)));
    }

    /** 공유를 내린다(Universe 전체든 지정이든) — 행은 소유자의 개인 보고서로 남는다. */
    @PostMapping("/{id}/unshare")
    public ResponseEntity<SuccessResponse<Void>> unshare(@PathVariable("id") Long id) {
        reportCrudService.unshare(id, AuthContext.getCurrentUserId());
        return ResponseEntity.ok(SuccessResponse.success());
    }

    /**
     * 보이는 보고서를 내 것으로 복사한다 — 공유가 읽기만 열기 때문에, 고치려는 사람이 지나가는 문.
     * 사본은 자기 bookmark 를 새로 갖고, 데이터는 복사 직후 <b>복사한 사람 권한으로</b> 채워진다.
     */
    @PostMapping("/{id}/copy")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> copy(@PathVariable("id") Long id) {
        String userId = AuthContext.getCurrentUserId();
        Long newReportId = reportExportImportService.copyReport(id, userId);
        // import 와 같은 계약 — 사본은 데이터 없이 태어나므로 여기서 초기 snapshot 을 채운다.
        // 이 실행은 복사한 사람 권한으로 돌아, 사본의 숫자는 처음부터 그 사람이 볼 수 있는 것이다.
        reportService.refreshQuietly(newReportId, userId);
        Map<String, Object> data = Map.of("reportId", newReportId);
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    /**
     * 보고서를 파일 하나로 조립할 재료 — 키를 쥔 호출 시스템이 web_quvi 의 {@code report.html} 로 받는 재료다. 보이는 보고서만,
     * 그 사람이 화면에서 보는 행으로.
     */
    @GetMapping("/{id}/export-parts")
    public ResponseEntity<SuccessResponse<ReportService.ReportExportParts>> getExportParts(
            @PathVariable("id") Long id) {
        return ResponseEntity.ok(SuccessResponse.success(reportService.exportParts(
                id, AuthContext.getCurrentUserId(), AuthContext.hasUniverseAdminAccess())));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SuccessResponse<ReportDetailResponse>> getDetail(
            @PathVariable("id") Long id) {
        String userId = AuthContext.getCurrentUserId();
        // 페이지 진입 read-only 채널. storage 의 직전 snapshot 을
        // read-only 로 재사용해 rendered HTML (view spec + lazy-fetch script) 을
        // 함께 반환 — frontend 가 별도 /refresh 자동 호출 없이 곧장 iframe
        // srcdoc 에 박을 수 있다.
        ReportDetailResponse detail = reportService.getDetailRendered(
                id, userId, AuthContext.hasUniverseAdminAccess());
        return ResponseEntity.ok(SuccessResponse.success(detail));
    }

    @PostMapping("/{id}")
    public CompletableFuture<ResponseEntity<SuccessResponse<Map<String, Object>>>> update(
            @PathVariable("id") Long id,
            @RequestBody ReportSaveRequest request) {
        String userId = AuthContext.getCurrentUserId();
        return reportService.updateWithBookmark(id, request, userId,
                        AuthContext.hasUniverseAdminAccess())
                .thenApply(result -> ResponseEntity.ok(SuccessResponse.success(result)));
    }

    @GetMapping("/{id}/versions")
    public ResponseEntity<SuccessResponse<List<ReportVersionService.VersionHead>>> versions(
            @PathVariable("id") Long id) {
        return ResponseEntity.ok(SuccessResponse.success(reportCrudService.versions(id, currentActor())));
    }

    /** 되살리지 않는다 — 화면이 불러가 화면 상태로 두고, 저장해야 남는다. */
    @GetMapping("/{id}/versions/{reportVersionId}")
    public ResponseEntity<SuccessResponse<ReportVersionService.Definition>> version(
            @PathVariable("id") Long id, @PathVariable("reportVersionId") long reportVersionId) {
        return ResponseEntity.ok(SuccessResponse.success(reportCrudService.version(
                id, reportVersionId, currentActor())));
    }

    @PostMapping("/{id}/title")
    public ResponseEntity<SuccessResponse<Void>> updateTitle(
            @PathVariable("id") Long id,
            @RequestBody Map<String, String> body) {
        reportCrudService.updateTitle(id, currentActor(), body.get("title"));
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/{id}/delete")
    public ResponseEntity<SuccessResponse<Void>> delete(
            @PathVariable("id") Long id) {
        reportCrudService.delete(id, currentActor());
        return ResponseEntity.ok(SuccessResponse.success());
    }

    /**
     * Chip SQL 수정 dry-run — 사용자가 상세 모달에서 고친 SQL 을 1회 실행해 결과 컬럼을 확정하고,
     * 그 컬럼 집합을 기존 컬럼·view spec 참조와 대조해 등급을 응답한다. 실행 결과 행은 편집용
     * draft namespace 에만 적재되며 보고서의 정식 스냅샷·datasetsJson·view spec 은 건드리지 않는다
     * — 확정은 사용자가 저장 버튼을 눌러 {@code POST /{id}} 를 탈 때 일어난다.
     *
     * <p>frontend 가 이 응답의 grade 로 분기한다: BREAKING 이 아니면 곧바로 화면에 적용하고,
     * BREAKING 이면 깨지는 위치를 보여준 뒤 사용자 의사를 묻는다.
     */
    @PostMapping("/dataset/preview-sql-edit")
    public ResponseEntity<SuccessResponse<SqlEditPreviewResponse>> previewSqlEdit(
            @RequestBody SqlEditPreviewRequest request) {
        String userId = AuthContext.getCurrentUserId();
        SqlEditPreviewResponse response = reportSqlEditService.preview(
                request, userId, AuthContext.hasUniverseAdminAccess());
        return ResponseEntity.ok(SuccessResponse.success(response));
    }

    /**
     * Chip 삭제 dry-run — 영향도(iframe template 안의 fetch 참조) 만 응답한다. 화면은 참조가 있으면 그 자리가 빈
     * 데이터로 그려진다는 확인을 받는다 — 화면 코드를 고쳐 맞추는 일은 Orchestrator 의 몫이다.
     *
     * <p>아무것도 바꾸지 않는 read 지만 POST 다 — 판정할 view spec(본문 {@code templateSource}, 이 저장이 쓸 화면 상태)이
     * URL 에 실리지 않는다.
     */
    @PostMapping("/{id}/dataset/{index}/preview-delete")
    public ResponseEntity<SuccessResponse<ChipDeleteImpactDto>> previewChipDelete(
            @PathVariable("id") Long id,
            @PathVariable("index") int index,
            @RequestBody Map<String, String> body) {
        ChipDeleteImpactDto impact = reportCrudService.previewChipDelete(
                id, index, body.get("templateSource"), currentActor());
        return ResponseEntity.ok(SuccessResponse.success(impact));
    }

    /**
     * 자동 갱신 설정 — 저장된 정책 + 배포 상한 + 고를 수 있는 감시 대상을 한 번에. 셋이 나뉘면
     * 화면이 "10분으로 정했는데 왜 5분마다 도나" 를 설명하지 못하거나 왕복 두 번 뒤에야 열린다.
     */
    @GetMapping("/{id}/auto-refresh")
    public ResponseEntity<SuccessResponse<ReportAutoRefreshView>> getAutoRefresh(
            @PathVariable("id") Long id) {
        String userId = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(
                reportAutoRefreshSettingsService.view(id, userId, AuthContext.hasUniverseAdminAccess())));
    }

    /** 응답은 저장된 뒤의 화면 한 벌이다 — 저장 직후 clamp·되읽기 결과를 다시 묻지 않게. */
    @PostMapping("/{id}/auto-refresh")
    public ResponseEntity<SuccessResponse<ReportAutoRefreshView>> saveAutoRefresh(
            @PathVariable("id") Long id,
            @RequestBody ReportAutoRefreshRequest request) {
        String userId = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(reportAutoRefreshSettingsService.save(
                id, userId, AuthContext.hasUniverseAdminAccess(), request)));
    }

    /** 끄기만 한다 — 주기·감시 목록은 남는다. 응답은 저장된 뒤의 화면 한 벌이다. */
    @PostMapping("/{id}/auto-refresh/stop")
    public ResponseEntity<SuccessResponse<ReportAutoRefreshView>> stopAutoRefresh(
            @PathVariable("id") Long id) {
        String userId = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(reportAutoRefreshSettingsService.stop(
                id, userId, AuthContext.hasUniverseAdminAccess())));
    }

    @GetMapping("/{id}/export")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> exportReport(
            @PathVariable("id") Long id) {
        String userId = AuthContext.getCurrentUserId();
        Map<String, Object> bundle = reportExportImportService.exportReport(
                id, userId, AuthContext.hasUniverseAdminAccess());
        return ResponseEntity.ok(SuccessResponse.success(bundle));
    }

    /**
     * 보고서 화면들을 화면마다 한 장씩 PPT 로 내려받는다. 배치는 브라우저가 화면에서 읽어 보낸 것이라
     * 보고서를 다시 읽지 않는다 — 저장 전 보고서도, 남의 공유 보고서를 내 권한으로 본 화면도 보이는 그대로 나간다.
     */
    @PostMapping("/export-pptx")
    public ResponseEntity<byte[]> exportPptx(@RequestBody ReportDeckLayout layout) {
        ReportPptxWriter.Deck deck = reportPptxWriter.write(layout);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDispositions.attachment(deck.filename()))
                .contentType(MediaType.parseMediaType(ReportPptxWriter.CONTENT_TYPE))
                .body(deck.content());
    }

    /**
     * 같은 배치를 파일 대신 <b>자리</b>로 — 고르는 창의 미리보기가 쓴다. 담는 규칙은 내보내기와 같은
     * 코드라 미리보기가 약속한 화면과 파일이 갈리지 않는다.
     */
    @PostMapping("/export-pptx/plan")
    public ResponseEntity<SuccessResponse<ReportSlidePlan>> planPptx(@RequestBody ReportSlideLayout layout) {
        return ResponseEntity.ok(SuccessResponse.success(reportPptxWriter.plan(layout)));
    }

    @PostMapping("/import")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> importReport(
            @RequestBody ReportImportRequest request) {
        String userId = AuthContext.getCurrentUserId();
        Long newId = reportExportImportService.importReport(
                request.getBundle(), userId, request.isSetAsDashboard());
        // import contract: bundle 에 데이터가 없어 storage 초기 snapshot 을 여기서 채운다.
        reportService.refreshQuietly(newId, userId);
        return ResponseEntity.ok(SuccessResponse.success(Map.of("reportId", newId)));
    }

    private static ReportActor currentActor() {
        return new ReportActor(AuthContext.getCurrentUserId(), AuthContext.hasUniverseAdminAccess());
    }
}
