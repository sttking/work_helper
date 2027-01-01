package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.store.SessionStore.StoredEntry;

/**
 * invariant — an answer the agent parted into bubbles is told whole, without the mark, to whoever reads it as text: the
 * conversation that handed the work over, the title. A part is never taken for the answer.
 *
 * Rule: CNM-I31
 */
class PartedAnswerIsOneTextTest {

    private static StoredEntry entry(Entry entry) {
        return new StoredEntry("w1", entry, true, "completed", "agent", "agent", "session");
    }

    @Test
    void theOtherConversationIsToldBothParts() {
        assertThat(TurnTexts.answer(List.of(entry(new Entry.AgentMessage("a1",
                "Off the list.\n\n[[new_bubble]]\n\nYour first words."))))).isEqualTo("Off the list.\n\nYour first words.");
    }

    @Test
    void theTitleReadsItWithoutTheMark() {
        assertThat(SessionTitleGenerator.excerpt(List.of(entry(new Entry.AgentMessage("a1", "One.\n[[new_bubble]]\nTwo.")))))
                .isEqualTo("Assistant: One. Two.");
    }
}
