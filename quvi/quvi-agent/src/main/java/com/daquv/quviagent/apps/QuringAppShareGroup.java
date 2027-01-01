package com.daquv.quviagent.apps;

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

/** Group 지정 공유(GROUPS)의 Group 한 줄 — 앱·Group 마다 하나, {@code sortOrder} 는 고른 순서다. */
@Entity
@Table(name = "quring_app_share_group")
@IdClass(QuringAppShareGroup.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAppShareGroup {

    @Id
    @Column(name = "app_id", length = 64, nullable = false)
    private String appId;

    @Id
    @Column(name = "group_id", nullable = false)
    private Long groupId;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    QuringAppShareGroup(String appId, Long groupId, int sortOrder) {
        this.appId = appId;
        this.groupId = groupId;
        this.sortOrder = sortOrder;
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private String appId;
        private Long groupId;
    }
}
