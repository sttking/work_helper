package com.daquv.quvi.dto.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 앞단(web_quvi)이 끝낸 session 한 건.
 *
 * <p>계약: 시각은 싣지 않는다 — 기록하는 쪽이 찍는다.
 *
 * @param ending 사람이 나갔으면 {@code user}, 쓰지 않아 끝났으면 {@code timeout}
 */
public record LogoutRecordRequest(
        @NotBlank String userId,
        @NotBlank @Pattern(regexp = "user|timeout") String ending) {
}
