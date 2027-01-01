package com.daquv.quviagent.group;

import java.io.Serializable;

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

/** Group 이 좁히는 것 한 줄 — 도구 이름이나 등록한 모델의 id. */
@Entity
@Table(name = "quring_group_restriction")
@IdClass(QuringGroupRestriction.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringGroupRestriction {

    @Id
    @Column(name = "group_id", nullable = false)
    private Long groupId;

    @Id
    @Enumerated(EnumType.STRING)
    @Column(name = "kind_cd", length = 20, nullable = false)
    private RestrictionKind kind;

    @Id
    @Column(name = "restriction_value", length = 200, nullable = false)
    private String value;

    QuringGroupRestriction(Long groupId, RestrictionKind kind, String value) {
        this.groupId = groupId;
        this.kind = kind;
        this.value = value;
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private Long groupId;
        private RestrictionKind kind;
        private String value;
    }
}
