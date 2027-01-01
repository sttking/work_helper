package com.daquv.quviagent.mcp.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.PcRouteUnavailable;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the consent link carries a signed ticket that opens once, within 15 minutes, to the person and server it
 * was issued for. A tampered, expired or already used ticket opens nothing, so a link left in a shared conversation
 * cannot bind someone else's account to its person. The browser that opened it may open it again to go on with the same
 * unfinished consent. The ticket names no person in the clear.
 *
 * Rule: PID-I37
 */
class McpOAuthConsentTicketTest {

    private final McpOAuthFixture f = new McpOAuthFixture();

    private String ticket(String person) {
        return McpOAuthFixture.ticketOf(f.service.consentUrl(person, McpOAuthFixture.SERVER));
    }

    @Test
    void aTicketOpensToItsPersonAndServerOnce() {
        String ticket = ticket("user1");

        McpOAuthService.Consent opened = f.service.resolveTicket(ticket);
        assertThat(opened.person()).isEqualTo("user1");
        assertThat(opened.server()).isEqualTo(McpOAuthFixture.SERVER);
        assertThatThrownBy(() -> f.service.resolveTicket(ticket)).isInstanceOf(McpClientException.class);
    }

    @Test
    void aConsentAskedOnAConversationsWayThroughAPcTakesThatWayToTheAuthorizationServerAndBack() {
        PcRoute route = mock(PcRoute.class);
        when(route.sessionId()).thenReturn("conv-1");
        f.service.pcRoutes((session, person) -> "conv-1".equals(session) && "user1".equals(person) ? route : null);
        String ticket;
        try (PcRoute.Scope scope = PcRoute.along(route)) {
            ticket = ticket("user1");
        }

        McpOAuthService.AuthorizationStart start = f.service.startAuthorization(f.service.resolveTicket(ticket));
        String state = McpOAuthFixture.queryOf(start.authorizeUrl()).get("state");
        f.service.completeCallback(state, "code", Map.of(McpOAuthService.cookieName(McpOAuthFixture.SERVER),
                f.service.browserBinding(state)));

        assertThat(f.along).isNotEmpty().containsOnly("conv-1");
        assertThat(f.tokenForms).hasSize(1);
        assertThat(PcRoute.current()).isNull();

        f.along.clear();
        f.consent("user2");
        assertThat(f.along).as("a consent for a server quring reaches itself").containsOnly("direct");
    }

    @Test
    void whyThePcCannotBeReachedIsWhatTheConsentEndsWith() {
        PcRoute route = mock(PcRoute.class);
        when(route.sessionId()).thenReturn("conv-1");
        f.service.pcRoutes((session, person) -> route);
        f.unreachable = new PcRouteUnavailable(PcRouteUnavailable.Reason.NOT_LINKED);

        McpOAuthService.Consent consent = new McpOAuthService.Consent("user1", McpOAuthFixture.SERVER, "conv-1", "ticket-1");
        assertThatThrownBy(() -> f.service.startAuthorization(consent)).isSameAs(f.unreachable);
    }

    @Test
    void aTamperedTicketOpensNothing() {
        String ticket = ticket("user1");
        // The first character of the signature: the last one holds two bits that no byte takes, so "BA" and "BB" at the end
        // are the same signature.
        int signature = ticket.lastIndexOf('.') + 1;
        String tampered = ticket.substring(0, signature) + (ticket.charAt(signature) == 'A' ? 'B' : 'A')
                + ticket.substring(signature + 1);

        assertThatThrownBy(() -> f.service.resolveTicket(tampered)).isInstanceOf(McpClientException.class);
        assertThatThrownBy(() -> f.service.resolveTicket("not-a-ticket")).isInstanceOf(McpClientException.class);
        assertThat(f.service.resolveTicket(ticket).person()).as("the real one still opens").isEqualTo("user1");
    }

    @Test
    void aTicketOpensAtTheEndOfItsFifteenMinutesAndNotASecondLater() {
        String onTime = ticket("user1");
        String late = ticket("user1");

        f.clock.advance(Duration.ofMinutes(15));
        assertThat(f.service.resolveTicket(onTime).person()).isEqualTo("user1");

        f.clock.advance(Duration.ofSeconds(1));
        assertThatThrownBy(() -> f.service.resolveTicket(late)).isInstanceOf(McpClientException.class);
    }

    @Test
    void theTicketDoesNotShowThePerson() {
        String ticket = ticket("person-with-a-name");

        assertThat(new String(Base64.getUrlDecoder().decode(ticket.split("\\.")[1])))
                .doesNotContain("person-with-a-name");
    }

    @Test
    void theTicketPointsAtItsPersonsOwnConnectionAndAtNobodyElses() throws Exception {
        JsonNode body = JsonMappers.DEFAULT.readTree(Base64.getUrlDecoder().decode(ticket("user1").split("\\.")[1]));
        URI server = URI.create(McpOAuthFixture.SERVER);

        assertThat(body.path("c").asText()).isNotBlank().isEqualTo(f.service.connectionRef("user1", server))
                .isNotEqualTo(f.service.connectionRef("user2", server))
                .isNotEqualTo(f.service.connectionRef("user1", URI.create("https://other.example/mcp")));
        assertThat(body.path("exp").asLong() - body.path("iat").asLong()).isEqualTo(15 * 60);
        assertThatThrownBy(() -> f.service.resolveTicket(body.path("c").asText())).isInstanceOf(McpClientException.class);
    }

    @Test
    void connectedMeansAGrantThatCanBeUsedAndSinceTheLastConsentNotTheLastRefresh() {
        URI server = URI.create(McpOAuthFixture.SERVER);
        assertThat(f.service.connectedAt("user1", server)).isEmpty();

        f.consent("user1");
        LocalDateTime consented = LocalDateTime.now(f.clock);
        assertThat(f.service.connectedAt("user1", server)).contains(consented);
        assertThat(f.service.connectedAt("user2", server)).as("another person").isEmpty();

        f.tokenAnswer = form -> McpOAuthFixture.tokens("access-2", null);
        f.clock.advance(Duration.ofMinutes(5));
        f.consent("user1");
        assertThat(f.service.connectedAt("user1", server)).contains(LocalDateTime.now(f.clock));
        f.clock.advance(Duration.ofHours(2));
        assertThat(f.service.connectedAt("user1", server)).as("expired with nothing to refresh it").isEmpty();
    }

    @Test
    void aRefusalNobodyReadsLeavesNoTicketAndOneReadLaterStillTakesTheConversationsWay() {
        PcRoute route = mock(PcRoute.class);
        when(route.sessionId()).thenReturn("conv-1");
        McpConsentRequired refused;
        try (PcRoute.Scope scope = PcRoute.along(route)) {
            refused = catchThrowableOfType(McpConsentRequired.class,
                    () -> f.service.token("user1", URI.create(McpOAuthFixture.SERVER)));
        }
        assertThat(f.auths.rows).isEmpty();

        assertThat(f.service.resolveTicket(McpOAuthFixture.ticketOf(refused.authorizeUrl())).sessionId()).isEqualTo("conv-1");
    }

    @Test
    void aTicketOpenedAgainByTheBrowserThatOpenedItGoesOnWithTheSameUnfinishedConsent() {
        String ticket = ticket("user1");
        McpOAuthService.AuthorizationStart first = f.service.startAuthorization(f.service.resolveTicket(ticket));
        String state = McpOAuthFixture.queryOf(first.authorizeUrl()).get("state");
        Map<String, String> browser = Map.of(McpOAuthService.cookieName(McpOAuthFixture.SERVER),
                f.service.browserBinding(state));

        assertThat(f.service.resume(ticket, browser)).map(McpOAuthService.AuthorizationStart::authorizeUrl)
                .as("either window can finish it").contains(first.authorizeUrl());
        assertThat(f.service.resume(ticket, Map.of())).as("another browser").isEmpty();
        assertThat(f.service.resume(ticket("user1"), browser)).as("another link").isEmpty();

        f.service.completeCallback(state, "code", browser);
        assertThat(f.service.resume(ticket, browser)).as("a finished consent").isEmpty();
    }

    @Test
    void anUnfinishedConsentIsNotGoneOnWithAfterItsTime() {
        String ticket = ticket("user1");
        String state = McpOAuthFixture.queryOf(f.service.startAuthorization(f.service.resolveTicket(ticket))
                .authorizeUrl()).get("state");

        f.clock.advance(Duration.ofMinutes(McpOAuthService.AUTH_STATE_TTL_MIN).plusSeconds(1));

        assertThat(f.service.resume(ticket, Map.of(McpOAuthService.cookieName(McpOAuthFixture.SERVER),
                f.service.browserBinding(state)))).isEmpty();
    }
}
