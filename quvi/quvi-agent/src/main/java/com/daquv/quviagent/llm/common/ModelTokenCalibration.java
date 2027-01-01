package com.daquv.quviagent.llm.common;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.egress.EndpointCandidates;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;

/**
 * 모델별 글자/토큰 비율(실측)과 context window. key 는 {@code modelType|urlSpec|modelName}.
 *
 * <p>평소에는 provider 가 돌려주는 {@code usage.inputTokens} 로 비율을 배워 입력을 근사하고, 창 경계에 걸린
 * 요청만 provider 의 토큰 세기 API 로 정확히 센다. 모델마다 tokenizer 가 달라 고정 비율은 어느 모델에선
 * 넘치고 어느 모델에선 남는다.
 *
 * <p>운영 경로는 {@link #shared()} 하나를 쓴다: {@code LlmClient} 는 bean 이 아니라 호출 측마다 조립되는데, 배운
 * 비율은 조립을 넘어 남아야 한다. 영속은 {@code TokenCalibrationStore} 가 {@link #export()}·{@link #absorb(Map)} 로
 * 한다 — 재기동 직후 기본 비율로 돌아가면 한글이 많은 프롬프트가 그 사이에 넘친다.
 */
@Slf4j
public final class ModelTokenCalibration {

    /** 이보다 짧은 요청은 chat template 오버헤드가 비율을 흔들어 배우지 않는다. */
    static final int MIN_SAMPLE_CHARS = 400;
    /** 새 관측의 가중치. 프롬프트 구성(한글/스키마/JSON)이 호출마다 달라 한 번에 갈아타지 않는다. */
    static final double EMA_ALPHA = 0.3;
    /** 아직 못 배운 모델의 비율. 한글은 1~2자/토큰이라 영문 기준(~4)으로 두면 첫 호출이 넘친다. */
    static final double UNCALIBRATED_CHARS_PER_TOKEN = 2.0;
    /** 배운 비율도 평균이라 이번 요청은 더 빽빽할 수 있다 — 근사 입력에 얹는 여유. */
    static final double ESTIMATE_MARGIN = 1.1;
    /** 정확히 센 값에도 얹는다 — 세기 API 와 실제 호출이 template 몇 토큰씩 다를 수 있다. */
    static final double EXACT_MARGIN = 1.02;
    /** 근사 입력 + 설정 출력(설정 출력만으로 넘으면 입력만)이 창의 이 비율을 넘으면 경계로 보고 정확히 센다. */
    static final double BOUNDARY_RATIO = 0.9;
    /** 줄여도 이 밑으로는 내리지 않는다 — 그보다 작으면 답이 잘려 넘치는 것과 다를 바 없다. */
    static final int MIN_OUTPUT_TOKENS = 1024;
    /** 세기 API 가 "없다"가 아닌 이유로 실패했을 때 근사로만 가는 동안. 그 뒤 경계 요청이 다시 묻는다. */
    static final Duration COUNT_RETRY_BACKOFF = Duration.ofMinutes(1);

    /** 출력 상한을 정하는 데 provider 에게 물을 것들. {@code LlmClient} 가 구현한다. */
    public interface Probe {
        boolean supportsWindowFetch();

        /** 실패는 empty. 결과는 {@link ProviderWindowCache} 가 담아 두므로 매 호출 부르지 않는다. */
        Optional<Integer> fetchWindow();

        boolean supportsTokenCount();

        /**
         * 실패는 throw. {@link UnsupportedOperationException} 이나 404·405 면 그 모델은 다음부터 근사로만 가고,
         * 그 밖의 실패는 {@link ModelTokenCalibration#COUNT_RETRY_BACKOFF} 동안만 근사로 간다.
         * RF schema 는 세지 않는다 — 세기 API 들이 그 칸(출력 설정)을 받지 않아 빼고 묻는다. 그 몫은 부르는 쪽이 더한다.
         */
        int countInputTokens(LlmRequest request);
    }

    /**
     * 화면이 읽는 한 줄. 숫자가 없으면 null 이다(아직 그 일이 일어나지 않았다). {@code endpoint} 는 host·path 만이다 —
     * 같은 이름의 모델이 Endpoint 마다 따로 배우므로 행을 가르는 칸이고, userinfo·query 에 실린 키는 화면에 가지 않는다.
     * {@code inUse} 는 화면이 짚어 준 설정이 부르는 줄이다 — 짚지 않았으면 모두 false.
     */
    public record Row(String modelType, String modelName, String endpoint,
                      Integer providerWindow, Integer customWindow,
                      Double charsPerToken, long samples, Double avgEstimateErrorPct,
                      Integer lastEstimate, Integer lastActual,
                      String exactCount, long exactCounts, Integer lastExact,
                      long caps, Integer lastCapFrom, Integer lastCapTo,
                      String updatedAt, boolean inUse) {}

    /** 영속 한 줄. 모르는 칸은 무시하고 읽는다 — 칸을 더하거나 빼도 옛 행·옛 바이너리가 깨지지 않는다. */
    public record Stored(String modelType, String modelName, Integer providerWindow, Integer customWindow,
                         Double charsPerToken, long samples, Double errorEma,
                         Integer lastEstimate, Integer lastActual,
                         Boolean countAvailable, String countUnavailableReason, long exactCounts, Integer lastExact,
                         long caps, Integer lastCapFrom, Integer lastCapTo, String updatedAt) {}

    private static final class Profile {
        final String modelType;
        final String modelName;
        Integer providerWindow;
        Integer customWindow;
        Double charsPerToken;
        long samples;
        Double errorEma;
        Integer lastEstimate;
        Integer lastActual;
        /** null = 아직 안 물어봄, true = 된다, false = 안 된다(reason) */
        Boolean countAvailable;
        String countUnavailableReason;
        long exactCounts;
        Integer lastExact;
        long caps;
        Integer lastCapFrom;
        Integer lastCapTo;
        Instant updatedAt;
        /** 이 시각까지는 세기 API 를 묻지 않는다. 영속하지 않는다 — 일시 실패가 재기동·다른 instance 로 번지면 안 된다. */
        Instant countRetryAt;

        Profile(LlmConfig config) {
            this(config.getModelType(), config.getModelName());
        }

        Profile(String modelType, String modelName) {
            this.modelType = modelType;
            this.modelName = modelName;
        }

        Stored toStored() {
            return new Stored(modelType, modelName, providerWindow, customWindow, charsPerToken, samples, errorEma,
                    lastEstimate, lastActual, countAvailable, countUnavailableReason, exactCounts, lastExact,
                    caps, lastCapFrom, lastCapTo, updatedAt != null ? updatedAt.toString() : null);
        }

        static Profile of(Stored s) {
            Profile p = new Profile(s.modelType(), s.modelName());
            p.providerWindow = s.providerWindow();
            p.customWindow = s.customWindow();
            p.charsPerToken = s.charsPerToken();
            p.samples = s.samples();
            p.errorEma = s.errorEma();
            p.lastEstimate = s.lastEstimate();
            p.lastActual = s.lastActual();
            p.countAvailable = s.countAvailable();
            p.countUnavailableReason = s.countUnavailableReason();
            p.exactCounts = s.exactCounts();
            p.lastExact = s.lastExact();
            p.caps = s.caps();
            p.lastCapFrom = s.lastCapFrom();
            p.lastCapTo = s.lastCapTo();
            p.updatedAt = parseInstant(s.updatedAt());
            return p;
        }
    }

    private static final ModelTokenCalibration SHARED = new ModelTokenCalibration();

    private final Map<String, Profile> profiles = new ConcurrentHashMap<>();
    /** 마지막 영속 이후 배운 것이 있는가. 창·화면용 칸만 바뀐 것은 세지 않는다 — 다시 조회하면 나온다. */
    private final AtomicBoolean dirty = new AtomicBoolean();

    /** 운영 경로는 {@link #shared()} 만 쓴다 — 따로 만든 instance 는 배운 비율이 질의 경로와 갈린다(테스트용). */
    public ModelTokenCalibration() {}

    public static ModelTokenCalibration shared() {
        return SHARED;
    }

    /**
     * 실측 한 건을 반영한다. 이미지가 섞인 요청은 이미지 토큰이 비율을 왜곡해 넘기지 않는다.
     * 추정 오차는 반영 <b>전</b> 비율로 잰다 — 반영 후 비율로 재면 언제나 0 에 가깝다.
     */
    public void observe(LlmConfig config, LlmRequest request, Integer inputTokens) {
        if (config == null || request == null || inputTokens == null || inputTokens <= 0 || hasImages(request)) {
            return;
        }
        // 미측정 provider 는 schema 글자에 토큰이 붙는지 몰라, 어느 쪽으로 세든 같은 모델의 RF 없는 호출이 쓰는 비율이 흔들린다
        if (request.hasResponseFormat() && schemaCounted(config) == null) {
            return;
        }
        int chars = requestChars(config, request);
        if (chars < MIN_SAMPLE_CHARS) {
            return;
        }
        double observed = (double) chars / inputTokens;
        // 0.5 미만·10 초과는 usage 가 이 요청의 것이 아닌 경우(게이트웨이 합산 등)라 버린다
        if (observed < 0.5 || observed > 10) {
            return;
        }
        Profile p = profile(config);
        synchronized (p) {
            double before = p.charsPerToken != null ? p.charsPerToken : UNCALIBRATED_CHARS_PER_TOKEN;
            int estimate = (int) Math.ceil(chars / before);
            double errorPct = 100.0 * Math.abs(estimate - inputTokens) / inputTokens;
            p.errorEma = p.errorEma == null ? errorPct : p.errorEma * (1 - EMA_ALPHA) + errorPct * EMA_ALPHA;
            p.charsPerToken = p.charsPerToken == null ? observed
                    : p.charsPerToken * (1 - EMA_ALPHA) + observed * EMA_ALPHA;
            p.samples++;
            p.lastEstimate = estimate;
            p.lastActual = inputTokens;
            p.updatedAt = Instant.now();
        }
        dirty.set(true);
    }

    public OptionalDouble charsPerToken(LlmConfig config) {
        String key = config == null ? null : config.modelKey();
        Profile p = key == null ? null : profiles.get(key);
        if (p == null) {
            return OptionalDouble.empty();
        }
        synchronized (p) {
            return p.charsPerToken == null ? OptionalDouble.empty() : OptionalDouble.of(p.charsPerToken);
        }
    }

    /** provider 쪽이 바뀌었을 때(vLLM 재기동 등) — {@code /llm} 새로고침이 부른다. 세기 API 를 다시 묻는다. */
    public void forgetTokenCount(LlmConfig config) {
        if (config == null) {
            return;
        }
        Profile p = profiles.get(config.modelKey());
        if (p != null) {
            synchronized (p) {
                p.countAvailable = null;
                p.countUnavailableReason = null;
                p.countRetryAt = null;
                // 저장본의 false 가 다음 기동·다른 instance 의 absorb 에서 이기지 않게 이 초기화를 영속한다
                p.updatedAt = Instant.now();
            }
            dirty.set(true);
        }
    }

    /**
     * 창에 맞춰 이 요청의 출력 상한을 다시 쓴다 — 같은 request 가 재시도로 다시 오므로 매 호출 덮어쓴다.
     *
     * <p>입력은 근사로 먼저 재고, 근사 입력 + 설정 출력이 창의 {@link #BOUNDARY_RATIO} 를 넘을 때만 provider 에게
     * 정확히 센다. 설정 출력만으로 그 비율을 넘으면 출력을 빼고 근사 입력만 견준다. 세기 API 가 없거나 실패하면 근사로 간다.
     *
     * @return 줄였으면 그 값, 설정값 그대로면 null
     */
    public Integer capOutput(LlmConfig config, LlmRequest request, Probe probe) {
        // 비운 모델은 싣는 출력 상한이 없어 줄일 것도, 창을 물을 까닭도 없다(Claude 만 채워 보내는 값이 있다)
        Integer sent = config.requestMaxTokens();
        if (sent == null) {
            request.setMaxTokens(null);
            return null;
        }
        Integer window = window(config, probe).orElse(null);
        int configured = sent;
        if (window == null || window <= 0 || configured <= 0) {
            request.setMaxTokens(null);
            return null;
        }
        int chars = requestChars(config, request);
        int input = estimatedInput(chars, charsPerToken(config));
        // 설정 출력만으로 이미 경계를 넘는 모델(창이 작은 로컬 모델)은 입력이 얼마든 줄어드니, 입력이 경계에 닿을 때만 센다
        int outputShare = configured < window * BOUNDARY_RATIO ? configured : 0;
        if (input + outputShare > window * BOUNDARY_RATIO) {
            Integer exact = countExactly(config, request, probe);
            if (exact != null) {
                input = (int) Math.ceil(exact * EXACT_MARGIN) + schemaShare(config, request);
            }
        }
        Integer capped = clampedMaxTokens(configured, window, input, config.getThinkingBudget());
        request.setMaxTokens(capped);
        if (capped != null) {
            Profile p = profile(config);
            synchronized (p) {
                p.caps++;
                p.lastCapFrom = configured;
                p.lastCapTo = capped;
                p.updatedAt = Instant.now();
            }
            dirty.set(true);
        }
        return capped;
    }

    /** 화면용. 이 instance 가 이번 기동 이후 본 모델만 있다. */
    public List<Row> snapshot() {
        return snapshot(null);
    }

    /** {@code inUse} 설정이 부르는 줄(키가 같은 하나)에 표시를 단다. null 이면 어느 줄에도 달지 않는다. */
    public List<Row> snapshot(LlmConfig inUse) {
        String inUseKey = inUse == null ? null : inUse.modelKey();
        return profiles.entrySet().stream()
                .map(e -> row(e.getKey(), e.getValue(), e.getKey().equals(inUseKey)))
                .sorted(Comparator.comparing(Row::modelType, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Row::modelName, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Row::endpoint, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    /** 영속할 전량. key 는 {@code modelType|urlSpec|modelName}. */
    public Map<String, Stored> export() {
        Map<String, Stored> out = new LinkedHashMap<>();
        profiles.forEach((k, p) -> {
            synchronized (p) {
                out.put(k, p.toStored());
            }
        });
        return out;
    }

    /**
     * 저장본을 들인다 — 모델마다 더 나중에 바뀐 쪽이 이긴다. 다른 instance 가 배운 것을 받는 자리이기도 하다.
     * 같은 모델을 두 instance 가 동시에 배우면 늦게 쓴 쪽의 표본만 남는다(합치지 않는다).
     */
    public void absorb(Map<String, Stored> stored) {
        if (stored == null) {
            return;
        }
        stored.forEach((k, s) -> {
            if (k == null || s == null) {
                return;
            }
            Profile incoming = Profile.of(s);
            profiles.merge(k, incoming, (mine, theirs) -> {
                synchronized (mine) {
                    boolean theirsNewer = theirs.updatedAt != null
                            && (mine.updatedAt == null || theirs.updatedAt.isAfter(mine.updatedAt));
                    return theirsNewer ? theirs : mine;
                }
            });
        });
    }

    /** 마지막 호출 이후 배운 것이 있었는지 — 읽으면서 지운다. */
    public boolean takeDirty() {
        return dirty.getAndSet(false);
    }

    /**
     * 운영자 입력값이 있으면 그 값이고, 없을 때만 provider 조회값이다 — 조회값이 게이트웨이의 더 좁은 한도를
     * 모르는 경우는 운영자가 입력값으로 바로잡는다.
     */
    Optional<Integer> window(LlmConfig config, Probe probe) {
        Optional<Integer> fetched = probe.supportsWindowFetch()
                ? ProviderWindowCache.shared().get(config, probe::fetchWindow)
                : Optional.empty();
        Integer custom = config.getContextWindowTokens() != null && config.getContextWindowTokens() > 0
                ? config.getContextWindowTokens() : null;
        Profile p = profile(config);
        synchronized (p) {
            p.providerWindow = fetched.orElse(null);
            p.customWindow = custom;
        }
        return custom != null ? Optional.of(custom) : fetched;
    }

    /**
     * 이 요청에 실을 출력 상한. 줄일 필요가 없으면 null(설정값 그대로).
     *
     * <p>올리지는 않는다. 창 − 입력이 바닥값보다 작으면 바닥값을 싣는다 — 그래도 넘치면 provider 의
     * overflow 가 압축·재시도 경로로 간다.
     */
    static Integer clampedMaxTokens(int configured, Integer window, int inputTokens, int thinkingBudget) {
        if (window == null || window <= 0 || configured <= 0) {
            return null;
        }
        int room = window - inputTokens;
        if (configured <= room) {
            return null;
        }
        // Claude manual thinking 은 max_tokens > budget_tokens 여야 한다
        int floor = MIN_OUTPUT_TOKENS + Math.max(0, thinkingBudget);
        int clamped = Math.max(floor, room);
        return clamped < configured ? clamped : null;
    }

    // 정확히 센 값에는 schema 가 빠져 있다 — 세는 provider·미측정 provider 면 근사와 같은 기준으로 그 몫을 얹는다
    private int schemaShare(LlmConfig config, LlmRequest request) {
        if (!request.hasResponseFormat() || Boolean.FALSE.equals(schemaCounted(config))) {
            return 0;
        }
        return estimatedInput(request.getResponseFormat().getSchema().toString().length(), charsPerToken(config));
    }

    static int estimatedInput(int chars, OptionalDouble charsPerToken) {
        double cpt = charsPerToken.orElse(UNCALIBRATED_CHARS_PER_TOKEN);
        return (int) Math.ceil(chars / cpt * ESTIMATE_MARGIN);
    }

    /**
     * 세기 API 가 없다고 답한 모델은 다시 묻지 않고, 그 밖의 이유로 실패한 모델은 잠시 묻지 않는다 — 경계 요청마다
     * 실패 왕복을 물지 않으려고. 일시 실패(timeout·429·5xx·연결 끊김)로 영구히 끄면 근사가 넘치기 쉬운 경계 요청이
     * 모든 instance 에서 계속 근사로 간다.
     */
    private Integer countExactly(LlmConfig config, LlmRequest request, Probe probe) {
        Profile p = profile(config);
        synchronized (p) {
            if (Boolean.FALSE.equals(p.countAvailable)
                    || (p.countRetryAt != null && Instant.now().isBefore(p.countRetryAt))) {
                return null;
            }
        }
        if (!probe.supportsTokenCount()) {
            synchronized (p) {
                p.countAvailable = false;
                p.countUnavailableReason = "not offered by provider";
            }
            return null;
        }
        try {
            int exact = probe.countInputTokens(request);
            synchronized (p) {
                p.countAvailable = true;
                p.countRetryAt = null;
                p.exactCounts++;
                p.lastExact = exact;
                p.updatedAt = Instant.now();
            }
            dirty.set(true);
            return exact;
        } catch (RuntimeException e) {
            if (!isNotOffered(e)) {
                log.info("토큰 세기 API 실패, {}초 동안 근사로 간다 (model={}): {}",
                        COUNT_RETRY_BACKOFF.toSeconds(), config.getModelName(), e.toString());
                synchronized (p) {
                    p.countRetryAt = Instant.now().plus(COUNT_RETRY_BACKOFF);
                }
                return null;
            }
            log.info("토큰 세기 API 없음, 이 모델은 근사로만 간다 (model={}): {}", config.getModelName(), e.toString());
            synchronized (p) {
                p.countAvailable = false;
                p.countUnavailableReason = shortReason(e);
                p.updatedAt = Instant.now();
            }
            dirty.set(true);
            return null;
        }
    }

    /** provider 가 세기 API 를 두지 않았다는 답인가 — 다시 물어도 같은 답이다. */
    private static boolean isNotOffered(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof UnsupportedOperationException) {
                return true;
            }
            if (t instanceof LlmHttpException http) {
                return http.getStatusCode() == 404 || http.getStatusCode() == 405;
            }
        }
        return false;
    }

    /**
     * 요청이 provider 에 실어 보내는 글자 수(이미지 제외). wire 형식의 괄호·키는 세지 않는다 —
     * 그 몫은 실측 비율에 함께 녹는다. RF schema 는 그 provider 가 세지 않는다고 실측된 때만 뺀다 —
     * 미측정 provider 는 세는 쪽으로 둬 근사가 모자라지 않게 한다.
     */
    public static int requestChars(LlmConfig config, LlmRequest request) {
        long n = len(request.getSystemPrompt());
        if (request.getMessages() != null) {
            for (LlmMessage m : request.getMessages()) {
                n += len(m.getContent()) + len(m.getThinking());
                if (m.getParts() != null) {
                    for (LlmContent part : m.getParts()) {
                        if (part instanceof TextPart t) {
                            n += len(t.getText());
                        }
                    }
                }
                if (m.getToolCalls() != null) {
                    for (ToolCall tc : m.getToolCalls()) {
                        n += len(tc.getName()) + (tc.getArguments() != null ? tc.getArguments().toString().length() : 0);
                    }
                }
            }
        }
        if (request.getTools() != null) {
            for (ToolDefinition t : request.getTools()) {
                n += len(t.getName()) + len(t.getDescription())
                        + (t.getParameters() != null ? t.getParameters().toString().length() : 0);
            }
        }
        if (request.hasResponseFormat() && !Boolean.FALSE.equals(schemaCounted(config))) {
            n += request.getResponseFormat().getSchema().toString().length();
        }
        return (int) Math.min(Integer.MAX_VALUE, n);
    }

    /**
     * 이 provider 가 RF schema 를 입력 토큰에 세는가 — 실측한 provider 만 답하고, 미측정은 null.
     * 같은 guided decoding 이라도 provider 마다 달라(vLLM 0, Gemini +71) 한쪽 결과로 다른 쪽을 짐작하지 않는다.
     */
    static Boolean schemaCounted(LlmConfig config) {
        String modelType = config.getModelType();
        // vllm 이름에는 Chat Completions 만 받는 게이트웨이·다른 자체 서버도 붙는다 — 실측한 것은 vLLM 서버뿐이라
        // 모델 목록이 vLLM 이라고 알려 준 뒤에만 세지 않는 쪽으로 둔다. 목록을 받기 전에는 미측정이다
        if ("vllm".equalsIgnoreCase(modelType)) {
            return ModelOwners.lookup(config).filter("vllm"::equalsIgnoreCase).isPresent() ? Boolean.FALSE : null;
        }
        if ("gemini".equalsIgnoreCase(modelType)) {
            return true;
        }
        return null;
    }

    private static Row row(String key, Profile p, boolean inUse) {
        synchronized (p) {
            String exactCount = p.countAvailable == null ? "untested"
                    : p.countAvailable ? "available"
                    : "unavailable: " + p.countUnavailableReason;
            return new Row(p.modelType, p.modelName, endpointLabel(urlSpecOf(key, p)), p.providerWindow, p.customWindow,
                    p.charsPerToken, p.samples, p.errorEma, p.lastEstimate, p.lastActual,
                    exactCount, p.exactCounts, p.lastExact, p.caps, p.lastCapFrom, p.lastCapTo,
                    p.updatedAt != null ? p.updatedAt.toString() : null, inUse);
        }
    }

    // 저장본(Stored)은 주소를 싣지 않는다 — 주소는 key 에만 있으므로 key 에서 앞뒤의 modelType·modelName 을 떼어 낸다
    private static String urlSpecOf(String key, Profile p) {
        String prefix = p.modelType + "|";
        String suffix = "|" + p.modelName;
        if (key == null || key.length() < prefix.length() + suffix.length()
                || !key.startsWith(prefix) || !key.endsWith(suffix)) {
            return null;
        }
        return key.substring(prefix.length(), key.length() - suffix.length());
    }

    /** 후보마다 host·path 만 남겨 쉼표로 잇는다. 주소가 없으면 null. */
    static String endpointLabel(String urlSpec) {
        List<String> labels = new ArrayList<>();
        for (String candidate : EndpointCandidates.parse(urlSpec)) {
            labels.add(hostAndPath(candidate));
        }
        return labels.isEmpty() ? null : String.join(", ", labels);
    }

    // 운영자가 키를 query(?key=)나 userinfo 에 싣는 배포가 있다 — 그 둘과 scheme 은 화면에 보내지 않는다
    private static String hostAndPath(String url) {
        try {
            URI uri = URI.create(url);
            if (uri.getHost() != null) {
                String path = uri.getRawPath() != null ? uri.getRawPath() : "";
                return uri.getHost() + (uri.getPort() >= 0 ? ":" + uri.getPort() : "") + path;
            }
        } catch (IllegalArgumentException e) {
            // 주소로 읽히지 않는 값은 아래에서 글자로 자른다
        }
        String s = url.replaceFirst("[?#].*$", "").replaceFirst("^[A-Za-z][A-Za-z0-9+.-]*://", "");
        int at = s.lastIndexOf('@');
        return at >= 0 ? s.substring(at + 1) : s;
    }

    private Profile profile(LlmConfig config) {
        return profiles.computeIfAbsent(config.modelKey(), k -> new Profile(config));
    }

    // 화면에 그대로 가므로 길이를 자르고, 응답 본문이 딸려 오지 않게 첫 줄만 쓴다. Gemini 는 key 를 query 로 싣는다
    private static String shortReason(RuntimeException e) {
        String m = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        m = LlmFailures.redactKeys(m.lines().findFirst().orElse(m));
        return m.length() > 120 ? m.substring(0, 120) + "…" : m;
    }

    private static Instant parseInstant(String s) {
        try {
            return s == null ? null : Instant.parse(s);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static boolean hasImages(LlmRequest request) {
        if (request.getMessages() == null) {
            return false;
        }
        for (LlmMessage m : request.getMessages()) {
            if (m.getParts() != null && m.getParts().stream().anyMatch(part -> !(part instanceof TextPart))) {
                return true;
            }
        }
        return false;
    }

    private static int len(String s) {
        return s == null ? 0 : s.length();
    }
}
