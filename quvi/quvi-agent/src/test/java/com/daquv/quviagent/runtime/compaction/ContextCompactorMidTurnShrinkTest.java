package com.daquv.quviagent.runtime.compaction;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;

/**
 * Purpose: invariant — 접어도 줄지 않는 대화는 접지 않는다. 요약이 원본보다 크거나 같으면 매 라운드 접고도 입력이 그대로인
 * 반복이 생기므로, 줄어드는 압축만 받는다.
 */
class ContextCompactorMidTurnShrinkTest {

    private static List<LlmMessage> exchanges() {
        return List.of(LlmMessage.user("question"),
                LlmMessage.assistantWithToolCalls(List.of(call("c1"))), LlmMessage.toolResult("c1", "r".repeat(2_000)),
                LlmMessage.assistantWithToolCalls(List.of(call("c2"))), LlmMessage.toolResult("c2", "r".repeat(2_000)),
                LlmMessage.assistantWithToolCalls(List.of(call("c3"))), LlmMessage.toolResult("c3", "r3"));
    }

    private static ToolCall call(String id) {
        return ToolCall.builder().id(id).name("LookUp").arguments(Map.of("q", "x")).build();
    }

    @Test
    void aSummaryNotSmallerThanTheOriginalIsDroppedWhenShrinkIsRequired() {
        List<LlmMessage> messages = exchanges();
        ContextCompactor compactor = new ContextCompactor(older -> "요".repeat(10_000));

        assertThat(compactor.compactMidTurn(messages, 1_000, true)).isSameAs(messages);
        assertThat(compactor.compactMidTurn(messages, 1_000, false)).isNotSameAs(messages);
    }

    @Test
    void aSmallerSummaryIsKeptWhenShrinkIsRequired() {
        List<LlmMessage> messages = exchanges();
        ContextCompactor compactor = new ContextCompactor(older -> "s");

        List<LlmMessage> folded = compactor.compactMidTurn(messages, 1_000, true);

        assertThat(folded).isNotSameAs(messages);
        assertThat(folded.get(0).getContent()).startsWith(ContextCompactor.MID_TURN_SUMMARY_HEADER);
    }
}
