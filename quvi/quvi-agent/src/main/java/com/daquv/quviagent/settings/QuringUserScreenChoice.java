package com.daquv.quviagent.settings;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 계정 줄에 둔 화면 선호 — quvi-data 는 화면 언어·밝기·기본 Effort Preset 을 설정 줄이 아니라 사람의 계정 줄에 둔다. 이 세 칸만 맵으로
 * 들어 고쳐도 계정의 다른 칸을 덮지 않는다. 계정 줄은 만들지 않는다.
 */
@Entity
@Table(name = "quvi_user")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringUserScreenChoice {

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "ui_language", length = 10)
    private String uiLanguage;

    // quvi-data 의 값(WHITE·BLACK) 그대로다.
    @Column(name = "ui_theme", length = 10)
    private String uiTheme;

    @Column(name = "effort_preset_default", length = 16)
    private String effortPresetDefault;

    void chooseLanguage(String value) {
        this.uiLanguage = value;
    }

    void chooseTheme(String value) {
        this.uiTheme = value;
    }

    void chooseEffort(String value) {
        this.effortPresetDefault = value;
    }
}
