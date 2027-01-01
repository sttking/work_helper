package com.daquv.quvi.chat.controller;

import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quvi.chat.dto.ChatWriteCardRequest;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.mcp.server.ChatWriteCardService;

import lombok.RequiredArgsConstructor;

/**
 * 채팅 확인 카드의 [승인]·[거절] — 사람이 누른 요청만 부른다. agent 의 도구 호출에는 이 길이 없다. 쓰기의 줄은 service 가 남긴다.
 */
@RestController
@RequestMapping("/chat/write-cards")
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class ChatWriteCardController {

    // 데이터 표면이 꺼진 배포에는 Orchestrator 의 쓰기도 카드도 없다.
    private final ObjectProvider<ChatWriteCardService> cards;

    @PostMapping("/apply")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> apply(@RequestBody ChatWriteCardRequest body) {
        ChatWriteCardService service = serviceFor(body);
        return ResponseEntity.ok(SuccessResponse.success(service.approve(cardOf(body), AuthContext.getCurrentUserId())));
    }

    @PostMapping("/decline")
    public ResponseEntity<SuccessResponse<Void>> decline(@RequestBody ChatWriteCardRequest body) {
        ChatWriteCardService service = serviceFor(body);
        service.decline(cardOf(body), body.reason(), AuthContext.getCurrentUserId());
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    private ChatWriteCardService serviceFor(ChatWriteCardRequest body) {
        if (AuthContext.getCurrentUserIdOrNull() == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }
        if (body == null || body.kind() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "the card carries no call");
        }
        ChatWriteCardService service = cards.getIfAvailable();
        if (service == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "this deployment has no data surface");
        }
        return service;
    }

    private static ChatWriteCardService.Card cardOf(ChatWriteCardRequest body) {
        return new ChatWriteCardService.Card(body.sessionId(), body.kind(), body.sql(), body.endpointId(),
                body.pendingSince());
    }
}
