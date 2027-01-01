package com.daquv.quviagent.voice;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;

import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.license.LicensedSockets;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llmsetting.LlmModels;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.settings.VoiceModelSetting;
import com.daquv.quviagent.settings.VoiceNameSetting;
import com.daquv.quviagent.settings.VoiceProviderSetting;

@Configuration
class VoiceConfig {

    @Bean
    VoiceService voiceService(LlmModels models, LlmHttpTransport transport, VoiceModelSetting model,
                              VoiceProviderSetting provider, VoiceNameSetting voice) {
        return new VoiceService(models::providerConfig, provider, model, voice, transport);
    }

    @Bean
    VoiceSocket voiceSocket(IdentityVerifier identity, VoiceService voice, UserSettingService settings,
                            @Value("${quvi.agent.voice.start-ms:30000}") long startMs) {
        return new VoiceSocket(identity, voice,
                person -> settings.chosen(person).get(UserSettingService.VOICE_NAME), startMs);
    }

    @Bean
    WebSocketConfigurer voiceSocketRoute(VoiceSocket socket, LicensedSockets licensed) {
        // 에이전트에는 quring-web 이 Origin 없이 온다 — 브라우저가 직접 오면 같은 출처여야 한다.
        return registry -> registry.addHandler(licensed.over(socket), VoiceSocket.PATH);
    }
}
