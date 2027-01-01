package com.daquv.quvi.chat.controller;

import com.daquv.quvi.chat.dto.ChatUserSettingSaveRequest;
import com.daquv.quvi.chat.service.ChatUserSettingService;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 선호는 언제나 <b>요청자 자신의 것</b>이다 — 대상 사용자를 인자로 받지 않는다.
 */
@RestController
@RequestMapping("/chat/user-settings")
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class ChatUserSettingController {

    private final ChatUserSettingService chatUserSettingService;

    @GetMapping
    public ResponseEntity<SuccessResponse<Map<String, String>>> get() {
        return ResponseEntity.ok(SuccessResponse.success(
                chatUserSettingService.settingsOf(AuthContext.getCurrentUserId())));
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<Void>> save(
            @Valid @RequestBody ChatUserSettingSaveRequest request) {
        chatUserSettingService.save(AuthContext.getCurrentUserId(), request.key(), request.value());
        return ResponseEntity.ok(SuccessResponse.success());
    }
}
