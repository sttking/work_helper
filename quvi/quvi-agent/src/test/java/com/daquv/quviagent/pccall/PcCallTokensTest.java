package com.daquv.quviagent.pccall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcpregistry.McpServers;
import com.daquv.quviagent.store.SessionOwners;

/**
 * invariant — a turn's value for a registered server is made only for a server whose registration the person's permissions let
 * create PC calls, only for the person who made the conversation, and is read back only while all of that still holds and it has not run out.
 *
 * Rule: SHL-C13
 */
class PcCallTokensTest {

    private static final McpServer OPS = new McpServer("ops", URI.create("https://ops.internal/mcp"), false, true);
    private static final String AUDIENCE = "https://ops.internal/mcp";
    private static final Duration LIMIT = Duration.ofMinutes(10);

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-21T00:00:00Z"));
    private final McpServers servers = mock(McpServers.class);
    private final SessionOwners owners = mock(SessionOwners.class);
    private final PcCallTokens tokens;

    PcCallTokensTest() {
        DeploymentSecrets secrets = mock(DeploymentSecrets.class);
        when(secrets.derive(anyString(), anyString())).thenReturn(new byte[32]);
        Clock clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        tokens = new PcCallTokens(new SignedPayloads(secrets, clock), servers, owners);
        when(servers.attachable()).thenReturn(List.of(OPS));
        when(servers.scopesHeld("maker", "ops")).thenReturn(Set.of("pc.call"));
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ACTIVE)));
    }

    @Test
    void theMakerOfAConversationGetsAValueForAServerThatMayCreateCallsAndItReadsBackAsThatTurn() {
        String token = tokens.mint("maker", "s1", AUDIENCE, LIMIT);

        assertThat(token).isNotBlank();
        assertThat(tokens.verify(token)).contains(new PcCallTokens.Turn("maker", "s1", "ops"));
    }

    @Test
    void noValueIsMadeWithoutTheScopeForAnUnknownServerOrForAPersonWhoDidNotMakeTheConversation() {
        when(servers.scopesHeld("guest", "ops")).thenReturn(Set.of("pc.call"));

        assertThat(tokens.mint("maker", "s1", "https://other.internal/mcp", LIMIT)).as("not a registered server").isNull();
        assertThat(tokens.mint("guest", "s1", AUDIENCE, LIMIT)).as("not the maker of the conversation").isNull();
        when(servers.scopesHeld("maker", "ops")).thenReturn(Set.of("tools.read"));
        assertThat(tokens.mint("maker", "s2", AUDIENCE, LIMIT)).as("the person does not hold the scope").isNull();
        assertThat(tokens.mint(null, "s1", AUDIENCE, LIMIT)).isNull();
    }

    @Test
    void aValueStopsWorkingWhenTheRegistrationThePermissionOrTheConversationChanges() {
        String token = tokens.mint("maker", "s1", AUDIENCE, LIMIT);

        when(servers.scopesHeld("maker", "ops")).thenReturn(Set.of());
        assertThat(tokens.verify(token)).as("permission withdrawn").isEmpty();
        when(servers.scopesHeld("maker", "ops")).thenReturn(Set.of("pc.call"));
        when(servers.attachable()).thenReturn(List.of());
        assertThat(tokens.verify(token)).as("server removed").isEmpty();
        when(servers.attachable()).thenReturn(List.of(OPS));
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ENDED)));
        assertThat(tokens.verify(token)).as("conversation ended").isEmpty();
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ACTIVE)));
        assertThat(tokens.verify(token)).as("all back").isPresent();
    }

    @Test
    void aValueLastsForTheToolCallsTimeAndTheWholeWaitOfTheCallItMakes() {
        String first = tokens.mint("maker", "s1", AUDIENCE, LIMIT);
        String unlimited = tokens.mint("maker", "s1", AUDIENCE, Duration.ZERO);

        now.set(now.get().plus(LIMIT).plus(PcCalls.WAIT).plus(PcCalls.RESULT_WAIT));
        assertThat(tokens.verify(first)).as("approved late, and the work ran long").isPresent();

        now.set(now.get().plus(Duration.ofHours(2)));
        assertThat(tokens.verify(first)).isEmpty();
        assertThat(tokens.verify(unlimited)).as("a deployment with no limit on a tool call").isPresent();

        now.set(now.get().plus(Duration.ofDays(1)));
        assertThat(tokens.verify(unlimited)).as("still ends").isEmpty();
    }

    @Test
    void aValueRunsOutAndNothingElseIsAValue() {
        String token = tokens.mint("maker", "s1", AUDIENCE, LIMIT);
        assertThat(tokens.verify(token)).isPresent();

        now.set(now.get().plus(LIMIT).plus(PcCalls.WHOLE_WAIT).plusSeconds(60));

        assertThat(tokens.verify(token)).isEmpty();
        assertThat(tokens.verify(null)).isEmpty();
        assertThat(tokens.verify("qpt.garbage.sig")).isEmpty();
        assertThat(tokens.verify("Bearer abc")).isEmpty();
    }
}
