package com.daquv.quviagent.runtime.llm;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.function.Supplier;

import com.daquv.quviagent.llm.common.DecodingProcessorSupport;
import com.daquv.quviagent.llm.common.ModelRoots;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.vllm.VllmReasoning;

import lombok.extern.slf4j.Slf4j;

/**
 * 호출이 Decoding Rule 을 실을 수 있는가(DR-I3 #2)와 payload 의 모양을 정하는 값. 모델 이름이 말하는 tool call 형식과 processor 가 그 형식·규칙 종류를 처음 읽은 버전은 모델 서버의
 * processor 가 읽는 그대로라, 한쪽만 고치면 그쪽이 요청을 거절하거나 조용히 아무것도 하지 않는다.
 */
@Slf4j
public final class DecodingRules {

    /** 규칙 종류 — 이름은 processor 가 읽는 그대로다. */
    public enum Kind {
        VALUE_PENALTY, CHARSET_PENALTY, TEMPLATE_GRAMMAR
    }

    /** 호출이 규칙을 실을 수 없는 까닭 — 순서가 판정 순서다. */
    public enum Ineligibility {
        NOT_VLLM,
        UNKNOWN_FORMAT,
        /** processor 가 이 모델의 형식을 처음 읽은 버전보다 낮다. */
        OLD_PROCESSOR,
        /** processor 가 이 규칙 종류를 처음 읽은 버전보다 낮다. */
        OLD_PROCESSOR_FOR_KIND,
        /** 이 모델이 답을 추론 뒤에 쓰는지 알 수 없다 — 답변 본문 규칙이 열리는 때를 정할 수 없다. */
        UNKNOWN_REASONING,
        NO_DECODING_PROCESSOR,
        UNCONFIRMED
    }

    /** 모델 이름(소문자)에 든 조각 → processor 가 읽는 tool call 형식, 그 형식을 처음 읽은 processor 버전(null 은 어느 버전이나). */
    private record Family(Pattern name, String format, String since) {
        Family(String name, String format, String since) {
            this(Pattern.compile(name), format, since);
        }
    }

    // 위에서부터 처음 맞는 것 — 좁은 이름이 넓은 이름보다 앞이다.
    private static final List<Family> FAMILIES = List.of(
            new Family("gpt-oss", "harmony", null),
            new Family("qwen-?4(?!\\d)", "qwen4", "0.5.0"),
            new Family("qwen-?3(?:\\.[5-9]|-coder)", "qwen3_xml", null),
            new Family("qwen-?3|qwen-?2\\.5|qwq", "hermes_json", null),
            new Family("k-exaone-?2|granite-4\\.2|nemotron-3-|step-3\\.5|mimo-v2\\.6", "qwen3_xml", null),
            new Family("seed-oss", "seed_oss", "0.6.0"),
            new Family("exaone-?4|midm-2|kanana-2|a\\.x-(?:4|k2)|vaetki|tri-21b|motif-3", "hermes_json", null),
            new Family("glm-?(?:4\\.[5-9]|5)|ling-3|hyperclovax-seed-think-32b|gravity-30b", "glm", "0.6.0"),
            new Family("longcat-2", "longcat", "0.6.0"),
            new Family("(?:^|/)hy3", "hy3", "0.6.0"),
            new Family("deepseek-v(?:3\\.2|4)", "deepseek_dsml", "0.6.0"),
            new Family("deepseek-(?:v3|r1)", "deepseek_v3", "0.6.0"),
            new Family("minimax-m2", "minimax", "0.6.0"),
            new Family("ernie-5", "ernie", "0.6.0"),
            new Family("kimi-k2", "kimi_k2", "0.6.0"),
            new Family("kimi-k3", "kimi_k3", "0.6.0"),
            new Family("gemma-?4", "gemma4", "0.6.0"),
            new Family("mistral|magistral|devstral|ministral", "mistral", "0.6.0"),
            new Family("solar-open-?2", "solar_open2", "0.6.0"),
            new Family("solar-open", "solar_open", "0.6.0"),
            new Family("llama-?4", "pythonic", "0.6.0"),
            new Family("llama-?3", "llama3_json", "0.6.0"));

    // 오래된 processor 는 모르는 종류를 조용히 버린다.
    private static final java.util.Map<Kind, String> KIND_SINCE = java.util.Map.of(Kind.CHARSET_PENALTY, "0.6.0",
            Kind.TEMPLATE_GRAMMAR, "0.7.0");

    private DecodingRules() {
    }

    /** 그 모델이 tool call 을 쓰는 형식. 모르는 모델이면 null — 그때는 싣지 않는다(틀린 형식은 규칙을 조용히 무력화한다). */
    public static String formatFor(LlmConfig config) {
        Family family = familyOf(config);
        return family == null ? null : family.format();
    }

    // 이름이 맞으면 원 모델 경로보다 이름이 이긴다 — 운영자가 적은 말이다
    private static Family familyOf(LlmConfig config) {
        Family byName = familyOf(config.getModelName());
        return byName != null ? byName : ModelRoots.lookup(config).map(DecodingRules::familyOf).orElse(null);
    }

    private static Family familyOf(String modelName) {
        String m = modelName == null ? "" : modelName.toLowerCase(Locale.ROOT);
        for (Family family : FAMILIES) {
            if (family.name().matcher(m).find()) {
                return family;
            }
        }
        return null;
    }

    /** processor 가 이 모델의 형식을 읽는가 — 모르는 형식을 받은 processor 는 요청 전체를 거절한다. 버전을 모르면 처음부터 있던 형식만 읽는다고 본다. */
    static boolean processorReads(LlmConfig config, String pluginVersion) {
        Family family = familyOf(config);
        if (family == null) {
            return false;
        }
        return family.since() == null || (pluginVersion != null && !olderThan(pluginVersion, family.since()));
    }

    public static boolean processorReads(Kind kind, String pluginVersion) {
        String since = KIND_SINCE.get(kind);
        return since == null || (pluginVersion != null && !olderThan(pluginVersion, since));
    }

    /** 값 규칙과 template 규칙을 한 요청에서 함께 읽는가 — 앞선 processor 는 요청마다 도구 인자 하나만 읽는다. */
    static boolean readsTwoArguments(String pluginVersion) {
        return pluginVersion != null && !olderThan(pluginVersion, "0.8.0");
    }

    static boolean olderThan(String version, String since) {
        int[] a = numbers(version);
        int[] b = numbers(since);
        for (int i = 0; i < b.length; i++) {
            int x = i < a.length ? a[i] : 0;
            if (x != b[i]) {
                return x < b[i];
            }
        }
        return false;
    }

    // "0.6.0" → {0, 6, 0}; 숫자가 아닌 꼬리는 버린다. 읽을 수 없으면 가장 낮은 버전이다
    private static int[] numbers(String version) {
        String[] parts = version.split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String digits = parts[i].replaceAll("\\D.*", "");
            if (digits.isEmpty()) {
                return Arrays.copyOf(out, i);
            }
            out[i] = Integer.parseInt(digits);
        }
        return out;
    }

    /** 모델 서버에 묻지 않고 가릴 수 있는 까닭. null 이면 남은 것은 processor 가 있느냐다. */
    public static Ineligibility ineligibilityBeforeProbe(LlmConfig config) {
        if (config == null || !"vllm".equalsIgnoreCase(config.getModelType())) {
            return Ineligibility.NOT_VLLM;
        }
        return formatFor(config) == null ? Ineligibility.UNKNOWN_FORMAT : null;
    }

    /** @param processor 앞의 까닭이 없을 때만 부른다 */
    public static Ineligibility ineligibility(LlmConfig config, Supplier<DecodingProcessorSupport.Verdict> processor) {
        Ineligibility beforeProbe = ineligibilityBeforeProbe(config);
        if (beforeProbe != null) {
            return beforeProbe;
        }
        DecodingProcessorSupport.Verdict verdict = processor.get();
        if (verdict != DecodingProcessorSupport.Verdict.RUNS) {
            return verdict == DecodingProcessorSupport.Verdict.ABSENT
                    ? Ineligibility.NO_DECODING_PROCESSOR : Ineligibility.UNCONFIRMED;
        }
        if (!processorReads(config, DecodingProcessorSupport.pluginVersion(config))) {
            log.info("[decoding-rule] 싣지 않음: processor(plugin={})가 {} 형식을 모름 — processor 를 올려야 한다",
                    DecodingProcessorSupport.pluginVersion(config), formatFor(config));
            return Ineligibility.OLD_PROCESSOR;
        }
        return null;
    }

    /** 답변 본문 규칙을 실을 수 없는 까닭 — 위에 더해 processor 가 그 종류를 읽는지와 추론 여부를 아는지를 본다. */
    public static Ineligibility answerTextIneligibility(LlmConfig config,
                                                       Supplier<DecodingProcessorSupport.Verdict> processor) {
        Ineligibility base = ineligibility(config, processor);
        if (base != null) {
            return base;
        }
        if (!processorReads(Kind.CHARSET_PENALTY, DecodingProcessorSupport.pluginVersion(config))) {
            return Ineligibility.OLD_PROCESSOR_FOR_KIND;
        }
        return VllmReasoning.startsInReasoning(config).isEmpty() ? Ineligibility.UNKNOWN_REASONING : null;
    }

    /** strength → ε. 0 은 재기만(ε=1), 10 은 막기(ε=0). */
    public static double epsilon(int strength) {
        if (strength <= 0) {
            return 1.0;
        }
        if (strength >= 10) {
            return 0.0;
        }
        return Math.pow(10, -strength);
    }

    // 밖으로 나가는 값이라 workflowId 를 그대로 싣지 않는다.
    public static String traceId(String workflowId) {
        if (workflowId == null || workflowId.isBlank()) {
            return "";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(workflowId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (Exception e) {
            return "";
        }
    }
}
