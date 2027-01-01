package com.daquv.quviagent.settings;

import org.springframework.stereotype.Service;

/** 말로 입력(받아쓰기)이 쓰는 모델의 이름. 비면 마이크가 없다. */
@Service
public class DictationModelSetting extends NamedModelSetting {

    static final String KEY = "dictation.model";

    DictationModelSetting(DeploymentSettingRepository settings) {
        super(KEY, settings);
    }
}
