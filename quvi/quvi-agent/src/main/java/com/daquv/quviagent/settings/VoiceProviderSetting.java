package com.daquv.quviagent.settings;

import org.springframework.stereotype.Service;

/** 실시간 음성 모델을 부를 provider 의 id. 비면 기본 모델의 provider 로 부른다. */
@Service
public class VoiceProviderSetting extends NamedModelSetting {

    static final String KEY = "voice.provider";

    VoiceProviderSetting(DeploymentSettingRepository settings) {
        super(KEY, settings);
    }
}
