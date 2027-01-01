package com.daquv.quviagent.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * boundary — the text an orchestrator is given and echoes back: the files sent with a message come off it again under their exact
 * names, and words that carry none come back untouched.
 */
class AttachedNoteTest {

    @Test
    void whatWasPutOnComesOffAgain() {
        for (String text : List.of("look at this", "", "/compact", "line one\n\nline two\n", "[\"a.png\"]")) {
            for (List<String> names : List.of(List.of("shot.png"), List.of("a \"b\" [1].png", "\ud654\uba74\n.png", "c\\d.csv"))) {
                String whole = AttachedNote.with(text, names);
                assertThat(whole).startsWith(text);
                assertThat(AttachedNote.read(whole)).isEqualTo(new AttachedNote.Words(text, names));
            }
            assertThat(AttachedNote.with(text, List.of())).isEqualTo(text);
            assertThat(AttachedNote.read(text)).isEqualTo(new AttachedNote.Words(text, List.of()));
        }
    }

    @Test
    void filesSentWithNoWordsAreReadThoughTheOrchestratorTrimmedTheEcho() {
        assertThat(AttachedNote.read(AttachedNote.with("", List.of("shot.png")).strip()))
                .isEqualTo(new AttachedNote.Words("", List.of("shot.png")));
    }

    @Test
    void wordsThatOnlySpeakOfTheNoteAreLeftWhole() {
        String quoted = AttachedNote.with("see", List.of("shot.png")) + "\nwhat is this line?";
        assertThat(AttachedNote.read(quoted)).isEqualTo(new AttachedNote.Words(quoted, List.of()));
    }
}
