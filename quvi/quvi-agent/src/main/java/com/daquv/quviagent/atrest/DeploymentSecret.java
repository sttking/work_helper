package com.daquv.quviagent.atrest;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 배포에 하나씩인 비밀 한 줄 — 값은 늘 봉인된 글자다. */
@Entity
@Table(name = "quring_deployment_secret")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class DeploymentSecret extends InsertedRow<String> {

    @Id
    @Column(name = "secret_name", length = 50, nullable = false)
    private String secretName;

    @Column(name = "secret_value", length = 4000, nullable = false)
    private String secretValue;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Builder
    DeploymentSecret(String secretName, String secretValue, LocalDateTime createdAt) {
        this.secretName = secretName;
        this.secretValue = secretValue;
        this.createdAt = createdAt;
    }

    void reseal(String value) {
        this.secretValue = value;
    }

    @Override
    public String getId() {
        return secretName;
    }
}
