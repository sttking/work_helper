package com.daquv.quviagent.mcp.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.mcp.McpClientException;

/**
 * invariant — a grant is stored only when the authorization server's return comes back to the browser that opened the
 * consent link. Handing the authorization server's address, taken without following the redirect, to someone else
 * stores nothing under the person the link named, and the state it carried dies on that attempt.
 *
 * Rule: PID-I37
 */
class McpOAuthCallbackBrowserBindingTest {

    private final McpOAuthFixture f = new McpOAuthFixture();

    private McpOAuthService.AuthorizationStart start(String person) {
        String ticket = McpOAuthFixture.ticketOf(f.service.consentUrl(person, McpOAuthFixture.SERVER));
        return f.service.startAuthorization(f.service.resolveTicket(ticket));
    }

    private static String stateOf(McpOAuthService.AuthorizationStart start) {
        return McpOAuthFixture.queryOf(start.authorizeUrl()).get("state");
    }

    @Test
    void theStartSetsAShortLivedHttpOnlyLaxCookieWithoutAPath() {
        String cookie = start("user1").browserCookie();

        assertThat(cookie).startsWith(McpOAuthService.cookieName(McpOAuthFixture.SERVER) + "=")
                .contains("Max-Age=600").contains("HttpOnly").contains("SameSite=Lax").contains("Secure")
                .doesNotContain("Path=");
    }

    @Test
    void theReturnToTheBrowserThatStartedStoresTheGrantForTheLinksPerson() {
        McpOAuthService.AuthorizationStart start = start("user1");
        String state = stateOf(start);
        String value = start.browserCookie().substring(start.browserCookie().indexOf('=') + 1,
                start.browserCookie().indexOf(';'));

        f.service.completeCallback(state, "code-1", Map.of(McpOAuthService.cookieName(McpOAuthFixture.SERVER), value));

        assertThat(f.grantOf("user1").getUserId()).isEqualTo("user1");
    }

    @Test
    void aReturnWithoutTheStartingBrowsersCookieIsRefusedAndBurnsTheState() {
        String state = stateOf(start("user1"));

        assertThatThrownBy(() -> f.service.completeCallback(state, "code-1", Map.of()))
                .isInstanceOf(McpClientException.class);
        assertThat(f.grants.rows).isEmpty();
        assertThatThrownBy(() -> f.service.completeCallback(state, "code-1",
                Map.of(McpOAuthService.cookieName(McpOAuthFixture.SERVER), f.service.browserBinding(state))))
                .as("the state is gone").isInstanceOf(McpClientException.class);
        assertThat(f.tokenForms).as("no code was exchanged").isEmpty();
    }

    @Test
    void aReturnCarryingAnotherConsentsCookieIsRefused() {
        String mine = stateOf(start("user1"));
        String theirs = stateOf(start("user2"));

        assertThatThrownBy(() -> f.service.completeCallback(mine, "code-1",
                Map.of(McpOAuthService.cookieName(McpOAuthFixture.SERVER), f.service.browserBinding(theirs))))
                .isInstanceOf(McpClientException.class);
        assertThat(f.grants.rows).isEmpty();
    }

    @Test
    void aConsentTicketIsNotAStateTheReturnCanUse() {
        String ticket = McpOAuthFixture.ticketOf(f.service.consentUrl("user1", McpOAuthFixture.SERVER));
        String handle = f.auths.rows.keySet().iterator().next();

        assertThatThrownBy(() -> f.service.completeCallback(handle, "code-1",
                Map.of(McpOAuthService.cookieName(McpOAuthFixture.SERVER), f.service.browserBinding(handle))))
                .isInstanceOf(McpClientException.class);
        assertThat(f.service.resolveTicket(ticket).person()).as("the pending consent is untouched").isEqualTo("user1");
    }
}
