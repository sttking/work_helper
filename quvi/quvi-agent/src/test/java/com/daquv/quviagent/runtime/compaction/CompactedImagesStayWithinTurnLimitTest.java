package com.daquv.quviagent.runtime.compaction;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.workspace.WorkspaceImages;

/**
 * Purpose: property — a turn that keeps looking after a compaction still carries at most 20 images and 20 MB of them: the images the
 * compaction moved into the summary count too, and leave first.
 *
 * Rule: SBX-I9
 */
class CompactedImagesStayWithinTurnLimitTest {

    private static final long MB = 1024 * 1024;
    // 셋은 한 턴의 합계(12MB) 안에 들고 다섯은 넘는다.
    private static final int LARGE = (int) (12 * MB / 5);

    private final ContextCompactor compactor = new ContextCompactor(older -> "summary");

    private static void look(List<LlmMessage> conversation, int id, int bytes) {
        byte[] data = new byte[bytes];
        data[0] = (byte) id;
        conversation.add(LlmMessage.assistantWithToolCalls(
                List.of(ToolCall.builder().id("c" + id).name("look").arguments(Map.of()).build())));
        conversation.add(LlmMessage.toolResult("c" + id, "looked"));
        conversation.add(WorkspaceImages.ofToolResult("look", "image/png", data));
        WorkspaceImages.keepRecent(conversation);
    }

    private static List<ImagePart> images(List<LlmMessage> conversation) {
        return conversation.stream().filter(m -> m.getParts() != null).flatMap(m -> m.getParts().stream())
                .filter(ImagePart.class::isInstance).map(ImagePart.class::cast).toList();
    }

    @ParameterizedTest
    @ValueSource(ints = {1024, 2 * 1024 * 1024})
    void lookingOnAfterEachCompactionNeverPassesEitherLimit(int bytes) {
        List<LlmMessage> conversation = new ArrayList<>(List.of(LlmMessage.user("check the page")));
        int id = 0;
        for (int round = 0; round < 3; round++) {
            for (int k = 0; k < 20; k++) {
                look(conversation, id++, bytes);
                List<ImagePart> images = images(conversation);
                assertThat(images).hasSizeLessThanOrEqualTo(20);
                assertThat(images.stream().mapToLong(i -> i.getData().length).sum()).isLessThanOrEqualTo(12 * MB);
                assertThat(images.get(images.size() - 1).getData()[0]).as("the newest stays").isEqualTo((byte) (id - 1));
            }
            conversation = new ArrayList<>(compactor.compactMidTurn(conversation, 0));
        }
    }

    @Test
    void theSummaryLosesItsOldestImagesAndKeepsItsTextAndItsNewest() {
        List<LlmMessage> conversation = new ArrayList<>(List.of(LlmMessage.user("check the page")));
        int[] before = {LARGE, LARGE, LARGE, 10, 10, 10};
        for (int id = 0; id < before.length; id++) {
            look(conversation, id, before[id]);
        }
        conversation = new ArrayList<>(compactor.compactMidTurn(conversation, 0));
        LlmMessage summary = conversation.get(0);
        assertThat(images(List.of(summary))).hasSize(4);

        look(conversation, 6, LARGE);
        look(conversation, 7, LARGE + LARGE / 8);

        assertThat(images(conversation)).extracting(i -> (int) i.getData()[0]).containsExactly(3, 4, 5, 6, 7);
        assertThat(conversation.get(0).getContent()).isEqualTo(summary.getContent());
        assertThat(conversation.get(0).getParts().get(0)).isEqualTo(summary.getParts().get(0));
    }
}
