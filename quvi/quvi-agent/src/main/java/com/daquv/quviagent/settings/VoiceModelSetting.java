package com.daquv.quviagent.settings;

import org.springframework.stereotype.Service;

/** 듣고 말하는 실시간 음성 모델의 이름. 비면 음성 연결이 없다. */
@Service
public class VoiceModelSetting extends NamedModelSetting {

    static final String KEY = "voice.model";

    VoiceModelSetting(DeploymentSettingRepository settings) {
        super(KEY, settings);
    }
}
