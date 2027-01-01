package com.daquv.quviagent.llmsetting;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.contract.LlmSettingsApi;
import com.daquv.quviagent.llm.common.LlmCallPolicy;
import com.daquv.quviagent.llm.common.LlmRetryPolicy;
import com.daquv.quviagent.llm.common.ModelOutputLimits;
import com.daquv.quviagent.llm.common.ProviderWindowCache;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.runtime.loop.LoopTuning;
import com.daquv.quviagent.settings.DictationModelSetting;
import com.daquv.quviagent.settings.LlmCallPolicyService;
import com.daquv.quviagent.settings.LoopTuningService;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.settings.VoiceModelSetting;
import com.daquv.quviagent.settings.VoiceNameSetting;
import com.daquv.quviagent.settings.VoiceProviderSetting;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * LLM 설정을 System Admin 이나 그 권한을 가진 사람이 바꾸는 일 전부 — 설정 화면의 컨트롤러와 대화의 설정 도구가 같은 이 서비스를 부른다. 문·검증·
 * 감사가 여기 한 곳에 있다.
 *
 * <p>자격은 받아 봉인할 뿐 다시 내보내지 않는다 — 읽는 쪽에는 무엇이 저장됐는지(인증 종류·header 이름)만 간다. 감사에도 자격이 없다.
 *
 * <p>계약: 모든 쓰기는 {@link SystemAdmins#require} 로 시작한다 — {@link SystemAdmins.Refused}, {@link LlmRegistry.Rejected},
 * {@link com.daquv.quviagent.settings.SettingRejectedException} 을 던질 수 있다.
 */
@Service
public class LlmSettingsOperations {

    static final String REFUSED = "only a System Admin or a holder of " + SettingPermissions.LLM_CONFIGURE
            + " changes the LLM settings";
    private static final TypeReference<LinkedHashMap<String, Object>> ENTRY = new TypeReference<>() {
    };

    private final SystemAdmins admins;
    private final LlmRegistry registry;
    private final LlmConnectivityTester tester;
    private final LlmCallPolicyService callPolicy;
    private final LoopTuningService loopTuning;
    private final DictationModelSetting dictationModel;
    private final VoiceModelSetting voiceModel;
    private final VoiceProviderSetting voiceProvider;
    private final VoiceNameSetting voiceName;
    private final AuditLog audit;
    private final LlmModels models;
    private final UserSettingService userSettings;

    LlmSettingsOperations(SystemAdmins admins, LlmRegistry registry, LlmConnectivityTester tester,
                          LlmCallPolicyService callPolicy, LoopTuningService loopTuning,
                          DictationModelSetting dictationModel, VoiceModelSetting voiceModel,
                          VoiceProviderSetting voiceProvider, VoiceNameSetting voiceName,
                          AuditLog audit, LlmModels models, UserSettingService userSettings) {
        this.models = models;
        this.userSettings = userSettings;
        this.admins = admins;
        this.registry = registry;
        this.tester = tester;
        this.callPolicy = callPolicy;
        this.loopTuning = loopTuning;
        this.dictationModel = dictationModel;
        this.voiceModel = voiceModel;
        this.voiceProvider = voiceProvider;
        this.voiceName = voiceName;
        this.audit = audit;
    }

    /** 그 사람에게 열린 모델과 그 사람의 기본 — 누구나 자기 것을 읽는다. */
    public LlmSettingsApi.Offered offered(String userId) {
        List<LlmSettingsApi.OfferedModel> list = models.offeredTo(userId).stream()
                .map(m -> new LlmSettingsApi.OfferedModel(m.id(), m.name(), m.provider().name())).toList();
        return new LlmSettingsApi.Offered(list, models.defaultFor(userId).map(RegisteredModel::id).orElse(null),
                models.accountDefault(userId).map(RegisteredModel::id).orElse(null));
    }

    /** 계정의 기본 모델을 고른다 — 그 사람에게 열린 모델만이고, null 이면 고르지 않은 것으로 되돌린다. */
    public LlmSettingsApi.Offered chooseMine(String userId, String modelId) {
        if (modelId != null && !models.offers(userId, modelId)) {
            throw new SettingRejectedException("that model is not open to you");
        }
        Map<String, String> change = new LinkedHashMap<>();
        change.put(UserSettingService.LLM_MODEL, modelId);
        userSettings.save(new PersonKey(userId), change);
        return offered(userId);
    }

    public boolean mayChange(String userId) {
        return admins.holds(userId, SettingPermissions.LLM_CONFIGURE);
    }

    public LlmSettingsApi.Admin view(String userId) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        return admin();
    }

    public LlmSettingsApi.Admin createProvider(String userId, LlmSettingsApi.ProviderSave body) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        LlmRegistry.CredentialsChange credentials = credentialsOf(body == null ? null : body.credentials());
        String id = registry.createProvider(userId, draftOf(body), credentials);
        record(userId, "setting:llm-provider:" + id, "created" + credentialsNote(credentials));
        return admin();
    }

    public LlmSettingsApi.Admin updateProvider(String userId, String id, LlmSettingsApi.ProviderSave body) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        LlmRegistry.CredentialsChange credentials = credentialsOf(body == null ? null : body.credentials());
        registry.updateProvider(userId, id, draftOf(body), credentials);
        record(userId, "setting:llm-provider:" + id, "changed" + credentialsNote(credentials));
        return admin();
    }

    public LlmSettingsApi.Admin deleteProvider(String userId, String id) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        registry.deleteProvider(userId, id);
        record(userId, "setting:llm-provider:" + id, "deleted");
        return admin();
    }

    public LlmSettingsApi.Admin createModel(String userId, LlmSettingsApi.ModelSave body) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        checkAgainstProvider(body == null ? null : body.providerId(), body);
        String id = registry.createModel(userId, modelDraftOf(body));
        record(userId, "setting:llm-model:" + id, "created");
        return admin();
    }

    public LlmSettingsApi.Admin updateModel(String userId, String id, LlmSettingsApi.ModelSave body) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        checkAgainstProvider(registry.current().models().stream().filter(m -> m.id().equals(id)).findFirst()
                .map(m -> m.provider().id()).orElse(null), body);
        registry.updateModel(userId, id, modelDraftOf(body));
        record(userId, "setting:llm-model:" + id, "changed");
        return admin();
    }

    /**
     * 제공자가 이미 알려 준 값과 견준다 — 모델의 출력 상한(Gemini), 그리고 창을 비웠으면 제공자가 알려 준 창. 조회하지는 않는다: 연결 테스트나
     * 호출이 한 번이라도 가져온 값만 있고, 없으면 견주지 않는다.
     */
    private void checkAgainstProvider(String providerId, LlmSettingsApi.ModelSave body) {
        if (body == null || body.maxTokens() == null || providerId == null || body.modelName() == null
                || body.modelName().isBlank()) {
            return;
        }
        RegisteredProvider provider = registry.current().providers().stream().filter(p -> p.id().equals(providerId))
                .findFirst().orElse(null);
        if (provider == null) {
            return;
        }
        LlmConfig config;
        try {
            config = LlmModels.configOf(new RegisteredModel(null, body.modelName(), body.modelName(), body.maxTokens(),
                    body.contextWindowTokens(), provider));
        } catch (RuntimeException e) {
            return;
        }
        if (config == null) {
            return;
        }
        ModelOutputLimits.lookup(config).filter(limit -> body.maxTokens() > limit).ifPresent(limit -> {
            throw new LlmRegistry.Rejected("maxTokens (" + body.maxTokens() + ") is above what the provider says "
                    + body.modelName() + " can output (" + limit + ")");
        });
        if (body.contextWindowTokens() == null) {
            ProviderWindowCache.shared().lookup(config).filter(l -> !l.failed())
                    .map(ProviderWindowCache.Lookup::window).filter(w -> body.maxTokens() >= w).ifPresent(w -> {
                        throw new LlmRegistry.Rejected("maxTokens (" + body.maxTokens() + ") must be below the context "
                                + "window the provider reports for " + body.modelName() + " (" + w + ")");
                    });
        }
    }

    public LlmSettingsApi.Admin deleteModel(String userId, String id) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        registry.deleteModel(userId, id);
        record(userId, "setting:llm-model:" + id, "deleted");
        return admin();
    }

    public LlmSettingsApi.Admin setDefault(String userId, LlmSettingsApi.DefaultModel body) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        String modelId = body == null ? null : body.modelId();
        registry.setDefault(userId, modelId);
        record(userId, "setting:llm-default", modelId);
        return admin();
    }

    public LlmSettingsApi.Admin setDictationModel(String userId, LlmSettingsApi.DictationModel body) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        String saved = dictationModel.change(userId, body == null ? null : body.modelName());
        record(userId, "setting:llm-dictation-model", saved.isEmpty() ? "off" : saved);
        return admin();
    }

    public LlmSettingsApi.Admin setVoiceModel(String userId, String modelName) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        String saved = voiceModel.change(userId, modelName);
        record(userId, "setting:llm-voice-model", saved.isEmpty() ? "off" : saved);
        return admin();
    }

    /** @param providerId 빈 글이면 기본 모델의 provider 로 되돌린다 */
    public LlmSettingsApi.Admin setVoiceProvider(String userId, String providerId) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        String saved = voiceProvider.change(userId, providerId);
        record(userId, "setting:llm-voice-provider", saved.isEmpty() ? "default" : saved);
        return admin();
    }

    /** @param name 빈 글이면 제품의 기본 목소리로 되돌린다 */
    public LlmSettingsApi.Admin setVoiceName(String userId, String name) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        String saved = voiceName.change(userId, name);
        record(userId, "setting:llm-voice-name", saved.isEmpty() ? "default" : saved);
        return admin();
    }

    /** 저장하지 않는다 — 고칠 값을 저장 전에 시험한다. 자격을 보내지 않으면 그 공급자에 저장된 자격으로 한다. */
    public LlmSettingsApi.TestResult test(String userId, LlmSettingsApi.TestRequest body) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        if (body == null) {
            throw new LlmRegistry.Rejected("nothing to test");
        }
        Map<String, Object> credentials;
        LlmRegistry.CredentialsChange change = credentialsOf(body.credentials());
        if (!change.keep()) {
            credentials = change.entry();
        } else {
            credentials = body.providerId() == null ? null : registry.current().providers().stream()
                    .filter(p -> p.id().equals(body.providerId())).findFirst()
                    .map(RegisteredProvider::credentials).orElse(null);
        }
        RegisteredProvider provider = new RegisteredProvider(body.providerId(), "", body.modelType(), body.url(),
                credentials, null, null);
        RegisteredModel model = new RegisteredModel(null, body.modelName(), body.modelName(), body.maxTokens(), null,
                provider);
        ConnectivityTestResult result = tester.test(() -> LlmModels.configOf(model));
        return new LlmSettingsApi.TestResult(result.ok(), result.message(), result.latencyMs(), result.warning());
    }

    public LlmSettingsApi.Admin saveCallPolicy(String userId, LlmSettingsApi.CallPolicySave body) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        callPolicy.save(userId, body == null ? null : new LlmCallPolicyService.Request(body.maxConcurrentCalls(),
                body.baseDelayMs(), body.maxDelayMs(), body.retries()));
        record(userId, "setting:llm-call-policy", "saved");
        return admin();
    }

    public LlmSettingsApi.Admin restoreCallPolicy(String userId) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        callPolicy.clear();
        record(userId, "setting:llm-call-policy", "restored");
        return admin();
    }

    public LlmSettingsApi.Admin saveLoopTuning(String userId, LlmSettingsApi.LoopTuningSave body) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        loopTuning.save(userId, body == null ? null : new LoopTuningService.Request(body.maxIterations(),
                body.maxRepeatedFailures(), body.maxOverflowRecoveries(), body.compactRatio(),
                body.noProgressWarnAfter(), body.sameToolWarnAfter(), body.finalOnLimit(), body.maxToolCalls(),
                body.maxSubagents(), body.subagentSeconds(), body.maxSubSessions(), body.maxReportTurns(),
                body.toolTimeoutSeconds(), body.compactAhead()));
        record(userId, "setting:llm-loop-tuning", "saved");
        return admin();
    }

    public LlmSettingsApi.Admin restoreLoopTuning(String userId) {
        admins.require(userId, SettingPermissions.LLM_CONFIGURE, REFUSED);
        loopTuning.clear();
        record(userId, "setting:llm-loop-tuning", "restored");
        return admin();
    }

    private LlmSettingsApi.Admin admin() {
        LlmRegistry.Snapshot s = registry.current();
        List<LlmSettingsApi.Provider> providers = new ArrayList<>();
        for (RegisteredProvider p : s.providers()) {
            List<LlmSettingsApi.Model> ms = s.models().stream().filter(m -> m.provider().id().equals(p.id()))
                    .map(m -> modelView(m, p.id(), windowFetchOf(m))).toList();
            providers.add(new LlmSettingsApi.Provider(p.id(), p.name(), p.modelType(), p.url(),
                    describe(p.credentials()), ms, p.updatedBy(),
                    p.updatedAt() == null ? null : p.updatedAt().toInstant(ZoneOffset.UTC)));
        }
        return new LlmSettingsApi.Admin(providers, s.defaultModel().map(RegisteredModel::id).orElse(null),
                callPolicyView(), loopTuningView(), LlmRegistry.MODEL_TYPES, dictationModel.get(),
                voiceModel.get(), voiceProvider.get(), voiceName.get());
    }

    private static LlmSettingsApi.Model modelView(RegisteredModel m, String providerId, String windowFetch) {
        ModelCallSettings c = m.callSettings();
        return new LlmSettingsApi.Model(m.id(), providerId, m.name(), m.modelName(), m.maxTokens(),
                m.contextWindowTokens(), c.temperature(), c.topP(), c.topK(), c.thinkingBudget(), c.verbosity(),
                c.effort(), c.streaming(), windowFetch);
    }

    /**
     * 창을 비운 모델에서 자동 조회가 어떻게 됐는가 — {@code failed}(가져오지 못했다: 직접 입력해야 한다)·{@code unsupported}(이
     * 공급자는 가져올 길이 없다)·{@code fetched}, 한 번도 조회하지 않았거나 창을 입력했으면 null. 화면을 그릴 때 조회하지 않는다.
     */
    private String windowFetchOf(RegisteredModel m) {
        if (m.contextWindowTokens() != null) {
            return null;
        }
        LlmConfig config;
        try {
            config = LlmModels.configOf(m);
        } catch (RuntimeException e) {
            return null;
        }
        if (config == null) {
            return null;
        }
        try {
            if (!models.client(m).supportsContextWindowFetch()) {
                return "unsupported";
            }
        } catch (RuntimeException e) {
            return null;
        }
        return ProviderWindowCache.shared().lookup(config).map(l -> l.failed() ? "failed" : "fetched").orElse(null);
    }

    private LlmSettingsApi.CallPolicy callPolicyView() {
        LlmCallPolicyService.View v = callPolicy.view();
        LlmCallPolicy p = v.policy();
        LlmSettingsApi.CallPolicy defaults = new LlmSettingsApi.CallPolicy("default",
                LlmCallPolicy.DEFAULT.maxConcurrentCalls(), LlmRetryPolicy.DEFAULT.baseDelayMs(),
                LlmRetryPolicy.DEFAULT.maxDelayMs(), LlmRetryPolicy.DEFAULT.retries(), null, null, null);
        return new LlmSettingsApi.CallPolicy(v.stored() ? "screen" : "default", p.maxConcurrentCalls(),
                p.retry().baseDelayMs(), p.retry().maxDelayMs(), p.retry().retries(), v.updatedBy(), v.updatedAt(),
                defaults);
    }

    private LlmSettingsApi.LoopTuning loopTuningView() {
        LoopTuningService.View v = loopTuning.view();
        LoopTuning d = LoopTuning.DEFAULT;
        LlmSettingsApi.LoopTuning defaults = new LlmSettingsApi.LoopTuning("default", d.maxIterations(),
                d.maxRepeatedFailures(), d.maxOverflowRecoveries(), d.compactRatio(), d.guard().noProgressWarnAfter(),
                d.guard().sameToolWarnAfter(), d.guard().finalOnLimit(), LoopTuning.DEFAULT_MAX_TOOL_CALLS,
                LoopTuning.DEFAULT_MAX_SUBAGENTS, LoopTuning.DEFAULT_SUBAGENT_SECONDS,
                LoopTuning.DEFAULT_MAX_SUB_SESSIONS, LoopTuning.DEFAULT_MAX_REPORT_TURNS,
                LoopTuning.DEFAULT_TOOL_TIMEOUT_SECONDS, LoopTuning.DEFAULT_COMPACT_AHEAD, null, null, null);
        LoopTuningService.Request r = v.values();
        return new LlmSettingsApi.LoopTuning(v.stored() ? "screen" : "default", r.maxIterations(),
                r.maxRepeatedFailures(), r.maxOverflowRecoveries(), r.compactRatio(), r.noProgressWarnAfter(),
                r.sameToolWarnAfter(), r.finalOnLimit(), r.maxToolCalls(), r.maxSubagents(), r.subagentSeconds(),
                r.maxSubSessions(), r.maxReportTurns(), r.toolTimeoutSeconds(), r.compactAhead(),
                v.updatedBy(), v.updatedAt(), defaults);
    }

    // 값은 하나도 내보내지 않는다 — header 값도 대개 비밀이라 이름만 보인다.
    private static LlmSettingsApi.Credentials describe(Map<String, Object> entry) {
        if (entry == null) {
            return new LlmSettingsApi.Credentials(false, null, List.of(), List.of());
        }
        Object type = entry.get("type");
        String kind = type instanceof String t && !t.isBlank() ? t : "api_key";
        return new LlmSettingsApi.Credentials(true, kind, namesOf(entry.get("headers")), namesOf(entry.get("body")));
    }

    private static List<String> namesOf(Object value) {
        return value instanceof Map<?, ?> map ? map.keySet().stream().map(String::valueOf).toList() : List.of();
    }

    private static LlmRegistry.CredentialsChange credentialsOf(JsonNode credentials) {
        if (credentials == null || credentials.isMissingNode()) {
            return LlmRegistry.CredentialsChange.KEEP;
        }
        if (credentials.isNull()) {
            return LlmRegistry.CredentialsChange.REMOVE;
        }
        if (!credentials.isObject()) {
            throw new LlmRegistry.Rejected("credentials must be one key-file entry (a JSON object)");
        }
        return LlmRegistry.CredentialsChange.replaceWith(JsonMappers.DEFAULT.convertValue(credentials, ENTRY));
    }

    private static String credentialsNote(LlmRegistry.CredentialsChange change) {
        return change.keep() ? "" : change.entry() == null ? ":credentials-removed" : ":credentials-replaced";
    }

    private static LlmRegistry.ProviderDraft draftOf(LlmSettingsApi.ProviderSave body) {
        return body == null ? null : new LlmRegistry.ProviderDraft(body.name(), body.modelType(), body.url());
    }

    private static LlmRegistry.ModelDraft modelDraftOf(LlmSettingsApi.ModelSave body) {
        return body == null ? null : new LlmRegistry.ModelDraft(body.providerId(), body.name(), body.modelName(),
                body.maxTokens(), body.contextWindowTokens(), new ModelCallSettings(body.temperature(), body.topP(),
                body.topK(), body.thinkingBudget(), body.verbosity(), body.effort(), body.streaming()));
    }

    private void record(String userId, String target, String code) {
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED, target, null,
                code, null, null));
    }
}
