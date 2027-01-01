package com.daquv.quviagent.settings;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.QuviDataWallClock;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 사람이 고른 화면 선호 한 줄 — quvi-data 의 채팅 화면 설정 줄이라 web_quvi 가 고른 같은 설정을 함께 본다. (사람, 키) 하나에 한 줄이고,
 * 고르지 않은 값은 줄이 없다.
 */
@Entity
@Table(name = "quvi_chat_user_setting")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringUserSetting {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_chat_user_setting")
    @SequenceGenerator(name = "seq_quvi_chat_user_setting", sequenceName = "seq_quvi_chat_user_setting",
            allocationSize = 1)
    @Column(name = "setting_id", nullable = false)
    private Long settingId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "setting_key", length = 100, nullable = false)
    private String settingKey;

    @Column(name = "setting_value", length = 255, nullable = false)
    private String settingValue;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Builder
    QuringUserSetting(String userId, String settingKey, String settingValue, LocalDateTime updatedAt) {
        this.userId = userId;
        this.settingKey = settingKey;
        this.settingValue = settingValue;
        this.updatedAt = updatedAt;
    }

    void change(String value, LocalDateTime at) {
        this.settingValue = value;
        this.updatedAt = at;
    }
}
