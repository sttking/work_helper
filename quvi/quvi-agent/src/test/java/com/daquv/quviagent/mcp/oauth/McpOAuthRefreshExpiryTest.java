package com.daquv.quviagent.mcp.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpConsentRequired;

/**
 * incident — a grant whose refresh token had died kept failing every MCP call without ever asking the person to connect
 * again, and each call hit the authorization server with the dead token (quvi-data, 2026-08-10, ported). A refused
 * refresh — a 4xx, even without the standard {@code invalid_grant} body or with a text of its own in {@code error} —
 * deletes the grant so the next call asks for consent; a passing outage (5xx, 429) or a client-side refusal
 * ({@code invalid_client}) keeps it. The access token is reused while more than a minute is left; a rotated refresh
 * token replaces the stored one, and an unrotated one stays.
 *
 * Rule: PID-I5
 */
class McpOAuthRefreshExpiryTest {

    private static final URI SERVER = URI.create(McpOAuthFixture.SERVER);
    // 그 일의 인가 서버가 실제로 낸 본문 — 표준 error=invalid_grant 가 아니다.
    private static final String NONSTANDARD_REFUSAL = "{\"detail\":\"invalid refresh_token: expired\"}";

    private McpOAuthFixture f;

    @BeforeEach
    void granted() {
        f = new McpOAuthFixture();
        f.consent("ada");
        f.tokenForms.clear();
    }

    @Test
    void theAccessTokenIsReusedWhileMoreThanAMinuteIsLeft_andRefreshedAfter() {
        f.expireIn("ada", 61);
        assertThat(f.service.token("ada", SERVER)).isEqualTo("access-1");
        assertThat(f.tokenForms).isEmpty();

        f.expireIn("ada", 60);
        f.tokenAnswer = form -> McpOAuthFixture.tokens("access-2", "refresh-2");
        assertThat(f.service.token("ada", SERVER)).isEqualTo("access-2");
        assertThat(f.tokenForms).singleElement().satisfies(form -> {
            assertThat(form).containsEntry("grant_type", "refresh_token").containsEntry("refresh_token", "refresh-1")
                    .containsEntry("resource", McpOAuthFixture.SERVER).containsEntry("client_id", "dcr-client-1")
                    .doesNotContainKey("client_secret");
        });
    }

    @Test
    void aRefusedRefreshDiscardsTheGrantSoTheNextCallAsksForConsent() {
        f.expireIn("ada", 0);
        f.tokenAnswer = McpOAuthFixture.failing(400, NONSTANDARD_REFUSAL);

        assertThatThrownBy(() -> f.service.token("ada", SERVER)).isInstanceOf(McpConsentRequired.class)
                .hasMessageContaining(McpOAuthFixture.BASE + "/api/mcp-oauth/authorize?ticket=");
        assertThat(f.grants.findByUserIdAndServerUrl("ada", McpOAuthFixture.SERVER)).isEmpty();

        f.tokenAnswer = form -> McpOAuthFixture.tokens("access-1", "refresh-1");
        f.consent("ada");
        f.expireIn("ada", 0);
        f.tokenAnswer = McpOAuthFixture.failing(400, "{\"error\":\"invalid_grant\"}");
        assertThatThrownBy(() -> f.service.token("ada", SERVER)).isInstanceOf(McpConsentRequired.class);
    }

    @Test
    void anErrorTextThatIsNoStandardCodeIsARefusedRefresh() {
        f.expireIn("ada", 0);
        f.tokenAnswer = McpOAuthFixture.failing(400, "{\"status\":400,\"error\":\"Bad Request\"}");

        assertThatThrownBy(() -> f.service.token("ada", SERVER)).isInstanceOf(McpConsentRequired.class);
        assertThat(f.grants.findByUserIdAndServerUrl("ada", McpOAuthFixture.SERVER)).isEmpty();
    }

    @Test
    void anOutageOrAClientSideRefusalKeepsTheGrant() {
        f.expireIn("ada", 0);
        for (int status : new int[] {500, 503, 429, 408}) {
            f.tokenAnswer = McpOAuthFixture.failing(status, null);
            assertThatThrownBy(() -> f.service.token("ada", SERVER)).isInstanceOf(McpClientException.class)
                    .isNotInstanceOf(McpConsentRequired.class);
        }
        for (String error : new String[] {"invalid_client", "invalid_target"}) {
            f.tokenAnswer = McpOAuthFixture.failing(401, "{\"error\":\"" + error + "\"}");
            assertThatThrownBy(() -> f.service.token("ada", SERVER)).isInstanceOf(McpClientException.class)
                    .isNotInstanceOf(McpConsentRequired.class);
        }

        assertThat(f.grants.findByUserIdAndServerUrl("ada", McpOAuthFixture.SERVER)).isPresent();
    }

    @Test
    void aRotatedRefreshReplacesTheStoredOne_andAnUnrotatedOneStays() {
        f.expireIn("ada", 0);
        f.tokenAnswer = form -> McpOAuthFixture.tokens("access-2", "refresh-2");
        f.service.token("ada", SERVER);
        assertThat(f.cipher.open(f.grantOf("ada").getRefreshToken())).isEqualTo("refresh-2");

        f.expireIn("ada", 0);
        f.tokenAnswer = form -> McpOAuthFixture.tokens("access-3", null);
        assertThat(f.service.token("ada", SERVER)).isEqualTo("access-3");
        assertThat(f.cipher.open(f.grantOf("ada").getRefreshToken())).isEqualTo("refresh-2");
        assertThat(f.tokenForms).extracting(form -> form.get("refresh_token")).containsExactly("refresh-1",
                "refresh-2");
    }

    @Test
    void bothTokensAreStoredSealed() {
        assertThat(f.grantOf("ada").getAccessToken()).startsWith("QVS2:").doesNotContain("access-1");
        assertThat(f.grantOf("ada").getRefreshToken()).startsWith("QVS2:").doesNotContain("refresh-1");
    }

    @Test
    void anAccountThatStoppedBeingUsableIsNotRefreshedForAndTheRefusalIsRecorded() {
        f.consent("locked");
        f.tokenForms.clear();
        f.expireIn("locked", 0);
        f.clock.advance(Duration.ofSeconds(1));

        assertThatThrownBy(() -> f.service.token("locked", SERVER)).isInstanceOf(McpClientException.class)
                .isNotInstanceOf(McpConsentRequired.class);
        assertThat(f.tokenForms).isEmpty();
        assertThat(f.refusals).anyMatch(r -> r.startsWith("locked|TOKEN_REFUSED|"));
    }
}
