package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

class MessageReactionsTest {

    @Test
    void allowsTheSixDefaultReactionsByName() {
        assertThat(MessageReactions.ALLOWED).containsExactly("heart", "check", "thumbsup", "smile", "cry", "fire");
        assertThat(MessageReactions.ALLOWED).allMatch(MessageReactions::isAllowed);
        assertThat(MessageReactions.isAllowed("❤️")).as("a name is stored, never its glyph").isFalse();
        assertThat(MessageReactions.glyph("heart")).isEqualTo("❤️");
        assertThat(MessageReactions.isAllowed("🎉")).isFalse();
        assertThat(MessageReactions.isAllowed("")).isFalse();
        assertThat(MessageReactions.isAllowed(null)).isFalse();
    }

    @Test
    void groupsReactionsByEmojiInOrderAndMarksMine() {
        LocalDateTime t = LocalDateTime.of(2026, 12, 30, 10, 0);
        List<QuringMessageReaction> rows = List.of(
                new QuringMessageReaction("r1", "s1", "w1", "m1", "alice", "heart", t),
                new QuringMessageReaction("r2", "s1", "w1", "m1", "bob", "thumbsup", t.plusSeconds(1)),
                new QuringMessageReaction("r3", "s1", "w1", "m1", "bob", "heart", t.plusSeconds(2))
        );
        List<MessageReactions.ReactionItem> grouped = MessageReactions.group(rows, "bob");
        assertThat(grouped).hasSize(2);
        assertThat(grouped.get(0).emoji()).isEqualTo("heart");
        assertThat(grouped.get(0).userIds()).containsExactly("alice", "bob");
        assertThat(grouped.get(0).mine()).isTrue();
        assertThat(grouped.get(1).emoji()).isEqualTo("thumbsup");
        assertThat(grouped.get(1).userIds()).containsExactly("bob");
        assertThat(grouped.get(1).mine()).isTrue();
    }
}
