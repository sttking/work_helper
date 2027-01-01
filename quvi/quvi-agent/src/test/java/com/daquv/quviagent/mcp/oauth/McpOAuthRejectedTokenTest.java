package com.daquv.quviagent.mcp.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpConsentRequired;

/**
 * incident — an MCP server that rejected a still-unexpired access token with 401 (redeployed, token revoked) left the dead grant
 * in place, so the conversation showed a plain authentication failure every turn and never the consent link until the expiry
 * passed (2026-12-21). A rejected token is refreshed once; a refused refresh, or no refresh token, deletes the grant and asks for
 * consent; an outage keeps it; a token another call already replaced is not rejected again.
 *
 * Rule: PID-I5
 */
class McpOAuthRejectedTokenTest {

    private static final URI SERVER = URI.create(McpOAuthFixture.SERVER);

    private McpOAuthFixture f;

    @BeforeEach
    void granted() {
        f = new McpOAuthFixture();
        f.consent("ada");
        f.tokenForms.clear();
    }

    @Test
    void aRejectedTokenThatHasNotExpiredIsRefreshedOnce() {
        f.tokenAnswer = form -> McpOAuthFixture.tokens("access-2", "refresh-2");

        assertThat(f.service.rejected("ada", SERVER, "access-1")).isEqualTo("access-2");

        assertThat(f.tokenForms).singleElement().satisfies(form -> assertThat(form)
                .containsEntry("grant_type", "refresh_token").containsEntry("refresh_token", "refresh-1"));
        assertThat(f.cipher.open(f.grantOf("ada").getAccessToken())).isEqualTo("access-2");
    }

    @Test
    void aRefusedRefreshDeletesTheGrantAndAsksForConsent() {
        f.tokenAnswer = McpOAuthFixture.failing(400, "{\"error\":\"invalid_grant\"}");

        assertThatThrownBy(() -> f.service.rejected("ada", SERVER, "access-1")).isInstanceOf(McpConsentRequired.class)
                .hasMessageContaining(McpOAuthFixture.BASE + "/api/mcp-oauth/authorize?ticket=");
        assertThat(f.grants.findByUserIdAndServerUrl("ada", McpOAuthFixture.SERVER)).isEmpty();
    }

    @Test
    void aGrantWithoutARefreshTokenIsDeletedAndAsksForConsent() {
        QuringMcpClientGrant g = f.grantOf("ada");
        f.grants.put(new QuringMcpClientGrant(g.getGrantId(), g.getUserId(), g.getServerUrl(), g.getClientId(),
                g.getAccessToken(), g.getAccessExpiresAt(), null, g.getScopes(), g.getUpdatedAt()));

        assertThatThrownBy(() -> f.service.rejected("ada", SERVER, "access-1")).isInstanceOf(McpConsentRequired.class);
        assertThat(f.grants.findByUserIdAndServerUrl("ada", McpOAuthFixture.SERVER)).isEmpty();
        assertThat(f.tokenForms).isEmpty();
    }

    @Test
    void anOutageDuringTheRefreshKeepsTheGrant() {
        f.tokenAnswer = McpOAuthFixture.failing(503, null);

        assertThatThrownBy(() -> f.service.rejected("ada", SERVER, "access-1")).isInstanceOf(McpClientException.class)
                .isNotInstanceOf(McpConsentRequired.class);
        assertThat(f.grants.findByUserIdAndServerUrl("ada", McpOAuthFixture.SERVER)).isPresent();
    }

    @Test
    void aTokenAnotherCallAlreadyReplacedIsNotRefreshedAgain() {
        f.tokenAnswer = form -> McpOAuthFixture.tokens("access-2", "refresh-2");
        f.service.rejected("ada", SERVER, "access-1");
        f.tokenForms.clear();

        assertThat(f.service.rejected("ada", SERVER, "access-1")).isEqualTo("access-2");
        assertThat(f.tokenForms).isEmpty();
    }

    @Test
    void withoutAGrantTheConsentLinkIsGiven() {
        assertThatThrownBy(() -> f.service.rejected("bob", SERVER, "access-1")).isInstanceOf(McpConsentRequired.class);
    }
}
