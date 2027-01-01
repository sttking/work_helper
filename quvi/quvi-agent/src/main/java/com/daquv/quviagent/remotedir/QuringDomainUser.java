package com.daquv.quviagent.remotedir;

import java.io.Serializable;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 도메인 관리자가 고객사 도메인 하나에 더한 사람 하나. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_domain_user")
@IdClass(QuringDomainUser.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringDomainUser {

    @Id
    @Column(name = "domain_name", length = 255, nullable = false)
    private String domainName;

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "added_by", length = 100, nullable = false)
    private String addedBy;

    @Column(name = "added_at", nullable = false)
    private LocalDateTime addedAt;

    QuringDomainUser(String domainName, String userId, String addedBy, LocalDateTime addedAt) {
        this.domainName = domainName;
        this.userId = userId;
        this.addedBy = addedBy;
        this.addedAt = addedAt;
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private String domainName;
        private String userId;
    }
}
