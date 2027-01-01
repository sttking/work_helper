package com.daquv.quviagent.areas.settings;

import java.util.function.Supplier;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.core.JsonProcessingException;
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
import com.daquv.quviagent.llmsetting.LlmRegistry;
import com.daquv.quviagent.llmsetting.LlmSettingsOperations;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;

/** 설정 화면 LLM 탭의 공급자 — 이름·종류·주소와 자격. 자격(key-file 항목)은 사람이 카드에 쳐 넣는다. */
@Component
class LlmProvidersArea extends SystemAdminArea {

    static final String CREDENTIALS = "credentials";
    static final String API_KEY = "apiKey";
    private static final String OWN_ADDRESS = "providerAddress";

    private final LlmSettingsOperations llm;

    LlmProvidersArea(SystemAdmins admins, LlmSettingsOperations llm) {
        super(admins);
        this.llm = llm;
    }

    @Override
    public String name() {
        return "llm-providers";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.of(SettingPermissions.LLM_CONFIGURE);
    }

    @Override
    public String summary() {
        return "LLM providers: name, model type, address and the credentials stored for it (never shown); test a "
                + "provider's stored credentials with a model name";
    }

    @Override
    public String screen() {
        return "Agent settings, LLM tab, providers";
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "update", "delete", "test");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("name", "string", "The provider's name"),
                SettingField.of("modelType", "string", "Its kind").oneOf(LlmRegistry.MODEL_TYPES),
                SettingField.of("url", "string", "Its http(s) address; blank for the provider's own"),
                SettingField.secret(API_KEY, "The provider's API key, stored as the key-file entry {\"api_key\": …}. "
                        + "Typed into the card; on update, leaving both this and credentials out keeps what is stored"),
                SettingField.secret(CREDENTIALS, "Instead of apiKey: one key-file entry as JSON (authentication type, "
                        + "headers, body), typed into the card"),
                SettingField.of("removeCredentials", "boolean", "update only: true removes the stored credentials"),
                SettingField.of("modelName", "string", "test only: the model name to try on the provider"),
                SettingField.of("maxTokens", "number", "test only: optional token limit for the try"));
    }

    @Override
    public Object read(String person) {
        return llm.view(person).providers();
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "add" -> {
                require(edit, "name");
                require(edit, "modelType");
                sealedOnlyToStored(edit, null);
                changes.add(change("name", null, edit.text("name")));
                changes.add(change("modelType", null, CardValue.code("modelType", edit.text("modelType"))));
                changes.add(change("url", null, orWord(edit.text("url"), OWN_ADDRESS)));
                if (typedCredentials(edit)) {
                    changes.add(change(CREDENTIALS, null, credentialsFrom(edit)));
                }
                return SettingPlan.of(edit.text("name"), changes);
            }
            case "update" -> {
                LlmSettingsApi.Provider now = current(person, edit.id());
                sealedOnlyToStored(edit, now.url());
                changed(changes, "name", now.name(), edit.values().containsKey("name") ? edit.text("name") : now.name());
                changed(changes, "modelType", CardValue.code("modelType", now.modelType()), CardValue.code("modelType",
                        edit.values().containsKey("modelType") ? edit.text("modelType") : now.modelType()));
                changed(changes, "url", orWord(now.url(), OWN_ADDRESS),
                        orWord(edit.values().containsKey("url") ? edit.text("url") : now.url(), OWN_ADDRESS));
                if (typedCredentials(edit)) {
                    changes.add(change(CREDENTIALS, now.credentials() != null && Boolean.TRUE.equals(now.credentials()
                            .stored()) ? CardValue.word("stored") : null, credentialsFrom(edit)));
                } else if (Boolean.TRUE.equals(edit.value("removeCredentials"))) {
                    changes.add(change(CREDENTIALS, CardValue.word("stored"), CardValue.word("deleted")));
                }
                return SettingPlan.of(now.name(), changes);
            }
            case "delete" -> {
                LlmSettingsApi.Provider now = current(person, edit.id());
                changes.add(change("provider", now.name(), CardValue.word("deleted")));
                changes.add(AreaSupport.changeNamed("its models", Words.say("card.item.llm-providers.models"),
                        CardValue.word("modelCount", "count", now.models().size()), CardValue.word("deletedWithIt")));
                return new SettingPlan(now.name(), changes, Words.say("card.effect.llm-providers.delete"),
                        Words.say("card.warn.llm-providers.delete"));
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
    }

    @Override
    public Object test(String person, SettingEdit edit) {
        require(edit, "modelName");
        LlmSettingsApi.TestRequest request;
        if (edit.id() != null) {
            LlmSettingsApi.Provider p = current(person, edit.id());
            request = new LlmSettingsApi.TestRequest(p.id(), p.modelType(), p.url(), null, edit.text("modelName"),
                    integer("maxTokens", edit.value("maxTokens")));
        } else {
            require(edit, "modelType");
            request = new LlmSettingsApi.TestRequest(null, edit.text("modelType"), edit.text("url"), null,
                    edit.text("modelName"), integer("maxTokens", edit.value("maxTokens")));
        }
        return guarded(() -> llm.test(person, request));
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> switch (edit.op()) {
            case "add" -> llm.createProvider(person, save(person, edit, secrets, true)).providers();
            case "update" -> llm.updateProvider(person, edit.id(), save(person, edit, secrets, false)).providers();
            case "delete" -> llm.deleteProvider(person, edit.id()).providers();
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    private LlmSettingsApi.ProviderSave save(String person, SettingEdit edit, CardSecrets secrets,
                                             boolean creating) {
        String name = edit.text("name");
        String modelType = edit.text("modelType");
        String url = edit.text("url");
        if (!creating) {
            // 화면은 한 번에 통째로 저장한다 — 빠진 칸은 지금 값이다.
            LlmSettingsApi.Provider now = llm.view(person).providers().stream()
                    .filter(p -> p.id().equals(edit.id())).findFirst()
                    .orElseThrow(() -> SettingRefusal.invalid("no such provider"));
            name = edit.values().containsKey("name") ? name : now.name();
            modelType = edit.values().containsKey("modelType") ? modelType : now.modelType();
            url = edit.values().containsKey("url") ? url : now.url();
        }
        return new LlmSettingsApi.ProviderSave(name, modelType, url, credentialsNode(edit, secrets));
    }

    private static void sealedOnlyToStored(SettingEdit edit, String url) {
        AreaSupport.sealedGoesToStoredAddress(edit, API_KEY, "url", url);
        AreaSupport.sealedGoesToStoredAddress(edit, CREDENTIALS, "url", url);
    }

    private static CardValue credentialsFrom(SettingEdit edit) {
        return edit.secretFrom(edit.value(API_KEY) != null ? API_KEY : CREDENTIALS);
    }

    private static boolean typedCredentials(SettingEdit edit) {
        boolean key = edit.value(API_KEY) != null;
        boolean entry = edit.value(CREDENTIALS) != null;
        if (key && entry) {
            throw SettingRefusal.invalid("give either apiKey or credentials, not both");
        }
        return key || entry;
    }

    // 자격은 사람이 카드에 친 글에서 온다. 읽지 못하면 글을 되풀이하지 않고 거절한다.
    private static JsonNode credentialsNode(SettingEdit edit, CardSecrets secrets) {
        if (edit.value(API_KEY) != null) {
            String typed = secrets.get(API_KEY);
            if (typed == null || typed.isBlank()) {
                throw SettingRefusal.precondition("the API key input of the card was empty. Nothing was written.");
            }
            return JsonMappers.DEFAULT.createObjectNode().put("api_key", typed.strip());
        }
        if (edit.value(CREDENTIALS) != null) {
            String typed = secrets.get(CREDENTIALS);
            if (typed == null || typed.isBlank()) {
                throw SettingRefusal.precondition("the credentials input of the card was empty. Nothing was written.");
            }
            try {
                JsonNode node = JsonMappers.DEFAULT.readTree(typed);
                if (node == null || !node.isObject()) {
                    throw SettingRefusal.invalid("credentials must be one key-file entry (a JSON object)");
                }
                return node;
            } catch (JsonProcessingException e) {
                throw SettingRefusal.invalid("credentials must be one key-file entry (a JSON object)");
            }
        }
        if (Boolean.TRUE.equals(edit.value("removeCredentials"))) {
            return NullNode.getInstance();
        }
        return MissingNode.getInstance();
    }

    private LlmSettingsApi.Provider current(String person, String id) {
        if (id == null) {
            throw SettingRefusal.missing("'id' is required");
        }
        return llm.view(person).providers().stream().filter(p -> p.id().equals(id)).findFirst()
                .orElseThrow(() -> SettingRefusal.invalid("no such provider"));
    }

    private static void require(SettingEdit edit, String field) {
        if (edit.text(field) == null || edit.text(field).isEmpty()) {
            throw SettingRefusal.missing("'" + field + "' is required");
        }
    }

    static <T> T guarded(Supplier<T> call) {
        try {
            return call.get();
        } catch (LlmRegistry.Rejected | SettingRejectedException | SystemAdmins.Refused e) {
            throw e instanceof SystemAdmins.Refused ? SettingRefusal.forbidden(e.getMessage())
                    : SettingRefusal.invalid(e.getMessage());
        }
    }
}
