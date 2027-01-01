package com.daquv.quviagent.remotedir;

import java.io.Serializable;
import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;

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

/**
 * A {@code password} domain's kept account of one kind — its user names and which kind of secret each leg keeps. The sealed secrets
 * are in {@code quring_text_store} ({@link KeptAccounts}); nothing here is secret. Times are UTC wall clock.
 */
@Entity
@Table(name = "quring_domain_account")
@IdClass(QuringDomainAccount.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringDomainAccount {

    @Id
    @Column(name = "domain_name", length = 100, nullable = false)
    private String domainName;

    @Id
    @Column(name = "account_kind", length = 16, nullable = false)
    @StoredCodes(value = {"shared", "agent"},
            unread = "찾지 않는 계정이라 쓰이지 않는다")
    private String accountKind;

    @Column(name = "user_name", length = 128, nullable = false)
    private String userName;

    @Column(name = "auth_kind", length = 16, nullable = false)
    @StoredCodes(value = {"password", "key"},
            unread = "화면에 그대로 보인다 — 접속은 봉인된 비밀의 모양으로 정한다")
    private String authKind;

    @Column(name = "jump_user_name", length = 128)
    private String jumpUserName;

    @Column(name = "jump_auth_kind", length = 16)
    @StoredCodes(value = {"password", "key"},
            unread = "화면에 그대로 보인다 — 접속은 봉인된 비밀의 모양으로 정한다")
    private String jumpAuthKind;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    QuringDomainAccount(String domainName, String accountKind) {
        this.domainName = domainName;
        this.accountKind = accountKind;
    }

    void replace(String userName, String authKind, String jumpUserName, String jumpAuthKind, String updatedBy, LocalDateTime updatedAt) {
        this.userName = userName;
        this.authKind = authKind;
        this.jumpUserName = jumpUserName;
        this.jumpAuthKind = jumpAuthKind;
        this.updatedBy = updatedBy;
        this.updatedAt = updatedAt;
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private String domainName;
        private String accountKind;
    }
}
