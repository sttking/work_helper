package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.pipeline.PipelinePressRequest;
import com.daquv.quvi.dto.pipeline.PipelinePreviewRequest;
import com.daquv.quvi.dto.pipeline.PipelinePreviewView;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineView;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.pipeline.PipelineDefinitionReader;
import com.daquv.quvi.service.pipeline.PipelineFileStore;
import com.daquv.quvi.service.pipeline.PipelineService;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Pipelines 화면의 창구 — System Admin 만(DP-C1). operator tools 의 setting area 와 같은 {@link PipelineService} 길을 지난다.
 */
@RestController
@RequestMapping("/pipelines")
@RequiredArgsConstructor
public class PipelineController {

    private final PipelineService service;

    private void systemAdmin() {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
    }

    @GetMapping
    public ResponseEntity<SuccessResponse<List<PipelineView>>> list() {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(service.list()));
    }

    @GetMapping("/objects")
    public ResponseEntity<SuccessResponse<List<PipelineView.ObjectView>>> objects() {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(service.objects()));
    }

    @PostMapping("/objects/{objectId}/delete")
    public ResponseEntity<SuccessResponse<Void>> dropObject(@PathVariable Long objectId) {
        systemAdmin();
        service.dropObject(objectId);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    @PostMapping("/objects/{objectId}/remove")
    public ResponseEntity<SuccessResponse<Void>> removeObject(@PathVariable Long objectId) {
        systemAdmin();
        service.removeObject(objectId);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    @PostMapping("/objects/{objectId}/release")
    public ResponseEntity<SuccessResponse<Void>> releaseObject(@PathVariable Long objectId) {
        systemAdmin();
        service.releaseObject(objectId);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    @PostMapping("/preview")
    public ResponseEntity<SuccessResponse<PipelinePreviewView>> preview(@RequestBody PipelinePreviewRequest request) {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(service.preview(AuthContext.getCurrentUserId(), request)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SuccessResponse<PipelineView>> get(@PathVariable Long id) {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(service.get(id)));
    }

    // 본문을 JsonNode 로 받는다 — Spring 의 mapper 로 바로 묶으면 정의 안의 모르는 key 가 말없이 빠진다.
    @PostMapping
    public ResponseEntity<SuccessResponse<PipelineView>> create(@RequestBody JsonNode request) {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(service.save(AuthContext.getCurrentUserId(), null,
                PipelineDefinitionReader.request(request))));
    }

    @PostMapping("/{id}")
    public ResponseEntity<SuccessResponse<PipelineView>> update(@PathVariable Long id,
                                                                @RequestBody JsonNode request) {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(service.save(AuthContext.getCurrentUserId(), id,
                PipelineDefinitionReader.request(request))));
    }

    /** 사람이 파일을 올린다 — 압축을 풀고 글로 읽어 두며, 정의가 돌려준 fileId 로 연결한다. */
    @PostMapping("/{id}/files")
    public ResponseEntity<SuccessResponse<PipelineFileStore.Meta>> uploadFile(
            @PathVariable Long id,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "entry", required = false) String entry,
            @RequestParam(value = "charset", required = false) String charset,
            @RequestParam(value = "fallbackCharset", required = false) String fallbackCharset) {
        systemAdmin();
        try {
            return ResponseEntity.ok(SuccessResponse.success(service.uploadFile(AuthContext.getCurrentUserId(), id,
                    file.getOriginalFilename(), file.getBytes(), entry, charset, fallbackCharset)));
        } catch (IOException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "파일 읽기 실패. 파일을 다시 올려 주세요.");
        }
    }

    @PostMapping("/{id}/enabled")
    public ResponseEntity<SuccessResponse<PipelineView>> setEnabled(@PathVariable Long id,
                                                                    @RequestParam("enabled") boolean enabled) {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(service.setEnabled(id, enabled)));
    }

    @PostMapping("/{id}/delete")
    public ResponseEntity<SuccessResponse<Void>> delete(@PathVariable Long id) {
        systemAdmin();
        service.delete(id);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    @PostMapping("/{id}/run")
    public ResponseEntity<SuccessResponse<Map<String, Long>>> runNow(@PathVariable Long id) {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(
                Map.of("runId", service.runNow(AuthContext.getCurrentUserId(), id))));
    }

    @PostMapping("/{id}/backfill")
    public ResponseEntity<SuccessResponse<Map<String, Long>>> backfill(@PathVariable Long id,
                                                                       @RequestBody PipelinePressRequest body) {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(
                Map.of("runId", service.backfill(AuthContext.getCurrentUserId(), id, body.from(), body.to()))));
    }

    @PostMapping("/{id}/reset")
    public ResponseEntity<SuccessResponse<Map<String, Long>>> reset(@PathVariable Long id,
                                                                    @RequestBody PipelinePressRequest body) {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(
                Map.of("runId", service.reset(AuthContext.getCurrentUserId(), id, body.stream()))));
    }

    @GetMapping("/{id}/runs")
    public ResponseEntity<SuccessResponse<PipelineView.RunPage>> runs(
            @PathVariable Long id,
            @RequestParam(value = "state", required = false) PipelineRunState state,
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size) {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(service.runs(id, state, from, to, page, size)));
    }

    @GetMapping("/{id}/runs/{pipelineRunId}")
    public ResponseEntity<SuccessResponse<PipelineView.RunView>> run(@PathVariable Long id,
                                                                     @PathVariable Long pipelineRunId) {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(service.run(id, pipelineRunId)));
    }

    @GetMapping("/{id}/runs/{pipelineRunId}/quarantine")
    public ResponseEntity<SuccessResponse<List<PipelineView.QuarantineView>>> quarantined(
            @PathVariable Long id, @PathVariable Long pipelineRunId,
            @RequestParam(value = "stream", required = false) String stream) {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(service.quarantined(id, pipelineRunId, stream)));
    }

    @PostMapping("/{id}/streams/{streamTable}/revert")
    public ResponseEntity<SuccessResponse<PipelineView>> revert(@PathVariable Long id, @PathVariable String streamTable) {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(service.revert(id, streamTable)));
    }

    @PostMapping("/{id}/runs/{pipelineRunId}/replay")
    public ResponseEntity<SuccessResponse<Map<String, Long>>> replay(@PathVariable Long id,
                                                                     @PathVariable Long pipelineRunId,
                                                                     @RequestBody(required = false) PipelinePressRequest body) {
        systemAdmin();
        return ResponseEntity.ok(SuccessResponse.success(Map.of("runId", service.replay(AuthContext.getCurrentUserId(),
                id, pipelineRunId, body == null ? null : body.stream()))));
    }
}
