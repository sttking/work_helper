package com.daquv.quviagent.credential;

import com.daquv.quviagent.adapter.PoolCredentials;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.claude.ClaudePerPersonCredentials;
import com.daquv.quviagent.adapter.claude.ClaudePoolCredentials;

/**
 * invariant — the deployment picks the credential source (single by default), and the account pool is not offered where
 * there is no container: a pool chosen at sandbox tier none stops the start.
 *
 * Rule: AGH-C12
 */
class CredentialSettingsTest {

    private static final PoolCredentials.Pins NO_PINS = new PoolCredentials.Pins() {
        @Override
        public java.util.Optional<String> find(String sessionId) {
            return java.util.Optional.empty();
        }

        @Override
        public void pin(String sessionId, String account) {
        }

        @Override
        public void unpin(String sessionId) {
        }
    };

    private static CredentialSource source(MockEnvironment env, SandboxTier tier) {
        return CredentialConfig.source(CredentialSettings.read(env, tier), new PoolCredentials.Book() {
            @Override
            public List<PoolCredentials.Entry> accounts() {
                return List.of();
            }

            @Override
            public void hold(String name, Instant until) {
            }
        }, NO_PINS, Clock.systemUTC());
    }

    @Test
    void theDefaultIsASingleSourceThatHandsNothingWhenNoAccountIsGiven() {
        assertThat(source(new MockEnvironment(), SandboxTier.TIER_0).acquire("p", "s")).isNull();
        assertThat(source(new MockEnvironment().withProperty("quvi.agent.credentials.config-dir", "/acct"),
                SandboxTier.TIER_0).acquire("p", "s")).isNotNull();
    }

    @Test
    void thePoolIsNotOfferedWithoutAContainer() {
        MockEnvironment env = new MockEnvironment().withProperty("quvi.agent.credentials.source", "pool")
                .withProperty("quvi.agent.credentials.pool.accounts", "a=/pool/a,b=/pool/b");
        assertThatThrownBy(() -> CredentialSettings.read(env, SandboxTier.TIER_0))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("container");
        assertThat(source(env, SandboxTier.TIER_1)).isInstanceOf(ClaudePoolCredentials.class);
    }

    @Test
    void perPersonNeedsItsRoot() {
        assertThatThrownBy(() -> CredentialSettings.read(
                new MockEnvironment().withProperty("quvi.agent.credentials.source", "perPerson"), SandboxTier.TIER_1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(source(new MockEnvironment().withProperty("quvi.agent.credentials.source", "perPerson")
                .withProperty("quvi.agent.credentials.per-person.root", "/people"), SandboxTier.TIER_1))
                .isInstanceOf(ClaudePerPersonCredentials.class);
    }

    @Test
    void withNoSourceSaidTheContainerRunsOnThePoolAndASingleAccountOnItsOwn() {
        assertThat(CredentialSettings.read(new MockEnvironment(), SandboxTier.TIER_1).source())
                .isEqualTo(CredentialSettings.Source.POOL);
        assertThat(CredentialSettings.read(new MockEnvironment(), SandboxTier.TIER_0).source())
                .as("no container, no pool").isEqualTo(CredentialSettings.Source.SINGLE);
        assertThat(CredentialSettings.read(new MockEnvironment().withProperty("quvi.agent.credentials.token", "t"),
                SandboxTier.TIER_1).source()).as("a deployment that names its one account keeps it")
                .isEqualTo(CredentialSettings.Source.SINGLE);
    }

    @Test
    void aPoolNeedsNoAccountInTheSettingsBecauseTheScreenAddsThem() {
        CredentialSettings settings = CredentialSettings.read(
                new MockEnvironment().withProperty("quvi.agent.credentials.source", "pool")
                        .withProperty("quvi.agent.credentials.pool.root", "/srv/claude"), SandboxTier.TIER_1);
        assertThat(settings.accounts()).isEmpty();
        assertThat(settings.poolRoot()).hasToString("/srv/claude");
    }

    @Test
    void anUnknownSourceStopsTheStart() {
        assertThatThrownBy(() -> CredentialSettings.read(
                new MockEnvironment().withProperty("quvi.agent.credentials.source", "shared"), SandboxTier.TIER_1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("single|perPerson|pool");
    }

    @Test
    void aPoolAccountNamedByItsDirectoryWhenNoNameIsGiven() {
        CredentialSettings settings = CredentialSettings.read(new MockEnvironment()
                .withProperty("quvi.agent.credentials.source", "pool")
                .withProperty("quvi.agent.credentials.pool.accounts", "/srv/claude/Team-A, main=/srv/claude/x"),
                SandboxTier.TIER_1);
        assertThat(settings.accounts()).extracting(PoolCredentials.Account::name)
                .isEqualTo(List.of("team-a", "main"));
    }
}
