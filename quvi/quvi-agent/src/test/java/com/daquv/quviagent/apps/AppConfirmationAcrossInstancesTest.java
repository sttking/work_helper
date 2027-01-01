package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;

/**
 * invariant — an approval of an app's call runs that call once however many instances share the database: the
 * instance that takes it first runs the call, and every other instance refuses the same approval.
 *
 * Rule: QAP-I4
 */
@SpringBootTest
class AppConfirmationAcrossInstancesTest {

    @Autowired
    private QuringAppConfirmationUseRepository repository;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;

    private AppToolCallsTest.FakeServer secondServer;
    private SignedPayloads signer;

    @BeforeEach
    void setUp() throws IOException {
        jdbc.update("DELETE FROM quring_app_confirmation_use");
        secondServer = new AppToolCallsTest.FakeServer("notes");
        DeploymentSecrets secrets = mock(DeploymentSecrets.class);
        when(secrets.derive(anyString(), anyString())).thenReturn(new byte[32]);
        signer = new SignedPayloads(secrets, Clock.systemUTC());
    }

    @AfterEach
    void tearDown() {
        secondServer.close();
    }

    @Test
    void anApprovalSentToTwoInstancesRunsOnce() {
        AppToolCalls first = instance();
        AppToolCalls second = instance();
        Map<String, Object> args = Map.of("text", "once");
        String ticket = ((AppToolCalls.Outcome.Confirm) first.call("ada", "probe", "notes", "SaveThing",
                args)).confirmation();

        assertThat(second.answer("ada", "probe", "notes", "SaveThing", args, ticket,
                AppToolCalls.Decision.APPROVE)).isInstanceOf(AppToolCalls.Outcome.Done.class);
        assertThat(first.answer("ada", "probe", "notes", "SaveThing", args, ticket,
                AppToolCalls.Decision.APPROVE)).isInstanceOf(AppToolCalls.Outcome.ConfirmationInvalid.class);
        assertThat(secondServer.ran).containsExactly("SaveThing");
    }

    @Test
    void instancesTakingOneApprovalAtTheSameMomentLetOneThrough() throws Exception {
        int instances = 4;
        Instant expires = Instant.now().plusSeconds(AppToolCalls.CONFIRMATION_SECONDS);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(instances);
        try {
            List<Future<Boolean>> claims = new ArrayList<>();
            for (int i = 0; i < instances; i++) {
                AppConfirmationUses uses = new DbAppConfirmationUses(repository, transactionManager, Clock.systemUTC());
                Callable<Boolean> claim = () -> {
                    start.await();
                    return uses.claim("ticket-1", expires);
                };
                claims.add(pool.submit(claim));
            }
            start.countDown();
            int taken = 0;
            for (Future<Boolean> claim : claims) {
                taken += claim.get() ? 1 : 0;
            }
            assertThat(taken).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    private AppToolCalls instance() {
        AttachedServers servers = new AttachedServers(() -> List.of(
                new McpServer("second", secondServer.address(), false, false)));
        return new AppToolCalls(new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), entry -> { }), TestPeople.runs(),
                TestPeople.mcpTokens(), signer, servers, person -> Set.of(),
                new DbAppConfirmationUses(repository, transactionManager, Clock.systemUTC()),
                new DeploymentReads(List.of(), entry -> { }));
    }
}
