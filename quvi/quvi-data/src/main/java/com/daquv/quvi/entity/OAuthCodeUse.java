package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 이미 쓰인 MCP OAuth authorization code 또는 이미 답한 MCP {@code requestState} — 행이 있으면 그것은 쓰였다. 기본키 충돌로 한 번만
 * 선점된다.
 *
 * <p>{@code expires_at} 은 code(또는 state)가 남은 수명을 DB 시각에 더한 값이다 — 그 뒤에는 서지 않으므로 행도 거둔다.
 */
@Entity
@Table(name = "quvi_oauth_code_use")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class OAuthCodeUse {

    @Id
    @Column(name = "code_jti", length = 64, nullable = false)
    private String codeJti;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;
}
