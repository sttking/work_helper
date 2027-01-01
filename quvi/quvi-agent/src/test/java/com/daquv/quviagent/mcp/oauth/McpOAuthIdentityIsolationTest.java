package com.daquv.quviagent.mcp.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpConsentRequired;

/**
 * incident — an MCP grant once stored under a shared placeholder identity let one person's question run on another
 * person's consent (quvi-data, 2026-06-08, ported). The person runs unchanged from the consent link through the pending
 * row and the grant to the lookup key; a person without a grant is asked for their own consent, never handed another's;
 * an empty identity is refused and nothing is stored for it. Deleting an account deletes its grants.
 *
 * Rule: PID-I5, PID-I37
 */
class McpOAuthIdentityIsolationTest {

    private static final URI SERVER = URI.create(McpOAuthFixture.SERVER);

    private final McpOAuthFixture f = new McpOAuthFixture();

    @Test
    void theGrantIsStoredUnderThePersonTheConsentLinkNamed() {
        f.consent("ada");

        assertThat(f.grants.rows.values()).singleElement().satisfies(g -> {
            assertThat(g.getUserId()).isEqualTo("ada");
            assertThat(g.getServerUrl()).isEqualTo(McpOAuthFixture.SERVER);
        });
        assertThat(f.service.token("ada", SERVER)).isEqualTo("access-1");
    }

    @Test
    void anotherPersonWithoutAGrantIsAskedForTheirOwnConsent() {
        f.consent("ada");

        assertThatThrownBy(() -> f.service.token("bob", SERVER)).isInstanceOf(McpConsentRequired.class);
        // bob 의 동의 주소는 bob 의 대기 줄을 남긴다 — ada 의 것이 아니다.
        assertThat(f.auths.rows.values()).allMatch(a -> a.getUserId().equals("bob"));
    }

    @Test
    void anEmptyIdentityIsRefusedAndNothingIsStored() {
        for (String nobody : new String[] {null, "", " "}) {
            assertThatThrownBy(() -> f.service.token(nobody, SERVER)).isInstanceOf(McpClientException.class)
                    .isNotInstanceOf(McpConsentRequired.class);
            assertThatThrownBy(() -> f.service.consentUrl(nobody, McpOAuthFixture.SERVER))
                    .isInstanceOf(McpClientException.class);
        }
        assertThat(f.auths.rows).isEmpty();
        assertThat(f.grants.rows).isEmpty();
    }

    @Test
    void deletingTheAccountDeletesItsGrantsAndPendingConsents() {
        f.consent("ada");
        f.consent("bob");
        f.service.consentUrl("ada", McpOAuthFixture.SERVER);

        f.service.accountDeleted("ada");

        assertThat(f.grants.rows.values()).extracting(QuringMcpClientGrant::getUserId).containsExactly("bob");
        assertThat(f.auths.rows).isEmpty();
    }
}
