package com.daquv.quviagent.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.contract.ErrorEnvelope;

/**
 * 서비스 간 읽기 문({@code /internal/sessions}·{@code /internal/sandboxes})이 나눠 갖는 비밀값 하나. 정하지 않은 배포에서는 문이 모두
 * 없는 것처럼 닫힌다.
 */
@Component
class InternalDoorKey {

    private static final String BEARER = "Bearer ";

    private final byte[] key;

    InternalDoorKey(@Value("${quvi.agent.session.owner-lookup-key:}") String key) {
        this.key = (key == null ? "" : key.strip()).getBytes(StandardCharsets.UTF_8);
    }

    /** @return 거절해야 하면 그 답, 열어도 되면 null — 비밀값이 없으면 404, 있는데 다르면 401 */
    ResponseEntity<ErrorEnvelope> refusal(String authorization) {
        if (key.length == 0) {
            return refuse(HttpStatus.NOT_FOUND, "internal.closed", "no such path");
        }
        String given = authorization != null && authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())
                ? authorization.substring(BEARER.length()) : null;
        if (given == null || !MessageDigest.isEqual(given.strip().getBytes(StandardCharsets.UTF_8), key)) {
            return refuse(HttpStatus.UNAUTHORIZED, "internal.key", "the key does not match");
        }
        return null;
    }

    static ResponseEntity<ErrorEnvelope> refuse(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(new ErrorEnvelope(code, message, false, null));
    }
}
