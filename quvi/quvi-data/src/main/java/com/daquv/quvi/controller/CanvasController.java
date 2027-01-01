package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.canvas.CanvasRenderPreviewRequest;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.service.report.ReportDatasetValues;
import com.daquv.quvi.service.report.ReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Canvas 가 그리는 저장 전 초안 — 화면 코드를 그려 보고, 그 초안의 dataset 을 읽는다. */
@RestController
@RequestMapping("/canvas")
@RequiredArgsConstructor
public class CanvasController {

    private final ReportService reportService;
    private final ReportDatasetValues datasetValues;

    /**
     * 저장 전 draft 의 transient dataset 을 fetch — 저장되지 않은
     * (reportId 미발급) 상태에서도 iframe 이 lazy-fetch 할 수 있도록.
     *
     * <p>ownership: draftId 는 backend 가 발급한 random 8-hex id ({@code ReportService.newDraftId},
     * 16^8 ≈ 43억).
     * 추가로 draft namespace 에 함께 영속화된 owner userId 와 호출 user 가 일치하는지 검증.
     */
    @GetMapping("/drafts/{draftId}/{idx}/rows")
    public ResponseEntity<SuccessResponse<ReportDatasetPageDto>> getDraftDatasetRows(
            @PathVariable("draftId") String draftId,
            @PathVariable("idx") int idx,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "16000") int size,
            @RequestParam(value = "params", required = false) String params) {
        String userId = AuthContext.getCurrentUserId();
        Map<String, String> values = datasetValues.parse(params);
        ReportDatasetPageDto dto = values.isEmpty()
                ? reportService.draftDatasetPageFor(draftId, userId, idx, page, size)
                : datasetValues.draftPage(draftId, userId, idx, page, size, values);
        return ResponseEntity.ok(SuccessResponse.success(dto));
    }

    /** 답이 연 저장 전 초안의 문서와 화면 코드 — 답의 frame 은 초안 id({@code view_draft_id})만 싣는다. */
    @GetMapping("/drafts/{draftId}")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> getDraftView(@PathVariable("draftId") String draftId) {
        String userId = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(reportService.draftView(draftId, userId)));
    }

    @PostMapping("/render-preview")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> renderPreview(
            @RequestBody CanvasRenderPreviewRequest request) {
        String userId = AuthContext.getCurrentUserId();
        Map<String, Object> result = reportService.renderPreview(
                request, userId, AuthContext.hasUniverseAdminAccess());
        return ResponseEntity.ok(SuccessResponse.success(result));
    }
}
