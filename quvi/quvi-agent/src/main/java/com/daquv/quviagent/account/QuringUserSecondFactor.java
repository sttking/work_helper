package com.daquv.quviagent.account;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Objects;

import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.InsertedRow;
import com.daquv.quviagent.support.QuviDataWallClock;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 사람의 2차 인증 수단 하나 — quvi-data 의 줄 그대로다. {@code secretEnc} 는 quring 이 적을 때 늘 봉인하지만, at-rest 키 없이 도는
 * quvi-data 가 적은 줄은 봉인되지 않은 글자일 수 있다.
 */
@Entity
@Table(name = "quvi_user_second_factor")
@IdClass(QuringUserSecondFactor.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringUserSecondFactor extends InsertedRow<QuringUserSecondFactor.Key> {

    static final String PENDING = "PENDING";
    static final String ACTIVE = "ACTIVE";

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Id
    @Column(name = "factor_type", length = 30, nullable = false)
    @StoredCodes(value = {"TOTP"},
            unread = "이 버전은 확인하지 못하는 방식이라 로그인이 거절된다")
    private String factorType;

    @Column(name = "secret_enc", length = 500, nullable = false)
    private String secretEnc;

    @Column(name = "status", length = 10, nullable = false)
    @StoredCodes(value = {"PENDING", "ACTIVE"},
            unread = "2차 인증이 있는 것으로 센다 — 확인할 길이 없으면 로그인이 거절된다")
    private String status;

    @Column(name = "last_step", nullable = false)
    private Long lastStep;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "confirmed_at")
    private LocalDateTime confirmedAt;

    @Builder
    QuringUserSecondFactor(String userId, String factorType, String secretEnc, LocalDateTime createdAt) {
        this.userId = userId;
        this.factorType = factorType;
        this.secretEnc = secretEnc;
        this.status = PENDING;
        this.lastStep = 0L;
        this.createdAt = createdAt;
    }

    void activate(long step, String resealed, LocalDateTime now) {
        this.status = ACTIVE;
        this.lastStep = step;
        this.secretEnc = resealed;
        this.confirmedAt = now;
    }

    static final class Key implements Serializable {
        private String userId;
        private String factorType;

        Key() {
        }

        Key(String userId, String factorType) {
            this.userId = userId;
            this.factorType = factorType;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && Objects.equals(userId, k.userId) && Objects.equals(factorType, k.factorType);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, factorType);
        }
    }

    @Override
    public QuringUserSecondFactor.Key getId() {
        return new Key(userId, factorType);
    }
}
