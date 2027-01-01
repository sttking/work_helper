package com.daquv.quviagent.issuer;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 이미 쓴 것 하나 — 토큰으로 바꾼 authorization code 나 다른 client 를 거쳐 온 쓰기 승인. 기본 키가 "한 번만" 을 가른다. */
@Entity
@Table(name = "quring_oauth_code_use")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringOAuthCodeUse extends InsertedRow<String> {

    @Id
    @Column(name = "code_jti", length = 64, nullable = false)
    private String codeJti;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    QuringOAuthCodeUse(String codeJti, LocalDateTime expiresAt) {
        this.codeJti = codeJti;
        this.expiresAt = expiresAt;
    }

    @Override
    public String getId() {
        return codeJti;
    }
}
