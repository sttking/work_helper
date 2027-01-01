package com.daquv.quviagent.commandrule;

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

/** 서버 하나에 관리자가 더한 항상 승인받기 패턴 하나. {@code hostKind} 는 {@code customer}·{@code fleet}. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_always_ask_pattern")
@IdClass(QuringAlwaysAskPattern.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAlwaysAskPattern {

    @Id
    @Column(name = "host_kind", length = 16, nullable = false)
    @StoredCodes(value = {"customer", "fleet"},
            unread = "이 버전이 모르는 종류의 서버에만 걸린다")
    private String hostKind;

    @Id
    @Column(name = "host_name", length = 255, nullable = false)
    private String hostName;

    @Id
    @Column(name = "pattern", length = 200, nullable = false)
    private String pattern;

    @Column(name = "added_by", length = 100, nullable = false)
    private String addedBy;

    @Column(name = "added_at", nullable = false)
    private LocalDateTime addedAt;

    QuringAlwaysAskPattern(String hostKind, String hostName, String pattern, String addedBy, LocalDateTime addedAt) {
        this.hostKind = hostKind;
        this.hostName = hostName;
        this.pattern = pattern;
        this.addedBy = addedBy;
        this.addedAt = addedAt;
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private String hostKind;
        private String hostName;
        private String pattern;
    }
}
