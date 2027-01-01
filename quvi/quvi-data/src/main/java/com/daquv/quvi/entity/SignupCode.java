package com.daquv.quvi.entity;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.converter.QuviRoleSetConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * 운영자가 발행한 가입 입장권 — <b>자리</b>(역할 집합 + Universe)를 소유하지 사람을 소유하지 않는다.
 *
 * <p>invariant: 원문은 이 행에 없다. {@code codeHash} 만 남고 조회도 해시로만 한다 — 저장물을 읽을
 * 수 있는 사람이 그 역할을 얻어서는 안 된다.
 *
 * <p>invariant: 이 행의 lifecycle 은 그 코드로 이미 선 계정에 닿지 않는다. 만료도 폐기도 코드를
 * 멈출 뿐 계정을 끄지 않는다.
 *
 * <p>함정: {@code usedCount} 를 여기서 읽고 올리지 말 것 — 동시 가입이 상한을 넘는다. 소진 판정과
 * 증가는 저장소의 조건부 UPDATE 한 번이어야 한다.
 */
@Entity
@Table(name = "quvi_signup_code")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SignupCode {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_signup_code")
    @SequenceGenerator(name = "seq_quvi_signup_code", sequenceName = "seq_quvi_signup_code",
            allocationSize = 1)
    @Column(name = "signup_code_id", nullable = false)
    private Long signupCodeId;

    @Column(name = "code_hash", nullable = false, length = 255)
    private String codeHash;

    /** 비어 있으면 역할 없는 코드다. System Admin·Access Admin 은 담기지 않는다(발행이 거부한다). */
    @Convert(converter = QuviRoleSetConverter.class)
    @Column(name = "roles", length = 200)
    private Set<QuviRole> roles;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "max_uses", nullable = false)
    private int maxUses;

    @Column(name = "used_count", nullable = false)
    private int usedCount;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    /** {@code null} 은 결측이 아니라 "아직 폐기되지 않았다" 는 값이다. */
    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    @Column(name = "created_by", nullable = false, length = 100)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /**
     * 이 코드로 서는 계정이 받는 만료 시각. 코드 자신의 만료({@code expiresAt})와 다른 값이다 — 그쪽은 코드가 언제까지
     * 쓰이나, 이쪽은 그 코드로 선 계정이 언제까지 들어오나. null 은 만료 없는 계정이다.
     */
    @Column(name = "account_expires_at")
    private LocalDateTime accountExpiresAt;

    /** 이 코드로 서는 계정에 그대로 옮겨 적히는 발급 사유. */
    @Column(name = "issue_reason", length = 1000)
    private String issueReason;

    @Builder
    public SignupCode(String codeHash, Set<QuviRole> roles, Long universeId, int maxUses,
                      LocalDateTime expiresAt, String createdBy, LocalDateTime accountExpiresAt,
                      String issueReason) {
        this.codeHash = codeHash;
        this.roles = roles == null || roles.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(roles));
        this.universeId = universeId;
        this.maxUses = maxUses;
        this.usedCount = 0;
        this.expiresAt = expiresAt;
        this.createdBy = createdBy;
        this.createdAt = LocalDateTime.now();
        this.accountExpiresAt = accountExpiresAt;
        this.issueReason = issueReason == null || issueReason.isBlank() ? null : issueReason.strip();
    }

    /** 이미 폐기된 코드를 다시 폐기해도 처음 폐기한 시각이 남는다 — 그것이 실제 멈춘 시각이다. */
    public void revoke(LocalDateTime at) {
        if (this.revokedAt == null) {
            this.revokedAt = at;
        }
    }

    public boolean isRevoked() {
        return revokedAt != null;
    }

    public boolean isExhausted() {
        return usedCount >= maxUses;
    }

    public boolean isExpiredAt(LocalDateTime now) {
        return !expiresAt.isAfter(now);
    }

    /** 이 코드로 지금 계정을 세우면 이미 만료된 계정이 태어난다. */
    public boolean bearsExpiredAccountAt(LocalDateTime now) {
        return accountExpiresAt != null && !accountExpiresAt.isAfter(now);
    }

    /** 목록이 "이 코드를 더 뿌려도 되나" 에 답하는 값. */
    public int remainingUses() {
        return Math.max(0, maxUses - usedCount);
    }
}
