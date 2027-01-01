package com.daquv.quviagent.scim;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** SCIM 이 계정에 준 externalId — 계정 하나에 줄 하나. */
@Entity
@Table(name = "quring_scim_user")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringScimUser {

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "external_id", length = 255)
    private String externalId;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    QuringScimUser(String userId, String externalId, LocalDateTime updatedAt) {
        this.userId = userId;
        this.externalId = externalId;
        this.updatedAt = updatedAt;
    }
}
