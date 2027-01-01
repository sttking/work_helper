package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.coordination.PeerForward;
import com.daquv.quviagent.support.JsonMappers;

/** invariant — an instance that opens no turns runs no write itself, however the address of the write is spelled. */
class ForwardFilterPathTest {

    @ParameterizedTest
    @ValueSource(strings = {"/api/sessions", "/%61pi/sessions", "/api;x=1/sessions", "/%61pi/sessions/s1/messages"})
    void aWriteIsNotRunByAnInstanceThatOpensNoTurns(String path) throws Exception {
        InstanceRole role = mock(InstanceRole.class);
        when(role.opensTurns()).thenReturn(false);
        when(role.addressOfHolder()).thenReturn(Optional.empty());
        TurnPlace place = mock(TurnPlace.class);
        when(place.elsewhere("s1")).thenReturn(Optional.empty());
        ForwardFilter filter = new ForwardFilter(role, new AgentInstance("a", "a1"), mock(PeerForward.class),
                mock(SessionService.class), place, List.of(), JsonMappers.DEFAULT);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(new MockHttpServletRequest("POST", path), response, chain);

        assertThat(chain.getRequest()).as("the write did not reach a handler here").isNull();
        assertThat(response.getStatus()).isEqualTo(503);
    }
}
