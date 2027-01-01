package com.daquv.quviagent.voice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.web.socket.WebSocketSession;

/**
 * invariant — the line a talk leaves in the log tells which tool ran and how it came out, and no word from a screen, an app or a person
 * gets into it.
 *
 * Rule: AGH-I46
 */
class VoiceTimelineTest {

    @Test
    void namesQuringsOwnToolsAndKnownOutcomesOnly() {
        VoiceConversation talk = new VoiceConversation(mock(WebSocketSession.class), null);

        talk.note("step", 312, "open_screen", "moved", "");
        talk.note("step", 0, "act_on_screen", "gone", "");
        talk.note("step", 4, "show_payroll_of_ada", "salary 300", "");
        talk.note("words of a person", 1, "on_screen", "ok", "");
        talk.note("stopped", 0, "", "", "");

        assertThat(talk.timeline().replaceAll("\\d+\\.\\d:", "")).isEqualTo(
                "step(open_screen moved 312ms) step(act_on_screen gone 0ms) step(app 4ms) stopped");
    }

    @Test
    void tellsWhyWordsGotNoAnswerInAWordOfItsOwnOnly() {
        VoiceConversation talk = new VoiceConversation(mock(WebSocketSession.class), null);

        talk.note("spoke", 1800, "", "", "");
        talk.note("noAnswer", 3512, "", "", "silent");
        talk.note("notMeant", 900, "", "", "close the salary table");
        talk.note("answered", 1240, "", "", "");

        assertThat(talk.timeline().replaceAll("\\d+\\.\\d:", "")).isEqualTo(
                "spoke(1800ms) noAnswer(silent 3512ms) notMeant(900ms) answered(1240ms)");
    }
}
