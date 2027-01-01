package com.daquv.quviagent.voice;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.config.LlmOverride;
import com.daquv.quviagent.llm.config.NodeLlmConfigFactory;
import com.daquv.quviagent.llm.gemini.GeminiLive;

/** 실시간 음성 모델과의 연결을 연다. 주소와 자격은 설정이 가리킨 provider 의 것이고, 가리킨 것이 없으면 배포의 기본 모델의 것이다. */
public class VoiceService {

    // 한 걸음(연결·답 하나)마다.
    private static final long TEST_WAIT_MS = 30_000;

    private final Function<String, LlmConfig> providers;
    private final Supplier<String> provider;
    private final Supplier<String> modelName;
    private final Supplier<String> voiceName;
    private final LlmHttpTransport transport;

    /**
     * 모두 부를 때마다 읽는다 — 운영자가 바꾼 것을 다음 연결부터 따른다.
     *
     * @param providers provider 의 id 로 그 연결 설정을, 빈 글이면 기본 모델의 것을 준다. 없으면 null
     */
    public VoiceService(Function<String, LlmConfig> providers, Supplier<String> provider, Supplier<String> modelName, Supplier<String> voiceName, LlmHttpTransport transport) {
        this.providers = providers;
        this.provider = provider;
        this.modelName = modelName;
        this.voiceName = voiceName;
        this.transport = transport;
    }

    /** 저장된 것 대신 이 provider 로 부르는 같은 서비스 — 저장하기 전에 시험할 때 쓴다. */
    public VoiceService on(String providerId) {
        return new VoiceService(providers, () -> providerId, modelName, voiceName, transport);
    }

    /** 설정의 provider 가 그 뒤 바뀌거나 없어져도 지금의 것으로 부르는 같은 서비스. */
    VoiceService held() {
        LlmConfig now = base();
        return new VoiceService(id -> now, () -> "", modelName, voiceName, transport);
    }

    private LlmConfig base() {
        String id = provider.get();
        return providers.apply(id == null ? "" : id.strip());
    }

    /** 음성 모델이 있고, 그것을 부를 provider 가 실시간 음성을 여는가. */
    public boolean available() {
        return !modelName().isEmpty() && GeminiLive.supports(base());
    }

    String modelName() {
        String name = modelName.get();
        return name == null ? "" : name.strip();
    }

    /** 부르기 전에 {@link #available} 을 본다. */
    CompletableFuture<GeminiLive> open(String model, GeminiLive.Setup setup, GeminiLive.Listener listener) {
        LlmOverride override = new LlmOverride();
        override.setModelName(model);
        return GeminiLive.open(NodeLlmConfigFactory.mergeConfig(base(), override), setup, transport, listener);
    }

    /**
     * 저장하지 않고 한 번 붙어 본다. 거절도 결과다.
     *
     * @param model 비면 설정에 적힌 모델
     * @param spoken 비면 설정에 적힌 목소리
     */
    public VoiceTrial.Result test(String model, String spoken) {
        String name = model == null || model.isBlank() ? modelName() : model.strip();
        String refusal = refusal(name);
        if (refusal != null) {
            return refused(name, refusal);
        }
        try {
            return VoiceTrial.run(this, name, voiceOr(spoken), TEST_WAIT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return refused(name, "interrupted");
        }
    }

    /** 저장하지 않고 한 장면을 겪어 본다. 거절도 결과다. 비운 모델과 목소리는 설정의 것이다. */
    public VoiceRehearsal.Result rehearse(String model, String spoken, VoiceRehearsal.Scene scene) {
        String name = model == null || model.isBlank() ? modelName() : model.strip();
        String refusal = refusal(name);
        if (refusal != null) {
            return new VoiceRehearsal.Result(false, name, refusal, null, List.of());
        }
        try {
            return VoiceRehearsal.run(this, name, voiceOr(spoken), scene, TEST_WAIT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new VoiceRehearsal.Result(false, name, "interrupted", null, List.of());
        }
    }

    /**
     * 저장하지 않고 한 연결에서 글마다 한 번씩 말하게 해, 목소리가 그대로인지 잰다. 거절도 결과다.
     *
     * @param spoken 비면 설정에 적힌 목소리, {@link VoiceSteadiness#UNNAMED} 이면 이름을 보내지 않는다
     */
    public VoiceSteadiness.Result steadiness(String model, String spoken, VoiceSteadiness.Script script) {
        String name = model == null || model.isBlank() ? modelName() : model.strip();
        String voice = VoiceSteadiness.UNNAMED.equals(spoken) ? null : voiceOr(spoken);
        String refusal = refusal(name);
        if (refusal != null) {
            return new VoiceSteadiness.Result(false, name, voice, refusal, List.of());
        }
        try {
            return VoiceSteadiness.run(this, name, voice, script, TEST_WAIT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new VoiceSteadiness.Result(false, name, voice, "interrupted", List.of());
        }
    }

    /** {@code spoken} 이 비면 설정에 적힌 목소리. */
    String voiceOr(String spoken) {
        return spoken == null || spoken.isBlank() ? voiceName.get() : spoken.strip();
    }

    private String refusal(String name) {
        if (name.isEmpty()) {
            return "no voice model is named";
        }
        return GeminiLive.supports(base()) ? null
                : "the voice model's provider is gone or has no real-time voice (it takes gemini with an API key)";
    }

    private static VoiceTrial.Result refused(String model, String why) {
        return new VoiceTrial.Result(false, model, why, null, List.of(), List.of(), 0, List.of());
    }
}
