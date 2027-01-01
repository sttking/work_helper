package com.daquv.quviagent.group;

import java.io.Serializable;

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

/** Group 이 닿는 Universe 한 줄. */
@Entity
@Table(name = "quring_group_universe")
@IdClass(QuringGroupUniverse.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringGroupUniverse {

    @Id
    @Column(name = "group_id", nullable = false)
    private Long groupId;

    @Id
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    QuringGroupUniverse(Long groupId, Long universeId) {
        this.groupId = groupId;
        this.universeId = universeId;
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private Long groupId;
        private Long universeId;
    }
}
