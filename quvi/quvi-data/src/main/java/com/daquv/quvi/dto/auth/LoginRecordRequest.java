package com.daquv.quvi.dto.auth;

import jakarta.validation.constraints.NotBlank;

/**
 * 앞단(web_quvi)이 끝낸 로그인 한 건.
 *
 * <p>계약: 시각은 싣지 않는다 — 기록하는 쪽이 찍는다.
 *
 * @param means 들어온 수단 (oidc · pre-authenticated · link · signup)
 */
public record LoginRecordRequest(
        @NotBlank String userId,
        @NotBlank String means,
        boolean allowed,
        String reason) {
}
