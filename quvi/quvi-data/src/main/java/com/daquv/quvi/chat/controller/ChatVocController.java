package com.daquv.quvi.chat.controller;

import com.daquv.quvi.chat.dto.ChatVocCreateRequest;
import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.chat.service.ChatVocService;
import com.daquv.quvi.dto.common.SuccessResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 신고 등록과 Trace 의 신고 표시. 운영자가 신고를 읽고 답하는 자리는 Issue 다({@code /issues}). 범위 격리는 여기서 하지
 * 않는다 — 판정은 서비스가 단일 소유하고, 요청자는 인증 헤더로 넘어온다.
 */
@RestController
@RequestMapping("/chat/voc")
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class ChatVocController {

    private final ChatVocService chatVocService;

    /** 실행 목록 화면이 현재 페이지 행만 넘긴다(쪽 크기 상한 안) — 여기서 상한을 따로 두지 않는 이유다. */
    @GetMapping("/workflow-ids")
    public ResponseEntity<SuccessResponse<List<String>>> workflowIdsWithVoc(
            @RequestParam(required = false) List<String> ids) {
        return ResponseEntity.ok(SuccessResponse.success(
                chatVocService.filterWorkflowIdsWithVoc(ids)));
    }

    /** 한 대화의 발화 중 신고가 달린 것 — 대화의 발화 수에는 상한이 없어 id 를 주소에 싣지 않는다. */
    @GetMapping("/sessions/{sessionId}/workflow-ids")
    public ResponseEntity<SuccessResponse<List<String>>> workflowIdsWithVocInSession(@PathVariable String sessionId) {
        return ResponseEntity.ok(SuccessResponse.success(chatVocService.workflowIdsWithVocInSession(sessionId)));
    }

    @GetMapping("/workflows/{workflowId}")
    public ResponseEntity<SuccessResponse<List<ChatVocDto>>> byWorkflow(
            @PathVariable String workflowId) {
        return ResponseEntity.ok(SuccessResponse.success(chatVocService.byWorkflowId(workflowId)));
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<ChatVocDto>> create(
            @RequestBody ChatVocCreateRequest request) {
        return ResponseEntity.ok(SuccessResponse.success(chatVocService.create(request)));
    }
}
