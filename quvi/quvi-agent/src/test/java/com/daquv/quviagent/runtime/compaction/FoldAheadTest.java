package com.daquv.quviagent.runtime.compaction;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.daquv.quviagent.llm.common.LlmAbortScope;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.workspace.WorkspaceImages;

/**
 * Purpose: invariant — 뒤에서 접는 동안 쌓인 메시지는 하나도 잃지 않고, 접은 앞부분이 지금 대화의 앞부분과 다르면 쓰지 않는다.
 */
@Timeout(20)
class FoldAheadTest {

    private static final LlmMessage HEAD = LlmMessage.user("folded");

    private final FoldAhead ahead = new FoldAhead();
    private final LlmAbortScope turn = new LlmAbortScope();

    private static List<LlmMessage> conversation() {
        return new ArrayList<>(List.of(LlmMessage.user("one"), LlmMessage.assistant("answer one")));
    }

    @Test
    void whatWasSaidWhileFoldingStandsBehindTheFoldedPart() {
        CompletableFuture<List<LlmMessage>> summary = new CompletableFuture<>();
        List<LlmMessage> conversation = conversation();
        ahead.start(conversation, from -> summary.join());
        LlmMessage later = LlmMessage.user("said meanwhile");
        conversation.add(later);
        summary.complete(List.of(HEAD));

        assertThat(ahead.take(conversation, turn)).containsExactly(HEAD, later);
        assertThat(ahead.take(conversation, turn)).isNull();
    }

    @Test
    void aConversationWhoseFoldedPartChangedIsNotReplaced() {
        List<LlmMessage> conversation = conversation();
        ahead.start(conversation, from -> List.of(HEAD));
        conversation.set(0, LlmMessage.user("one, asked again"));

        assertThat(ahead.take(conversation, turn)).isNull();
    }

    @Test
    void aFailedFoldIsNotTriedAgainBeforeItIsTakenAndGivesNothing() {
        List<LlmMessage> conversation = conversation();
        AtomicInteger folds = new AtomicInteger();
        for (int i = 0; i < 3; i++) {
            ahead.start(conversation, from -> {
                folds.incrementAndGet();
                return from;
            });
        }

        assertThat(ahead.take(conversation, turn)).isNull();
        assertThat(folds).hasValue(1);
    }

    @Test
    void aStoppedTurnStopsWaitingAndLeavesTheFoldToTheNextTurn() {
        CompletableFuture<List<LlmMessage>> summary = new CompletableFuture<>();
        List<LlmMessage> conversation = conversation();
        ahead.start(conversation, from -> summary.join());
        turn.abort();

        assertThat(ahead.take(conversation, turn)).isNull();
        summary.complete(List.of(HEAD));
        assertThat(ahead.take(conversation, new LlmAbortScope())).containsExactly(HEAD);
    }

    private static void look(List<LlmMessage> conversation, int id) {
        conversation.add(LlmMessage.assistantWithToolCalls(
                List.of(ToolCall.builder().id("c" + id).name("look").arguments(Map.of()).build())));
        conversation.add(LlmMessage.toolResult("c" + id, "looked " + "x".repeat(200)));
        conversation.add(WorkspaceImages.ofToolResult("look", "image/png", new byte[] {(byte) id}));
    }

    private static List<Integer> pictures(List<LlmMessage> messages) {
        return messages.stream().filter(m -> m.getParts() != null).flatMap(m -> m.getParts().stream())
                .filter(ImagePart.class::isInstance).map(p -> (int) ((ImagePart) p).getData()[0]).toList();
    }

    /** Rule: SBX-I9 — 턴 도중의 압축은 접힌 구간의 가장 새 그림 10장을 나르고, 남긴 메시지의 그림은 그대로 둔다. */
    @Test
    void picturesOfTheTurnStayAsTheyDoWhenItIsFoldedInPlace() {
        ContextCompactor compactor = new ContextCompactor(older -> "summary");
        List<LlmMessage> conversation = new ArrayList<>(List.of(LlmMessage.user("compare the pages")));
        for (int id = 1; id <= 14; id++) {
            look(conversation, id);
        }
        List<LlmMessage> inPlace = compactor.compactMidTurn(conversation, 0, true);
        ahead.start(conversation, from -> compactor.compactMidTurn(from, 0, true));
        look(conversation, 15);

        List<LlmMessage> taken = ahead.take(conversation, turn);

        assertThat(taken.subList(0, inPlace.size())).isEqualTo(inPlace);
        assertThat(pictures(taken)).containsExactly(3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15);
    }

    @Test
    void picturesOfAnEarlierTurnDoNotComeBack() {
        ContextCompactor compactor = new ContextCompactor(older -> "summary");
        List<LlmMessage> conversation = new ArrayList<>(List.of(LlmMessage.user("compare the pages")));
        for (int id = 1; id <= 4; id++) {
            look(conversation, id);
        }
        ahead.start(conversation, from -> compactor.compactMidTurn(from, 0, true));
        List<LlmMessage> nextTurn = new ArrayList<>(WorkspaceImages.strip(conversation));
        nextTurn.add(LlmMessage.user("go on"));

        List<LlmMessage> taken = ahead.take(nextTurn, turn);

        assertThat(taken.get(0).getContent()).startsWith(ContextCompactor.MID_TURN_SUMMARY_HEADER);
        assertThat(pictures(taken)).isEmpty();
    }
}
