package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.apps.InMemoryAppConfirmationUses;
import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.mcp.Elicitation;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpServer;

/**
 * invariant — a screen tool's question handed to the caller's screen opens only for that person, in that session and
 * Workflow, for that tool, those arguments and that question, and only until it expires; anything else is a question
 * the relay never asked, and another person's is told apart so it can be recorded. quring's own question is used once,
 * and only for the server it named.
 */
class ScreenAsksTest {

    private static final Map<String, Object> ARGS = Map.of("id", 31L);
    private static final McpCallResult.InputRequired ASK = new McpCallResult.InputRequired("decision",
            new Elicitation(Elicitation.FORM, "Delete 'Monthly sales'?", Map.of("type", "object",
                    "properties", Map.of("choice", Map.of("type", "string"), "text", Map.of("type", "string")))),
            "qd1.state");

    private final MutableClock clock = new MutableClock();
    private final ScreenAsks asks;

    ScreenAsksTest() {
        DeploymentSecrets secrets = mock(DeploymentSecrets.class);
        when(secrets.derive(anyString(), anyString())).thenReturn(new byte[32]);
        asks = new ScreenAsks(new SignedPayloads(secrets, clock), clock, Duration.ofMinutes(30),
                new InMemoryAppConfirmationUses(clock));
    }

    private ScreenAsks.Opened open(ScreenAsks.Pending p, String person, String session, String workflow, String tool,
                                   Map<String, Object> args, String state) {
        return asks.open(p.token(), state, person, session, workflow, tool, args);
    }

    @Test
    void itOpensForTheCallerOnTheSameCallUntilItExpires() {
        ScreenAsks.Pending p = asks.issue("ada", "s-1", "w-1", "DeleteSavedSql", ARGS, ASK, "call-1");

        assertThat(p.message()).isEqualTo("Delete 'Monthly sales'?");
        assertThat(p.state()).isEqualTo("qd1.state");
        assertThat(open(p, "ada", "s-1", "w-1", "DeleteSavedSql", Map.of("id", 31L), "qd1.state"))
                .isInstanceOfSatisfying(ScreenAsks.Opened.Valid.class, v -> {
                    assertThat(v.id()).isEqualTo(p.id());
                    assertThat(v.inputKey()).isEqualTo("decision");
                    assertThat(v.callId()).isEqualTo("call-1");
                    assertThat(v.fields()).containsExactlyInAnyOrder("choice", "text");
                });

        clock.advance(Duration.ofMinutes(31));
        assertThat(open(p, "ada", "s-1", "w-1", "DeleteSavedSql", ARGS, "qd1.state"))
                .isInstanceOf(ScreenAsks.Opened.Expired.class);
    }

    @Test
    void anotherPersonIsToldApartAndEverythingElseIsUnknown() {
        ScreenAsks.Pending p = asks.issue("ada", "s-1", null, "DeleteSavedSql", ARGS, ASK, "call-1");

        assertThat(open(p, "bob", "s-1", null, "DeleteSavedSql", ARGS, "qd1.state"))
                .isInstanceOfSatisfying(ScreenAsks.Opened.NotYours.class, n -> assertThat(n.id()).isEqualTo(p.id()));
        for (ScreenAsks.Opened opened : List.of(
                open(p, "ada", "s-2", null, "DeleteSavedSql", ARGS, "qd1.state"),
                open(p, "ada", "s-1", "w-9", "DeleteSavedSql", ARGS, "qd1.state"),
                open(p, "ada", "s-1", null, "ShareSavedSql", ARGS, "qd1.state"),
                open(p, "ada", "s-1", null, "DeleteSavedSql", Map.of("id", 32L), "qd1.state"),
                open(p, "ada", "s-1", null, "DeleteSavedSql", ARGS, "qd1.other"),
                asks.open(p.token() + "x", "qd1.state", "ada", "s-1", null, "DeleteSavedSql", ARGS),
                asks.open("qsa1.forged.sig", "qd1.state", "ada", "s-1", null, "DeleteSavedSql", ARGS))) {
            assertThat(opened).isInstanceOf(ScreenAsks.Opened.Unknown.class);
        }
    }

    @Test
    void quringsOwnQuestionIsUsedOnceAndOnlyForTheServerItNamed() {
        McpServer erp = new McpServer("erp", URI.create("https://erp.example/mcp"), false, false);
        McpServer moved = new McpServer("erp", URI.create("https://other.example/mcp"), false, false);
        ScreenAsks.Pending p = asks.issueOwn("ada", "s-1", null, "CloseOrder", ARGS, erp, "CloseOrder (erp)",
                Map.of("type", "object", "properties", Map.of("choice", Map.of("type", "string"))));

        assertThat(open(p, "ada", "s-1", null, "CloseOrder", ARGS, p.state()))
                .isInstanceOfSatisfying(ScreenAsks.Opened.Valid.class, own -> {
                    assertThat(own.own()).isTrue();
                    assertThat(asks.spend(own, moved)).as("the name now stands at another address").isFalse();
                    assertThat(asks.spend(own, erp)).isTrue();
                    assertThat(asks.spend(own, erp)).as("a second answer").isFalse();
                });
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-16T00:00:00Z");

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
