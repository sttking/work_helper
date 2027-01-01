package com.daquv.quvi.entity;

import com.daquv.quvi.service.auth.ApiKeyToken;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/**
 * API key entity.
 *
 * <p>계약:
 * <ul>
 *   <li>키는 단일 종류다 — USER / SERVICE 분류 없음. 키 ↔ user binding 도 없고, 대상 user 는 매
 *       REST 호출의 X-Quvi-User-Id 헤더가 정한다.
 *   <li>키 정체성 = keyName + createdAt
 *   <li>예정 만료(키 문자열의 서명된 exp)와 사후 revoke(status 칼럼)는 <b>직교</b>한다 — 한쪽으로
 *       다른 쪽을 대신 판정하지 말 것.
 *   <li>키 전문은 저장하지 않는다 — 조회는 {@code keyHash}(SHA-256), 목록 표시는 {@code keyPrefix}. {@code legacyApiKey}
 *       는 해시로 옮기기 전 옛 행의 평문이고, 옮기면 비운다. 이 칸을 새로 채우지 말 것.
 * </ul>
 */
@Entity
@Table(name = "quvi_api_key")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApiKey {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_api_key")
    @SequenceGenerator(name = "seq_quvi_api_key", sequenceName = "seq_quvi_api_key", allocationSize = 1)
    @Column(name = "id")
    private Long id;

    @Column(name = "api_key")
    private String legacyApiKey;

    @Column(name = "key_hash", length = 64, unique = true)
    private String keyHash;

    @Column(name = "key_prefix", length = 16)
    private String keyPrefix;

    @Column(name = "key_name", length = 100)
    private String keyName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    // 표시 전용이다 — 만료의 권위는 V2 키 문자열의 서명된 exp 이고, 이 값을 앞당겨도 조기 거부되지 않고 늦춰도
    // 연장되지 않는다.
    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "last_used_at")
    private LocalDateTime lastUsedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private ApiKeyStatus status;

    /** @param apiKey 서명된 키 전문 — 해시와 앞부분만 남기고 이 값은 저장하지 않는다. */
    @Builder
    public ApiKey(String apiKey, String keyName, LocalDateTime expiresAt) {
        this.keyHash = ApiKeyToken.hash(apiKey);
        this.keyPrefix = ApiKeyToken.prefix(apiKey);
        this.keyName = keyName;
        this.createdAt = LocalDateTime.now();
        this.expiresAt = expiresAt != null ? expiresAt : ApiKeyToken.expiryOf(apiKey);
        this.status = ApiKeyStatus.ACTIVE;
    }

    /** 평문으로 남은 옛 행을 해시로 옮긴다. 만료 표시값이 비어 있으면 키의 서명된 exp 로 채운다. */
    public void adopt(String token) {
        this.keyHash = ApiKeyToken.hash(token);
        this.keyPrefix = ApiKeyToken.prefix(token);
        this.legacyApiKey = null;
        if (this.expiresAt == null) {
            this.expiresAt = ApiKeyToken.expiryOf(token);
        }
    }

    public void revoke() {
        this.status = ApiKeyStatus.REVOKED;
    }

    /** 계약: 인증 게이트 아님 — DB 표시값 기준 만료 여부일 뿐. 실효 만료의 권위는 키 문자열의 서명된 exp. */
    public boolean isExpired() {
        return this.expiresAt != null && LocalDateTime.now().isAfter(this.expiresAt);
    }
}
