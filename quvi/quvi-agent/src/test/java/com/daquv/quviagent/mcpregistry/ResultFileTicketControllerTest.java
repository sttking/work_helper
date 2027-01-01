package com.daquv.quviagent.mcpregistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.identity.RegisteredServerTokens;
import com.daquv.quviagent.mcp.McpServer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — the ticket a result file link opens with is minted only for a signed-in person, only for the data
 * surface of a registered server that trusts quring, and lives a minute. With no such server there is no ticket.
 *
 * Rule: AR-C15
 */
class ResultFileTicketControllerTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DATA = "https://data.example/mcp/data";

    private final IdentityVerifier verifier = mock(IdentityVerifier.class);
    private final McpServers servers = mock(McpServers.class);
    private final RegisteredServerTokens tokens = mock(RegisteredServerTokens.class);
    private MockMvc mvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<IdentityVerifier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(verifier);
        when(verifier.verify("Bearer person")).thenReturn(Optional.of(new PersonKey("ada")));
        when(verifier.verify(anyString())).thenAnswer(inv -> "Bearer person".equals(inv.getArgument(0))
                ? Optional.of(new PersonKey("ada")) : Optional.empty());
        mvc = MockMvcBuilders.standaloneSetup(new ResultFileTicketController(provider, servers, tokens)).build();
    }

    private MockHttpServletResponse ask(String auth) throws Exception {
        var request = post("/api/result-file-ticket");
        if (auth != null) {
            request.header("Authorization", auth);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    @Test
    void aSignedInPersonGetsATicketMintedForTheDataSurfaceThatLivesAMinute() throws Exception {
        when(servers.attachable()).thenReturn(List.of(new McpServer("erp", URI.create("https://erp.example/mcp"), false, true),
                new McpServer("quvi-data", URI.create(DATA + "/"), true, true)));
        when(tokens.mintFor("ada", DATA, Set.of(), Duration.ofSeconds(60))).thenReturn(Optional.of("jwt-ada"));

        MockHttpServletResponse answer = ask("Bearer person");

        assertThat(answer.getStatus()).isEqualTo(200);
        assertThat(answer.getHeader("Cache-Control")).isEqualTo("no-store");
        JsonNode body = JSON.readTree(answer.getContentAsString());
        assertThat(body.path("ticket").asText()).isEqualTo("jwt-ada");
        assertThat(body.path("expiresIn").asLong()).isEqualTo(60);
    }

    @Test
    void nobodySignedInGetsNoTicketAndNothingIsMinted() throws Exception {
        assertThat(ask(null).getStatus()).isEqualTo(401);
        assertThat(ask("Bearer forged").getStatus()).isEqualTo(401);

        verify(tokens, never()).mintFor(anyString(), anyString(), any(), any(Duration.class));
    }

    @Test
    void aDeploymentWhoseDataServerAsksForThePersonsOwnGrantHasNoTicket() throws Exception {
        when(servers.attachable()).thenReturn(List.of(new McpServer("quvi-data", URI.create(DATA), true, false)));

        assertThat(ask("Bearer person").getStatus()).isEqualTo(503);

        verify(tokens, never()).mintFor(anyString(), anyString(), any(), any(Duration.class));
    }

    @Test
    void withNoServerRegisteredThereIsNoTicket() throws Exception {
        when(servers.attachable()).thenReturn(List.of());

        assertThat(ask("Bearer person").getStatus()).isEqualTo(503);
    }

    @Test
    void twoDataServersAreToldApartByTheName() throws Exception {
        when(servers.attachable()).thenReturn(List.of(new McpServer("other", URI.create("https://other.example/mcp/data"), true, true),
                new McpServer("quvi-data", URI.create(DATA), true, true)));
        when(tokens.mintFor(eq("ada"), eq(DATA), any(), any(Duration.class))).thenReturn(Optional.of("jwt-ada"));

        assertThat(ask("Bearer person").getStatus()).isEqualTo(200);

        when(servers.attachable()).thenReturn(List.of(new McpServer("one", URI.create("https://one.example/mcp/data"), true, true),
                new McpServer("two", URI.create("https://two.example/mcp/data"), true, true)));

        assertThat(ask("Bearer person").getStatus()).isEqualTo(503);
    }

    @Test
    void anAccountThatCannotBeUsedIsRefused() throws Exception {
        when(servers.attachable()).thenReturn(List.of(new McpServer("quvi-data", URI.create(DATA), true, true)));
        when(tokens.mintFor(anyString(), anyString(), any(), any(Duration.class))).thenReturn(Optional.empty());

        assertThat(ask("Bearer person").getStatus()).isEqualTo(403);
    }

    @Test
    void theDoorTakesPostOnly() throws Exception {
        assertThat(mvc.perform(get("/api/result-file-ticket")).andReturn().getResponse().getStatus()).isEqualTo(405);
    }
}
