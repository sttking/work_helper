package com.daquv.quviagent.ops;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.ops.log.LogRing;
import com.daquv.quviagent.ops.log.LogSources;

/**
 * boundary — quring's own log ring is read through the same command language GetLog speaks (grep, head, tail, sort…), with a
 * secret a line might carry already masked before any command looks at it, and with "no line matched" told apart from "this ring
 * holds nothing". quring-web's lines come in through one door that fills only its own source.
 *
 * Rule: OBS-I12, OBS-I13, OBS-I14
 */
class QuringLogsTest {

    private static final String FAILED = "2026-12-19 11:02:03.456 WARN  [nativeloop-workflow] [wf-8b1cc15d] "
            + "c.d.q.a.a.n.NativeLoopSession - TURN FAILED workflow=wf-8b1cc15d session=conv-1 user=owner-1 kind=crash "
            + "cause=NoModelException: No model is registered. Authorization: Bearer abcdef1234567890xyz";

    private LogRing ring;
    private QuringLogs logs;

    @BeforeEach
    void setUp() {
        ring = new LogRing();
        logs = new QuringLogs(ring, new AgentInstance("instance-a", "boot-a"), 100, 2_000_000, "the-web-key");
    }

    @Test
    void aFailedTurnIsFoundByGrepWithItsCoordinatesAndRootCauseButNotTheSecretItCarried() {
        ring.append(LogSources.AGENT, "2026-12-19 11:02:00.000 INFO  [t] [] c.X - fine");
        ring.append(LogSources.AGENT, FAILED);

        QuringLogs.Read read = logs.read("agent", "grep 'TURN FAILED'", 10_000);

        assertThat(read.error()).isNull();
        assertThat(read.lineCount()).isEqualTo(1);
        assertThat(read.heldEvents()).isEqualTo(2);
        assertThat(read.instance()).isEqualTo("instance-a");
        assertThat(read.output()).contains("workflow=wf-8b1cc15d session=conv-1 user=owner-1 kind=crash")
                .contains("cause=NoModelException: No model is registered").doesNotContain("abcdef1234567890xyz");
    }

    @Test
    void aCommandCannotRecoverAMaskedSecretBecauseItRunsOnTheMaskedLines() {
        ring.append(LogSources.AGENT, FAILED);

        QuringLogs.Read read = logs.read("agent", "grep -o 'Authorization.*'", 10_000);

        assertThat(read.output()).contains("***").doesNotContain("abcdef");
        assertThat(logs.read("agent", "grep -c abcdef1234567890xyz", 10_000).output().strip()).isEqualTo("0");
    }

    @Test
    void anEmptyRingIsToldApartFromANoMatch() {
        assertThat(logs.read("web", "grep 'anything'", 10_000).heldEvents()).isZero();
        ring.append(LogSources.WEB, "a line");

        QuringLogs.Read read = logs.read("web", "grep 'no such text'", 10_000);

        assertThat(read.lineCount()).isZero();
        assertThat(read.heldEvents()).isEqualTo(1);
    }

    @Test
    void aSourceThatIsNotQuringsIsRefusedWithTheListOfThoseThatAre() {
        QuringLogs.Read read = logs.read("quvi", null, 10_000);

        assertThat(read.error()).contains("agent").contains("web");
    }

    @Test
    void aCommandThatIsNotInTheListIsRejectedNotRun() {
        QuringLogs.Read read = logs.read("agent", "rm -rf /", 10_000);

        assertThat(read.error()).contains("cat, head, tail");
    }

    @Test
    void theNewestLinesAreKeptWhenTheOutputOverflowsAndTheOmittedCountSaysHowMany() {
        for (int i = 0; i < 50; i++) {
            ring.append(LogSources.AGENT, "line-" + i + " " + "x".repeat(20));
        }

        QuringLogs.Read read = logs.read("agent", null, 200);

        assertThat(read.truncated()).isTrue();
        assertThat(read.omittedLines()).isPositive();
        assertThat(read.output()).contains("line-49").doesNotContain("line-0 ");
    }

    @Test
    void theWebDoorFillsOnlyTheWebSourceAndNeverTheAgentsOwn() {
        assertThat(logs.ingestWeb(List.of("web one", "web two"))).isEqualTo(2);

        assertThat(ring.snapshot(LogSources.WEB)).containsExactly("web one", "web two");
        assertThat(ring.snapshot(LogSources.AGENT)).isEmpty();
    }

    @Test
    void aBatchLargerThanTheRingKeepsOnlyWhatTheRingCouldHold() {
        logs = new QuringLogs(ring, new AgentInstance("a", "b"), 3, 2_000_000, "k");
        logs.applyLimits();

        assertThat(logs.ingestWeb(List.of("1", "2", "3", "4", "5"))).isEqualTo(3);
        assertThat(ring.snapshot(LogSources.WEB)).containsExactly("3", "4", "5");
    }

    @Test
    void theLinesOfOneTurnAreGatheredFromBothSourcesWithTheirSecretsMasked() {
        ring.append(LogSources.AGENT, FAILED);
        ring.append(LogSources.AGENT, "2026-12-19 11:02:04.000 INFO  [t] [wf-other] c.X - other turn");
        ring.append(LogSources.WEB, "web saw wf-8b1cc15d token=supersecretvalue123");

        List<String> lines = logs.eventsOf("wf-8b1cc15d", 10, 1_200);

        assertThat(lines).hasSize(2);
        assertThat(String.join("\n", lines)).contains("TURN FAILED").doesNotContain("supersecretvalue123")
                .doesNotContain("abcdef1234567890xyz").doesNotContain("other turn");
    }

    @Test
    void theWebDoorIsOnlyOpenWhereTheTwoServersSharedAKey() {
        assertThat(logs.webIntakeOn()).isTrue();
        assertThat(logs.acceptsWebKey("the-web-key")).isTrue();
        assertThat(logs.acceptsWebKey("another")).isFalse();
        assertThat(logs.acceptsWebKey(null)).isFalse();

        QuringLogs closed = new QuringLogs(ring, new AgentInstance("a", "b"), 100, 1000, "");
        assertThat(closed.webIntakeOn()).isFalse();
        assertThat(closed.acceptsWebKey("")).isFalse();
    }
}
