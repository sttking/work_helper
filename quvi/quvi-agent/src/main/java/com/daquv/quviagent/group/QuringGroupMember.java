package com.daquv.quviagent.group;

import java.io.Serializable;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Group 의 구성원 줄 하나 — 가입 조건으로 서는 구성원은 줄이 없다. */
@Entity
@Table(name = "quring_group_member")
@IdClass(QuringGroupMember.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringGroupMember {

    @Id
    @Column(name = "group_id", nullable = false)
    private Long groupId;

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Id
    @Enumerated(EnumType.STRING)
    @Column(name = "source_cd", length = 20, nullable = false)
    private MemberSource source;

    @Column(name = "added_by", length = 100, nullable = false)
    private String addedBy;

    @Column(name = "added_at", nullable = false)
    private LocalDateTime addedAt;

    QuringGroupMember(Long groupId, String userId, MemberSource source, String addedBy, LocalDateTime addedAt) {
        this.groupId = groupId;
        this.userId = userId;
        this.source = source;
        this.addedBy = addedBy;
        this.addedAt = addedAt;
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private Long groupId;
        private String userId;
        private MemberSource source;
    }
}
