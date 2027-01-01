package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * invariant — the mark that parts an answer into bubbles never stands as words where the answer is read as one text: the parts
 * are a blank line apart, nothing else of the answer is lost, and the same letters inside code are ordinary text. The screen
 * parts by the same rule (quring-web answer-bubbles.test.ts holds the same cases).
 *
 * Rule: CNM-I31
 */
class AnswerBubblesTest {

    @Test
    void theMarkBecomesABlankLineBetweenTheParts() {
        assertThat(AnswerBubbles.joined("하나.\n\n[[new_bubble]]\n\n둘.")).isEqualTo("하나.\n\n둘.");
        assertThat(AnswerBubbles.joined("하나.\n**[[new_bubble]]**\n둘.")).isEqualTo("하나.\n\n둘.");
        assertThat(AnswerBubbles.joined("하나. [[new_bubble]] 둘.")).isEqualTo("하나.\n\n 둘.");
    }

    @Test
    void aMarkWithNothingOnOneSideLeavesNoGap() {
        assertThat(AnswerBubbles.joined("[[new_bubble]]\n하나.\n[[new_bubble]]\n[[new_bubble]]\n")).isEqualTo("하나.");
        assertThat(AnswerBubbles.joined("[[new_bubble]]")).isEmpty();
    }

    @Test
    void theSameLettersInsideCodeStay() {
        String block = "보기:\n```\n[[new_bubble]]\n```\n끝.";
        assertThat(AnswerBubbles.joined(block)).isEqualTo(block);
        String word = "표시는 `[[new_bubble]]` 입니다.";
        assertThat(AnswerBubbles.joined(word)).isEqualTo(word);
        assertThat(AnswerBubbles.joined("~~~\n[[new_bubble]]\n~~~\n[[new_bubble]]\n둘."))
                .isEqualTo("~~~\n[[new_bubble]]\n~~~\n\n둘.");
    }

    @Test
    void anAnswerWithoutTheMarkIsUntouched() {
        assertThat(AnswerBubbles.joined("  as\n\n\nwritten  ")).isEqualTo("  as\n\n\nwritten  ");
        assertThat(AnswerBubbles.joined(null)).isNull();
    }

    @Test
    void everyOrchestratorIsToldTheMarkThatIsRead() throws IOException {
        for (String prompt : List.of("/prompts/nativeloop.system.prompt", "/prompts/orchestrator.instructions.prompt")) {
            try (InputStream in = getClass().getResourceAsStream(prompt)) {
                assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).as(prompt).contains("`" + AnswerBubbles.MARK + "`");
            }
        }
    }
}
