package com.daquv.quviagent.settings;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 운영자가 화면에서 고른 배포 전체의 설정 한 줄 — 키 하나의 값. 고르지 않은 값은 줄이 없다. */
@Entity
@Table(name = "quring_deployment_setting")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class DeploymentSetting {

    @Id
    @Column(name = "setting_key", length = 64, nullable = false)
    private String settingKey;

    @Column(name = "setting_value", length = 255, nullable = false)
    private String settingValue;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Builder
    DeploymentSetting(String settingKey, String settingValue, String updatedBy, LocalDateTime updatedAt) {
        this.settingKey = settingKey;
        this.settingValue = settingValue;
        this.updatedBy = updatedBy;
        this.updatedAt = updatedAt;
    }

    void change(String value, String by, LocalDateTime at) {
        this.settingValue = value;
        this.updatedBy = by;
        this.updatedAt = at;
    }
}
