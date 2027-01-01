package com.daquv.quviagent.llm.gemini;

import java.util.ArrayList;
import java.util.List;

import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;

/**
 * 이전 turn 의 model 메시지가 Gemini 로 되돌아갈 때 어떤 조각으로 이루어지는가 — SDK 와 HTTP 두 경로가 같은 결정을 한 곳에서 받는다.
 * 각 경로는 이 조각을 자기 wire 모양(SDK {@code Part}·REST {@code Map})으로 옮기기만 한다.
 */
final class GeminiHistory {

    private GeminiHistory() {
    }

    sealed interface ModelPart permits Thought, Text, Call {
    }

    /** 사고 조각 — {@code signature} 는 비었을 수 있다. 서명 없이 사고 조각을 보내면 400 이라 옮기는 쪽이 정한다. */
    record Thought(String text, String signature) implements ModelPart {
    }

    record Text(String text) implements ModelPart {
    }

    /** {@code wireId} 가 null 이면 wire 에 id 를 싣지 않는다. */
    record Call(ToolCall call, String wireId) implements ModelPart {
    }

    /** 저장된 역할이 Gemini 의 {@code model} 인 메시지 — 다른 provider 의 {@code assistant} 도 같다. */
    static boolean isModelTurn(LlmMessage msg) {
        return "assistant".equals(msg.getRole()) || "model".equals(msg.getRole());
    }

    /** 사고 → 글 → 함수 호출 순서. 셋 다 없으면 비어 있고, 그런 turn 은 보내지 않는다(parts 가 0개인 content 는 400). */
    static List<ModelPart> modelParts(LlmMessage msg) {
        List<ModelPart> parts = new ArrayList<>();
        if (msg.getThinking() != null && !msg.getThinking().isBlank()) {
            parts.add(new Thought(msg.getThinking(), msg.getThinkingSignature()));
        }
        if (msg.getContent() != null && !msg.getContent().isBlank()) {
            parts.add(new Text(msg.getContent()));
        }
        if (msg.getToolCalls() != null) {
            for (ToolCall tc : msg.getToolCalls()) {
                parts.add(new Call(tc, GeminiCallIds.wireId(tc)));
            }
        }
        return parts;
    }
}
