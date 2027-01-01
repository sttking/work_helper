package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** 한 번만 쓰는 복구 코드 한 개. 원문은 두지 않고 서명된 해시만 둔다 — 쓰면 행이 사라진다. */
@Entity
@Table(name = "quvi_user_recovery_code")
@IdClass(UserRecoveryCodeId.class)
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserRecoveryCode {

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Id
    @Column(name = "code_hash", length = 64, nullable = false)
    private String codeHash;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
