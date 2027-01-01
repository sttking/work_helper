package com.daquv.quviagent.dictation;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llmsetting.LlmModels;
import com.daquv.quviagent.settings.DictationModelSetting;

/** 받아쓰기의 부품. 받아쓰기 모델 이름이 비면 서비스는 서되 마이크가 서지 않는다. provider·주소·자격은 배포의 기본 모델의 것이다. */
@Configuration
class DictationConfig {

    @Bean
    DictationService dictationService(LlmModels models, LlmHttpTransport transport, DictationModelSetting model,
                                      @Value("${quvi.agent.dictation.max-seconds:0}") int maxSeconds) {
        return new DictationService(models::deploymentDefaultConfig, model, transport, maxSeconds);
    }
}
