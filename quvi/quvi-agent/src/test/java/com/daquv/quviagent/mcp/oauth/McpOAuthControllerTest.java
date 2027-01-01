package com.daquv.quviagent.mcp.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import jakarta.servlet.http.Cookie;

/**
 * incident — a consent start without a ticket once took its person from whatever sign-in the browser held, so a shared
 * account became the owner of someone else's grant (quvi-data, 2026-06-08, ported). The start takes its person only from
 * the ticket: without one, or with one that does not open, it refuses on a page and starts nothing; with a good one it
 * redirects to the authorization server; an authorization server that cannot be reached ends on a page, not an error.
 *
 * Rule: PID-I37
 */
class McpOAuthControllerTest {

    private final McpOAuthFixture f = new McpOAuthFixture();
    private final McpOAuthController controller = new McpOAuthController(f.service);

    @Test
    void aStartWithoutATicketIsRefusedAndStartsNothing() {
        for (String missing : new String[] {null, "", " "}) {
            ResponseEntity<String> page = controller.authorize(missing, new MockHttpServletRequest());

            assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(page.getBody()).contains("유효하지 않은 인증 요청입니다");
            assertThat(page.getHeaders().getLocation()).isNull();
        }
        assertThat(f.auths.rows).isEmpty();
    }

    @Test
    void aTicketThatDoesNotOpenIsRefused() {
        ResponseEntity<String> page = controller.authorize("mcp-consent.e30.AAAA", new MockHttpServletRequest());

        assertThat(page.getBody()).contains("인증 요청이 만료되었거나 유효하지 않습니다");
        assertThat(page.getHeaders().getLocation()).isNull();
    }

    @Test
    void aGoodTicketRedirectsToTheAuthorizationServerForItsPerson() {
        String ticket = McpOAuthFixture.ticketOf(f.service.consentUrl("user1", McpOAuthFixture.SERVER));

        ResponseEntity<String> redirect = controller.authorize(ticket, new MockHttpServletRequest());

        assertThat(redirect.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(redirect.getHeaders().getLocation().toString()).startsWith(McpOAuthFixture.ISSUER + "/authorize?");
        assertThat(redirect.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).contains("HttpOnly");
        assertThat(f.auths.rows.values()).singleElement().satisfies(a -> assertThat(a.getUserId()).isEqualTo("user1"));
    }

    @Test
    void anUnreachableAuthorizationServerEndsOnAGuidancePage() {
        f.documents.clear();
        String ticket = McpOAuthFixture.ticketOf(f.service.consentUrl("user1", McpOAuthFixture.SERVER));

        ResponseEntity<String> page = controller.authorize(ticket, new MockHttpServletRequest());

        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page.getBody()).contains("인증 서버에 연결하지 못했습니다").contains("오류 ID");
    }

    @Test
    void aLinkOpenedAgainInTheSameBrowserGoesToTheAuthorizationServerAgain() {
        String ticket = McpOAuthFixture.ticketOf(f.service.consentUrl("user1", McpOAuthFixture.SERVER));
        ResponseEntity<String> first = controller.authorize(ticket, new MockHttpServletRequest());
        String[] cookie = first.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0].split("=", 2);
        MockHttpServletRequest again = new MockHttpServletRequest();
        again.setCookies(new Cookie(cookie[0], cookie[1]));

        assertThat(controller.authorize(ticket, again).getHeaders().getLocation()).isEqualTo(first.getHeaders().getLocation());
        assertThat(controller.authorize(ticket, new MockHttpServletRequest()).getBody()).contains("한 번만");
    }
}
