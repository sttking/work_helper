package com.daquv.quviagent.mcpregistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.daquv.quviagent.identity.RegisteredServerTokens;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpKeyRequired;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.oauth.McpOAuthService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;

/**
 * invariant — the token a person calls a registered MCP Server with follows how the server was registered: a server that
 * trusts quring as its authorization server gets a token quring mints that names that one server and
 * carries only the scopes the person holds at that call; any other server — an unregistered address included — gets the
 * grant the person gave at the server's own authorization server, and none yet ends the call with the consent link. A
 * server called with the person's own key gets that person's key, and none yet is the person's to register, not an error
 * of quring's. That key goes out in the header and after the prefix the registration names, on every request.
 */
class RegistryMcpTokensTest {

    private static final URI TRUSTING = URI.create("https://erp.example/mcp/");
    private static final URI OTHER = URI.create("https://data.example/mcp/data");

    private final McpServers servers = mock(McpServers.class);
    private final McpOAuthService grants = mock(McpOAuthService.class);
    private final RegisteredServerTokens minted = mock(RegisteredServerTokens.class);
    private final RegistryMcpTokens tokens = new RegistryMcpTokens(servers, grants, minted);

    RegistryMcpTokensTest() {
        when(servers.attachable()).thenReturn(List.of(new McpServer("erp", TRUSTING, false, true),
                new McpServer("quvi-data", OTHER, true, false)));
        when(servers.scopesHeld("ada", "erp")).thenReturn(Set.of("erp.orders.read"));
        when(minted.mintFor(anyString(), anyString(), any())).thenReturn(Optional.empty());
        when(minted.mintFor("ada", "https://erp.example/mcp", Set.of("erp.orders.read")))
                .thenReturn(Optional.of("minted-ada"));
        when(grants.token("ada", OTHER)).thenReturn("grant-ada");
    }

    @Test
    void aServerThatTrustsTheQuringIsCalledWithATokenMintedForItsAddressAndTheScopesThePersonHolds() {
        assertThat(tokens.token("ada", URI.create("https://erp.example/mcp"))).isEqualTo("minted-ada");
        assertThat(tokens.token("ada", TRUSTING)).as("a trailing slash is the same server").isEqualTo("minted-ada");
        assertThat(tokens.token("bo", TRUSTING)).as("bo holds no scope of it, so no token").isNull();
    }

    @Test
    void anyOtherServerIsCalledWithThePersonsOwnGrantAndWithoutOneEndsInTheConsentLink() {
        assertThat(tokens.token("ada", OTHER)).isEqualTo("grant-ada");

        when(grants.token("bo", OTHER)).thenThrow(new McpConsentRequired("quvi-data", "https://quring.example/consent"));
        assertThatThrownBy(() -> tokens.token("bo", OTHER)).isInstanceOf(McpConsentRequired.class);
    }

    @Test
    void aServerCalledWithThePersonsOwnKeyGetsThatKeyAndWithoutOneSaysItMustBeRegistered() {
        URI keyed = URI.create("https://keyed.example/mcp");
        when(servers.attachable()).thenReturn(List.of(
                new McpServer("keyed", keyed, false, false, McpAuthMode.PERSONAL_KEY, null, null)));
        when(servers.personalSecret("keyed", "ada")).thenReturn(Optional.of("key-ada"));
        when(servers.personalSecret("keyed", "bo")).thenReturn(Optional.empty());

        assertThat(tokens.token("ada", keyed)).isEqualTo("key-ada");
        assertThatThrownBy(() -> tokens.token("bo", keyed)).isInstanceOf(McpKeyRequired.class)
                .hasMessageContaining("keyed");
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
            "X-API-Key,     -,      key-ada,        key-ada",
            "X-API-Key,     Token,  key-ada,        Token key-ada",
            "Authorization, ApiKey, key-ada,        ApiKey key-ada",
            "Authorization, token=, key-ada,        token=key-ada",
            "Authorization, Bearer, key-ada,        Bearer key-ada",
            "Authorization, Bearer, Bearer key-ada, Bearer key-ada",
            "Authorization, -,      key-ada,        Bearer key-ada",
            "-,             -,      key-ada,        Bearer key-ada"})
    void thePersonsKeyGoesInTheHeaderAndAfterThePrefixTheRegistrationNames(String name, String prefix, String key,
                                                                           String sent) throws IOException {
        ObjectMapper json = new ObjectMapper();
        List<Headers> received = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", ex -> {
            received.add(ex.getRequestHeaders());
            JsonNode request = json.readTree(ex.getRequestBody());
            byte[] body = json.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", request.get("id"),
                    "result", Map.of("tools", List.of())));
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try {
            URI keyed = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
            when(servers.attachable()).thenReturn(List.of(
                    new McpServer("keyed", keyed, false, false, McpAuthMode.PERSONAL_KEY, name, prefix)));
            when(servers.personalSecret("keyed", "ada")).thenReturn(Optional.of(key));

            HttpMcpClient.stateless(keyed, tokens.supplier("ada", keyed)).listTools();
        } finally {
            server.stop(0);
        }

        String header = name == null ? "Authorization" : name;
        assertThat(received).isNotEmpty().allSatisfy(headers -> {
            assertThat(headers.get(header)).containsExactly(sent);
            if (!"Authorization".equals(header)) {
                assertThat(headers.containsKey("Authorization")).isFalse();
            }
        });
    }
}
