package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * invariant — a conversation's merge block is off until it is turned on, stays as it was set when another writer saves
 * the whole conversation row it read before, and is never reported set for a conversation that does not exist.
 *
 * Rule: SBX-I20
 */
@SpringBootTest
class SessionMergeBlocksTest {

    @Autowired
    private SessionMergeBlocks blocks;
    @Autowired
    private SessionStore store;
    @Autowired
    private QuringSessionRepository sessions;

    private String conversation() {
        String id = "s-" + UUID.randomUUID().toString().substring(0, 8);
        store.open(id, null, "claude", "person:user1");
        return id;
    }

    @Test
    void itIsOffUntilTurnedOn_andTurningItTwiceIsTheSame() {
        String id = conversation();
        String other = conversation();
        assertThat(blocks.isOn(id)).isFalse();

        blocks.set(id, true);
        blocks.set(id, true);
        assertThat(blocks.isOn(id)).isTrue();
        assertThat(blocks.isOn(other)).isFalse();

        blocks.set(id, false);
        blocks.set(id, false);
        assertThat(blocks.isOn(id)).isFalse();
    }

    @Test
    void aRowReadBeforeTheSwitchAndSavedAfterItDoesNotUndoIt() {
        String id = conversation();
        QuringSession readBefore = sessions.findById(id).orElseThrow();
        blocks.set(id, true);
        readBefore.setTitle("later");
        sessions.save(readBefore);
        assertThat(blocks.isOn(id)).isTrue();

        QuringSession readWhileOn = sessions.findById(id).orElseThrow();
        blocks.set(id, false);
        readWhileOn.setTitle("latest");
        sessions.save(readWhileOn);
        assertThat(blocks.isOn(id)).isFalse();
    }

    @Test
    void turningItOnForNoConversationFails() {
        assertThatThrownBy(() -> blocks.set("missing", true)).isInstanceOf(IllegalStateException.class);
        assertThat(blocks.isOn("missing")).isFalse();
    }
}
