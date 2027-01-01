package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.mcp.McpCall;
import com.daquv.quviagent.nativeapp.LinkHolder;
import com.daquv.quviagent.pccall.PcCallTokens;

/**
 * invariant — a new PC call belongs to the instance that holds the app of the person whose PC it runs on: the maker of the token's
 * conversation, not whoever asks. A token that is not ours, an app linked nowhere and a deployment of one instance name nobody.
 *
 * Rule: RD-A10
 */
class NewPcCallOwnerTest {

    private static final AgentInstance OTHER = new AgentInstance("a", "a1");

    private final InstanceRole role = mock(InstanceRole.class);
    private final RemoteCalls remote = mock(RemoteCalls.class);
    private final PcCallTokens tokens = mock(PcCallTokens.class);
    private final LinkHolder holder = mock(LinkHolder.class);
    private final NewPcCallOwner owner = new NewPcCallOwner(role, remote, tokens, holder);

    @BeforeEach
    void setUp() {
        when(role.shared()).thenReturn(true);
        when(remote.caller("Bearer conversation")).thenReturn(Optional.of(new RemoteCalls.Caller("s1", "maker", "guest")));
        when(tokens.verify("turn")).thenReturn(Optional.of(new PcCallTokens.Turn("maker", "s1", "ops")));
        when(holder.of("maker")).thenReturn(Optional.of(OTHER));
    }

    private Optional<AgentInstance> asked(String method, String path, String conversation, String turn) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        if (conversation != null) {
            request.addHeader("Authorization", conversation);
        }
        if (turn != null) {
            request.addHeader(McpCall.TURN_HEADER, turn);
        }
        return owner.of(request);
    }

    @Test
    void aNewCallGoesWhereTheMakersAppIs() {
        for (String path : List.of("/remote/exec", "/remote/pull", "/remote/push", "/remote/secret")) {
            assertThat(asked("POST", path, "Bearer conversation", null)).as(path).contains(OTHER);
            assertThat(asked("POST", path, "Bearer forged", null)).as(path).isEmpty();
        }
        assertThat(asked("POST", "/api/pc-calls", null, "turn")).contains(OTHER);
        // The server hands these to the same handlers, so the owner is the same.
        assertThat(asked("POST", "/remote/%65xec", "Bearer conversation", null)).contains(OTHER);
        assertThat(asked("POST", "/%61pi/pc-calls;x=1", null, "turn")).contains(OTHER);
        assertThat(asked("POST", "/api/pc-calls", null, "forged")).isEmpty();
        assertThat(asked("GET", "/remote/dirs", "Bearer conversation", null)).isEmpty();
    }

    @Test
    void anAppLinkedNowhereAndASingleInstanceNameNobody() {
        when(holder.of("maker")).thenReturn(Optional.empty());
        assertThat(asked("POST", "/remote/exec", "Bearer conversation", null)).isEmpty();

        when(holder.of("maker")).thenReturn(Optional.of(OTHER));
        when(role.shared()).thenReturn(false);
        assertThat(asked("POST", "/remote/exec", "Bearer conversation", null)).isEmpty();
    }
}
