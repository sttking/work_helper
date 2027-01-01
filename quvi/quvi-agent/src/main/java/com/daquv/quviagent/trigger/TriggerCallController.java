package com.daquv.quviagent.trigger;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.ErrorEnvelope;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;

/**
 * Conversation Trigger 의 호출 주소 — 로그인 없이 열리고 그 신원은 호출 key 하나다. key 는 {@value #KEY_HEADER} 로, 또는 quvi-data 의
 * 트리거를 부르던 밖의 시스템이 쓰던 {@code Authorization: Bearer} 로 받는다. 받으면 202 와 발화 id. 트리거를 만들고 고치는 문은
 * 화면이 아니라 대화의 도구다.
 */
@Slf4j
@RestController
class TriggerCallController {

    static final String PATH = "/api/triggers/{id}/fire";
    static final String KEY_HEADER = "X-Trigger-Key";
    private static final String BEARER = "Bearer ";

    private final TriggerCalls calls;

    TriggerCallController(TriggerCalls calls) {
        this.calls = calls;
    }

    @PostMapping(PATH)
    ResponseEntity<?> fire(@PathVariable("id") String id,
                           @RequestHeader(value = KEY_HEADER, required = false) String key,
                           @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                           HttpServletRequest request) {
        TriggerCalls.Answer answer = calls.call(id, key != null ? key : bearer(authorization), () -> bounded(request));
        if (answer.status() == 202) {
            return ResponseEntity.accepted().body(accepted(answer));
        }
        log.info("[trigger] 호출을 받지 않았다 — trigger={}, status={}, code={}", id, answer.status(), answer.code());
        ResponseEntity.BodyBuilder refused = ResponseEntity.status(answer.status());
        if (answer.retryAfter() != null) {
            refused.header(HttpHeaders.RETRY_AFTER, String.valueOf(answer.retryAfter()));
        }
        return refused.body(new ErrorEnvelope(answer.code(), answer.message(), answer.status() == 429, null));
    }

    private static String bearer(String authorization) {
        return authorization != null && authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())
                ? authorization.substring(BEARER.length()).strip() : null;
    }

    // 옛 id 로 불린 호출에는 quvi-data 가 답하던 꼴({success, data.workflowId})을 함께 싣는다 — 그 답을 읽던 쪽이 그대로 읽는다.
    private static Map<String, Object> accepted(TriggerCalls.Answer answer) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fireId", String.valueOf(answer.fireId()));
        body.put("status", answer.fireStatus().name());
        if (answer.workflowId() != null) {
            body.put("workflowId", answer.workflowId());
        }
        if (answer.moved()) {
            body.put("success", true);
            body.put("data", answer.workflowId() == null ? Map.of() : Map.of("workflowId", answer.workflowId()));
        }
        return body;
    }

    // 상한 + 1 byte 까지만 읽는다 — 넘었는지만 알면 된다.
    private static byte[] bounded(HttpServletRequest request) {
        try (InputStream in = request.getInputStream()) {
            return in.readNBytes(TriggerCalls.MAX_BODY_BYTES + 1);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
