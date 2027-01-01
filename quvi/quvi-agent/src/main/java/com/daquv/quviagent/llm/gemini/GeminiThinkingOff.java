package com.daquv.quviagent.llm.gemini;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.common.ContextOverflowException;
import com.daquv.quviagent.llm.common.LlmHttpException;
import com.daquv.quviagent.llm.config.EffortLevel;
import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * 생각 끄기를 gemini 에 어떻게 싣나 — 끌 수 없는 모델에는 가장 낮은 단계로 싣는다. 이름으로 첫 값을 고르고, 그 값이 400 으로
 * 거절되면 {@link #FALLBACK} 으로 한 번 다시 보내 통한 값을 모델마다 기억한다.
 */
@Slf4j
final class GeminiThinkingOff {

    /** gemini 3 이상이 모두 받는 가장 낮은 단계(2026-12-01 실측, 3.x·4 계열 10종). */
    static final String FALLBACK = "LOW";

    private static final Pattern GENERATION = Pattern.compile("(?:^|/)gemini-(\\d+)");

    // static 인 이유: provider client 는 호출마다 만들어지는데, 배운 값은 같은 모델의 다음 호출이 읽어야 한다(key = modelKey)
    private static final Map<String, String> LEARNED = new ConcurrentHashMap<>();

    private GeminiThinkingOff() {
    }

    /** 끄기 대신 실을 단계 — null 이면 thinkingBudget 0 으로 끈다. */
    static String levelFor(LlmConfig config) {
        String learned = LEARNED.get(config.modelKey());
        return learned != null ? learned : lowestLevel(config.getModelName());
    }

    /**
     * 이름으로 고른 첫 값 — 세대를 모르거나 끌 수 있는 세대(2 이하)면 null.
     * trap: 세대마다 거절하는 쪽이 다르다 — 3.x flash 는 MINIMAL 을 받지만 3.5-flash-lite 는 budget 0 을, pro 와 4 이상은
     * MINIMAL 을 400 으로 거절한다. 여기서 틀려도 {@link #retryOnRefusal} 이 한 번 고쳐 보내고 기억한다.
     */
    static String lowestLevel(String modelName) {
        Integer major = generation(modelName);
        if (major == null || major < 3) {
            return null;
        }
        return major == 3 && !modelName.toLowerCase(Locale.ROOT).contains("-pro") ? "MINIMAL" : FALLBACK;
    }

    /** 이름의 {@code gemini-<숫자>} — 이름이 세대를 말하지 않으면 null. */
    static Integer generation(String modelName) {
        if (modelName == null) {
            return null;
        }
        Matcher m = GENERATION.matcher(modelName.toLowerCase(Locale.ROOT));
        return m.find() ? Integer.parseInt(m.group(1)) : null;
    }

    /** 이 요청이 생각 끄기를 싣는가 — {@link GeminiThinkingConfig} 가 끄기로 읽는 조합과 같다. */
    static boolean asksOff(LlmConfig config) {
        EffortLevel effort = EffortLevel.fromString(config.getEffortLevel());
        return (effort == null || effort.toGeminiThinkingLevel() == null) && config.getThinkingBudget() == 0;
    }

    /**
     * 끄기를 실은 요청이 400 이면 {@link #FALLBACK} 으로 한 번 다시 보낸다. 통하면 그 모델에 기억하고, 또 실패하면 잊고 그 실패를 낸다.
     * trap: 거절 문구로 가르지 않는다 — 3.5-flash-lite 의 budget 0 거절은 "invalid argument" 뿐이라 원인이 문구에 없다.
     * 그래서 다른 이유의 400 도 한 번 더 보내지만, 그 실패는 기억되지 않으므로 값이 틀어지지는 않는다.
     * stream 도 안전하다: 400 은 첫 조각 전에 온다.
     */
    static <T> CompletableFuture<T> retryOnRefusal(LlmConfig config, Supplier<CompletableFuture<T>> call) {
        if (!asksOff(config) || FALLBACK.equals(levelFor(config))) {
            return call.get();
        }
        String key = config.modelKey();
        String first = levelFor(config);
        return call.get()
                .handle((result, failure) -> {
                    if (failure == null) {
                        return CompletableFuture.completedFuture(result);
                    }
                    if (!refused(failure)) {
                        return CompletableFuture.<T>failedFuture(failure);
                    }
                    log.warn("Gemini refused thinking off as {} - model: {}, retrying with {}",
                            first != null ? first : "thinkingBudget 0", config.getModelName(), FALLBACK);
                    LEARNED.put(key, FALLBACK);
                    return call.get().whenComplete((r, retryFailure) -> {
                        if (retryFailure != null) {
                            LEARNED.remove(key, FALLBACK);
                        }
                    });
                })
                .thenCompose(Function.identity());
    }

    private static boolean refused(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof ContextOverflowException) {
                return false;
            }
            if (t instanceof LlmHttpException http) {
                return http.getStatusCode() == 400;
            }
        }
        return false;
    }
}
