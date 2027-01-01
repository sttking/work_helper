package com.daquv.quviagent.llmsetting;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.settings.LlmDefaultModelSetting;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.extern.slf4j.Slf4j;

/**
 * 배포가 등록한 LLM 공급자와 모델, 그리고 배포의 기본 모델. 공급자의 자격은 봉인해 긴 글 표에 두고 읽을 때만 연다.
 *
 * <p>읽기는 LLM 호출마다다 — 저장한 instance 는 바로, 다른 instance 는 {@link #CACHE_MILLIS} 안에 새 값을 쓴다(LLM-I14 와 같은
 * 까닭). 쓰기의 권한은 부르는 쪽이 가린다.
 */
@Slf4j
@Service
public class LlmRegistry {

    /** 공급자 종류 — 이 밖의 값은 받지 않는다. */
    public static final List<String> MODEL_TYPES =
            List.of("gpt", "claude", "gemini", "vllm", "openrouter", "vertex", "vertex-endpoint");

    /** 모델의 verbosity·effort 가 받는 값 — effort 는 {@code EffortLevel} 과 같은 집합이다. */
    static final List<String> VERBOSITIES = List.of("low", "medium", "high");
    static final List<String> EFFORTS = List.of("none", "low", "medium", "high");

    static final String TEXT_TYPE = "llmProvider";
    static final String CREDENTIALS = "credentials";
    static final long CACHE_MILLIS = 10_000;

    private static final int MAX_NAME = 200;
    private static final int MAX_URL = 1000;
    // 자격 항목 하나는 키·header 몇 개다 — 이보다 크면 다른 것을 붙여 넣었다.
    private static final int MAX_CREDENTIALS_CHARS = 16_000;
    private static final TypeReference<LinkedHashMap<String, Object>> ENTRY = new TypeReference<>() {
    };

    /** 등록한 것을 한 번에 읽은 것. */
    public record Snapshot(List<RegisteredProvider> providers, List<RegisteredModel> models, String defaultModelId) {

        static final Snapshot EMPTY = new Snapshot(List.of(), List.of(), null);

        /** 기본으로 정한 모델이 지워졌거나 정한 적 없으면 먼저 등록한 모델이다. */
        public Optional<RegisteredModel> defaultModel() {
            return models.stream().filter(m -> m.id().equals(defaultModelId)).findFirst()
                    .or(() -> models.stream().findFirst());
        }

        public Optional<RegisteredModel> model(String id) {
            return models.stream().filter(m -> m.id().equals(id)).findFirst();
        }
    }

    /** 공급자에 저장할 값. {@code credentials} 를 바꾸는지는 {@link CredentialsChange} 가 따로 말한다. */
    public record ProviderDraft(String name, String modelType, String url) {
    }

    /** 자격을 그대로 두는지, 지우는지, 이 항목으로 바꾸는지. */
    public record CredentialsChange(boolean keep, Map<String, Object> entry) {

        public static final CredentialsChange KEEP = new CredentialsChange(true, null);
        public static final CredentialsChange REMOVE = new CredentialsChange(false, null);

        public static CredentialsChange replaceWith(Map<String, Object> entry) {
            return entry == null || entry.isEmpty() ? REMOVE : new CredentialsChange(false, entry);
        }

        @Override
        public String toString() {
            return keep ? "KEEP" : entry == null ? "REMOVE" : "REPLACE[redacted]";
        }
    }

    public record ModelDraft(String providerId, String name, String modelName, Integer maxTokens,
                             Integer contextWindowTokens, ModelCallSettings callSettings) {

        public ModelDraft(String providerId, String name, String modelName, Integer maxTokens,
                          Integer contextWindowTokens) {
            this(providerId, name, modelName, maxTokens, contextWindowTokens, ModelCallSettings.NONE);
        }
    }

    /** 저장할 값이 받아들여지지 않았다 — 글은 화면에 보여도 되는 말이고, 받은 값(자격)을 싣지 않는다. */
    public static final class Rejected extends RuntimeException {
        public Rejected(String message) {
            super(message);
        }
    }

    private record Cached(Snapshot snapshot, long at) {
    }

    private final LlmProviderRepository providers;
    private final LlmModelRepository models;
    private final LongTexts texts;
    private final AtRestCipher cipher;
    private final LlmDefaultModelSetting defaultModel;
    private final TransactionTemplate tx;
    private final AtomicReference<Cached> cached = new AtomicReference<>();

    LlmRegistry(LlmProviderRepository providers, LlmModelRepository models, LongTexts texts, AtRestCipher cipher,
                LlmDefaultModelSetting defaultModel, PlatformTransactionManager transactionManager) {
        this.providers = providers;
        this.models = models;
        this.texts = texts;
        this.cipher = cipher;
        this.defaultModel = defaultModel;
        this.tx = new TransactionTemplate(transactionManager);
    }

    // ===== 읽기 =====

    public Snapshot current() {
        Cached c = cached.get();
        long now = System.currentTimeMillis();
        if (c != null && now - c.at() < CACHE_MILLIS) {
            return c.snapshot();
        }
        Snapshot snapshot;
        try {
            snapshot = read();
        } catch (RuntimeException e) {
            // 등록을 못 읽었다고 턴을 세우지 않는다 — 마지막에 읽은 것으로 돌고 다음 주기에 다시 읽는다.
            snapshot = c != null ? c.snapshot() : Snapshot.EMPTY;
            log.warn("[llm] 등록한 LLM 을 읽지 못해 {} 것으로 돈다: {}", c != null ? "마지막에 읽은" : "빈",
                    e.getClass().getSimpleName());
        }
        cached.compareAndSet(c, new Cached(snapshot, now));
        return snapshot;
    }

    public Optional<RegisteredModel> defaultModel() {
        return current().defaultModel();
    }

    /** 저장 뒤 이 instance 가 다음 읽기에 바로 새 값을 쓰게 한다. */
    void forget() {
        cached.set(null);
    }

    /**
     * 캐시를 거치지 않고 지금 읽는다 — 빈 등록과 읽지 못한 등록을 가려야 하는 쪽이 쓴다.
     *
     * @throws RuntimeException 등록을 읽지 못했다 — {@link #current()} 와 달리 빈 것으로 답하지 않는다
     */
    Snapshot readOrThrow() {
        return read();
    }

    private Snapshot read() {
        return tx.execute(status -> {
            List<LlmProvider> rows = providers.findAllByOrderByCreatedAtAscProviderIdAsc();
            Map<String, String> sealed = texts.readMany(TEXT_TYPE, rows.stream().map(LlmProvider::getProviderId).toList(),
                    CREDENTIALS);
            Map<String, RegisteredProvider> byId = new LinkedHashMap<>();
            for (LlmProvider row : rows) {
                byId.put(row.getProviderId(), new RegisteredProvider(row.getProviderId(), row.getProviderName(),
                        row.getModelType(), row.getEndpointUrl(), open(row.getProviderId(), sealed.get(row.getProviderId())),
                        row.getUpdatedBy(), row.getUpdatedAt()));
            }
            List<RegisteredModel> registered = new ArrayList<>();
            // 공급자의 등록 순서, 그 안에서 모델의 등록 순서 — 기본이 없을 때 "먼저 등록한 모델" 이 이 순서다.
            List<LlmModel> all = models.findAllByOrderByCreatedAtAscModelIdAsc();
            for (RegisteredProvider provider : byId.values()) {
                for (LlmModel m : all) {
                    if (m.getProviderId().equals(provider.id())) {
                        registered.add(new RegisteredModel(m.getModelId(), m.getDisplayName(), m.getModelName(),
                                m.getMaxTokens(), m.getContextWindowTokens(), provider, m.callSettings()));
                    }
                }
            }
            return new Snapshot(List.copyOf(byId.values()), List.copyOf(registered), defaultModel.get().orElse(null));
        });
    }

    // 열지 못한 자격은 없는 것으로 읽는다 — 그 공급자의 호출은 인증 없음으로 실패하고, 다른 공급자는 돈다.
    private Map<String, Object> open(String providerId, String sealed) {
        if (sealed == null) {
            return null;
        }
        try {
            return JsonMappers.DEFAULT.readValue(cipher.open(sealed), ENTRY);
        } catch (JsonProcessingException | RuntimeException e) {
            log.warn("[llm] 공급자 {} 의 자격을 열지 못해 자격 없음으로 읽는다: {}", providerId, e.getClass().getSimpleName());
            return null;
        }
    }

    // ===== 쓰기 =====

    /** @return 새 공급자의 id */
    public String createProvider(String actor, ProviderDraft draft, CredentialsChange credentials) {
        ProviderDraft valid = validate(draft);
        String sealed = sealed(credentials);
        String id = UUID.randomUUID().toString();
        LocalDateTime now = now();
        tx.executeWithoutResult(status -> {
            providers.save(LlmProvider.builder().providerId(id).providerName(valid.name()).modelType(valid.modelType())
                    .endpointUrl(valid.url()).createdBy(actor).createdAt(now).build());
            if (sealed != null) {
                texts.write(TEXT_TYPE, id, CREDENTIALS, sealed);
            }
        });
        forget();
        return id;
    }

    public void updateProvider(String actor, String id, ProviderDraft draft, CredentialsChange credentials) {
        ProviderDraft valid = validate(draft);
        String sealed = sealed(credentials);
        tx.executeWithoutResult(status -> {
            LlmProvider row = providers.findById(id).orElseThrow(() -> new Rejected("no such provider"));
            row.change(valid.name(), valid.modelType(), valid.url(), actor, now());
            providers.save(row);
            if (!credentials.keep()) {
                if (sealed == null) {
                    texts.delete(TEXT_TYPE, id);
                } else {
                    texts.write(TEXT_TYPE, id, CREDENTIALS, sealed);
                }
            }
        });
        forget();
    }

    /** 그 공급자의 모델과 자격도 지운다. 지운 모델이 배포의 기본이었으면 기본을 비워 먼저 등록한 모델이 선다. */
    public void deleteProvider(String actor, String id) {
        tx.executeWithoutResult(status -> {
            if (providers.findById(id).isEmpty()) {
                throw new Rejected("no such provider");
            }
            String chosen = defaultModel.get().orElse(null);
            for (LlmModel m : models.findByProviderId(id)) {
                if (m.getModelId().equals(chosen)) {
                    defaultModel.change(actor, null);
                }
                models.deleteById(m.getModelId());
            }
            texts.delete(TEXT_TYPE, id);
            providers.deleteById(id);
        });
        forget();
    }

    /** @return 새 모델의 id */
    public String createModel(String actor, ModelDraft draft) {
        ModelDraft valid = validate(draft);
        String id = UUID.randomUUID().toString();
        LocalDateTime now = now();
        tx.executeWithoutResult(status -> {
            if (providers.findById(valid.providerId()).isEmpty()) {
                throw new Rejected("no such provider");
            }
            models.save(LlmModel.builder().modelId(id).providerId(valid.providerId()).modelName(valid.modelName())
                    .displayName(valid.name()).maxTokens(valid.maxTokens())
                    .contextWindowTokens(valid.contextWindowTokens()).callSettings(valid.callSettings())
                    .createdBy(actor).createdAt(now).build());
            touch(valid.providerId(), actor, now);
        });
        forget();
        return id;
    }

    /** 모델은 공급자를 옮기지 않는다 — {@code draft.providerId()} 는 읽지 않는다. */
    public void updateModel(String actor, String id, ModelDraft draft) {
        tx.executeWithoutResult(status -> {
            LlmModel row = models.findById(id).orElseThrow(() -> new Rejected("no such model"));
            ModelDraft valid = validate(new ModelDraft(row.getProviderId(), draft.name(), draft.modelName(),
                    draft.maxTokens(), draft.contextWindowTokens(), draft.callSettings()));
            LocalDateTime now = now();
            row.change(valid.modelName(), valid.name(), valid.maxTokens(), valid.contextWindowTokens(),
                    valid.callSettings(), actor, now);
            models.save(row);
            touch(row.getProviderId(), actor, now);
        });
        forget();
    }

    public void deleteModel(String actor, String id) {
        tx.executeWithoutResult(status -> {
            LlmModel row = models.findById(id).orElseThrow(() -> new Rejected("no such model"));
            if (id.equals(defaultModel.get().orElse(null))) {
                defaultModel.change(actor, null);
            }
            models.deleteById(id);
            touch(row.getProviderId(), actor, now());
        });
        forget();
    }

    public void setDefault(String actor, String modelId) {
        tx.executeWithoutResult(status -> {
            if (modelId == null || models.findById(modelId).isEmpty()) {
                throw new Rejected("no such model");
            }
            defaultModel.change(actor, modelId);
        });
        forget();
    }

    /** 지난 키로 봉인한 자격을 지금 키로 다시 봉인한다. @return 옮긴 수 */
    int resealAll() {
        Integer moved = tx.execute(status -> {
            int n = 0;
            List<String> ids = providers.findAllByOrderByCreatedAtAscProviderIdAsc().stream()
                    .map(LlmProvider::getProviderId).toList();
            for (Map.Entry<String, String> e : texts.readMany(TEXT_TYPE, ids, CREDENTIALS).entrySet()) {
                if (!cipher.isCurrent(e.getValue())) {
                    texts.write(TEXT_TYPE, e.getKey(), CREDENTIALS, cipher.reseal(e.getValue()));
                    n++;
                }
            }
            return n;
        });
        return moved == null ? 0 : moved;
    }

    private void touch(String providerId, String actor, LocalDateTime at) {
        providers.findById(providerId).ifPresent(p -> {
            p.touch(actor, at);
            providers.save(p);
        });
    }

    private String sealed(CredentialsChange change) {
        if (change.keep() || change.entry() == null) {
            return null;
        }
        String json;
        try {
            json = JsonMappers.DEFAULT.writeValueAsString(change.entry());
        } catch (JsonProcessingException e) {
            throw new Rejected("credentials must be one JSON object");
        }
        if (json.length() > MAX_CREDENTIALS_CHARS) {
            throw new Rejected("credentials are longer than " + MAX_CREDENTIALS_CHARS + " characters");
        }
        return cipher.seal(json);
    }

    private static ProviderDraft validate(ProviderDraft d) {
        if (d == null) {
            throw new Rejected("nothing to save");
        }
        String name = required(d.name(), "name");
        String type = d.modelType() == null ? "" : d.modelType().strip().toLowerCase(Locale.ROOT);
        if (!MODEL_TYPES.contains(type)) {
            throw new Rejected("modelType must be one of " + String.join(", ", MODEL_TYPES));
        }
        String url = d.url() == null || d.url().isBlank() ? null : d.url().strip();
        if (url != null && url.length() > MAX_URL) {
            throw new Rejected("url is longer than " + MAX_URL + " characters");
        }
        if (url != null && !url.regionMatches(true, 0, "http://", 0, 7) && !url.regionMatches(true, 0, "https://", 0, 8)) {
            throw new Rejected("url must start with http:// or https://");
        }
        return new ProviderDraft(name, type, url);
    }

    private static ModelDraft validate(ModelDraft d) {
        if (d == null) {
            throw new Rejected("nothing to save");
        }
        String modelName = required(d.modelName(), "modelName");
        String name = d.name() == null || d.name().isBlank() ? modelName : required(d.name(), "name");
        if (d.maxTokens() != null && d.maxTokens() < 1) {
            throw new Rejected("maxTokens must be at least 1");
        }
        if (d.contextWindowTokens() != null && d.contextWindowTokens() < 1) {
            throw new Rejected("contextWindowTokens must be at least 1");
        }
        // 출력이 창을 다 먹으면 입력이 들어갈 자리가 없다 — 제공자가 모든 요청을 거절한다
        if (d.maxTokens() != null && d.contextWindowTokens() != null && d.maxTokens() >= d.contextWindowTokens()) {
            throw new Rejected("maxTokens (" + d.maxTokens() + ") must be below contextWindowTokens ("
                    + d.contextWindowTokens() + ") — the input needs room in the window");
        }
        return new ModelDraft(d.providerId(), name, modelName, d.maxTokens(), d.contextWindowTokens(),
                validate(d.callSettings()));
    }

    private static ModelCallSettings validate(ModelCallSettings c) {
        if (c == null) {
            return ModelCallSettings.NONE;
        }
        if (c.temperature() != null && (!(c.temperature() >= 0) || c.temperature() > 2)) {
            throw new Rejected("temperature must be between 0 and 2");
        }
        if (c.topP() != null && (!(c.topP() > 0) || c.topP() > 1)) {
            throw new Rejected("topP must be above 0 and at most 1");
        }
        if (c.topK() != null && c.topK() < 1) {
            throw new Rejected("topK must be at least 1");
        }
        // 음수는 gemini 의 동적 예산(-1) 자리다 — 칸은 -1 까지 받는다
        if (c.thinkingBudget() != null && c.thinkingBudget() < -1) {
            throw new Rejected("thinkingBudget must be -1, 0 or more");
        }
        return new ModelCallSettings(c.temperature(), c.topP(), c.topK(), c.thinkingBudget(),
                oneOf(c.verbosity(), "verbosity", VERBOSITIES), oneOf(c.effort(), "effort", EFFORTS), c.streaming());
    }

    /** 비면 null, 아니면 소문자로 고른 값 — 집합 밖이면 거절한다. */
    private static String oneOf(String value, String field, List<String> allowed) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.strip().toLowerCase(Locale.ROOT);
        if (!allowed.contains(v)) {
            throw new Rejected(field + " must be one of " + String.join(", ", allowed));
        }
        return v;
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new Rejected(field + " is required");
        }
        String v = value.strip();
        if (v.length() > MAX_NAME) {
            throw new Rejected(field + " is longer than " + MAX_NAME + " characters");
        }
        return v;
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(Clock.systemUTC());
    }
}
