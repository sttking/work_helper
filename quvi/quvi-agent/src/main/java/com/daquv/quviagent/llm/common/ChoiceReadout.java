package com.daquv.quviagent.llm.common;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;

/**
 * 고정된 선택지 중 하나를 고르는 판정의 답 자리 — 답 자리 직전까지의 prompt 를 모델 형식대로 그린다. 판정 요청은 이것을 text
 * completions 로 보내 첫 token 자리를 채점한다.
 *
 * <p>chat template 을 거치면 gpt-oss 는 reasoning 부터 쓰므로 첫 token 이 답이 아니다. 그래서 답 자리까지 직접 그린다. 모르는
 * 형식이면 null — 판정 요청을 보내지 않는다.
 */
public final class ChoiceReadout {

    private static final String HARMONY_ANSWER = "<|start|>assistant<|channel|>final<|message|>";
    // 빈 think 블록이 thinking 을 건너뛴 자리다 — 앞 교환에도 그대로 둔다. chat template 처럼 지우면 앞머리가 그 turn 에 보낸 글과 갈린다
    private static final String QWEN_ANSWER = "<|im_start|>assistant\n<think>\n\n</think>\n\n";
    // Qwen4 encoder 가 reasoning_effort=off 로 그리는 그대로 — 빈 think 블록은 줄바꿈 없이 붙고, 수준 문장이 맨 앞 system turn 이 된다
    private static final String QWEN_4_ANSWER = "<|im_start|>assistant\n<think></think>";
    private static final String QWEN_4_OFF = "<|im_start|>system\nReasoning effort is set to off.<|im_end|>\n";

    private static final Pattern QWEN_4 = Pattern.compile("qwen-?4(?!\\d)");

    private ChoiceReadout() {
    }

    /**
     * 이 모델의 답 자리를 그리는 형식 — {@link #render} 가 받는다. 그릴 줄 모르는 모델이면 null. Decoding Rule 의 tool call
     * 형식({@code DecodingRulePayload#formatFor})과 따로다: tool call 이 같은 모델도 chat 형식은 제각각이라, 그것으로 그리면 모델이
     * 낯선 prompt 를 본다.
     */
    public static String familyOf(String modelName) {
        String m = modelName == null ? "" : modelName.toLowerCase(Locale.ROOT);
        if (m.contains("gpt-oss")) {
            return "harmony";
        }
        if (m.contains("qwen3")) {
            return "qwen3_xml";
        }
        if (QWEN_4.matcher(m).find()) {
            return "qwen4";
        }
        return null;
    }

    /** 이름이 형식을 말하지 않으면 모델 목록 조회가 담아 둔 원 모델 경로로 한 번 더 본다 — 첫 조회 전에는 이름만 본다. */
    public static String familyOf(LlmConfig config) {
        // 이름이 맞으면 원 모델 경로보다 이름이 이긴다 — 운영자가 적은 말이다
        String byName = familyOf(config.getModelName());
        return byName != null ? byName : ModelRoots.lookup(config).map(ChoiceReadout::familyOf).orElse(null);
    }

    /** 답 자리 직전까지 그린 prompt. {@code format} 은 {@link #familyOf} 의 값이다. */
    public static String render(String format, String system, String user) {
        return render(format, system, List.of(), user);
    }

    /**
     * 앞 turn 들의 교환({@code earlier}, user·assistant 가 번갈아)을 앞에 둔 prompt. 앞 교환의 assistant 는 이번 답 자리와 같은 머리로
     * 연다 — 그래서 한 turn 의 prompt 에 그 답과 다음 교환을 붙인 것이 다음 turn 의 prompt 이고, 앞머리가 prefix cache 에 그대로
     * 맞는다.
     */
    public static String render(String format, String system, List<LlmMessage> earlier, String user) {
        if ("harmony".equals(format)) {
            // vLLM 의 gpt-oss chat 경로가 그리는 머리와 같게 — 다르면 모델이 낯선 prompt 를 보고 판정이 흔들린다
            StringBuilder sb = new StringBuilder(
                    "<|start|>system<|message|>You are ChatGPT, a large language model trained by OpenAI.\n"
                            + "Knowledge cutoff: 2024-06\n\nReasoning: low\n\n"
                            + "# Valid channels: analysis, commentary, final. Channel must be included for every message.<|end|>"
                            + "<|start|>developer<|message|># Instructions\n\n" + system + "<|end|>");
            for (LlmMessage m : earlier) {
                sb.append(isAssistant(m) ? HARMONY_ANSWER : "<|start|>user<|message|>").append(text(m)).append("<|end|>");
            }
            return sb.append("<|start|>user<|message|>").append(user).append("<|end|>").append(HARMONY_ANSWER).toString();
        }
        if ("qwen3_xml".equals(format)) {
            StringBuilder sb = new StringBuilder("<|im_start|>system\n" + system + "<|im_end|>\n");
            for (LlmMessage m : earlier) {
                sb.append(isAssistant(m) ? QWEN_ANSWER : "<|im_start|>user\n").append(text(m)).append("<|im_end|>\n");
            }
            return sb.append("<|im_start|>user\n").append(user).append("<|im_end|>\n").append(QWEN_ANSWER).toString();
        }
        if ("qwen4".equals(format)) {
            StringBuilder sb = new StringBuilder(QWEN_4_OFF + "<|im_start|>system\n" + system + "<|im_end|>\n");
            for (LlmMessage m : earlier) {
                sb.append(isAssistant(m) ? QWEN_4_ANSWER : "<|im_start|>user\n").append(text(m)).append("<|im_end|>\n");
            }
            return sb.append("<|im_start|>user\n").append(user).append("<|im_end|>\n").append(QWEN_4_ANSWER).toString();
        }
        return null;
    }

    private static boolean isAssistant(LlmMessage m) {
        return "assistant".equals(m.getRole());
    }

    private static String text(LlmMessage m) {
        return m.getContent() == null ? "" : m.getContent();
    }
}
