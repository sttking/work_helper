package com.daquv.quviagent.account;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Objects;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** IdP 의 {@code (iss, sub)} 하나를 계정에 묶은 줄. */
@Entity
@Table(name = "quring_user_idp_identity")
@IdClass(QuringUserIdpIdentity.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringUserIdpIdentity extends InsertedRow<QuringUserIdpIdentity.Key> {

    @Id
    @Column(name = "issuer", length = 255, nullable = false)
    private String issuer;

    @Id
    @Column(name = "subject", length = 255, nullable = false)
    private String subject;

    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "bound_at", nullable = false)
    private LocalDateTime boundAt;

    QuringUserIdpIdentity(String issuer, String subject, String userId, LocalDateTime boundAt) {
        this.issuer = issuer;
        this.subject = subject;
        this.userId = userId;
        this.boundAt = boundAt;
    }

    static final class Key implements Serializable {
        private String issuer;
        private String subject;

        Key() {
        }

        Key(String issuer, String subject) {
            this.issuer = issuer;
            this.subject = subject;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && Objects.equals(issuer, k.issuer) && Objects.equals(subject, k.subject);
        }

        @Override
        public int hashCode() {
            return Objects.hash(issuer, subject);
        }
    }

    @Override
    public QuringUserIdpIdentity.Key getId() {
        return new Key(issuer, subject);
    }
}
