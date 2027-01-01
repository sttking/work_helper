package com.daquv.quviagent.llmsetting;

import java.io.IOException;
import java.time.Instant;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.llm.config.LlmOverride;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.DeploymentMarks;
import com.daquv.quviagent.settings.DictationModelSetting;
import com.daquv.quviagent.settings.EarlierSettingStep;
import com.daquv.quviagent.settings.LlmCallPolicyService;
import com.daquv.quviagent.settings.LlmDefaultModelSetting;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.settings.WebSearchSettings;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * quvi-data 에 남은 옛 LLM 설정을 quring 의 등록으로 옮긴다 — 공급자·모델·기본 모델·자격, 사람의 개인 조정(계정 기본), 받아쓰기 모델,
 * 웹 검색, 호출 정책(LLM-I27). 옛 표는 읽기만 하고 쓰지 않는다. 등록이 끝나야 첫 대화가 답하므로 걸음 중 가장 먼저 돈다.
 *
 * <p>불변식: 몇 번 돌아도 같은 것을 두 번 등록하지 않는다 — 공급자는 (종류, 주소), 모델은 (공급자, 이름) 으로 알아본다. 이 import 가
 * 아닌 쪽(사람)이 이미 등록·고친 것이 있으면 아무것도 건드리지 않는다. 걸음이 표시 없이 끝나도 옮긴 항목에는 항목마다 표시가 서서, 그 뒤에
 * 사람이 끄거나 비운 것을 다음 기동이 되살리지 않는다. 자격은 옛 키 파일에서 이 걸음이 도는 동안에만 읽어 봉인하고
 * ({@link LlmRegistry} 가 봉인한다) 열린 글로 로그·답·감사에 나가지 않는다 — 걸음에 표시가 선 뒤로는 그 파일을 읽지 않는다.
 */
@Slf4j
@Component
@Order(10)
class LlmImport implements EarlierSettingStep {

    static final String ACTOR = "first-start";
    /** 모델 등록까지 끝났다 — 자격이 남아 걸음이 표시 없이 끝나도 모델 선택 제한은 이것을 보고 옮긴다. */
    static final String MODELS_MARK = EarlierSettingStep.markOf("llm") + ".models";
    // 옛 quvi 의 키 파일 — 이 걸음이 첫 기동에 한 번 읽는 유일한 자리. 배포 행이 다른 경로를 말하면 그것을 먼저 본다.
    private static final String KEY_FILE = "/app/keys/quvi_llm_key.json";
    private static final int MAX_NAME = 200;
    private static final Map<String, String> SEARCH_HOSTS = Map.of("gemini", "https://generativelanguage.googleapis.com",
            "claude", "https://api.anthropic.com", "gpt", "https://api.openai.com");

    /**
     * @param providers 이번에 만든 공급자 수
     * @param models 이번에 만든 모델 수
     * @param credentialed 이번에 자격을 채운 공급자 수
     * @param personal 이번에 계정 기본을 정한 사람 수
     * @param skipped 받아들여지지 않아 옮기지 않은 항목 수
     * @param withoutCredentials 이 import 가 만들고 자격이 없는 채로 남은 공급자 수 — 키 파일이 없었거나 그 종류의 항목이 없다
     * @param keyFileUnreadable 키 파일이 있는데 읽지 못했거나 있는지 볼 수 없었다 — 다음 기동이 다시 본다
     * @param handedOver 사람이 이미 등록·고친 것이 있어 건드리지 않았다
     */
    record Outcome(int providers, int models, int credentialed, int personal, int skipped, int withoutCredentials,
                   boolean keyFileUnreadable, boolean handedOver) {

        static final Outcome NOTHING = new Outcome(0, 0, 0, 0, 0, 0, false, false);

        boolean changed() {
            return providers + models + credentialed + personal > 0;
        }
    }

    record ProviderKey(String modelType, String url) {
    }

    // 이미 등록한 모델도 이 열쇠로 알아보므로 이름은 여기서 맞춘다 — 앞에 / 가 붙은 채 등록한 뒤 걸음이 남은 배포도 같은 모델로 만난다.
    record ModelKey(ProviderKey provider, String modelName) {

        ModelKey {
            modelName = calledName(provider.modelType(), modelName);
        }
    }

    // 옛 quvi 는 주소에 적힌 Gemini 모델을 불러 이름 앞의 / 가 드러나지 않았다. 이제 이름이 주소의 경로가 되어 // 를 게이트웨이가 307 로 돌려보낸다.
    // 다른 종류는 이름을 본문에 싣고, vllm 은 / 로 시작하는 파일 경로가 제 이름일 수 있어 그대로 둔다.
    private static String calledName(String modelType, String name) {
        String called = name.strip();
        if ("gemini".equals(modelType)) {
            while (called.startsWith("/")) {
                called = called.substring(1).strip();
            }
        }
        return called;
    }

    private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {
    };

    private final QuviLlmSettings old;
    private final LlmRegistry registry;
    private final LlmDefaultModelSetting defaultModel;
    private final DictationModelSetting dictation;
    private final WebSearchSettings webSearch;
    private final LlmCallPolicyService callPolicy;
    private final UserSettingService userSettings;
    private final AuditLog audit;
    private final DeploymentMarks marks;

    LlmImport(QuviLlmSettings old, LlmRegistry registry, LlmDefaultModelSetting defaultModel,
              DictationModelSetting dictation, WebSearchSettings webSearch, LlmCallPolicyService callPolicy,
              UserSettingService userSettings, AuditLog audit, DeploymentMarks marks) {
        this.old = old;
        this.registry = registry;
        this.defaultModel = defaultModel;
        this.dictation = dictation;
        this.webSearch = webSearch;
        this.callPolicy = callPolicy;
        this.userSettings = userSettings;
        this.audit = audit;
        this.marks = marks;
    }

    @Override
    public String key() {
        return "llm";
    }

    @Override
    public boolean run() {
        Outcome outcome = importOnce();
        if (outcome.handedOver()) {
            log.info("[llm-import] LLM models are already registered by a person; the earlier settings are left out");
        } else {
            log.info("[llm-import] imported {} provider(s), {} model(s), {} person default(s); credentials stored for"
                    + " {} provider(s), {} provider(s) left without credentials; {} left out", outcome.providers(),
                    outcome.models(), outcome.personal(), outcome.credentialed(), outcome.withoutCredentials(),
                    outcome.skipped());
        }
        if (outcome.keyFileUnreadable()) {
            log.warn("[llm-import] the LLM key file could not be read or its place could not be looked at;"
                    + " it tries again at the next start");
        }
        if (outcome.changed()) {
            audit.record(new AuditEntry(Instant.now(), null, null, ACTOR, AuditEntry.Action.SETTING_CHANGED,
                    "llm:first-start", null, "FIRST_START", null, null));
        }
        return !outcome.keyFileUnreadable();
    }

    /** @throws org.springframework.dao.DataAccessException quvi-data 의 표를 읽지 못했다 */
    Outcome importOnce() {
        QuviLlmSettings.Source source = old.read();
        registry.forget();
        LlmRegistry.Snapshot before = registry.current();
        if (before.providers().stream().anyMatch(p -> !ACTOR.equals(p.updatedBy()))) {
            return new Outcome(0, 0, 0, 0, 0, 0, false, true);
        }
        Plan plan = Plan.of(source);
        if (plan.models.isEmpty() && before.providers().isEmpty()) {
            // 옮길 모델이 없다 — 새 배포이거나 모델을 정한 적이 없다. 받아쓰기·웹 검색만 따로 본다.
            int skipped = plan.skipped;
            carryDictationAndWebSearch(plan);
            carryCallPolicy(source.deployment());
            return new Outcome(0, 0, 0, 0, skipped, 0, false, false);
        }
        KeyFile keys = KeyFile.open(source.deployment().keyFilePath(), Paths.get(KEY_FILE));
        int skipped = plan.skipped;
        int providersMade = 0;
        int modelsMade = 0;
        int credentialed = 0;
        // 모델 선택 제한은 이미 옮겼을 수 있다 — 그 뒤에 옛 quvi 에 생긴 모델을 이제 등록하면 좁힌 적 없이 모두에게 열린다.
        boolean modelsMoved = marks.has(MODELS_MARK);

        Map<ProviderKey, String> providerIds = new HashMap<>();
        for (RegisteredProvider p : before.providers()) {
            providerIds.putIfAbsent(new ProviderKey(p.modelType(), urlKey(p.url())), p.id());
        }
        for (Map.Entry<ProviderKey, String> e : plan.providers.entrySet()) {
            ProviderKey key = e.getKey();
            if (modelsMoved || providerIds.containsKey(key)) {
                continue;
            }
            try {
                Map<String, Object> entry = keys.entryFor(key.modelType());
                String id = registry.createProvider(ACTOR, new LlmRegistry.ProviderDraft(
                        providerName(key.modelType(), e.getValue()), key.modelType(), e.getValue()),
                        entry == null ? LlmRegistry.CredentialsChange.REMOVE
                                : LlmRegistry.CredentialsChange.replaceWith(entry));
                providerIds.put(key, id);
                providersMade++;
                if (entry != null) {
                    credentialed++;
                }
            } catch (LlmRegistry.Rejected rejected) {
                skipped++;
                log.warn("[llm-import] a {} provider was not registered", key.modelType());
            }
        }

        Map<ModelKey, String> modelIds = idsOf(before);
        Integer window = source.deployment().contextWindowTokens();
        for (Map.Entry<ModelKey, Integer> e : plan.models.entrySet()) {
            ModelKey key = e.getKey();
            String providerId = providerIds.get(key.provider());
            if (modelsMoved || providerId == null || modelIds.containsKey(key)) {
                continue;
            }
            // 옛 quvi 는 출력 상한이 창 이상이어도 호출마다 창에 맞춰 줄여 보냈다 — 등록은 그 짝을 받지 않으니 출력 상한을 비운다.
            // 옛 값이 비었으면 비운 채로 옮긴다.
            Integer maxTokens = e.getValue() != null && window != null && e.getValue() >= window ? null : e.getValue();
            try {
                modelIds.put(key, registry.createModel(ACTOR, new LlmRegistry.ModelDraft(providerId,
                        key.modelName(), key.modelName(), maxTokens, window,
                        plan.calls.getOrDefault(key, ModelCallSettings.NONE))));
                modelsMade++;
            } catch (LlmRegistry.Rejected rejected) {
                skipped++;
                log.warn("[llm-import] a model was not registered");
            }
        }

        marks.mark(MODELS_MARK, ACTOR);

        credentialed += backfillCredentials(keys);
        // 웹 검색이 언어모델과 다른 공급자를 부를 때 그 종류의 공급자(주소와 자격)가 등록돼 있어야 선다(WS-I3) — 옛 키 파일의 그 항목을 봉인한다.
        RegisteredProvider searchProvider = searchProvider(plan, keys);
        if (searchProvider != null) {
            providersMade++;
            credentialed++;
        }

        String defaultId = plan.defaultModel == null ? null : modelIds.get(plan.defaultModel);
        once("default", () -> {
            if (defaultId != null && defaultModel.get().isEmpty()) {
                registry.setDefault(ACTOR, defaultId);
            }
        });
        int[] personal = {0};
        once("people", () -> personal[0] = carryPeople(source, plan, modelIds, defaultId));
        carryDictationAndWebSearch(plan);
        carryCallPolicy(source.deployment());

        long withoutCredentials = registry.current().providers().stream()
                .filter(p -> ACTOR.equals(p.updatedBy()) && p.credentials() == null).count();
        return new Outcome(providersMade, modelsMade, credentialed, personal[0], skipped, (int) withoutCredentials,
                keys.unreadable(), false);
    }

    // 비어 있는 것만으로는 고른 적이 없는지 사람이 비웠는지 모른다 — 한 번 옮긴 항목은 표시로 알아보고 다시 보지 않는다.
    private void once(String item, Runnable carry) {
        String mark = EarlierSettingStep.markOf("llm") + "." + item;
        if (marks.has(mark)) {
            return;
        }
        carry.run();
        marks.mark(mark, ACTOR);
    }

    // 키 파일이 늦게 붙은 배포 — 이 import 가 만들고 아무도 고치지 않은 공급자 가운데 자격이 없는 것만 채운다.
    private int backfillCredentials(KeyFile keys) {
        int filled = 0;
        for (RegisteredProvider p : registry.current().providers()) {
            if (!ACTOR.equals(p.updatedBy()) || p.credentials() != null) {
                continue;
            }
            Map<String, Object> entry = keys.entryFor(p.modelType());
            if (entry == null) {
                continue;
            }
            try {
                registry.updateProvider(ACTOR, p.id(), new LlmRegistry.ProviderDraft(p.name(), p.modelType(), p.url()),
                        LlmRegistry.CredentialsChange.replaceWith(entry));
                filled++;
            } catch (LlmRegistry.Rejected rejected) {
                log.warn("[llm-import] credentials were not stored for a {} provider", p.modelType());
            }
        }
        return filled;
    }

    // 웹 검색의 공급자가 등록한 공급자 어디에도 없으면 그 종류의 항목을 키 파일에서 봉인해 공급자로 등록한다. 모델은 두지 않는다 — 검색 모델은
    // 웹 검색 설정이 이름으로 고른다. 주소는 옛 quvi 가 그 종류의 검색을 보내던 공급자의 공개 주소다(검색은 주소의 서버 루트만 쓴다).
    // 키 파일에 그 종류의 항목이 없으면 등록할 것이 없다(사람이 화면에서 등록한다).
    private RegisteredProvider searchProvider(Plan plan, KeyFile keys) {
        String kind = plan.webSearchBackend == null ? null : plan.webSearchBackend.strip().toLowerCase(Locale.ROOT);
        String type = "openai".equals(kind) ? "gpt" : kind;
        if (type == null || !SEARCH_HOSTS.containsKey(type)) {
            return null;
        }
        if (registry.current().providers().stream().anyMatch(p -> p.modelType().equals(type))) {
            return null;
        }
        Map<String, Object> entry = keys.entryFor(type);
        if (entry == null) {
            return null;
        }
        try {
            String url = SEARCH_HOSTS.get(type);
            String id = registry.createProvider(ACTOR, new LlmRegistry.ProviderDraft(providerName(type, url), type,
                    url), LlmRegistry.CredentialsChange.replaceWith(entry));
            return registry.current().providers().stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
        } catch (LlmRegistry.Rejected rejected) {
            log.warn("[llm-import] a {} provider for web search was not registered", type);
            return null;
        }
    }

    // 사람마다 옛 quvi 에서 답하던 모델 — 개인 조정이 있으면 그것, 없으면 서던 Universe 의 모델. 배포의 기본과 같으면 고른 것이 없다.
    private int carryPeople(QuviLlmSettings.Source source, Plan plan, Map<ModelKey, String> modelIds, String defaultId) {
        int carried = 0;
        for (QuviLlmSettings.Person person : source.people()) {
            ModelKey wanted = plan.chosenBy(person);
            String id = wanted == null ? null : modelIds.get(wanted);
            if (id == null || id.equals(defaultId)) {
                continue;
            }
            PersonKey key = new PersonKey(person.userId());
            try {
                if (userSettings.chosen(key).containsKey(UserSettingService.LLM_MODEL)) {
                    continue;
                }
                userSettings.save(key, Map.of(UserSettingService.LLM_MODEL, id));
                carried++;
            } catch (RuntimeException e) {
                log.warn("[llm-import] a person's default model was not carried: {}", e.getClass().getSimpleName());
            }
        }
        return carried;
    }

    // 배포 하나에 하나뿐인 값이라 가장 많은 사람이 서던 Universe 의 것을 쓴다. 이미 고른 것이 있으면 건드리지 않는다.
    private void carryDictationAndWebSearch(Plan plan) {
        once("dictation", () -> carryDictation(plan));
        once("webSearch", () -> carryWebSearch(plan));
    }

    private void carryDictation(Plan plan) {
        if (plan.dictationModel != null && dictation.get().isBlank()) {
            try {
                dictation.change(ACTOR, plan.dictationModel);
            } catch (SettingRejectedException e) {
                log.warn("[llm-import] the dictation model was not carried");
            }
        }
    }

    private void carryWebSearch(Plan plan) {
        if (plan.webSearchBackend != null && !webSearch.chosen()) {
            try {
                webSearch.change(ACTOR, new WebSearchSettings.Patch(plan.webSearchBackend, plan.webSearchModel,
                        plan.webSearchMcpTool));
            } catch (WebSearchSettings.Rejected e) {
                log.warn("[llm-import] web search was not carried");
            }
        }
    }

    private void carryCallPolicy(QuviLlmSettings.Deployment deployment) {
        once("callPolicy", () -> carryStoredCallPolicy(deployment));
    }

    private void carryStoredCallPolicy(QuviLlmSettings.Deployment deployment) {
        if (deployment.callPolicyJson() == null || callPolicy.view().stored()) {
            return;
        }
        try {
            JsonNode node = JsonMappers.DEFAULT.readTree(deployment.callPolicyJson());
            Map<String, Integer> retries = null;
            if (node.path("retries").isObject()) {
                retries = new LinkedHashMap<>();
                for (Map.Entry<String, JsonNode> e : node.path("retries").properties()) {
                    if (e.getValue().isIntegralNumber()) {
                        retries.put(e.getKey(), e.getValue().asInt());
                    }
                }
            }
            callPolicy.save(ACTOR, new LlmCallPolicyService.Request(integer(node, "maxConcurrentCalls"),
                    node.path("baseDelayMs").isIntegralNumber() ? node.path("baseDelayMs").asLong() : null,
                    node.path("maxDelayMs").isIntegralNumber() ? node.path("maxDelayMs").asLong() : null, retries));
        } catch (IOException | SettingRejectedException e) {
            log.warn("[llm-import] the stored LLM call policy was not carried: {}", e.getClass().getSimpleName());
        }
    }

    private static Integer integer(JsonNode node, String field) {
        return node.path(field).isIntegralNumber() && node.path(field).canConvertToInt() ? node.path(field).asInt()
                : null;
    }

    private static String providerName(String modelType, String url) {
        String host = null;
        if (url != null) {
            try {
                host = URI.create(url).getHost();
            } catch (IllegalArgumentException e) {
                host = null;
            }
        }
        String name = host == null ? modelType : modelType + " · " + host;
        return name.length() > MAX_NAME ? name.substring(0, MAX_NAME) : name;
    }

    /** 등록한 모델의 (공급자 종류·주소, 이름) → id — 옛 설정의 모델을 등록한 모델로 알아보는 열쇠. */
    static Map<ModelKey, String> idsOf(LlmRegistry.Snapshot snapshot) {
        Map<ModelKey, String> ids = new HashMap<>();
        for (RegisteredModel m : snapshot.models()) {
            ids.putIfAbsent(new ModelKey(new ProviderKey(m.provider().modelType(), urlKey(m.provider().url())),
                    m.modelName()), m.id());
        }
        return ids;
    }

    // 끝의 / 와 대소문자만 다른 주소는 같은 공급자다.
    static String urlKey(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        String key = url.strip();
        while (key.endsWith("/")) {
            key = key.substring(0, key.length() - 1);
        }
        return key.toLowerCase(Locale.ROOT);
    }

    /** 옛 설정에서 가려낸 등록 계획 — 순서가 곧 등록 순서이고, 기본 모델이 맨 앞이다. */
    static final class Plan {

        /** 한 Universe 가 열어 둔 모델 하나 — {@code users} 가 비면 그 Universe 전원에게, 아니면 그 사람들에게만. */
        record Opened(ModelKey model, Set<String> users) {
        }

        final Map<ProviderKey, String> providers = new LinkedHashMap<>();
        final Map<Long, List<Opened>> opened = new HashMap<>();
        final Map<ModelKey, Integer> models = new LinkedHashMap<>();
        // Universe 의 모델이 옛 quvi 에서 답하던 호출 칸 — 같은 모델을 쓴 Universe 가 둘이면 먼저 본(사람이 더 많은) 쪽이 선다.
        final Map<ModelKey, ModelCallSettings> calls = new HashMap<>();
        final Map<Long, ModelKey> byUniverse = new HashMap<>();
        final Map<Long, ProviderKey> providerByUniverse = new HashMap<>();
        ModelKey defaultModel;
        String dictationModel;
        String webSearchBackend;
        String webSearchModel;
        String webSearchMcpTool;
        int skipped;

        static Plan of(QuviLlmSettings.Source source) {
            Plan plan = new Plan();
            Map<Long, Integer> people = new HashMap<>();
            source.people().forEach(p -> {
                if (p.universeId() != null) {
                    people.merge(p.universeId(), 1, Integer::sum);
                }
            });
            // 가장 많은 사람이 서던 Universe 가 먼저 — 그 모델이 기본이고 먼저 등록한 모델이다. 같으면 id 가 작은 쪽.
            List<QuviLlmSettings.Base> bases = new ArrayList<>(source.bases());
            bases.sort((a, b) -> {
                int byPeople = Integer.compare(people.getOrDefault(b.universeId(), 0),
                        people.getOrDefault(a.universeId(), 0));
                return byPeople != 0 ? byPeople : Long.compare(a.universeId(), b.universeId());
            });
            for (QuviLlmSettings.Base base : bases) {
                if (base.hasModel()) {
                    ModelKey key = plan.add(base.modelType(), base.url(), base.modelName(), base.maxTokens());
                    if (key != null) {
                        plan.calls.putIfAbsent(key, base.call());
                        plan.byUniverse.put(base.universeId(), key);
                        plan.providerByUniverse.put(base.universeId(), key.provider());
                        if (plan.defaultModel == null) {
                            plan.defaultModel = key;
                        }
                    }
                }
                if (plan.dictationModel == null) {
                    plan.dictationModel = base.dictationModel();
                }
                if (plan.webSearchBackend == null && base.webSearchBackend() != null) {
                    plan.webSearchBackend = base.webSearchBackend();
                    plan.webSearchModel = base.webSearchModel() == null ? null
                            : calledName(base.webSearchBackend().toLowerCase(Locale.ROOT), base.webSearchModel());
                    plan.webSearchMcpTool = base.webSearchMcpTool();
                }
            }
            for (QuviLlmSettings.Allowed a : source.allowed()) {
                ModelKey key = plan.add(a.modelType(), a.url(), a.modelName(), null);
                if (key != null) {
                    plan.opened.computeIfAbsent(a.universeId(), k -> new ArrayList<>())
                            .add(new Opened(key, Set.copyOf(a.userIds())));
                }
            }
            for (QuviLlmSettings.Person p : source.people()) {
                ModelKey key = plan.personal(p);
                if (key != null) {
                    plan.add(key.provider().modelType(), plan.providers.get(key.provider()), key.modelName(), null);
                }
            }
            return plan;
        }

        // 이미 있는 모델이면 최대 토큰은 먼저 본 것이 선다.
        ModelKey add(String modelType, String url, String modelName, Integer maxTokens) {
            String type = modelType == null ? null : modelType.strip().toLowerCase(Locale.ROOT);
            if (type == null || !LlmRegistry.MODEL_TYPES.contains(type) || modelName == null
                    || calledName(type, modelName).isEmpty()) {
                skipped++;
                return null;
            }
            ProviderKey provider = new ProviderKey(type, urlKey(url));
            providers.putIfAbsent(provider, url == null || url.isBlank() ? null : url.strip());
            ModelKey key = new ModelKey(provider, modelName);
            models.putIfAbsent(key, maxTokens);
            return key;
        }

        // 개인 조정의 모델 — 종류·주소가 없으면 그 사람이 서던 Universe 의 공급자 위에 이름만 바꿔 얹는다(옛 해석과 같다).
        ModelKey personal(QuviLlmSettings.Person person) {
            LlmOverride o = person.override();
            if (o == null || o.getModelName() == null || o.getModelName().isBlank()) {
                return null;
            }
            ProviderKey provider = o.getModelType() != null && !o.getModelType().isBlank()
                    ? new ProviderKey(o.getModelType().strip().toLowerCase(Locale.ROOT), urlKey(o.getUrl()))
                    : person.universeId() == null ? null : providerByUniverse.get(person.universeId());
            return provider == null ? null : new ModelKey(provider, o.getModelName());
        }

        // 옛 quvi 는 개인 조정의 모델이 그 사람에게 열린 줄에 없으면 걷어 Universe 의 모델로 답했다 — 닫힌 모델을 계정 기본으로 옮기지 않는다.
        ModelKey chosenBy(QuviLlmSettings.Person person) {
            ModelKey own = personal(person);
            if (own != null && models.containsKey(own) && person.universeId() != null
                    && opensTo(person.universeId(), person.userId(), own)) {
                return own;
            }
            return person.universeId() == null ? null : byUniverse.get(person.universeId());
        }

        /** 이 Universe 의 이 사람이 옛 quvi 에서 고를 수 있던 모델 — Universe 의 모델(없으면 배포의 기본)과 그 사람에게 열린 줄. */
        Set<ModelKey> modelsOf(Long universeId, String userId) {
            Set<ModelKey> out = new LinkedHashSet<>();
            ModelKey base = byUniverse.get(universeId) != null ? byUniverse.get(universeId) : defaultModel;
            if (base != null) {
                out.add(base);
            }
            for (Opened o : opened.getOrDefault(universeId, List.of())) {
                if (o.users().isEmpty() || o.users().contains(userId)) {
                    out.add(o.model());
                }
            }
            return out;
        }

        private boolean opensTo(Long universeId, String userId, ModelKey model) {
            return opened.getOrDefault(universeId, List.of()).stream()
                    .anyMatch(o -> o.model().equals(model) && (o.users().isEmpty() || o.users().contains(userId)));
        }
    }

    /** 옛 키 파일 — 읽지 못하면 비어 있다. 항목은 열린 글이라 부르는 쪽이 로그·답에 싣지 않는다. */
    static final class KeyFile {

        private final Map<String, Object> credentials;
        private final boolean unreadable;

        private KeyFile(Map<String, Object> credentials, boolean unreadable) {
            this.credentials = credentials;
            this.unreadable = unreadable;
        }

        // 파일이 없으면 자격 없이 등록한다 — 사람이 화면에서 등록한다. 있는데 읽지 못하면 unreadable: 걸음이 표시 없이 끝나 다음 기동이 다시 본다.
        // 배포가 말한 자리를 읽지 못하면 늘 있던 자리로 넘어가지 않는다 — 다른 파일의 항목이 봉인되면 다음 기동이 바로잡지 못한다.
        static KeyFile open(String configuredPath, Path usualPath) {
            List<Path> candidates = new ArrayList<>();
            if (configuredPath != null) {
                candidates.add(Paths.get(configuredPath));
            }
            candidates.add(usualPath);
            for (Path path : candidates) {
                // !exists 는 들어갈 수 없는 폴더 안의 파일에도 참이다 — 없다고 확인된 것만 건너뛴다.
                if (absent(path) || Files.isDirectory(path)) {
                    continue;
                }
                if (!Files.isReadable(path)) {
                    return new KeyFile(Map.of(), true);
                }
                try {
                    Map<String, Object> root = JsonMappers.DEFAULT.readValue(Files.readString(path), OBJECT);
                    Object credentials = root.get("credentials");
                    if (credentials instanceof Map<?, ?> map) {
                        Map<String, Object> out = new LinkedHashMap<>();
                        map.forEach((k, v) -> out.put(String.valueOf(k), v));
                        return new KeyFile(out, false);
                    }
                    return new KeyFile(Map.of(), false);
                } catch (IOException | RuntimeException e) {
                    log.warn("[llm-import] the LLM key file could not be read: {}", e.getClass().getSimpleName());
                    return new KeyFile(Map.of(), true);
                }
            }
            return new KeyFile(Map.of(), false);
        }

        // 위쪽이 폴더가 아니면 그 아래 파일은 있을 수 없는데 notExists 는 거짓이다 — KEYS_DIR 를 비운 배포는 /app/keys 가 /dev/null 이다.
        private static boolean absent(Path path) {
            if (Files.notExists(path)) {
                return true;
            }
            for (Path above = path.getParent(); above != null; above = above.getParent()) {
                if (Files.exists(above)) {
                    return !Files.isDirectory(above);
                }
            }
            return false;
        }

        boolean unreadable() {
            return unreadable;
        }

        /** @return 그 종류의 항목 — 없으면 null */
        Map<String, Object> entryFor(String modelType) {
            Object entry = credentials.get(providerKey(modelType));
            if (entry instanceof Map<?, ?> map && !map.isEmpty()) {
                Map<String, Object> out = new LinkedHashMap<>();
                map.forEach((k, v) -> out.put(String.valueOf(k), v));
                return out;
            }
            return null;
        }

        // 키 파일은 gpt 를 openai 로, vertex-endpoint 를 vertex 로 적는다.
        private static String providerKey(String modelType) {
            return switch (modelType) {
                case "gpt" -> "openai";
                case "vertex-endpoint" -> "vertex";
                default -> modelType;
            };
        }
    }
}
