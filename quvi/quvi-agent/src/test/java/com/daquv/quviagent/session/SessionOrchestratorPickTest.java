package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.store.SessionStore;

/**
 * invariant — a new conversation runs on the orchestrator it names when that one is available, and on the deployment's default
 * when it names none; naming one this deployment does not stand opens nothing and says so. The pick is written to the session
 * record, and a conversation read back is on the same one.
 *
 * Rule: AGH-C16
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model"})
class SessionOrchestratorPickTest {

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        StubAdapter stubAdapter(SessionStore store) {
            return new StubAdapter(store);
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionStore store;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void ada() {
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
    }

    @Test
    void aConversationNamingAnOrchestratorThisDeploymentDoesNotStandOpensNothing() {
        Integer before = jdbc.queryForObject("SELECT COUNT(*) FROM quring_session", Integer.class);

        assertThatThrownBy(() -> sessions.create("ada", "Ada", null, null, null, null, null, "codex"))
                .isInstanceOf(SessionService.Rejected.class).extracting("code").isEqualTo("orchestrator.notAvailable");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_session", Integer.class)).isEqualTo(before);
    }

    @Test
    void theNamedOrTheDefaultOrchestratorIsWrittenToTheSessionRecord() {
        String named = sessions.create("ada", "Ada", null, null, null, null, null, "native").id();
        String plain = sessions.create("ada", "Ada", null, null, null, null).id();

        assertThat(store.orchestratorOf(named)).contains("nativeloop");
        assertThat(store.orchestratorOf(plain)).contains("nativeloop");
        assertThat(sessions.orchestrator(named)).as("the contract says it by its wire name").isEqualTo("native");
    }
}
