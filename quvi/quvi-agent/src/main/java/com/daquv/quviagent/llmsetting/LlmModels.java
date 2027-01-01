package com.daquv.quviagent.llmsetting;

import java.util.List;
import java.util.regex.Pattern;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.common.LlmAuthenticationException;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.config.LlmConfigFactory;
import com.daquv.quviagent.llm.config.LlmCredentialsLoader;
import com.daquv.quviagent.llm.config.LlmOverride;
import com.daquv.quviagent.llm.config.LlmSettings;
import com.daquv.quviagent.llm.config.NodeLlmConfigFactory;
import com.daquv.quviagent.runtime.llm.NoModelException;
import com.daquv.quviagent.runtime.llm.TurnModels;
import com.daquv.quviagent.settings.UserSettingService;
import lombok.extern.slf4j.Slf4j;

/**
 * 한 사람이 쓸 수 있는 모델과, 대화가 실제로 도는 모델. 층은 셋이다 — 배포가 등록한 것, 그 사람의 Group 이 좁힌 것, 그 사람이 고른 것
 * (계정의 기본과 대화별 선택). 고른 것이 더는 열려 있지 않으면 그 자리에 배포의 기본이 답하고, 고른 것은 남아 다시 열리면 돌아온다.
 *
 * <p>client 는 모델마다 하나를 두고 그 모델의 등록(공급자의 주소·자격 포함)이 바뀔 때만 다시 만든다 — client 가 모델 창·이미지 판정
 * cache 를 쥐고 있다.
 */
@Slf4j
@Service
public class LlmModels implements TurnModels {

    /** 대화가 사람에게 그대로 보이는 글 — 등록은 관리자가 설정 화면에서 한다. */
    static final String NOT_REGISTERED =
            "No LLM model is registered for this deployment. A System Admin registers one in Settings > LLM.";

    // LlmRegistry 가 모델에 주는 id 의 꼴.
    private static final Pattern MODEL_ID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");

    /** 대화가 도는 모델. {@code nameOverride} 는 대화가 고른, 등록되지 않은 모델 이름 — 그 모델의 공급자 위에 이름만 바꿔 부른다. */
    record Choice(RegisteredModel model, String nameOverride) {
    }

    private record Built(RegisteredModel model, LlmClient client) {
    }

    /** 어느 자리의 좁힘을 읽는가 — 대화 밖이면 그 사람의 기본 Universe, 대화 안이면 대화의 Universe(null 이면 서지 않은 대화). */
    private record Where(boolean inConversation, Long universe) {
        static final Where OUTSIDE = new Where(false, null);

        static Where in(Long universe) {
            return new Where(true, universe);
        }
    }

    private final LlmRegistry registry;
    private final ObjectProvider<LlmModelNarrowing> narrowing;
    private final LlmHttpTransport transport;
    private final UserSettingService userSettings;
    private final Map<String, Built> clients = new ConcurrentHashMap<>();

    LlmModels(LlmRegistry registry, ObjectProvider<LlmModelNarrowing> narrowing, LlmHttpTransport transport,
              UserSettingService userSettings) {
        this.registry = registry;
        this.narrowing = narrowing;
        this.transport = transport;
        this.userSettings = userSettings;
    }

    // ===== 사람에게 열린 것 =====

    /** 배포가 등록한 것 가운데 그 사람의 Group 들이 허락한 것, 등록한 차례대로. */
    public List<RegisteredModel> offeredTo(String userId) {
        return offered(registry.current(), allowedFor(userId, Where.OUTSIDE));
    }

    /** 그 Universe 에 선 대화에서 그 사람에게 열린 것 — null 이면 어느 Universe 에도 서지 않은 대화. */
    public List<RegisteredModel> offeredTo(String userId, Long universe) {
        return offered(registry.current(), allowedFor(userId, Where.in(universe)));
    }

    /** 그 사람이 아무것도 고르지 않았을 때 답하는 모델 — 배포의 기본, 그것이 닫혔으면 열린 것의 첫째. */
    public Optional<RegisteredModel> defaultFor(String userId) {
        LlmRegistry.Snapshot s = registry.current();
        return fallback(s, offered(s, allowedFor(userId, Where.OUTSIDE)));
    }

    /** 그 사람의 계정 기본 — 고른 적 없거나 더는 열려 있지 않으면 비었다. */
    public Optional<RegisteredModel> accountDefault(String userId) {
        String chosen;
        try {
            chosen = userSettings.chosen(new PersonKey(userId)).get(UserSettingService.LLM_MODEL);
        } catch (RuntimeException e) {
            log.warn("[llm] 사람의 계정 기본 모델을 읽지 못해 배포의 기본으로 본다: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
        return chosen == null ? Optional.empty()
                : offeredTo(userId).stream().filter(m -> m.id().equals(chosen)).findFirst();
    }

    public boolean offers(String userId, String modelId) {
        return offeredTo(userId).stream().anyMatch(m -> m.id().equals(modelId));
    }

    /** 대화의 선택으로 쓸 수 있는 값인가 — 등록한 모델의 id 이면 그 사람에게 열린 것이어야 한다. 등록하지 않은 이름은 거르지 않는다. */
    public boolean refusesChoice(String userId, String model) {
        return model != null && registry.current().model(model).isPresent() && !offers(userId, model);
    }

    /** {@link #refusesChoice} 를 그 Universe 에 선 대화의 좁힘으로. */
    public boolean refusesChoice(String userId, Long universe, String model) {
        return model != null && registry.current().model(model).isPresent()
                && offeredTo(userId, universe).stream().noneMatch(m -> m.id().equals(model));
    }

    /**
     * 그 Universe 에 선 대화가 이 모델(대화가 고른 것, 고르지 않았으면 null)로 열릴 수 없는가 — 그 대화에 적용되는 Group 이 목록을 두었고,
     * 그 목록에 이 등록 모델이 없거나 열린 모델이 하나도 없을 때다(PID-I31). Group 이 목록을 두지 않았으면 거르지 않는다.
     */
    public boolean refusesConversation(String userId, Long universe, String model) {
        Optional<Set<String>> allowed = allowedFor(userId, Where.in(universe));
        if (allowed.isEmpty()) {
            return false;
        }
        LlmRegistry.Snapshot s = registry.current();
        List<RegisteredModel> offered = offered(s, allowed);
        if (offered.isEmpty()) {
            return !s.models().isEmpty();
        }
        if (model == null || model.isBlank()) {
            return false;
        }
        if (s.model(model).isPresent()) {
            return offered.stream().noneMatch(m -> m.id().equals(model));
        }
        boolean registeredName = s.models().stream().anyMatch(m -> m.modelName().equals(model));
        return registeredName && offered.stream().noneMatch(m -> m.modelName().equals(model));
    }

    // ===== 오케스트레이터를 정해 지명한 모델·effort =====

    private static final Set<String> NAMED_EFFORTS = Set.of("none", "low", "medium", "high");
    // Claude Code·Codex 의 모델 이름은 그 프로세스의 인자가 될 수 있다 — 옵션으로 읽히거나 갈라지는 글은 받지 않는다.
    private static final Pattern NAMED_MODEL = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/@\\[\\]-]{0,254}");

    /**
     * @param orchestrator 계약의 이름(native|claude|codex)
     * @return 다듬은 값, 비었으면 null
     * @throws IllegalArgumentException 그 오케스트레이터가 받지 않는 값
     */
    public static String namedEffort(String orchestrator, String given) {
        if (given == null || given.isBlank()) {
            return null;
        }
        String effort = given.strip().toLowerCase(Locale.ROOT);
        if (!NAMED_EFFORTS.contains(effort)) {
            throw new IllegalArgumentException("effort is none, low, medium or high");
        }
        if ("claude".equals(orchestrator) && "none".equals(effort)) {
            throw new IllegalArgumentException("Claude Code has no effort none; use low, medium or high");
        }
        return effort;
    }

    /**
     * 지명한 모델을 대화에 둘 값으로 바꾼다. 자체 루프(native)는 그 사람에게 열린 등록 모델의 id(이름으로 지명해도 된다)이고, Claude
     * Code·Codex 는 그 오케스트레이터의 모델 이름 그대로다. Group 이 모델 목록을 두었으면 목록의 모델 이름만 받는다.
     *
     * @return 비었으면 null
     * @throws IllegalArgumentException 받지 않는 값. 글은 사람에게 그대로 보일 수 있다
     */
    public String namedModel(String userId, Long universe, String orchestrator, String given) {
        if (given == null || given.isBlank()) {
            return null;
        }
        String model = given.strip();
        if ("native".equals(orchestrator)) {
            List<RegisteredModel> offered = offeredTo(userId, universe);
            return offered.stream().filter(m -> m.id().equals(model)).findFirst()
                    .or(() -> offered.stream()
                            .filter(m -> m.name().equalsIgnoreCase(model) || m.modelName().equalsIgnoreCase(model))
                            .findFirst())
                    .map(RegisteredModel::id)
                    .orElseThrow(() -> new IllegalArgumentException("'" + model + "' is not a registered model open to "
                            + "you; the open ones are " + offered.stream().map(RegisteredModel::name).toList()));
        }
        if (!NAMED_MODEL.matcher(model).matches() || registry.current().model(model).isPresent()) {
            throw new IllegalArgumentException("'" + model + "' is not a model name of " + orchestrator
                    + "; give the name that orchestrator itself uses");
        }
        Optional<Set<String>> allowed = allowedFor(userId, Where.in(universe));
        if (allowed.isPresent()
                && offered(registry.current(), allowed).stream().noneMatch(m -> m.modelName().equals(model))) {
            throw new IllegalArgumentException("your Groups in this Universe list the models you may use, and '" + model
                    + "' is not one of them");
        }
        return model;
    }

    /** @return 등록 모델의 id 면 그 이름, 아니면 그대로 */
    public String nameOf(String model) {
        return registry.current().model(model).map(RegisteredModel::name).orElse(model);
    }

    // ===== 턴이 도는 모델 =====

    /** 배포의 기본 모델 — 받아쓰기·웹 검색처럼 사람을 가리지 않는 호출이 쓴다. */
    public Supplier<LlmClient> deploymentDefault() {
        return () -> client(registry.defaultModel().orElseThrow(() ->
                new NoModelException(NOT_REGISTERED, true)));
    }

    /** 배포의 기본 모델의 config — 받아쓰기처럼 모델 이름만 바꿔 부르는 쪽이 읽는다. 등록한 것이 없거나 자격이 없으면 null. */
    public LlmConfig deploymentDefaultConfig() {
        return registry.defaultModel().map(LlmModels::configOf).orElse(null);
    }

    /**
     * @param providerId 빈 글이면 기본 모델의 것
     * @return 그 provider 의 주소와 자격. 모델 이름은 부르는 쪽이 넣는다. 등록돼 있지 않으면 null
     */
    public LlmConfig providerConfig(String providerId) {
        if (providerId.isEmpty()) {
            return deploymentDefaultConfig();
        }
        // 이름이 비면 config 가 서지 않는다 — 부르는 쪽이 바꿀 자리에 공급자의 id 를 둔다.
        return registry.current().providers().stream().filter(p -> p.id().equals(providerId)).findFirst()
                .map(p -> configOf(new RegisteredModel(null, p.id(), p.id(), null, null, p))).orElse(null);
    }

    /**
     * 웹 검색이 언어모델과 다른 공급자를 부를 때의 연결 — 등록한 그 종류의 공급자 가운데 주소와 자격이 갖춰진 첫째(등록한 차례).
     * 그 공급자의 주소로 그 공급자의 봉인한 자격을 쓴다.
     *
     * @param kind      검색 공급자(gemini·claude·openai)
     * @param modelName 고른 검색 모델 이름. null 이면 그 공급자에 등록한 첫 모델
     * @return 쓸 수 있는 공급자가 없으면 null
     */
    public LlmConfig searchConfig(String kind, String modelName) {
        String type = "openai".equals(kind) ? "gpt" : kind;
        LlmRegistry.Snapshot s = registry.current();
        for (RegisteredProvider p : s.providers()) {
            if (!p.modelType().equals(type)) {
                continue;
            }
            String name = modelName != null ? modelName : s.models().stream()
                    .filter(m -> m.provider().id().equals(p.id())).map(RegisteredModel::modelName).findFirst()
                    .orElse(null);
            if (name == null) {
                continue;
            }
            LlmConfig config = configOf(new RegisteredModel(null, name, name, null, null, p));
            if (config != null) {
                return config;
            }
        }
        return null;
    }

    @Override
    public Supplier<LlmClient> forConversation(String owner, String model, String effort,
                                               Supplier<LlmClient> deploymentDefault) {
        return new ConversationModel(owner, Where.OUTSIDE, model, effort, deploymentDefault);
    }

    @Override
    public Supplier<LlmClient> forConversation(String owner, Long universe, String model, String effort,
                                               Supplier<LlmClient> deploymentDefault) {
        return new ConversationModel(owner, Where.in(universe), model, effort, deploymentDefault);
    }

    @Override
    public Supplier<LlmClient> forPerson(String person, Supplier<LlmClient> deploymentDefault) {
        return () -> {
            String mine = accountDefault(person).map(RegisteredModel::id).orElse(null);
            return new ConversationModel(person, Where.OUTSIDE, mine, null, deploymentDefault).get();
        };
    }

    Choice choose(String owner, String ref) {
        return choose(owner, Where.OUTSIDE, ref);
    }

    private Choice choose(String owner, Where where, String ref) {
        LlmRegistry.Snapshot s = registry.current();
        Optional<Set<String>> allowed = allowedFor(owner, where);
        List<RegisteredModel> offered = offered(s, allowed);
        RegisteredModel fallback = fallback(s, offered).orElseThrow(() -> new NoModelException(s.models().isEmpty()
                ? NOT_REGISTERED : "no LLM model is open to this person", s.models().isEmpty()));
        if (ref == null || ref.isBlank()) {
            return new Choice(fallback, null);
        }
        Optional<RegisteredModel> byId = offered.stream().filter(m -> m.id().equals(ref)).findFirst();
        if (byId.isPresent()) {
            return new Choice(byId.get(), null);
        }
        if (s.model(ref).isPresent()) {
            // 고른 것이 닫혔다 — 고른 것은 대화에 남고, 다시 열리면 돌아온다.
            return new Choice(fallback, null);
        }
        Optional<RegisteredModel> byName = offered.stream().filter(m -> m.modelName().equals(ref)).findFirst();
        if (byName.isPresent()) {
            return new Choice(byName.get(), null);
        }
        if (MODEL_ID.matcher(ref).matches()) {
            // 고른 등록 모델이 지워졌다 — 남은 id 는 모델 이름이 아니라 공급자에 보내지 않는다.
            return new Choice(fallback, null);
        }
        // 대화가 등록하지 않은 이름을 골랐다 — 기본 모델의 공급자에 이름만 바꿔 부른다. 모델 목록을 둔 Group 이 있으면 그 목록 밖이라
        // 부르지 않는다.
        return allowed.isPresent() ? new Choice(fallback, null) : new Choice(fallback, ref);
    }

    /**
     * 그 모델의 client — 등록이 그대로면 지난번 것을 준다.
     *
     * @throws LlmAuthenticationException 그 공급자에 쓸 자격이 없을 때 — 보내면 매번 거절될 호출을 보내지 않는다
     */
    public LlmClient client(RegisteredModel model) {
        Built built = clients.compute(model.id(), (id, old) -> {
            if (old != null && old.model().equals(model)) {
                return old;
            }
            LlmConfig config = configOf(model);
            if (config == null) {
                String provider = model.provider().modelType();
                throw new LlmAuthenticationException("no LLM credentials for provider " + provider, provider, 0, null);
            }
            return new Built(model, new LlmClient(config, transport));
        });
        return built.client();
    }

    /** @return 쓸 자격이 없으면 null */
    public static LlmConfig configOf(RegisteredModel model) {
        RegisteredProvider p = model.provider();
        ModelCallSettings c = model.callSettings() == null ? ModelCallSettings.NONE : model.callSettings();
        LlmSettings settings = LlmSettings.builder().llmModelType(p.modelType()).llmUrl(p.url())
                .llmModelName(model.modelName()).llmMaxTokens(model.maxTokens())
                .llmContextWindowTokens(model.contextWindowTokens()).llmTemperature(c.temperature())
                .llmTopP(c.topP()).llmTopK(c.topK()).llmThinkingBudget(c.thinkingBudget())
                .llmVerbosity(c.verbosity()).llmEffort(c.effort()).llmStreaming(c.streaming()).build();
        return LlmConfigFactory.createLLMConfig(settings,
                LlmCredentialsLoader.fromEntry(p.credentials(), p.modelType()), null);
    }

    private Optional<Set<String>> allowedFor(String userId, Where where) {
        if (userId == null) {
            return Optional.empty();
        }
        LlmModelNarrowing n = narrowing.getIfAvailable(() -> LlmModelNarrowing.NONE);
        return where.inConversation() ? n.allowedModelIds(userId, where.universe()) : n.allowedModelIds(userId);
    }

    private static List<RegisteredModel> offered(LlmRegistry.Snapshot s, Optional<Set<String>> allowed) {
        return allowed.map(ids -> s.models().stream().filter(m -> ids.contains(m.id())).toList()).orElse(s.models());
    }

    private static Optional<RegisteredModel> fallback(LlmRegistry.Snapshot s, List<RegisteredModel> offered) {
        return s.defaultModel().filter(offered::contains).or(() -> offered.stream().findFirst());
    }

    /** 호출마다 다시 고른다 — 등록·Group·고른 것이 바뀌면 다음 호출부터 따른다. */
    private final class ConversationModel implements Supplier<LlmClient> {

        private final String owner;
        private final Where where;
        private final String ref;
        private final String effort;
        private final Supplier<LlmClient> deploymentDefault;

        private LlmClient seenBase;
        private String seenName;
        private LlmClient derived;

        ConversationModel(String owner, Where where, String ref, String effort, Supplier<LlmClient> deploymentDefault) {
            this.owner = owner;
            this.where = where;
            this.ref = ref;
            this.effort = effort;
            this.deploymentDefault = deploymentDefault;
        }

        @Override
        public synchronized LlmClient get() {
            Choice choice = choose(owner, where, ref);
            boolean isDefault = registry.defaultModel().map(m -> m.id().equals(choice.model().id())).orElse(false);
            // 배포의 기본은 배포의 client 를 그대로 쓴다 — 시험이 이 자리에 가짜 LLM 을 놓는다.
            LlmClient base = isDefault ? deploymentDefault.get() : client(choice.model());
            if (choice.nameOverride() == null && effort == null) {
                return base;
            }
            if (base != seenBase || !Objects.equals(seenName, choice.nameOverride())) {
                LlmOverride override = new LlmOverride();
                override.setModelName(choice.nameOverride());
                override.setEffort(effort);
                // provider 를 바꾸지 않으므로 자격을 다시 읽을 일이 없다.
                derived = NodeLlmConfigFactory.resolveNodeLlmClient(base.getLlmConfig(), override,
                        base.getTransport());
                seenBase = base;
                seenName = choice.nameOverride();
            }
            return derived;
        }
    }
}
