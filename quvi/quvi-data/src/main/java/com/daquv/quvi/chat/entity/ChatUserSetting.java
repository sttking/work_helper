package com.daquv.quvi.chat.entity;

import jakarta.persistence.Column;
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

import java.time.LocalDateTime;

/**
 * 브라우저 화면 표현에 대한 사용자별 선호. 코어의 Setting 과 별개 축이다 — 저쪽은 어느 모델을
 * 보느냐이고 여기는 어떻게 그리느냐다.
 */
@Entity(name = "QuviChatUserSetting")
@Table(name = "quvi_chat_user_setting")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChatUserSetting {

    @Id
    @Column(name = "setting_id")
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_chat_user_setting")
    @SequenceGenerator(name = "seq_quvi_chat_user_setting",
            sequenceName = "seq_quvi_chat_user_setting", allocationSize = 1)
    private Long settingId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "setting_key", length = 100, nullable = false)
    private String settingKey;

    @Column(name = "setting_value", length = 255, nullable = false)
    private String settingValue;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Builder
    public ChatUserSetting(String userId, String settingKey, String settingValue) {
        this.userId = userId;
        this.settingKey = settingKey;
        this.settingValue = settingValue;
        this.updatedAt = LocalDateTime.now();
    }

    public void changeValue(String settingValue) {
        this.settingValue = settingValue;
        this.updatedAt = LocalDateTime.now();
    }
}
