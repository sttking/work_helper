package com.daquv.quviagent.areas.settings;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.LlmSettingsApi;
import com.daquv.quviagent.llm.gemini.GeminiLive;
import com.daquv.quviagent.llmsetting.LlmSettingsOperations;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.settings.VoiceNameSetting;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.voice.VoiceRehearsal;
import com.daquv.quviagent.voice.VoiceService;
import com.daquv.quviagent.voice.VoiceSteadiness;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;

/** 설정 화면 LLM 탭의 기본 모델, 받아쓰기 모델, 실시간 음성 모델과 그 목소리. */
@Component
class LlmDefaultsArea extends SystemAdminArea {

    private final LlmSettingsOperations llm;
    private final VoiceService voice;

    LlmDefaultsArea(SystemAdmins admins, LlmSettingsOperations llm, VoiceService voice) {
        super(admins);
        this.llm = llm;
        this.voice = voice;
    }

    @Override
    public String name() {
        return "llm-defaults";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.of(SettingPermissions.LLM_CONFIGURE);
    }

    @Override
    public String summary() {
        return "The deployment's default model, the model dictation transcribes with (blank turns it "
                + "off) and the model a live voice connection talks with (blank turns it off) and the "
                + "voice it speaks with";
    }

    @Override
    public String screen() {
        return "Agent settings, LLM tab, default model";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set", "test");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("defaultModelId", "string", "The id of a registered model"),
                SettingField.of("dictationModel", "string", "A model name on the default model's provider; blank "
                        + "turns dictation off"),
                SettingField.of("voiceModel", "string", "The name of a model that listens and speaks in real time "
                        + "(Gemini Live), on the provider of voiceProviderId; blank turns the voice connection off. op test connects to it once, has it "
                        + "say a greeting and count to ten, and returns why it was refused or how fast it answered, how long "
                        + "its sound stalled and the tokens it counted; left out, it tries the one that is set"),
                SettingField.of("voiceProviderId", "string", "The id of the registered provider the voice model is called on "
                        + "(gemini with an API key), when it is not to be the default model's. Blank goes back to that one. "
                        + "op test takes one too, without saving it"),
                SettingField.of("voiceName", "string", "The voice that model speaks with, by the model's own name for it "
                        + "(Kore, Charon, ...); every connection opens with it. Blank goes back to the default, "
                        + VoiceNameSetting.DEFAULT + ". A name the model does not have is refused only when a connection "
                        + "opens, so try it with op test first"),
                SettingField.of("voiceSteadiness", "object", "op test only: whether the voice stays the same. "
                        + "{instructions, say (up to " + VoiceSteadiness.MOST + " texts, each answered in turn on one "
                        + "connection), language (a BCP-47 code told to the model; left out, none is), "
                        + "moves (true: each text after the first is answered on a new connection that takes the "
                        + "conversation up, as one that goes on for about nine minutes is moved)}. Returns for each "
                        + "text what was said, how long, and its pitch in Hz (the middle, and the span without the "
                        + "outer tenths); no sound. voiceName \"" + VoiceSteadiness.UNNAMED + "\" names no voice"),
                SettingField.of("voiceScene", "object", "op test only: instead of that, what the model does when it hears "
                        + "somebody while it speaks. {instructions, begin (words that make it start speaking; leave out for "
                        + "a silent model), hear (what is then said to it; the model itself speaks the words), afterMs "
                        + "(how long after its first sound, 1500 by default), keepsTalking (speech does not cut off what "
                        + "it is saying), tools [{name, description, parameters}] (each call is answered with ok)}. "
                        + "Returns what happened with its time from the end of the heard words"));
    }

    @Override
    public Object read(String person) {
        LlmSettingsApi.Admin admin = llm.view(person);
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("defaultModelId", admin.defaultModelId());
        if (admin.defaultModelId() != null) {
            for (LlmSettingsApi.Provider provider : admin.providers()) {
                for (LlmSettingsApi.Model model : provider.models()) {
                    if (admin.defaultModelId().equals(model.id())) {
                        value.put("defaultModelName", model.name());
                        value.put("defaultProviderName", provider.name());
                        value.put("defaultProviderType", provider.modelType());
                        break;
                    }
                }
            }
        }
        value.put("dictationModel", admin.dictationModel());
        value.put("voiceModel", admin.voiceModel());
        value.put("voiceProviderId", admin.voiceProviderId());
        value.put("voiceName", admin.voiceName());
        return value;
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        LlmSettingsApi.Admin now = llm.view(person);
        List<ConfirmCard.Change> changes = list();
        if (edit.values().containsKey("defaultModelId")) {
            String id = edit.text("defaultModelId");
            String name = now.providers().stream().flatMap(p -> p.models().stream()).filter(m -> m.id().equals(id))
                    .findFirst().map(LlmSettingsApi.Model::name)
                    .orElseThrow(() -> SettingRefusal.invalid("no such model"));
            String before = now.providers().stream().flatMap(p -> p.models().stream())
                    .filter(m -> m.id().equals(now.defaultModelId())).findFirst().map(LlmSettingsApi.Model::name)
                    .orElse(null);
            AreaSupport.changedNamed(changes, "default model", Words.say("card.item.defaultModelId"), before, name);
        }
        if (edit.values().containsKey("dictationModel")) {
            changed(changes, "dictationModel", orWord(now.dictationModel(), "off"),
                    orWord(text(edit.value("dictationModel")), "off"));
        }
        if (edit.values().containsKey("voiceModel")) {
            changed(changes, "voiceModel", orWord(now.voiceModel(), "off"), orWord(text(edit.value("voiceModel")), "off"));
        }
        if (edit.values().containsKey("voiceProviderId")) {
            AreaSupport.changedNamed(changes, "voice model's provider", Words.say("card.item.voiceProviderId"),
                    providerName(now, now.voiceProviderId()), providerName(now, providerId(now, edit)));
        }
        if (edit.values().containsKey("voiceName")) {
            String name = text(edit.value("voiceName"));
            changed(changes, "voiceName", now.voiceName(), name == null || name.isBlank() ? VoiceNameSetting.DEFAULT : name);
        }
        return SettingPlan.of(null, changes);
    }

    @Override
    public Object test(String person, SettingEdit edit) {
        if (edit.values().containsKey("defaultModelId") || edit.values().containsKey("dictationModel")) {
            throw SettingRefusal.invalid("op test of this area tries the voice only; a chat model is tried with "
                    + "llm-providers");
        }
        VoiceService voice = edit.values().containsKey("voiceProviderId")
                ? this.voice.on(providerId(llm.view(person), edit)) : this.voice;
        String model = text(edit.value("voiceModel"));
        String spoken = text(edit.value("voiceName"));
        JsonNode steadiness = JsonMappers.DEFAULT.valueToTree(edit.value("voiceSteadiness"));
        if (steadiness != null && steadiness.isObject()) {
            List<String> say = new ArrayList<>();
            steadiness.path("say").forEach(line -> say.add(line.asText()));
            if (say.isEmpty() || say.size() > VoiceSteadiness.MOST) {
                throw SettingRefusal.invalid("voiceSteadiness needs say, 1 to " + VoiceSteadiness.MOST + " texts");
            }
            return voice.steadiness(model, spoken, new VoiceSteadiness.Script(steadiness.path("instructions").asText(""),
                    say, steadiness.path("language").asText(""), steadiness.path("moves").asBoolean()));
        }
        JsonNode scene = JsonMappers.DEFAULT.valueToTree(edit.value("voiceScene"));
        if (scene == null || !scene.isObject()) {
            return voice.test(model, spoken);
        }
        if (scene.path("hear").asText("").isBlank()) {
            throw SettingRefusal.invalid("voiceScene needs hear");
        }
        List<GeminiLive.Tool> tools = new ArrayList<>();
        for (JsonNode tool : scene.path("tools")) {
            tools.add(new GeminiLive.Tool(tool.path("name").asText(""), tool.path("description").asText(""),
                    tool.path("parameters").isObject() ? tool.get("parameters") : null));
        }
        return voice.rehearse(model, spoken, new VoiceRehearsal.Scene(
                scene.path("instructions").asText(""), scene.path("begin").asText(""), scene.path("hear").asText(),
                Math.max(0, Math.min(scene.path("afterMs").asLong(1500), 20_000)), scene.path("keepsTalking").asBoolean(), tools));
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return LlmProvidersArea.guarded(() -> {
            if (edit.values().containsKey("defaultModelId")) {
                llm.setDefault(person, new LlmSettingsApi.DefaultModel(edit.text("defaultModelId")));
            }
            if (edit.values().containsKey("dictationModel")) {
                llm.setDictationModel(person, new LlmSettingsApi.DictationModel(edit.text("dictationModel")));
            }
            if (edit.values().containsKey("voiceProviderId")) {
                llm.setVoiceProvider(person, providerId(llm.view(person), edit));
            }
            if (edit.values().containsKey("voiceModel")) {
                llm.setVoiceModel(person, edit.text("voiceModel"));
            }
            if (edit.values().containsKey("voiceName")) {
                llm.setVoiceName(person, edit.text("voiceName"));
            }
            return read(person);
        });
    }

    /** 적은 것의 id. 비웠으면 빈 글. */
    private static String providerId(LlmSettingsApi.Admin now, SettingEdit edit) {
        String id = text(edit.value("voiceProviderId"));
        if (id == null || id.isBlank()) {
            return "";
        }
        if (now.providers().stream().noneMatch(p -> p.id().equals(id.strip()))) {
            throw SettingRefusal.invalid("no such provider");
        }
        return id.strip();
    }

    private static CardValue providerName(LlmSettingsApi.Admin now, String id) {
        return id.isEmpty() ? CardValue.word("defaultModelsProvider")
                : now.providers().stream().filter(p -> p.id().equals(id)).findFirst()
                .map(p -> CardValue.of(p.name() + " (" + p.url() + ")")).orElseGet(() -> CardValue.of(id));
    }
}
