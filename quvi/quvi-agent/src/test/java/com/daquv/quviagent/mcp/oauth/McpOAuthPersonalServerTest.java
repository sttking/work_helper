package com.daquv.quviagent.mcp.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import com.daquv.quviagent.mcp.PcRoute;

/**
 * boundary — signing in at a server a person registered for themselves: every request of the exchange takes that server's
 * guarded way, and a link of this deployment never sends a browser straight to an address anybody could have registered -
 * the page names the host and the person goes on by hand.
 *
 * Rule: MSV-I19 · MSV-I23
 */
class McpOAuthPersonalServerTest {

    private final McpOAuthFixture f = new McpOAuthFixture();
    private final McpOAuthController controller = new McpOAuthController(f.service);

    @BeforeEach
    void theServerIsAPersonsOwn() {
        PcRoute guarded = mock(PcRoute.class);
        when(guarded.sessionId()).thenReturn("guarded");
        f.service.setPersonalRoutes((person, server) -> McpOAuthFixture.SERVER.equals(server) ? guarded : null);
    }

    private ResponseEntity<String> opened() {
        return controller.authorize(McpOAuthFixture.ticketOf(f.service.consentUrl("user1", McpOAuthFixture.SERVER)),
                new MockHttpServletRequest());
    }

    @Test
    void theLinkStopsAtAPageThatNamesTheHost() {
        ResponseEntity<String> page = opened();

        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page.getHeaders().getLocation()).isNull();
        assertThat(page.getBody()).contains("<b>as.example</b>").contains("href=\"" + McpOAuthFixture.ISSUER + "/authorize?");
        assertThat(page.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).contains("HttpOnly");
    }

    @Test
    void everyRequestOfTheExchangeTakesTheGuardedWay() {
        String[] cookie = opened().getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0].split("=", 2);
        String state = f.auths.rows.keySet().iterator().next();

        f.service.completeCallback(state, "code", Map.of(cookie[0], cookie[1]));

        assertThat(f.along).isNotEmpty().containsOnly("guarded");
        assertThat(f.tokenForms).hasSize(1);
    }

    @Test
    void anAuthorizationAddressThatIsNoWebPageIsNotMadeALink() {
        ResponseEntity<String> page = new McpOAuthController(serviceAnswering("javascript:alert(1)//"))
                .authorize("t", new MockHttpServletRequest());

        assertThat(page.getBody()).doesNotContain("javascript:").doesNotContain("href");
    }

    private static McpOAuthService serviceAnswering(String authorizeUrl) {
        McpOAuthService service = mock(McpOAuthService.class);
        McpOAuthService.Consent consent = new McpOAuthService.Consent("user1", McpOAuthFixture.SERVER, null, "h");
        when(service.resolveTicket("t")).thenReturn(consent);
        when(service.startAuthorization(consent)).thenReturn(new McpOAuthService.AuthorizationStart(authorizeUrl, "c=1", true));
        return service;
    }
}
