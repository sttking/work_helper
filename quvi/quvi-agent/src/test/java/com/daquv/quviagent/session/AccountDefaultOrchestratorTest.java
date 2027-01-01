package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.store.SessionStore;

/**
 * invariant — a new conversation the person opens runs on the orchestrator they named, else the one they chose as their default if
 * it can stand, else the deployment's; a conversation opened with no person at the screen takes the deployment's, never its owner's
 * default.
 *
 * Rule: AGH-C16
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model", "quvi.agent.orchestrator.relay-url=https://relay.internal:8443/mcp-relay"})
class AccountDefaultOrchestratorTest {

    static final AtomicBoolean CLAUDE_STANDS = new AtomicBoolean(true);

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        OrchestratorAdapters standingAdapters(SessionStore store) {
            StubAdapter loop = new StubAdapter(store);
            return new OrchestratorAdapters(List.of(loop, new ScriptedOrchestrator("claude")), "native",
                    a -> a == loop || CLAUDE_STANDS.get());
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionStore store;
    @Autowired
    private UserSettingService settings;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void ada() {
        ScriptedOrchestrator.reset();
        CLAUDE_STANDS.set(true);
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
    }

    private void choose(String orchestrator) {
        settings.save(new PersonKey("ada", "Ada"), Collections.singletonMap(UserSettingService.ORCHESTRATOR, orchestrator));
    }

    @Test
    void theOneAPersonChoseAsTheirDefaultOpensTheirNewConversationsAndANamedOneBeatsIt() {
        choose("claude");

        String plain = sessions.create("ada", "Ada", null, null, null, null, null, null).id();
        String named = sessions.create("ada", "Ada", null, null, null, null, null, "native").id();

        assertThat(store.orchestratorOf(plain)).contains("claude");
        assertThat(store.orchestratorOf(named)).contains("nativeloop");
    }

    @Test
    void aDefaultThatCannotStandFallsBackToTheDeploymentsAndNoChoiceIsTheDeploymentsToo() {
        choose("claude");
        CLAUDE_STANDS.set(false);

        String fallback = sessions.create("ada", "Ada", null, null, null, null, null, null).id();
        assertThat(store.orchestratorOf(fallback)).contains("nativeloop");

        choose(null);
        CLAUDE_STANDS.set(true);
        String none = sessions.create("ada", "Ada", null, null, null, null, null, null).id();
        assertThat(store.orchestratorOf(none)).contains("nativeloop");
    }

    @Test
    void aConversationOpenedWithNoPersonAtTheScreenNeverTakesItsOwnersDefault() {
        choose("claude");

        String unattended = sessions.createUnattended("ada", "Ada", null, null).id();
        String held = sessions.createUnattended("ada", "Ada", null, "claude").id();

        assertThat(store.orchestratorOf(unattended)).as("the deployment's default").contains("nativeloop");
        assertThat(store.orchestratorOf(held)).as("what the trigger holds").contains("claude");
    }

    @Test
    void theChoiceIsAKnownOrchestratorOrNothing() {
        assertThatThrownBy(() -> choose("gemini"))
                .isInstanceOf(SettingRejectedException.class);
    }
}
