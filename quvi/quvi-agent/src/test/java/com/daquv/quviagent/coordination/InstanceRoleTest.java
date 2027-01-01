package com.daquv.quviagent.coordination;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * invariant — of two instances on one DB exactly one opens new turns, the place moves only when it is moved, and an
 * instance without an address is alone: it always opens turns and leaves no trace of a place.
 *
 * Rule: DEP-D26
 */
@SpringBootTest
class InstanceRoleTest {

    @Autowired
    private QuringActiveInstanceRepository active;
    @Autowired
    private QuringInstanceRepository instances;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private LeaseService leases;
    @Autowired
    private JdbcTemplate jdbc;

    private final AgentInstance blue = new AgentInstance("role-a", "boot-a", true);
    private final AgentInstance green = new AgentInstance("role-b", "boot-b", true);

    @BeforeEach
    @AfterEach
    void forget() {
        jdbc.update("DELETE FROM quring_active_instance");
        jdbc.update("DELETE FROM quring_instance WHERE instance_id IN ('role-a', 'role-b')");
    }

    private InstanceRole role(AgentInstance who, String address) {
        return new InstanceRole(active, instances, who, transactionManager, address, 90_000);
    }

    private InstanceRegistry registry(AgentInstance who, String address) {
        return new InstanceRegistry(instances, who, transactionManager, 90_000, address, null, () -> { });
    }

    @Test
    void theFirstToStartHoldsThePlaceAndAStartingSecondDoesNotTakeIt() {
        InstanceRole a = role(blue, "http://a:8020");
        InstanceRole b = role(green, "http://b:8020");
        assertThat(a.opensTurns()).as("nobody held it yet").isFalse();

        a.claimIfNever();
        b.claimIfNever();

        assertThat(a.opensTurns()).isTrue();
        assertThat(b.opensTurns()).isFalse();
        assertThat(role(new AgentInstance("role-a", "boot-a2", true), "http://a:8020").opensTurns())
                .as("a restart keeps the place").isTrue();
    }

    @Test
    void movingThePlaceStopsTheOtherAtOnceAndMovesBack() {
        InstanceRole a = role(blue, "http://a:8020");
        InstanceRole b = role(green, "http://b:8020");
        a.claimIfNever();

        b.activate();
        b.activate();
        assertThat(List.of(a.opensTurns(), b.opensTurns())).containsExactly(false, true);

        a.activate();
        assertThat(List.of(a.opensTurns(), b.opensTurns())).containsExactly(true, false);
    }

    @Test
    void anInstanceWithoutAnAddressIsAloneAndLeavesNoPlace() {
        role(green, "http://b:8020").activate();
        InstanceRole alone = role(new AgentInstance("role-a", "boot-a"), " ");

        alone.claimIfNever();
        alone.activate();

        assertThat(alone.opensTurns()).isTrue();
        assertThat(alone.holder()).contains("role-a");
        assertThat(active.holder("agent")).as("the row is not touched").contains("role-b");
    }

    @Test
    void anAddressIsFoundOnlyWhileItsProcessLives() {
        InstanceRole a = role(blue, "http://a:8020/");
        InstanceRole b = role(green, "http://b:8020");
        a.claimIfNever();
        registry(blue, a.address()).join();

        assertThat(b.addressOf("role-a", "boot-a")).contains(URI.create("http://a:8020"));
        assertThat(b.addressOf("role-a", "boot-before")).isEmpty();
        assertThat(b.addressOfHolder()).contains(URI.create("http://a:8020"));
        assertThat(a.addressOfHolder()).as("itself").isEmpty();

        jdbc.update("UPDATE quring_instance SET seen_at = ? WHERE instance_id = 'role-a'",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(10)));
        assertThat(b.addressOf("role-a", "boot-a")).isEmpty();
        assertThat(b.addressOfHolder()).isEmpty();
    }

    @Test
    void aStoppingInstanceLeavesItsRowForTheStaleLimitOnlyWhenThereIsAnother() {
        InstanceRegistry shared = registry(blue, "http://a:8020");
        InstanceRegistry alone = registry(green, null);
        shared.join();
        alone.join();

        shared.leave();
        alone.leave();

        assertThat(jdbc.queryForList("SELECT instance_id FROM quring_instance WHERE instance_id IN ('role-a', 'role-b')",
                String.class)).as("the other would continue its turns while they still run").containsExactly("role-a");
    }

    @Test
    void onlyTheHolderSweeps() {
        InstanceRole a = role(blue, "http://a:8020");
        InstanceRole b = role(green, "http://b:8020");
        a.claimIfNever();
        AtomicInteger swept = new AtomicInteger();
        Sweeper counting = new Sweeper() {
            @Override
            public String name() {
                return "counting";
            }

            @Override
            public int sweep() {
                return swept.incrementAndGet();
            }
        };
        InstanceRegistry registry = registry(blue, null);

        new AgentSweep(leases, registry, List.of(counting), 60, b::opensTurns).scheduled();
        assertThat(swept).hasValue(0);
        new AgentSweep(leases, registry, List.of(counting), 60, a::opensTurns).scheduled();
        assertThat(swept).hasValue(1);
    }

    @Test
    void anAddressNeedsANameAndAPort() {
        assertThatThrownBy(() -> role(new AgentInstance("host", "boot"), "http://a:8020"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("QUVI_INSTANCE_ID");
        for (String wrong : List.of("a:8020", "http://a", "http://a:8020/api", "ftp://a:21", "http://a b:1")) {
            assertThatThrownBy(() -> role(blue, wrong)).as(wrong).isInstanceOf(IllegalStateException.class);
        }
    }
}
