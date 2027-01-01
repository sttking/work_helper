package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.trace.TraceErrorSpikeDto;
import com.daquv.quvi.dto.trace.TraceFilter;
import com.daquv.quvi.dto.trace.TraceGenerationDto;
import com.daquv.quvi.dto.trace.TracePage;
import com.daquv.quvi.dto.trace.TraceReportDto;
import com.daquv.quvi.dto.trace.TraceResultDto;
import com.daquv.quvi.dto.trace.TraceSessionDetailDto;
import com.daquv.quvi.dto.trace.TraceSessionDto;
import com.daquv.quvi.dto.trace.TraceSummaryDto;
import com.daquv.quvi.dto.trace.WorkflowTraceDto;
import com.daquv.quvi.dto.trace.TraceWorkflowDto;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

/**
 * 운영자 콘솔의 발화 이력 판독 표면.
 *
 * <p>{@code /sessions} 와 이름이 겹치지만 다른 질의다 — 그쪽은 대화 사이드바가 자기 session 을
 * 커서로 훑는 자리이고, 여기는 운영자가 남의 발화를 필터로 뒤지는 자리다. 범위 판정도 그만큼
 * 다르므로 경로를 나눠 둔다.
 */
@RestController
@RequestMapping("/trace")
@RequiredArgsConstructor
public class TraceController {

    private static final int MAX_PAGE_SIZE = 200;

    private final TraceReadService traceReadService;

    @GetMapping("/sessions")
    public ResponseEntity<SuccessResponse<TracePage<TraceSessionDto>>> listSessions(
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String question,
            @RequestParam(required = false)
                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startFrom,
            @RequestParam(required = false)
                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startTo,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        TraceFilter filter = new TraceFilter(userId, question, startFrom, startTo, status, null, false);
        return ResponseEntity.ok(SuccessResponse.success(traceReadService.listSessions(
                AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles(),
                filter, sort, safePage(page), safeSize(size))));
    }

    @GetMapping("/workflows")
    public ResponseEntity<SuccessResponse<TracePage<TraceWorkflowDto>>> listWorkflows(
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String question,
            @RequestParam(required = false)
                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startFrom,
            @RequestParam(required = false)
                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startTo,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String workflowType,
            @RequestParam(defaultValue = "false") boolean hasSignal,
            @RequestParam(defaultValue = "false") boolean exactUser,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String group,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        TraceFilter filter = new TraceFilter(userId, question, startFrom, startTo, status,
                workflowType, hasSignal, exactUser, channel, group);
        return ResponseEntity.ok(SuccessResponse.success(traceReadService.listWorkflows(
                AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles(),
                filter, sort, safePage(page), safeSize(size))));
    }

    /**
     * 목록 위에 얹는 시간 창 요약. 목록 질의와 <b>따로</b> 도는 숫자다 — 목록을 거르지 않는다.
     */
    @GetMapping("/summary")
    public ResponseEntity<SuccessResponse<TraceSummaryDto>> summary(
            @RequestParam(required = false) String since) {
        return ResponseEntity.ok(SuccessResponse.success(traceReadService.summary(
                AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles(), since)));
    }

    /** 지금 실패가 몰리는지의 판정 — 창과 임계는 서버가 정하고 요청이 싣지 않는다. */
    @GetMapping("/error-spike")
    public ResponseEntity<SuccessResponse<TraceErrorSpikeDto>> errorSpike() {
        return ResponseEntity.ok(SuccessResponse.success(traceReadService.errorSpike(
                AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles())));
    }

    @GetMapping("/sessions/{sessionId}")
    public ResponseEntity<SuccessResponse<TraceSessionDetailDto>> sessionDetail(
            @PathVariable String sessionId) {
        return ResponseEntity.ok(SuccessResponse.success(traceReadService.sessionDetail(
                AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles(), sessionId)));
    }

    @GetMapping("/workflows/{workflowId}")
    public ResponseEntity<SuccessResponse<WorkflowTraceDto>> workflowTrace(
            @PathVariable String workflowId) {
        return ResponseEntity.ok(SuccessResponse.success(traceReadService.workflowTrace(
                AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles(), workflowId)));
    }

    /** 그 발화가 실제로 내놓은 것 — 결과가 없는 턴이면 {@code data} 가 null 이다. */
    @GetMapping("/workflows/{workflowId}/result")
    public ResponseEntity<SuccessResponse<TraceResultDto>> workflowResult(
            @PathVariable String workflowId) {
        return ResponseEntity.ok(SuccessResponse.success(traceReadService.workflowResult(
                AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles(), workflowId)));
    }

    /**
     * 그 발화가 만든 보고서로 건너가는 손잡이 — 저장까지 가지 않은 턴이면 {@code data} 가 null 이다.
     */
    @GetMapping("/workflows/{workflowId}/report")
    public ResponseEntity<SuccessResponse<TraceReportDto>> workflowReport(
            @PathVariable String workflowId) {
        return ResponseEntity.ok(SuccessResponse.success(traceReadService.workflowReport(
                AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles(), workflowId)));
    }

    @GetMapping("/workflows/{workflowId}/nodes/{nodeId}/state")
    public ResponseEntity<SuccessResponse<String>> nodeState(
            @PathVariable String workflowId, @PathVariable String nodeId) {
        return ResponseEntity.ok(SuccessResponse.success(traceReadService.nodeState(
                AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles(), workflowId, nodeId)));
    }

    @GetMapping("/workflows/{workflowId}/records/{field}")
    public ResponseEntity<SuccessResponse<String>> record(
            @PathVariable String workflowId, @PathVariable String field) {
        return ResponseEntity.ok(SuccessResponse.success(traceReadService.record(
                AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles(), workflowId, field)));
    }

    /** {@code view=fields} 면 필드와 직전 호출 대비 변화를, 아니면 사람이 읽는 전체 prompt 글을 싣는다. */
    @GetMapping("/workflows/{workflowId}/generations/{generationId}")
    public ResponseEntity<SuccessResponse<TraceGenerationDto>> generationTexts(
            @PathVariable String workflowId, @PathVariable String generationId,
            @RequestParam(name = "view", defaultValue = "") String view) {
        return ResponseEntity.ok(SuccessResponse.success(traceReadService.generationTexts(
                AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles(),
                workflowId, generationId, "fields".equals(view))));
    }

    private static int safePage(int page) {
        return Math.max(0, page);
    }

    private static int safeSize(int size) {
        return Math.max(1, Math.min(size, MAX_PAGE_SIZE));
    }
}
