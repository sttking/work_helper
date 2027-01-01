package com.daquv.quvi.controller;

import com.daquv.quvi.service.approval.ExternalApprovalCallback;
import com.daquv.quvi.util.StandardWebhooks;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

/**
 * 바깥 승인 시스템이 결정을 되불러 주는 자리 — 사람도 앞단도 아니라서 인증 없이 열려 있고(보안 설정), 신원은 본문에 대한 서명이다. 서명은
 * 서비스가 잰다. 응답 본문은 {@code {"code": …}} 하나뿐이다.
 */
@RestController
@RequiredArgsConstructor
public class ExternalApprovalCallbackController {

    public static final String PATH = "/approval-callback/{requestId}";

    // 결정 본문은 몇 줄이다 — 상한 + 1 byte 에서 끊어 큰 본문이 heap 을 채우지 못하게 한다. 넘친 본문은 서명이 맞을 수 없으니 거절된다.
    static final int MAX_BODY_BYTES = 32 * 1024;

    private final ExternalApprovalCallback callback;

    @PostMapping(PATH)
    public ResponseEntity<Map<String, String>> receive(
            @PathVariable("requestId") String requestId,
            @RequestHeader(value = StandardWebhooks.HEADER_ID, required = false) String webhookId,
            @RequestHeader(value = StandardWebhooks.HEADER_TIMESTAMP, required = false) String webhookTimestamp,
            @RequestHeader(value = StandardWebhooks.HEADER_SIGNATURE, required = false) String webhookSignature,
            HttpServletRequest request) throws IOException {
        byte[] body;
        try (InputStream in = request.getInputStream()) {
            body = in.readNBytes(MAX_BODY_BYTES + 1);
        }
        ExternalApprovalCallback.Answer answer = body.length > MAX_BODY_BYTES
                ? new ExternalApprovalCallback.Answer(HttpStatus.PAYLOAD_TOO_LARGE.value(), "BODY_TOO_LARGE")
                : callback.receive(requestId, body, webhookId, webhookTimestamp, webhookSignature);
        return ResponseEntity.status(answer.status()).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("code", answer.code()));
    }
}
