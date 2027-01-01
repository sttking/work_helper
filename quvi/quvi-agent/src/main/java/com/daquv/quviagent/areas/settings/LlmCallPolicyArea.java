package com.daquv.quviagent.areas.settings;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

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

/** 설정 화면 LLM 탭의 호출 정책 — 동시 호출 상한과 재시도. 칸을 비우면 제품 기본값이다. */
@Component
class LlmCallPolicyArea extends SystemAdminArea {

    // 비운 칸에는 제품 기본값이 선다.
    private static final String DEFAULT = "productDefault";

    private final LlmSettingsOperations llm;

    LlmCallPolicyArea(SystemAdmins admins, LlmSettingsOperations llm) {
        super(admins);
        this.llm = llm;
    }

    @Override
    public String name() {
        return "llm-call-policy";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.of(SettingPermissions.LLM_CONFIGURE);
    }

    @Override
    public String summary() {
        return "How model calls are limited and retried: concurrent calls, retry delays and counts per failure kind";
    }

    @Override
    public String screen() {
        return "Deployment settings, model call policy";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("maxConcurrentCalls", "number", "Concurrent model calls, deployment-wide"),
                SettingField.of("baseDelayMs", "number", "First retry delay in milliseconds"),
                SettingField.of("maxDelayMs", "number", "Longest retry delay in milliseconds"),
                SettingField.of("retries", "object", "Retries by failure key (408, 425, 429, 500-599, 5xx, "
                        + "connection, timeout)"));
    }

    @Override
    public Object read(String person) {
        return llm.view(person).callPolicy();
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        LlmSettingsApi.CallPolicy now = llm.view(person).callPolicy();
        List<ConfirmCard.Change> changes = list();
        if ("delete".equals(edit.op())) {
            LlmSettingsApi.CallPolicy defaults = now.defaults();
            changed(changes, "maxConcurrentCalls", orWord(now.maxConcurrentCalls(), DEFAULT),
                    orWord(defaults.maxConcurrentCalls(), DEFAULT));
            changed(changes, "baseDelayMs", delay(now.baseDelayMs()), delay(defaults.baseDelayMs()));
            changed(changes, "maxDelayMs", delay(now.maxDelayMs()), delay(defaults.maxDelayMs()));
            changed(changes, "retries", counts(now.retries()), counts(defaults.retries()));
            return new SettingPlan(null, changes, null, null);
        }
        LlmSettingsApi.CallPolicySave save = save(edit, now);
        changed(changes, "maxConcurrentCalls", orWord(now.maxConcurrentCalls(), DEFAULT),
                orWord(save.maxConcurrentCalls(), DEFAULT));
        changed(changes, "baseDelayMs", delay(now.baseDelayMs()), delay(save.baseDelayMs()));
        changed(changes, "maxDelayMs", delay(now.maxDelayMs()), delay(save.maxDelayMs()));
        changed(changes, "retries", counts(now.retries()), counts(save.retries()));
        return new SettingPlan(null, changes, Words.say("card.effect.llm-call-policy.set"), null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return LlmProvidersArea.guarded(() -> {
            if ("delete".equals(edit.op())) {
                return llm.restoreCallPolicy(person).callPolicy();
            }
            return llm.saveCallPolicy(person, save(edit, llm.view(person).callPolicy())).callPolicy();
        });
    }

    private static CardValue delay(Long ms) {
        return ms == null ? orWord(null, DEFAULT) : said(ms, ms + " ms");
    }

    private static CardValue counts(Map<String, Integer> retries) {
        return retries == null ? orWord(null, DEFAULT)
                : retries.isEmpty() ? CardValue.coded(retries, Words.say("card.value.noRetry"))
                : CardValue.coded(retries, String.join(", ", retries.entrySet().stream()
                        .map(e -> Words.say("card.value.retryCount",
                        "failure", CardValue.code("failure", e.getKey()).said(), "count", e.getValue())).toList()));
    }

    // 화면은 네 칸을 한 번에 저장한다 — 빠진 칸은 지금 값이다.
    @SuppressWarnings("unchecked")
    private static LlmSettingsApi.CallPolicySave save(SettingEdit edit, LlmSettingsApi.CallPolicy now) {
        Map<String, Integer> retries = now.retries();
        if (edit.values().containsKey("retries")) {
            Object given = edit.value("retries");
            if (!(given instanceof Map<?, ?> m)) {
                throw SettingRefusal.invalid("'retries' must be an object of failure key to count");
            }
            retries = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                retries.put(String.valueOf(e.getKey()), integer("retries." + e.getKey(), e.getValue()));
            }
        }
        return new LlmSettingsApi.CallPolicySave(
                edit.values().containsKey("maxConcurrentCalls") ? integer("maxConcurrentCalls",
                        edit.value("maxConcurrentCalls")) : now.maxConcurrentCalls(),
                edit.values().containsKey("baseDelayMs") ? longValue("baseDelayMs", edit.value("baseDelayMs"))
                        : now.baseDelayMs(),
                edit.values().containsKey("maxDelayMs") ? longValue("maxDelayMs", edit.value("maxDelayMs"))
                        : now.maxDelayMs(),
                retries);
    }
}
