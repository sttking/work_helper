package com.daquv.quviagent.credential;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.credential.OrchestratorAccounts.MovedOff;

/**
 * invariant — the System Admins hear of a full account once per account and step, from whichever instance is first: how many
 * conversations moved from where to where, how many answers were stopped and how many were left, or that there is no account
 * to move them to. A reading below 98% starts it over.
 *
 * Rule: AGH-I34
 */
class FullAccountNoticesTest {

    private static final Instant NOW = Instant.parse("2026-12-28T00:00:00Z");
    private static final Instant ENDS = NOW.plusSeconds(86_400);
    private static final MovedOff NOWHERE = new MovedOff(null, 0, 0, 0, List.of());

    private final List<String> said = new ArrayList<>();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final FullAccountNotices.Told told = FullAccountNotices.Told.inMemory(clock);
    private final FullAccountNotices one = instance();
    private final FullAccountNotices other = instance();

    private FullAccountNotices instance() {
        return new FullAccountNotices(told, words -> said.add(words.apply("en")), clock);
    }

    private static MovedOff moved(int moved, int stopped, int left) {
        return new MovedOff("room", moved, stopped, left, List.of());
    }

    @Test
    void aStepIsToldOnceAcrossInstances_andAHigherOneAgain() {
        one.tell("full", 98, ENDS, moved(3, 0, 2));
        other.tell("full", 98, ENDS, moved(1, 0, 0));
        one.tell("full", 98, ENDS, moved(1, 0, 0));
        assertThat(said).singleElement().asString().contains("full", "98%", "room", "automatically: 3.", "Not moved yet: 2.")
                .doesNotContain("stopped");

        other.tell("full", 100, ENDS, moved(2, 1, 0));
        one.tell("full", 99, ENDS, moved(1, 0, 0));
        assertThat(said).hasSize(2);
        assertThat(said.get(1)).contains("100%", "automatically: 2.", "Of these, 1 had a running answer")
                .doesNotContain("Not moved yet");
    }

    @Test
    void aStepThatMovedNothingSaysNothing_andTheFirstMoveIsStillTold() {
        one.tell("full", 98, ENDS, moved(0, 0, 4));
        assertThat(said).isEmpty();

        one.tell("full", 98, ENDS, moved(1, 0, 3));
        assertThat(said).hasSize(1);
    }

    @Test
    void nowhereToMoveIsToldOncePerStepWithTheAccountsThatCannotBeRead_andAgainAfterThereWasSomewhere() {
        one.tell("full", 98, ENDS, new MovedOff(null, 0, 0, 0, List.of("unread")));
        other.tell("full", 98, ENDS, NOWHERE);
        assertThat(said).singleElement().asString().contains("no account to move", "cannot be read: unread");

        other.tell("full", 99, ENDS, NOWHERE);
        assertThat(said).hasSize(2);
        assertThat(said.get(1)).doesNotContain("cannot be read");

        one.tell("full", 99, ENDS, moved(0, 0, 1));
        one.tell("full", 99, ENDS, NOWHERE);
        assertThat(said).hasSize(3);
    }

    @Test
    void belowTheFirstStepItStartsOver_evenWhenTheInstanceThatToldIsGone_andOtherAccountsKeepTheirs() {
        one.tell("full", 99, ENDS, moved(1, 0, 0));
        one.tell("second", 99, ENDS, moved(1, 0, 0));
        assertThat(said).hasSize(2);

        instance().roomAgain("full");

        other.tell("full", 98, ENDS, moved(1, 0, 0));
        other.tell("second", 99, ENDS, moved(1, 0, 0));
        assertThat(said).hasSize(3);
        assertThat(said.get(2)).contains("account full is at 98%");
    }

    @Test
    void anAccountThatStaysBelowDoesNotTakeAwayWhatAnotherInstanceHasJustMarked() {
        one.roomAgain("full");
        other.tell("full", 98, ENDS, moved(1, 0, 0));

        one.roomAgain("full");
        other.tell("full", 98, ENDS, moved(1, 0, 0));

        assertThat(said).hasSize(1);
    }
}
