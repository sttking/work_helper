package com.daquv.quviagent.remotedir;

import java.io.Serializable;
import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.InsertedRow;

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
 * The host key a person confirmed for one role of a {@code password} domain, at the address it was seen at. The key decides who
 * pinned first: a second pin of the same domain and role loses its insert. Times are UTC wall clock.
 */
@Entity
@Table(name = "quring_domain_host_key")
@IdClass(QuringDomainHostKey.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringDomainHostKey extends InsertedRow<QuringDomainHostKey.Key> {

    @Id
    @Column(name = "domain_name", length = 100, nullable = false)
    private String domainName;

    @Id
    @Column(name = "host_role", length = 16, nullable = false)
    @StoredCodes(value = {"target", "jump"},
            unread = "찾지 않는 줄이라 고정된 키가 없는 것이고, 접속은 거절된다")
    private String hostRole;

    @Column(name = "host_name", length = 255, nullable = false)
    private String hostName;

    @Column(name = "port_no", nullable = false)
    private int portNo;

    @Column(name = "fingerprint", length = 64, nullable = false)
    private String fingerprint;

    @Column(name = "pinned_by", length = 100, nullable = false)
    private String pinnedBy;

    @Column(name = "pinned_at", nullable = false)
    private LocalDateTime pinnedAt;

    QuringDomainHostKey(String domainName, String hostRole, String hostName, int portNo, String fingerprint, String pinnedBy,
                        LocalDateTime pinnedAt) {
        this.domainName = domainName;
        this.hostRole = hostRole;
        this.hostName = hostName;
        this.portNo = portNo;
        this.fingerprint = fingerprint;
        this.pinnedBy = pinnedBy;
        this.pinnedAt = pinnedAt;
    }

    @Override
    public Key getId() {
        return new Key(domainName, hostRole);
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private String domainName;
        private String hostRole;
    }
}
