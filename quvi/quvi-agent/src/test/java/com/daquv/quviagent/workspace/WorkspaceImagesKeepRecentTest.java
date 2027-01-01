package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.TextPart;

/**
 * Purpose: property — a turn that looks many times never carries more than 20 images or 12 MB of them; past the size the older ones
 * are first made smaller, past either still the oldest become placeholders until half is left, and the newest image always stays.
 *
 * Rule: SBX-I9
 */
class WorkspaceImagesKeepRecentTest {

    private static List<LlmMessage> looks(int count, int bytes) {
        List<LlmMessage> out = new ArrayList<>(List.of(LlmMessage.user("check the page")));
        for (int i = 0; i < count; i++) {
            out.add(LlmMessage.toolResult("c" + i, "looked"));
            out.add(WorkspaceImages.ofToolResult("look", "image/png", new byte[bytes]));
        }
        return out;
    }

    private static List<Boolean> attached(List<LlmMessage> conversation) {
        return conversation.stream().filter(WorkspaceImages::isShown).map(LlmMessage::hasMultimodalParts).toList();
    }

    @Test
    void nothingChangesUpToTheLimit() {
        List<LlmMessage> conversation = looks(20, 10);
        List<LlmMessage> before = List.copyOf(conversation);

        WorkspaceImages.keepRecent(conversation);

        assertThat(conversation).isEqualTo(before);
    }

    @Test
    void pastTheCountTheNewestTenStayAndTheRestKeepTheirPlace() {
        List<LlmMessage> conversation = looks(21, 10);

        WorkspaceImages.keepRecent(conversation);

        List<Boolean> attached = attached(conversation);
        assertThat(attached).hasSize(21);
        assertThat(attached.subList(0, 11)).containsOnly(false);
        assertThat(attached.subList(11, 21)).containsOnly(true);
    }

    @Test
    void pastTheSizeTheOldestGoButTheNewestStaysWhateverItsSize() {
        List<LlmMessage> conversation = looks(5, 5 * 1024 * 1024);
        WorkspaceImages.keepRecent(conversation);
        assertThat(attached(conversation)).as("bytes no smaller copy can be made of").containsExactly(false, false, false, false, true);

        List<LlmMessage> one = looks(1, 21 * 1024 * 1024);
        WorkspaceImages.keepRecent(one);
        assertThat(attached(one)).containsExactly(true);
    }

    // Four photographs looked at in one call must all reach the model, not only the last.
    @Test
    void imagesTogetherOverTheSizeAreMadeSmallerAndNoneIsDropped() throws Exception {
        BufferedImage photo = new BufferedImage(1100, 1100, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(3);
        for (int i = 0; i < 1100 * 1100; i++) {
            photo.setRGB(i % 1100, i / 1100, random.nextInt(0x1000000));
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(photo, "png", png);
        List<LlmMessage> conversation = new ArrayList<>(List.of(LlmMessage.user("compare them")));
        for (int i = 0; i < 4; i++) {
            conversation.add(WorkspaceImages.followUp("p" + i + ".png", new ReducedImage("image/png", png.toByteArray(), null)));
        }

        WorkspaceImages.keepRecent(conversation);

        assertThat(attached(conversation)).containsExactly(true, true, true, true);
        long bytes = conversation.stream().filter(LlmMessage::hasMultimodalParts).flatMap(m -> m.getParts().stream())
                .filter(ImagePart.class::isInstance).mapToLong(p -> ((ImagePart) p).getData().length).sum();
        assertThat(bytes).isLessThanOrEqualTo(WorkspaceImages.MAX_IN_TURN_BYTES);
        assertThat(conversation.get(1).getParts()).as("the model is told").anySatisfy(p -> assertThat(p)
                .isInstanceOfSatisfying(TextPart.class, t -> assertThat(t.getText()).contains("1100x1100 to")));
    }
}
