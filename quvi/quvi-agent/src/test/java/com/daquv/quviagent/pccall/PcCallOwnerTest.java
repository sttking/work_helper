package com.daquv.quviagent.pccall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — every request about a PC call already made is answered by the process that took it, whichever of two instances got the
 * request, and only that process needs the person's app until the call ends. A call from before owners were written has none.
 *
 * Rule: RD-A10, SHL-C11
 */
@SpringBootTest
class PcCallOwnerTest {

    private static final AgentInstance A = new AgentInstance("a", "a1", true);
    private static final AgentInstance B = new AgentInstance("b", "b1", true);

    @Autowired
    private QuringPcCallRepository repository;
    @Autowired
    private LongTexts texts;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactions;

    private final SessionOwners owners = mock(SessionOwners.class);
    private PcCalls one;
    private PcCalls two;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM quring_pc_call");
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ACTIVE)));
        one = standing(A);
        two = standing(B);
    }

    private PcCalls bare() {
        return new PcCalls(repository, texts, owners, mock(SessionStore.class), mock(NativeLinks.class), mock(AuditLog.class),
                Clock.systemUTC());
    }

    private PcCalls standing(AgentInstance who) {
        InstanceRole role = mock(InstanceRole.class);
        when(role.shared()).thenReturn(true);
        PcCalls calls = bare();
        calls.standsAs(who, role);
        return calls;
    }

    private <T> T tx(Supplier<T> work) {
        return new TransactionTemplate(transactions).execute(s -> work.get());
    }

    private String create(PcCalls on) {
        return tx(() -> on.create(new PcCalls.NewCall("s1", "maker", "ops", "exec", "web-1",
                JsonMappers.DEFAULT.createObjectNode().put("command", "ls"), false, null, List.of())));
    }

    private Optional<AgentInstance> asked(PcCalls on, String path) {
        return tx(() -> new PcCallOwner(on).of(new MockHttpServletRequest("POST", path)));
    }

    @Test
    void theOtherInstanceNamesTheOneThatTookTheCallForEveryPathOfIt() {
        String id = create(one);

        for (String path : List.of("/relay/" + id, "/relay/" + id + "/result", "/relay/" + id + "/content", "/remote/calls/" + id,
                "/api/pc-calls/" + id, "/api/pc-calls/" + id + "/output")) {
            assertThat(asked(two, path)).as(path).get().extracting(AgentInstance::instanceId, AgentInstance::bootId)
                    .containsExactly("a", "a1");
        }
        assertThat(asked(one, "/relay/" + id)).contains(A);
        for (String path : List.of("/relay/pending", "/api/pc-calls", "/remote/exec", "/relay/" + "0".repeat(32), "/other/" + id)) {
            assertThat(asked(two, path)).as(path).isEmpty();
        }
    }

    @Test
    void aCallFromBeforeOwnersWereWrittenIsAnsweredWhereItArrives() {
        assertThat(asked(two, "/relay/" + create(bare()))).isEmpty();
    }

    @Test
    void theAppIsNeededByTheProcessThatTookTheCall_untilItEnds() {
        String id = create(one);

        assertThat(tx(() -> one.needed("maker"))).isTrue();
        assertThat(tx(() -> one.needed("other"))).isFalse();
        assertThat(tx(() -> two.needed("maker"))).isFalse();
        assertThat(tx(() -> two.pending("maker", Set.of()))).singleElement().extracting(PcCallApi.Pending::instance).isEqualTo("a");

        tx(() -> one.decide(id, "maker", true, "laptop", null));
        assertThat(tx(() -> one.needed("maker"))).as("running on the PC").isTrue();
        tx(() -> one.result(id, "maker", new PcCallApi.Result(true, 0, "ok", null, null)));
        assertThat(tx(() -> one.needed("maker"))).isFalse();
    }
}
