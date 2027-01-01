package com.daquv.quviagent.runtime.compaction;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.dto.LlmMessage;

/**
 * Purpose: invariant — 턴 사이에 접어도, 거듭 접어도 사람이 한 말은 요약하는 모델이 빠뜨렸는지와 무관하게 원문으로 남는다. 상한을
 * 넘으면 오래된 말부터 요약에 맡긴다.
 */
class WordsSurviveTurnStartFoldsTest {

    private static final int BUDGET = 1_000;

    private final ContextCompactor compactor = new ContextCompactor(older -> "a summary that forgot everything");

    private static void turn(List<LlmMessage> conversation, String said) {
        conversation.add(LlmMessage.user(said));
        conversation.add(LlmMessage.assistant("ok"));
    }

    @Test
    void wordsFoldedTwiceAreStillThereOnceEachInOrder() {
        List<LlmMessage> conversation = new ArrayList<>();
        turn(conversation, "never use TB_A");
        turn(conversation, "second");
        turn(conversation, "third");

        List<LlmMessage> folded = new ArrayList<>(compactor.compact(conversation, BUDGET, ContextCompactor.Carry.NONE));
        turn(folded, "fourth");
        List<LlmMessage> again = compactor.compact(folded, BUDGET, ContextCompactor.Carry.NONE);

        assertThat(ContextCompactor.userMessagesOf(again.get(0).getContent())).containsExactly("never use TB_A", "second");
        assertThat(ContextCompactor.summaryOf(again)).isEqualTo("a summary that forgot everything");
    }

    @Test
    void overTheLimitTheOldestWordsGoFirst() {
        List<LlmMessage> conversation = new ArrayList<>();
        turn(conversation, "old ".repeat(20));
        turn(conversation, "newer");
        turn(conversation, "x");
        turn(conversation, "y");
        turn(conversation, "z".repeat(40));

        String head = compactor.compact(conversation, BUDGET / 5, ContextCompactor.Carry.NONE).get(0).getContent();

        assertThat(ContextCompactor.userMessagesOf(head)).containsExactly("newer", "x");
    }

    @Test
    void aMessageLargerThanTheLimitIsLeftToTheSummary_andDoesNotPushOutTheWordsBeforeIt() {
        List<LlmMessage> conversation = new ArrayList<>();
        turn(conversation, "never use TB_A");
        turn(conversation, "p".repeat(30_000));
        turn(conversation, "x");
        turn(conversation, "y");

        String head = compactor.compact(conversation, BUDGET, ContextCompactor.Carry.NONE).get(0).getContent();

        assertThat(ContextCompactor.userMessagesOf(head)).containsExactly("never use TB_A");
    }

    @Test
    void whenTheOnlyFoldedMessageIsLargerThanTheLimit_theFoldStillShrinks() {
        List<LlmMessage> conversation = new ArrayList<>();
        turn(conversation, "p".repeat(30_000));
        turn(conversation, "x");
        turn(conversation, "y");

        String head = compactor.compact(conversation, BUDGET, ContextCompactor.Carry.NONE).get(0).getContent();

        assertThat(head).isEqualTo(ContextCompactor.SUMMARY_HEAD + "a summary that forgot everything");
    }
}
