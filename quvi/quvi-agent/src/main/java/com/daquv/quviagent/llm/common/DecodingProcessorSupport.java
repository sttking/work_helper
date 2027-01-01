package com.daquv.quviagent.llm.common;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * 모델 서버가 decoding processor 를 돌리는지 — 프로세스 전역. key 는 {@code modelType|urlSpec|modelName}.
 *
 * <p>설정으로 받지 않고 모델 서버에 물어 정한다: {@code vllm} 이라는 이름이 vLLM 을 뜻하지 않고, 사이에 gateway 가 낄 수 있으며,
 * processor 를 알려 주는 목록 API 도 없다. processor 만 돌려줄 수 있는 표식을 달라는 작은 요청을 보내, 그 표식이 실제 경로
 * (gateway 포함)를 지나 돌아와야만 돈다고 기록한다.
 *
 * <p>static 인 이유는 {@link ImageInputSupport} 와 같다 — {@code LlmClient} 는 bean 이 아니라 호출 측마다 조립된다.
 * 영속하지 않는다: 재기동 뒤 처음 규칙을 실을 때나 화면이 열릴 때 다시 묻는다.
 */
@Slf4j
public final class DecodingProcessorSupport {

    public enum Verdict {
        RUNS, ABSENT,
        /** processor 에 대해 아무것도 말하지 않는 실패(timeout·5xx·인증·rate limit) — 기록하지 않고 쉰 뒤 다시 묻는다. */
        UNKNOWN
    }

    /** processor 가 확인 답의 표식 뒤에 밝힌 hidden state 읽기({@code hidden=}). */
    public enum HiddenStates {
        READS,
        /** 밝히지 않았다 — 그 값을 싣기 전의 processor 다. 읽는 것으로 본다(그 전과 같다). */
        UNREPORTED,
        /** capture 디렉토리가 마운트되지 않았다 — 0.4.0 전 processor 는 이때 hidden state 를 읽지 않았다. */
        NO_CAPTURE_DIR,
        /** processor 가 읽을 줄 모르는 model runner 다(그 vLLM 이 processor 보다 새것). */
        RUNNER_UNSUPPORTED,
        /** batch-sharded sampling — TP rank 마다 제 행만 sample 해 hidden state 를 요청에 맞출 수 없다. */
        SHARDED_SAMPLING,
        /** 이 quvi-data 가 모르는 값을 밝혔다 — 읽는다는 말({@code yes})이 아니니 읽지 못하는 것으로 본다. */
        UNREADABLE;

        public boolean readable() {
            return this == READS || this == UNREPORTED;
        }
    }

    /** processor 가 읽는 {@code vllm_xargs} 의 이름 — 규칙도 확인도 이 이름 하나로 간다. */
    public static final String XARGS_KEY = "quvi_value_penalty";

    /** 한 요청에 hidden state 를 읽는 위치의 상한 — processor(quvllm-plugin)의 {@code payload.MAX_POSITIONS} 와 같다. 넘으면 processor 가 요청을 거절한다. */
    public static final int MAX_POSITIONS = 8192;

    // processor(quvllm-plugin)가 이 값을 받으면 출력을 이 표식으로 시작하게 만든다 — 둘 중 하나를 바꾸면 늘 '없음' 으로 읽힌다
    static final String PROBE_VALUE = "{\"probe\":true}";
    static final String MARKER = "quvllm/1";

    // 표식과 그 뒤 값(`quvllm/1 plugin=0.4.0 hidden=yes capture=yes`)이 잘리지 않을 만큼 — 값을 싣기 전 processor 는 표식 뒤를
    // 모델이 마저 쓴다
    private static final int PROBE_MAX_TOKENS = 48;

    // 규칙을 실으려는 호출이 확인을 기다리는 상한 — 넘으면 이번 호출은 규칙 없이 나가고 확인은 뒤에서 마저 끝난다
    static final Duration CALL_WAIT = Duration.ofSeconds(10);

    private static final CapabilityCache CACHE = new CapabilityCache("모델 서버 decoding processor", "RUNS", "ABSENT");

    // RUNS 로 답한 확인이 밝힌 값 — CACHE 와 같은 key, 같은 수명
    private static final Map<String, HiddenStates> HIDDEN = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> CAPTURES = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> LINKING = new ConcurrentHashMap<>();
    private static final Map<String, String> PLUGINS = new ConcurrentHashMap<>();  // 밝히지 않았으면 ""

    private DecodingProcessorSupport() {
    }

    /**
     * text completions 요청 본문 — chat template 과 reasoning parser 를 거치지 않아 표식이 그대로 돌아온다. 호출 측이 값을 더
     * 얹을 수 있게 고칠 수 있는 map 을 준다.
     */
    public static Map<String, Object> probeBody(String model) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("prompt", "ping");
        body.put("max_tokens", PROBE_MAX_TOKENS);
        body.put("temperature", 0);
        body.put("vllm_xargs", Map.of(XARGS_KEY, PROBE_VALUE));
        return body;
    }

    /** 확인 요청이 2xx 로 돌려준 {@code choices[0].text} 의 판정. 글이 없으면(null) 아무것도 말하지 않은 것이다. */
    public static Verdict verdictOfText(String text) {
        if (text == null) {
            return Verdict.UNKNOWN;
        }
        return text.startsWith(MARKER) ? Verdict.RUNS : Verdict.ABSENT;
    }

    /** 확인 요청의 글을 판정하고, processor 가 돈다면 표식 뒤에 밝힌 hidden state 읽기를 이 모델 서버의 것으로 남긴다. */
    public static Verdict recordReply(LlmConfig config, String text) {
        Verdict verdict = verdictOfText(text);
        if (verdict == Verdict.RUNS) {
            HIDDEN.put(config.modelKey(), hiddenStatesOf(text));
            CAPTURES.put(config.modelKey(), capturesOf(text));
            LINKING.put(config.modelKey(), scoresLinkingOf(text));
            String plugin = pluginVersionOf(text);
            PLUGINS.put(config.modelKey(), plugin == null ? "" : plugin);
        }
        return verdict;
    }

    public static HiddenStates hiddenStatesOf(String text) {
        String hidden = field(text, "hidden");
        if (hidden == null) {
            return HiddenStates.UNREPORTED;
        }
        return switch (hidden) {
            case "yes" -> HiddenStates.READS;
            case "nodir" -> HiddenStates.NO_CAPTURE_DIR;
            // v2: 첫 릴리스 전 main 빌드가 V2 runner 에서 보내던 값
            case "runner", "v2" -> HiddenStates.RUNNER_UNSUPPORTED;
            case "sharded" -> HiddenStates.SHARDED_SAMPLING;
            default -> HiddenStates.UNREADABLE;
        };
    }

    /**
     * 이 모델 서버에 Training Run 의 capture 를 남길 수 있는가({@code capture=}). 밝히지 않은 processor(0.4.0 전)는 capture 디렉토리가
     * 있어야 hidden state 를 읽었으므로 {@code hidden=} 이 읽는다고 하면 남길 수 있다.
     */
    public static boolean capturesOf(String text) {
        String capture = field(text, "capture");
        return capture != null ? capture.equals("yes") : hiddenStatesOf(text).readable();
    }

    /**
     * 이 processor 가 Linking 판정을 한 요청으로 채점하는가. {@code capture=} 를 밝히기 시작한 processor(0.4.0)부터 하고, 그 전
     * processor 는 capture id 없는 위치 목록을 거절한다(HTTP 400).
     */
    public static boolean scoresLinkingOf(String text) {
        return field(text, "capture") != null;
    }

    /** 표식 뒤에 processor 가 밝힌 자기 버전. 밝히지 않았으면 null. */
    public static String pluginVersionOf(String text) {
        return field(text, "plugin");
    }

    // 표식 바로 뒤 공백으로 나뉜 key=value 들 — 값을 싣기 전 processor 의 표식 뒤는 모델이 쓴 아무 글이다
    private static String field(String text, String key) {
        if (text == null || !text.startsWith(MARKER + " ")) {
            return null;
        }
        for (String part : text.substring(MARKER.length()).trim().split("\\s+")) {
            if (part.startsWith(key + "=")) {
                return part.substring(key.length() + 1);
            }
        }
        return null;
    }

    /** 마지막 확인이 밝힌 processor 버전. 확인한 적이 없으면 null, 밝히지 않았으면(0.2.0 전) 빈 글. */
    public static String pluginVersion(LlmConfig config) {
        return config == null ? null : PLUGINS.get(config.modelKey());
    }

    /** 마지막 확인이 밝힌 hidden state 읽기. 확인한 적이 없거나 밝히지 않았으면 {@code UNREPORTED}. */
    public static HiddenStates hiddenStates(LlmConfig config) {
        return config == null ? HiddenStates.UNREPORTED
                : HIDDEN.getOrDefault(config.modelKey(), HiddenStates.UNREPORTED);
    }

    /** 마지막 확인이 밝힌 capture 남기기. 확인한 적이 없으면 남길 수 있다고 본다(hidden state 읽기와 같다). */
    public static boolean captures(LlmConfig config) {
        return config == null || CAPTURES.getOrDefault(config.modelKey(), true);
    }

    /** 마지막 확인이 밝힌 Linking 채점. 확인한 적이 없으면 채점한다고 본다(hidden state 읽기와 같다). */
    public static boolean scoresLinking(LlmConfig config) {
        return config == null || LINKING.getOrDefault(config.modelKey(), true);
    }

    /** 확인 요청의 실패를 판정으로 옮긴다. */
    public static Verdict verdictOf(Throwable failure) {
        return verdict(CapabilityCache.answerOf(failure, cause -> null));
    }

    /**
     * 규칙을 실으려는 호출의 읽기. 아는 답이 있으면 그 답, 쉬는 중이면 {@code UNKNOWN}, 아니면 확인을 걸거나 이미 도는 확인에 붙어
     * {@link #CALL_WAIT} 까지 기다린다. 답이 그 안에 오지 않으면 {@code UNKNOWN} 이다 — 모르면 싣지 않는다.
     *
     * @param probe 논블로킹 호출. 모델 서버당 동시에 하나만 부른다
     */
    public static Verdict read(LlmConfig config, Supplier<CompletableFuture<Verdict>> probe) {
        return read(config, probe, Instant.now(), CALL_WAIT);
    }

    static Verdict read(LlmConfig config, Supplier<CompletableFuture<Verdict>> probe, Instant now, Duration wait) {
        String key = config.modelKey();
        Verdict known = verdict(CACHE.recorded(key));
        if (known != Verdict.UNKNOWN) {
            return known;
        }
        if (CACHE.resting(key, now)) {
            return Verdict.UNKNOWN;
        }
        CompletableFuture<CapabilityCache.Answer> asked = CACHE.joinOrStart(key, () -> asking(probe));
        try {
            return verdict(asked.get(wait.toMillis(), TimeUnit.MILLISECONDS));
        } catch (TimeoutException e) {
            log.info("decoding processor 확인이 {}초 안에 끝나지 않아 이번 호출은 규칙 없이 보낸다 (model={})",
                    wait.toSeconds(), config.getModelName());
            return Verdict.UNKNOWN;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Verdict.UNKNOWN;
        } catch (ExecutionException e) {
            return Verdict.UNKNOWN;
        }
    }

    /**
     * 화면의 읽기 — 기다리지 않는다. 아는 답이 없으면 {@code UNKNOWN} 을 돌려주고, 쉬는 중도 도는 중도 아니면 백그라운드로 한 번
     * 물어 둔다.
     *
     * @param probe 논블로킹 호출. 부르는 즉시 돌려주고 답은 나중에 온다
     */
    public static Verdict readWithoutWaiting(LlmConfig config, Supplier<CompletableFuture<Verdict>> probe) {
        return readWithoutWaiting(config, probe, Instant.now());
    }

    static Verdict readWithoutWaiting(LlmConfig config, Supplier<CompletableFuture<Verdict>> probe, Instant now) {
        String key = config.modelKey();
        Verdict known = verdict(CACHE.recorded(key));
        if (known != Verdict.UNKNOWN) {
            return known;
        }
        if (!CACHE.resting(key, now)) {
            CACHE.joinOrStart(key, () -> asking(probe));
        }
        return Verdict.UNKNOWN;
    }

    /**
     * 지금 다시 물어 답을 심는다 — 쉬는 중이어도 묻고, 있던 답을 덮어쓴다(같은 이름으로 모델 서버를 바꿔 다시 테스트한 경우). 묻는
     * 동안 오는 블로킹 읽기는 이 확인의 답을 기다린다. 아무것도 말하지 않은 실패면 있던 답을 두고 쉼을 건다.
     *
     * @param probe 블로킹 호출
     */
    public static Verdict probeAndRecord(LlmConfig config, Supplier<Verdict> probe) {
        return verdict(CACHE.probeAndRecord(config.modelKey(), () -> answer(probe.get())));
    }

    public static void forget(LlmConfig config) {
        CACHE.forget(config.modelKey());
        HIDDEN.remove(config.modelKey());
        CAPTURES.remove(config.modelKey());
        LINKING.remove(config.modelKey());
        PLUGINS.remove(config.modelKey());
    }

    private static CompletableFuture<CapabilityCache.Answer> asking(Supplier<CompletableFuture<Verdict>> probe) {
        CompletableFuture<Verdict> asked = probe.get();
        return asked == null ? null : asked.thenApply(DecodingProcessorSupport::answer);
    }

    private static CapabilityCache.Answer answer(Verdict verdict) {
        if (verdict == null) {
            return CapabilityCache.Answer.UNKNOWN;
        }
        return switch (verdict) {
            case RUNS -> CapabilityCache.Answer.YES;
            case ABSENT -> CapabilityCache.Answer.NO;
            case UNKNOWN -> CapabilityCache.Answer.UNKNOWN;
        };
    }

    private static Verdict verdict(CapabilityCache.Answer answer) {
        if (answer == null) {
            return Verdict.UNKNOWN;
        }
        return switch (answer) {
            case YES -> Verdict.RUNS;
            case NO -> Verdict.ABSENT;
            case UNKNOWN -> Verdict.UNKNOWN;
        };
    }
}
