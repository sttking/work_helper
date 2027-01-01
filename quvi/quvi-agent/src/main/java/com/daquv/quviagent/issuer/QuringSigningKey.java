package com.daquv.quviagent.issuer;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 발급자의 키 쌍 하나 — 개인 키는 봉인된 글자로만 있다. */
@Entity
@Table(name = "quring_signing_key")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringSigningKey extends InsertedRow<String> {

    static final String ACTIVE = "ACTIVE";
    static final String RETIRED = "RETIRED";

    @Id
    @Column(name = "key_id", length = 64, nullable = false)
    private String keyId;

    @Column(name = "algorithm", length = 16, nullable = false)
    private String algorithm;

    @Column(name = "private_key_enc", length = 4000, nullable = false)
    private String privateKeyEnc;

    @Column(name = "public_jwk", length = 2000, nullable = false)
    private String publicJwk;

    @Column(name = "status", length = 16, nullable = false)
    @StoredCodes(value = {"ACTIVE", "RETIRED"},
            unread = "서명하지도 공개하지도 않는다")
    private String status;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "retired_at")
    private LocalDateTime retiredAt;

    @Builder
    QuringSigningKey(String keyId, String algorithm, String privateKeyEnc, String publicJwk,
                       LocalDateTime createdAt) {
        this.keyId = keyId;
        this.algorithm = algorithm;
        this.privateKeyEnc = privateKeyEnc;
        this.publicJwk = publicJwk;
        this.status = ACTIVE;
        this.createdAt = createdAt;
    }

    void retire(LocalDateTime now) {
        this.status = RETIRED;
        this.retiredAt = now;
    }

    void reseal(String sealed) {
        this.privateKeyEnc = sealed;
    }

    @Override
    public String getId() {
        return keyId;
    }
}
