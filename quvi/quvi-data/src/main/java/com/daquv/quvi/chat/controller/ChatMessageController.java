package com.daquv.quvi.chat.controller;

import com.daquv.quvi.chat.dto.ChatMessageDto;
import com.daquv.quvi.chat.dto.ChatMessagePageDto;
import com.daquv.quvi.chat.dto.ChatMessageSaveRequest;
import com.daquv.quvi.chat.dto.ChatRetractionDto;
import com.daquv.quvi.chat.entity.ChatMessageRole;
import com.daquv.quvi.chat.service.ChatMessageService;
import com.daquv.quvi.chat.service.ChatRetractionService;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.trace.TraceReadService;
import jakarta.validation.Valid;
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
import java.util.Map;

/**
 * 브라우저 채널이 보여준 발화의 저장·판독, 그리고 잘라내기 표면.
 */
@RestController
@RequestMapping("/chat")
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class ChatMessageController {

    private final ChatMessageService chatMessageService;
    private final ChatRetractionService chatRetractionService;
    private final TraceReadService traceReadService;

    /** 최신 turn 이 page 0 이다. */
    @GetMapping("/messages")
    public ResponseEntity<SuccessResponse<ChatMessagePageDto>> page(
            @RequestParam String sessionId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        // 남의 대화를 읽는 자리다 — 화면이 앞서 주인 확인을 해도, 이 경로를 직접 부르는 호출은 그 확인을 거치지 않는다.
        return ResponseEntity.ok(SuccessResponse.success(chatMessageService.pageOf(
                AuthContext.getCurrentUserId(), sessionId, ChatPaging.page(page), ChatPaging.size(size))));
    }

    /** 한 session 전체를 시간순으로 — 운영자 콘솔의 session 상세가 쓴다. */
    @GetMapping("/sessions/{sessionId}/messages")
    public ResponseEntity<SuccessResponse<List<ChatMessageDto>>> all(@PathVariable String sessionId) {
        // 남의 대화를 읽는 자리다 — session 상세와 같은 Universe 판정을 여기서 건다. 화면에서 거르면 이 경로를 직접 부르는
        // 호출이 다른 Universe 의 질문과 답을 그대로 받는다.
        traceReadService.requireWholeSession(AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles(), sessionId);
        return ResponseEntity.ok(SuccessResponse.success(chatMessageService.allOf(sessionId)));
    }

    @PostMapping("/messages")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> save(
            @Valid @RequestBody ChatMessageSaveRequest request) {
        Long messageId = chatMessageService.save(AuthContext.getCurrentUserId(), request.sessionId(),
                roleOf(request.role()), request.message(), request.workflowId());
        return ResponseEntity.ok(SuccessResponse.success(Map.of("messageId", messageId)));
    }

    /**
     * 이 발화부터 아래를 걷어낸다. 질문을 고치는 사람이 쓰는 앞 절반이고, 고친 문장은 여느 발화와
     * 같은 길로 다시 온다 — 그래서 이 창구에 새 질문이 실리지 않는다.
     */
    @PostMapping("/messages/{messageId}/delete")
    public ResponseEntity<SuccessResponse<ChatRetractionDto>> retract(@PathVariable Long messageId) {
        return ResponseEntity.ok(SuccessResponse.success(
                chatRetractionService.retractFrom(AuthContext.getCurrentUserId(), messageId)));
    }

    // valueOf 를 그대로 두면 IllegalArgumentException 의 문구(enum 의 FQCN)가 응답 본문에 실린다.
    private static ChatMessageRole roleOf(String role) {
        try {
            return ChatMessageRole.valueOf(role);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_CHAT_MESSAGE_ROLE);
        }
    }
}
