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

/** 지정 공유(USERS)의 받는 사람 한 줄 — 앱·계정마다 하나, {@code sortOrder} 는 고른 순서다. */
@Entity
@Table(name = "quring_app_share_target")
@IdClass(QuringAppShareTarget.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAppShareTarget {

    @Id
    @Column(name = "app_id", length = 64, nullable = false)
    private String appId;

    @Id
    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    QuringAppShareTarget(String appId, String userId, int sortOrder) {
        this.appId = appId;
        this.userId = userId;
        this.sortOrder = sortOrder;
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private String appId;
        private String userId;
    }
}
