package com.daquv.quvi.dto.auth;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

/**
 * 앞단(web_quvi)이 연 web UI 로그인 세션 한 건 — 계정당 동시 로그인 수를 세는 자리에 더한다.
 *
 * @param idleSeconds 앞단이 이 로그인 세션에 건 유휴 시간. 이만큼 쓰이지 않은 로그인 세션은 더 세지 않는다
 * @param replaces    같은 browser 의 새 로그인이 바꾼 앞 로그인 세션. 없으면 null — 있으면 세기 전에 뺀다
 */
public record LoginSessionOpenRequest(
        @NotBlank String userId,
        @Min(1) int idleSeconds,
        String replaces) {
}
