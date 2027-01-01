package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.daquv.quviagent.mcp.AttachedServers;

/**
 * invariant — the conversation, the relay and a person's settings always stand and all of them need quring's
 * issuer, so a quring whose issuer address is empty does not start, and the failure names the empty setting instead
 * of leaving those surfaces silently off.
 */
class IssuerUrlRequiredTest {

    @Test
    void withAnEmptyIssuerAddressItDoesNotStartAndNamesTheSetting() {
        new ApplicationContextRunner().withUserConfiguration(IssuerConfig.class)
                .withBean(AttachedServers.class, () -> AttachedServers.NONE)
                .withPropertyValues("quvi.agent.issuer.url=")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause()
                            .hasMessageContaining("quvi.agent.issuer.url")
                            .hasMessageContaining("QUVI_AGENT_ISSUER_URL");
                });
    }
}
