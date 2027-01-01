package com.daquv.quviagent.mcp.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.net.URI;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import com.daquv.quviagent.mcp.McpConsentRequired;

/**
 * invariant — a registered server whose authorization server takes neither Dynamic Client Registration nor Client ID Metadata
 * Documents is consented to through the client registered there in advance: that client id is the one sent to the
 * authorization and token endpoints, its secret goes only to the token endpoint, its scope is asked for at the authorization,
 * and quring registers nothing. With none named, no consent link is given for such a server: the reason stands in its place,
 * and a link given before says it too. A server whose authorization server cannot be read now still gets its link. A server
 * without one still becomes a client by itself, and asks for no scope.
 * Rule: PID-I5
 */
class McpOAuthPreRegisteredClientTest {

    @Test
    void a_pre_registered_client_is_used_and_nothing_is_registered() {
        McpOAuthFixture f = new McpOAuthFixture(false, false);
        f.service.setPreRegistered(url -> McpOAuthFixture.SERVER.equals(url)
                ? Optional.of(new OAuthClientRegistration("quring", "s3cret", "mcp-fuse"))
                : Optional.empty());

        McpOAuthService.AuthorizationStart start = f.service.startAuthorization(
                f.service.resolveTicket(McpOAuthFixture.ticketOf(f.service.consentUrl("user1", McpOAuthFixture.SERVER))));
        Map<String, String> query = McpOAuthFixture.queryOf(start.authorizeUrl());
        assertThat(query).containsEntry("client_id", "quring").containsEntry("scope", "mcp-fuse")
                .doesNotContainKey("client_secret");

        String state = query.get("state");
        f.service.completeCallback(state, "code-user1",
                Map.of(McpOAuthService.cookieName(McpOAuthFixture.SERVER), f.service.browserBinding(state)));
        assertThat(f.registrations).isEmpty();
        assertThat(f.tokenForms).singleElement().satisfies(form -> assertThat(form)
                .containsEntry("client_id", "quring").containsEntry("client_secret", "s3cret"));
        assertThat(f.grantOf("user1").getClientId()).isEqualTo("quring");
    }

    private static final String REASON = "서버 등록에 client가 없습니다";

    private static McpConsentRequired refusalOf(McpOAuthFixture f) {
        return catchThrowableOfType(McpConsentRequired.class,
                () -> f.service.token("user1", URI.create(McpOAuthFixture.SERVER)));
    }

    @Test
    void with_none_named_the_reason_is_told_instead_of_a_link_until_the_registration_names_one() {
        McpOAuthFixture f = new McpOAuthFixture(false, false);

        assertThat(refusalOf(f).getMessage()).contains(REASON).doesNotContain("ticket=");
        assertThat(f.auths.rows).isEmpty();

        f.service.setPreRegistered(url -> Optional.of(new OAuthClientRegistration("quring", null, null)));
        assertThat(refusalOf(f).getMessage()).contains("ticket=");
    }

    @Test
    void a_link_already_given_says_the_reason_on_its_page() {
        McpOAuthFixture f = new McpOAuthFixture(false, false);
        f.service.setPreRegistered(url -> Optional.of(new OAuthClientRegistration("quring", null, null)));
        String ticket = McpOAuthFixture.ticketOf(f.service.consentUrl("user1", McpOAuthFixture.SERVER));
        f.service.setPreRegistered(null);

        assertThat(new McpOAuthController(f.service).authorize(ticket, new MockHttpServletRequest()).getBody())
                .contains(REASON).doesNotContain("인증 서버에 연결하지 못했습니다");
    }

    @Test
    void an_authorization_server_that_cannot_be_read_now_does_not_hold_the_link_back() {
        McpOAuthFixture f = new McpOAuthFixture(false, false);
        f.documents.clear();

        assertThat(refusalOf(f).getMessage()).contains("ticket=");
    }

    @Test
    void without_one_quring_registers_itself_and_asks_for_no_scope() {
        McpOAuthFixture f = new McpOAuthFixture(true, false);
        McpOAuthService.AuthorizationStart start = f.service.startAuthorization(
                f.service.resolveTicket(McpOAuthFixture.ticketOf(f.service.consentUrl("user1", McpOAuthFixture.SERVER))));
        Map<String, String> query = McpOAuthFixture.queryOf(start.authorizeUrl());
        assertThat(f.registrations).hasSize(1);
        assertThat(query).containsEntry("client_id", "dcr-client-1").doesNotContainKey("scope");
    }
}
