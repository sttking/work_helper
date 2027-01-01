package com.daquv.quviagent.areas.settings;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.LlmSettingsApi;
import com.daquv.quviagent.llmsetting.LlmSettingsOperations;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 설정 화면 LLM 탭의 모델 — 공급자 밑에 등록하는 모델의 이름과 한도. */
@Component
class LlmModelsArea extends SystemAdminArea {

    private static final List<String> CALL_FIELDS = List.of("temperature", "topP", "topK", "thinkingBudget",
            "verbosity", "effort", "streaming");

    private final LlmSettingsOperations llm;

    LlmModelsArea(SystemAdmins admins, LlmSettingsOperations llm) {
        super(admins);
        this.llm = llm;
    }

    @Override
    public String name() {
        return "llm-models";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.of(SettingPermissions.LLM_CONFIGURE);
    }

    @Override
    public String summary() {
        return "LLM models registered under a provider: display name, the provider's model name, token limits";
    }

    @Override
    public String screen() {
        return "Agent settings, LLM tab, models";
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "update", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("providerId", "string", "add only: the provider the model belongs to (a model never "
                        + "moves to another provider)"),
                SettingField.of("name", "string", "Display name; the model name when left out"),
                SettingField.of("modelName", "string", "The name the provider knows the model by"),
                SettingField.of("maxTokens", "number", "Output token limit; empty sends none, so the model's own default "
                        + "applies (Claude is sent 32768). Must be below the context window"),
                SettingField.of("contextWindowTokens", "number", "Context window size; empty asks the provider (the read shows "
                        + "windowFetch when that lookup failed)"),
                SettingField.of("temperature", "number", "Sampling temperature, 0 to 2; empty keeps the product's 0.1. "
                        + "A model family that takes none gets none"),
                SettingField.of("topP", "number", "Top-p, above 0 and at most 1; empty sends none. Only providers that "
                        + "take it get it"),
                SettingField.of("topK", "number", "Top-k, 1 or more; empty sends none. Only providers that take it "
                        + "get it"),
                SettingField.of("thinkingBudget", "number", "Thinking budget in tokens: 0 is off, -1 lets the model "
                        + "decide where it can; empty keeps 0"),
                SettingField.of("verbosity", "string", "low, medium or high; empty sends none"),
                SettingField.of("effort", "string", "none, low, medium or high; empty leaves it to the model. A "
                        + "conversation's own effort wins"),
                SettingField.of("streaming", "boolean", "Whether the model streams its answer; empty keeps on"));
    }

    @Override
    public Object read(String person) {
        return llm.view(person).providers().stream().flatMap(p -> p.models().stream()).toList();
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "add" -> {
                if (edit.text("providerId") == null || edit.text("modelName") == null) {
                    throw SettingRefusal.missing("'providerId' and 'modelName' are required");
                }
                changes.add(change("provider", null, providerName(person, edit.text("providerId"))));
                changes.add(change("modelName", null, edit.text("modelName")));
                changes.add(AreaSupport.changeNamed("name", Words.say("card.item.llm-models.name"), null,
                        edit.text("name") == null ? edit.text("modelName") : edit.text("name")));
                changes.add(given("maxTokens", edit.value("maxTokens")));
                changes.add(given("contextWindowTokens", edit.value("contextWindowTokens")));
                for (String field : CALL_FIELDS) {
                    changes.add(given(field, shown(field, callValue(field, edit, null))));
                }
                return SettingPlan.of(edit.text("name") == null ? edit.text("modelName") : edit.text("name"), changes);
            }
            case "update" -> {
                LlmSettingsApi.Model now = current(person, edit.id());
                AreaSupport.changedNamed(changes, "name", Words.say("card.item.llm-models.name"), now.name(),
                        edit.values().containsKey("name") ? edit.text("name") : now.name());
                changed(changes, "modelName", now.modelName(),
                        edit.values().containsKey("modelName") ? edit.text("modelName") : now.modelName());
                changed(changes, "maxTokens", now.maxTokens(), edit.values().containsKey("maxTokens")
                        ? integer("maxTokens", edit.value("maxTokens")) : now.maxTokens());
                changed(changes, "contextWindowTokens", now.contextWindowTokens(),
                        edit.values().containsKey("contextWindowTokens")
                                ? integer("contextWindowTokens", edit.value("contextWindowTokens"))
                                : now.contextWindowTokens());
                for (String field : CALL_FIELDS) {
                    changed(changes, field, shown(field, callValue(field, null, now)),
                            shown(field, callValue(field, edit, now)));
                }
                return SettingPlan.of(now.name(), changes);
            }
            case "delete" -> {
                LlmSettingsApi.Model now = current(person, edit.id());
                changes.add(change("model", now.name(), CardValue.word("deleted")));
                return new SettingPlan(now.name(), changes, Words.say("card.effect.llm-models.delete"), null);
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
    }

    // 정하지 않은 칸은 바뀌는 것이 없다.
    private static ConfirmCard.Change given(String field, Object value) {
        ConfirmCard.Change row = change(field, null, value);
        return row.from().equals(row.to()) ? row.unchanged() : row;
    }

    private static Object shown(String field, Object value) {
        return "verbosity".equals(field) || "effort".equals(field) ? CardValue.code(field, value) : value;
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return LlmProvidersArea.guarded(() -> switch (edit.op()) {
            case "add" -> llm.createModel(person, save(person, edit, null)).providers();
            case "update" -> llm.updateModel(person, edit.id(), save(person, edit, current(person, edit.id())))
                    .providers();
            case "delete" -> llm.deleteModel(person, edit.id()).providers();
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    // 화면은 한 번에 통째로 저장한다 — 빠진 칸은 지금 값이다.
    private static LlmSettingsApi.ModelSave save(String person, SettingEdit edit, LlmSettingsApi.Model now) {
        if (now == null) {
            return new LlmSettingsApi.ModelSave(edit.text("providerId"), edit.text("name"), edit.text("modelName"),
                    integer("maxTokens", edit.value("maxTokens")),
                    integer("contextWindowTokens", edit.value("contextWindowTokens")),
                    (Double) callValue("temperature", edit, null), (Double) callValue("topP", edit, null),
                    (Integer) callValue("topK", edit, null), (Integer) callValue("thinkingBudget", edit, null),
                    (String) callValue("verbosity", edit, null), (String) callValue("effort", edit, null),
                    (Boolean) callValue("streaming", edit, null));
        }
        return new LlmSettingsApi.ModelSave(now.providerId(),
                edit.values().containsKey("name") ? edit.text("name") : now.name(),
                edit.values().containsKey("modelName") ? edit.text("modelName") : now.modelName(),
                edit.values().containsKey("maxTokens") ? integer("maxTokens", edit.value("maxTokens")) : now.maxTokens(),
                edit.values().containsKey("contextWindowTokens")
                        ? integer("contextWindowTokens", edit.value("contextWindowTokens")) : now.contextWindowTokens(),
                (Double) callValue("temperature", edit, now), (Double) callValue("topP", edit, now),
                (Integer) callValue("topK", edit, now), (Integer) callValue("thinkingBudget", edit, now),
                (String) callValue("verbosity", edit, now), (String) callValue("effort", edit, now),
                (Boolean) callValue("streaming", edit, now));
    }

    /**
     * 호출 칸 하나의 값 — 편집이 그 칸을 말하면 그것(빈 값은 비우기), 아니면 지금 값. {@code edit} 이 null 이면 지금 값만 읽는다.
     */
    private static Object callValue(String field, SettingEdit edit, LlmSettingsApi.Model now) {
        if (edit != null && edit.values().containsKey(field)) {
            Object v = edit.value(field);
            return switch (field) {
                case "temperature", "topP" -> decimal(field, v);
                case "topK", "thinkingBudget" -> v == null || String.valueOf(v).isBlank() ? null : integer(field, v);
                case "streaming" -> flag(field, v);
                default -> v == null || String.valueOf(v).isBlank() ? null : String.valueOf(v).strip();
            };
        }
        if (now == null) {
            return null;
        }
        return switch (field) {
            case "temperature" -> now.temperature();
            case "topP" -> now.topP();
            case "topK" -> now.topK();
            case "thinkingBudget" -> now.thinkingBudget();
            case "verbosity" -> now.verbosity();
            case "effort" -> now.effort();
            default -> now.streaming();
        };
    }

    private String providerName(String person, String providerId) {
        return llm.view(person).providers().stream().filter(p -> p.id().equals(providerId)).findFirst()
                .map(LlmSettingsApi.Provider::name).orElseThrow(() -> SettingRefusal.invalid("no such provider"));
    }

    private LlmSettingsApi.Model current(String person, String id) {
        if (id == null) {
            throw SettingRefusal.missing("'id' is required");
        }
        return llm.view(person).providers().stream().flatMap(p -> p.models().stream())
                .filter(m -> m.id().equals(id)).findFirst().orElseThrow(() -> SettingRefusal.invalid("no such model"));
    }
}
