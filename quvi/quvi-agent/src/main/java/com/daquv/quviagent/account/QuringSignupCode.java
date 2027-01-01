package com.daquv.quviagent.account;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.Set;

import com.daquv.quviagent.support.QuviDataWallClock;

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

/** 가입 초대 하나. 원문은 없고 {@code codeHash} 만 있다. */
@Entity
@Table(name = "quvi_signup_code")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringSignupCode {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_signup_code")
    @SequenceGenerator(name = "seq_quvi_signup_code", sequenceName = "seq_quvi_signup_code", allocationSize = 1)
    @Column(name = "signup_code_id", nullable = false)
    private Long signupCodeId;

    @Column(name = "code_hash", length = 255, nullable = false)
    private String codeHash;

    @Column(name = "roles", length = 200)
    private String roles;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "max_uses", nullable = false)
    private Integer maxUses;

    @Column(name = "used_count", nullable = false)
    private Integer usedCount;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    @Column(name = "created_by", length = 100, nullable = false)
    private String createdBy;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "account_expires_at")
    private LocalDateTime accountExpiresAt;

    @Column(name = "issue_reason", length = 1000)
    private String issueReason;

    @Builder
    QuringSignupCode(String codeHash, Set<Role> roles, Long universeId, int maxUses, LocalDateTime expiresAt,
                       String createdBy, LocalDateTime createdAt, LocalDateTime accountExpiresAt, String issueReason) {
        this.codeHash = codeHash;
        this.roles = roles.isEmpty() ? null : String.join(",", roles.stream().map(Enum::name).sorted().toList());
        this.universeId = universeId;
        this.maxUses = maxUses;
        this.usedCount = 0;
        this.expiresAt = expiresAt;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
        this.accountExpiresAt = accountExpiresAt;
        this.issueReason = issueReason;
    }

    void revoke(LocalDateTime now) {
        if (revokedAt == null) {
            revokedAt = now;
        }
    }

    boolean usableAt(LocalDateTime now) {
        return revokedAt == null && !expiredAt(now) && usedCount < maxUses;
    }

    /** 코드의 만료든 싣고 있는 계정 만료든 지났다 — 계정 만료가 지난 코드로는 이미 멈춘 계정만 선다. */
    boolean expiredAt(LocalDateTime now) {
        return !expiresAt.isAfter(now) || (accountExpiresAt != null && !accountExpiresAt.isAfter(now));
    }

    /** 배포 전체 역할은 담기지 않는다 — 발급하는 자리가 막지만, 표에 어떻게든 들어온 것도 주지 않는다. */
    Set<Role> roleSet() {
        Set<Role> out = EnumSet.noneOf(Role.class);
        if (roles != null) {
            for (String name : roles.split(",")) {
                Role.parse(name).filter(r -> !r.deploymentWide()).ifPresent(out::add);
            }
        }
        return out;
    }
}
