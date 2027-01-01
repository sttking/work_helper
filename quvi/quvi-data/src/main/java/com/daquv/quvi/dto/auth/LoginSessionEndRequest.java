package com.daquv.quvi.dto.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 앞단(web_quvi)이 끝낸 web UI 로그인 세션 한 건.
 *
 * @param ending 사람이 나갔으면 {@code user}, 쓰지 않아 끝났으면 {@code timeout}. null 이면 logout 을 남기지 않는다 — 같은 브라우저의
 *               새 로그인이 바꿨거나, 끝낸 까닭을 앞단이 이미 남겼다(AU-I8)
 */
public record LoginSessionEndRequest(
        @NotBlank String loginSessionId,
        @NotBlank String userId,
        @Pattern(regexp = "user|timeout") String ending) {
}
