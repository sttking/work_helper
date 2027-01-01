package com.daquv.quviagent.account;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Objects;

import com.daquv.quviagent.support.InsertedRow;
import com.daquv.quviagent.support.QuviDataWallClock;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "quvi_user_recovery_code")
@IdClass(QuringUserRecoveryCode.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringUserRecoveryCode extends InsertedRow<QuringUserRecoveryCode.Key> {

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Id
    @Column(name = "code_hash", length = 64, nullable = false)
    private String codeHash;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    QuringUserRecoveryCode(String userId, String codeHash, LocalDateTime createdAt) {
        this.userId = userId;
        this.codeHash = codeHash;
        this.createdAt = createdAt;
    }

    static final class Key implements Serializable {
        private String userId;
        private String codeHash;

        Key() {
        }

        Key(String userId, String codeHash) {
            this.userId = userId;
            this.codeHash = codeHash;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && Objects.equals(userId, k.userId) && Objects.equals(codeHash, k.codeHash);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, codeHash);
        }
    }

    @Override
    public QuringUserRecoveryCode.Key getId() {
        return new Key(userId, codeHash);
    }
}
