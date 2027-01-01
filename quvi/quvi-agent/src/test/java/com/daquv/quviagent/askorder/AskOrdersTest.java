package com.daquv.quviagent.askorder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.permission.TestPermissions;

/**
 * invariant — an Ask Order is read back as it was written, and of two changes that read the same one the second is
 * refused and changes nothing.
 *
 * Rule: ASK-I4
 */
@SpringBootTest
class AskOrdersTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AskOrders orders;

    @BeforeEach
    void seed() {
        for (String t : List.of("quring_ask_order_person", "quring_ask_order_step", "quring_ask_order_tool", "quring_ask_order")) {
            jdbc.update("DELETE FROM " + t);
        }
        TestPermissions.clear(jdbc);
        for (String person : List.of("bob", "cleo")) {
            TestPermissions.account(jdbc, person);
        }
        TestPermissions.grant(jdbc, "ada", AskOrderPermissions.ASK_ORDER_MANAGE);
    }

    private static AskOrder.Definition order(String name, AskOrder.Step... steps) {
        return new AskOrder.Definition(name, "묻는 일", null, true, null, new AskOrder.WorkHours(
                List.of(DayOfWeek.MONDAY, DayOfWeek.SUNDAY), 540, 1440, "Asia/Seoul"), List.of(steps));
    }

    private static AskOrder.Step step(int wait, String... people) {
        return new AskOrder.Step(List.of(people), null, wait, WaitCounts.WORK);
    }

    @Test
    void whatIsReadIsWhatWasWritten() {
        AskOrder.Definition written = order("화면 판정", step(30, "cleo", "bob"), step(90, "ada"));
        AskOrder made = orders.create("ada", written);

        assertThat(orders.list("ada")).singleElement().satisfies(o -> {
            assertThat(o.definition()).isEqualTo(written);
            assertThat(o.revision()).isEqualTo(made.revision());
        });
    }

    @Test
    void aToolOfAServerNobodyRegisteredIsRefused() {
        AskOrder.Definition d = order("first", step(30, "bob"));
        assertThatThrownBy(() -> orders.create("ada", new AskOrder.Definition(d.name(), d.description(), d.universeId(),
                d.everyoneAsks(), d.askerGroupId(), d.workHours(), d.steps(), List.of(new AskOrder.Tool("nowhere", "pick")))))
                .isInstanceOf(AskOrders.Rejected.class).hasMessageContaining("nowhere");
        assertThat(orders.list("ada")).isEmpty();
    }

    @Test
    void ofTwoChangesThatReadTheSameOrderTheSecondIsRefused() {
        AskOrder read = orders.create("ada", order("first", step(30, "bob")));
        orders.update("ada", read, order("second", step(60, "cleo"), step(5, "bob")));

        assertThatThrownBy(() -> orders.update("ada", read, order("third", step(1, "ada"))))
                .isInstanceOf(AskOrders.Rejected.class);
        assertThatThrownBy(() -> orders.delete("ada", read)).isInstanceOf(AskOrders.Rejected.class);

        assertThat(orders.list("ada")).singleElement()
                .satisfies(o -> assertThat(o.definition()).isEqualTo(order("second", step(60, "cleo"), step(5, "bob"))));
        assertThatThrownBy(() -> orders.create("ada", order("SECOND", step(1, "bob")))).as("a name is one of a kind")
                .isInstanceOf(AskOrders.Rejected.class);
    }

    @Test
    void anOrderANewerVersionWroteIsNotChanged() {
        AskOrder made = orders.create("ada", order("first", step(30, "bob")));
        jdbc.update("UPDATE quring_ask_order_step SET counts_cd = 'LATER'");
        AskOrder read = orders.list("ada").get(0);

        assertThatThrownBy(() -> orders.update("ada", read, order("second", step(1, "bob"))))
                .isInstanceOf(AskOrders.Rejected.class);
        assertThat(jdbc.queryForObject("SELECT order_nm FROM quring_ask_order WHERE order_id = ?", String.class,
                made.id())).isEqualTo("first");
    }
}
