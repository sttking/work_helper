package com.daquv.quviagent.settings;

import org.springframework.stereotype.Service;

/** 실시간 음성 모델이 말하는 목소리의 이름. 고르지 않아도 비지 않는다 — 이름 없이 열면 모델이 정한다. */
@Service
public class VoiceNameSetting extends NamedModelSetting {

    static final String KEY = "voice.name";
    /** Google 의 문서가 이름을 주지 않을 때의 목소리로 적은 것 — 고르기 전에도 듣던 소리가 그대로다. */
    public static final String DEFAULT = "Zephyr";

    VoiceNameSetting(DeploymentSettingRepository settings) {
        super(KEY, settings);
    }

    @Override
    public String get() {
        String chosen = super.get();
        return chosen.isBlank() ? DEFAULT : chosen;
    }
}
