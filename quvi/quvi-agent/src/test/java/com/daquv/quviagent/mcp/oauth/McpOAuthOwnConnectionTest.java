package com.daquv.quviagent.mcp.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * invariant — a person connects again to a server as another account without losing the connection they have until the
 * new consent is done, and drops only their own connection; a record of a connection holds no part of the server's address.
 *
 * Rule: PID-I37, BND-C3, MSV-I17
 */
class McpOAuthOwnConnectionTest {

    private final McpOAuthFixture f = new McpOAuthFixture();

    @Test
    void connectingAgainKeepsTheConnectionUntilTheNewConsentIsDoneAndThenReplacesIt() {
        URI server = URI.create(McpOAuthFixture.SERVER);
        f.tokenAnswer = form -> McpOAuthFixture.tokens(jwt("first"), "refresh-1");
        f.consent("user1");
        String link = f.service.reconnect("user1", server);
        assertThat(f.service.connection("user1", server)).contains(new McpOAuthService.Connection("first"));

        f.tokenAnswer = form -> McpOAuthFixture.tokens(jwt("second"), "refresh-2");
        McpOAuthService.AuthorizationStart start = f.service.startAuthorization(
                f.service.resolveTicket(McpOAuthFixture.ticketOf(link)));
        assertThat(f.service.connection("user1", server)).contains(new McpOAuthService.Connection("first"));
        String state = McpOAuthFixture.queryOf(start.authorizeUrl()).get("state");
        f.service.completeCallback(state, "code", Map.of(McpOAuthService.cookieName(McpOAuthFixture.SERVER),
                f.service.browserBinding(state)));

        assertThat(f.service.connection("user1", server)).contains(new McpOAuthService.Connection("second"));
        assertThat(f.grants.findAll()).hasSize(1);
    }

    @Test
    void disconnectingDropsOnlyThatPersonsConnection() {
        URI server = URI.create(McpOAuthFixture.SERVER);
        f.service.setRegisteredName(url -> Optional.of("tickets"));
        f.consent("user1");
        f.consent("user2");

        assertThat(f.service.disconnect("user1", server)).isTrue();
        assertThat(f.service.disconnect("user1", server)).isFalse();

        assertThat(f.service.connection("user1", server)).isEmpty();
        assertThat(f.service.connection("user2", server)).as("an opaque token names no account")
                .contains(new McpOAuthService.Connection(null));
        assertThat(f.refusals).as("each line names the server, never the account there").containsExactly(
                "user1|MCP_CONNECTION_CHANGED|mcp-server:tickets|connect", "user2|MCP_CONNECTION_CHANGED|mcp-server:tickets|connect",
                "user1|MCP_CONNECTION_CHANGED|mcp-server:tickets|disconnect");
    }

    @Test
    void aConnectionAnAdministratorDropsIsRecordedWithWhoseItWas() {
        URI server = URI.create(McpOAuthFixture.SERVER);
        f.service.setRegisteredName(url -> Optional.of("tickets"));
        f.consent("user1");

        assertThat(f.service.disconnect("root", "user1", server)).isTrue();

        assertThat(f.service.connection("user1", server)).isEmpty();
        assertThat(f.refusals).last().isEqualTo("root|MCP_CONNECTION_CHANGED|mcp-server:tickets|disconnect:user1");
    }

    // 사람이 스스로 등록한 서버가 어디 있는지는 그 사람만 본다.
    @Test
    void aConnectionToOnesOwnServerIsRecordedByItsNameAndNeverByItsAddress() {
        f.service.setPersonalName((person, url) -> "user1".equals(person) && McpOAuthFixture.SERVER.equals(url)
                ? Optional.of("my_notes") : Optional.empty());
        f.consent("user1");
        f.expireIn("user1", 0);
        f.tokenAnswer = McpOAuthFixture.failing(400, "{\"error\":\"invalid_grant\"}");
        assertThat(f.service.accessToken("user1", McpOAuthFixture.SERVER)).isEmpty();

        f.tokenAnswer = form -> McpOAuthFixture.tokens("access-2", "refresh-2");
        f.consent("user2");

        assertThat(f.refusals).containsExactly("user1|MCP_CONNECTION_CHANGED|mcp-server:my_notes|connect",
                "user1|MCP_CONNECTION_CHANGED|mcp-server:my_notes|refused",
                "user2|MCP_CONNECTION_CHANGED|mcp-server:not_registered|connect");
    }

    private static String jwt(String sub) {
        return "e30." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"sub\":\"" + sub + "\"}").getBytes(StandardCharsets.UTF_8)) + ".sig";
    }
}
