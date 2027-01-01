package com.daquv.quvi.service.workflow;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.daquv.quvi.service.sql.mask.SensitiveMasker;

/**
 * 한 Generation 의 입력(필드)과 출력. {@code format} 은 어디서 읽었는가 — 구조화 기록이면 {@link #STRUCTURED},
 * 텍스트 하나로만 남은 옛 기록을 되읽은 것이면 {@link #LEGACY}(메시지 경계가 틀릴 수 있다).
 * {@code failure} 는 응답을 받은 뒤 처리에서 실패한 호출의 오류다 — 그 밖의 호출은 null.
 */
public record GenerationView(String format, GenerationInput input, String output, String legacyText, String failure) {

    public static final String STRUCTURED = "structured";
    public static final String LEGACY = "legacy";

    public GenerationView(String format, GenerationInput input, String output, String legacyText) {
        this(format, input, output, legacyText, null);
    }

    /** 사람이 읽는 텍스트 — 구조화 기록은 필드에서 다시 만들고, 옛 기록은 저장된 글이다. */
    public String promptText() {
        return STRUCTURED.equals(format) ? input.toText() : legacyText;
    }

    /**
     * 사람·바깥 agent 에게 낼 모양 — {@code maskValues}(원본 → 가린 값, {@link WorkflowTraceReader#maskValuesForDisplay})로
     * 본문을 치환한다. null 이면 무엇을 가려야 하는지 모르는 turn 이라 본문을 내지 않는다(도구 정의는 값이 아니라 남긴다).
     */
    public GenerationView forDisplay(Map<String, String> maskValues) {
        if (maskValues == null) {
            String withheld = SensitiveMasker.RESTORE_FAILED_MARKER;
            List<Map<String, Object>> messages = input.messages().stream()
                    .map(m -> {
                        Map<String, Object> copy = new LinkedHashMap<>();
                        copy.put("role", m.get("role"));
                        copy.put("content", withheld);
                        return copy;
                    }).toList();
            return new GenerationView(format, new GenerationInput(withheld, messages, input.tools(),
                    input.toolChoice(), input.responseFormat()), output == null ? null : withheld,
                    legacyText == null ? null : withheld, failure == null ? null : withheld);
        }
        if (maskValues.isEmpty()) {
            return this;
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> messages = (List<Map<String, Object>>) redactDeep(input.messages(), maskValues);
        return new GenerationView(format, new GenerationInput(redact(input.systemPrompt(), maskValues), messages,
                input.tools(), input.toolChoice(), input.responseFormat()), redact(output, maskValues),
                redact(legacyText, maskValues), redact(failure, maskValues));
    }

    private static String redact(String text, Map<String, String> maskValues) {
        return text == null ? null : SensitiveMasker.redact(text, maskValues);
    }

    private static Object redactDeep(Object value, Map<String, String> maskValues) {
        if (value instanceof String text) {
            return redact(text, maskValues);
        }
        if (value instanceof Map<?, ?> map) {
            Map<Object, Object> copy = new LinkedHashMap<>();
            map.forEach((k, v) -> copy.put(k, redactDeep(v, maskValues)));
            return copy;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(v -> redactDeep(v, maskValues)).toList();
        }
        return value;
    }

    /**
     * 같은 루프의 직전 Generation 에서 달라진 것.
     *
     * @param reusedMessages 직전 입력의 앞부분과 글자까지 같은 메시지 수. 압축으로 이력이 다시 쓰이면 거기서 끊긴다
     */
    public record Delta(int reusedMessages, boolean systemPromptSame, List<String> toolsAdded,
                        List<String> toolsRemoved) {
    }

    /** {@code previous} 가 null 이면 비교할 직전이 없다 — 전부 새것이다. */
    public Delta deltaFrom(GenerationView previous) {
        if (previous == null) {
            return new Delta(0, false, input.toolNames(), List.of());
        }
        int reused = 0;
        List<?> before = previous.input().messages();
        List<?> now = input.messages();
        while (reused < before.size() && reused < now.size() && Objects.equals(before.get(reused), now.get(reused))) {
            reused++;
        }
        List<String> prevTools = previous.input().toolNames();
        List<String> nowTools = input.toolNames();
        List<String> added = new ArrayList<>(nowTools);
        added.removeAll(prevTools);
        List<String> removed = new ArrayList<>(prevTools);
        removed.removeAll(nowTools);
        return new Delta(reused, Objects.equals(previous.input().systemPrompt(), input.systemPrompt()), added, removed);
    }
}
