package com.daquv.quvi.entity;

import com.daquv.quvi.service.atrest.SecretCipher;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 사람 한 명이 어떤 종류의 2차 인증 수단을 등록했는가 — (사람 × 수단 종류) 당 한 줄.
 *
 * <p>{@code secretEnc} 는 {@code SecretCipher} 로 암호화한 비밀이다. 검증하려면 원문이 필요해 해시로 둘 수 없다.
 */
@Entity
@Table(name = "quvi_user_second_factor")
@IdClass(UserSecondFactorId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserSecondFactor {

    public enum Status { PENDING, ACTIVE }

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Id
    @Column(name = "factor_type", length = 30, nullable = false)
    private String factorType;

    @Column(name = "secret_enc", length = 500, nullable = false)
    private String secretEnc;

    @Column(name = "status", length = 10, nullable = false)
    private String status;

    /** 마지막으로 받아들인 시간 단계. 이 값 이하의 코드는 이미 쓰였거나 더 옛것이라 거절한다. */
    @Column(name = "last_step", nullable = false)
    private long lastStep;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "confirmed_at")
    private LocalDateTime confirmedAt;

    public boolean isActive() {
        return Status.ACTIVE.name().equals(status);
    }
}
