package com.daquv.quviagent.askorder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.AwayDays;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.store.LongTexts;

/**
 * invariant — people are asked in the Ask Order's order, each at most once; whoever cannot be asked is passed over; and
 * however many answer or move it at once, one answer ends it.
 *
 * Rule: ASK-I6, ASK-I7, ASK-I8, ASK-I9, ASK-I14
 */
@SpringBootTest(properties = "quvi.agent.coordination.enabled=false")
class AsksTest {

    /** 시험이 옮기는 시계. */
    private static final class Hands extends Clock {
        private volatile Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        void pass(int minutes) {
            now = now.plus(Duration.ofMinutes(minutes));
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AskOrders orders;
    @Autowired
    private QuringAskRepository rows;
    @Autowired
    private QuringAskStepRepository steps;
    @Autowired
    private QuringAskPersonRepository people;
    @Autowired
    private Accounts accounts;
    @Autowired
    private AwayDays away;
    @Autowired
    private UserSettingService settings;
    @Autowired
    private Holidays holidays;
    @Autowired
    private Memberships memberships;
    @Autowired
    private LongTexts texts;
    @Autowired
    private AuditLog audit;
    @Autowired
    private PlatformTransactionManager transactions;

    private final Hands hands = new Hands();
    private Asks asks;
    private AskOrder order;

    @BeforeEach
    void seed() {
        for (String t : List.of("quring_ask_person", "quring_ask_step", "quring_ask", "quring_ask_order_person",
                "quring_ask_order_step", "quring_ask_order", "quring_holiday")) {
            jdbc.update("DELETE FROM " + t);
        }
        TestPermissions.clear(jdbc);
        for (String person : List.of("bob", "cleo", "dana", "erin")) {
            TestPermissions.account(jdbc, person);
        }
        settings.accountDeleted("bob");
        TestPermissions.grant(jdbc, "ada", AskOrderPermissions.ASK_ORDER_MANAGE);
        asks = new Asks(orders, rows, steps, people, accounts, away, holidays, memberships, texts, audit, transactions, hands);
        order = orders.create("ada", of(step(30, "bob"), step(60, "cleo", "dana")));
    }

    private static AskOrder.Definition of(AskOrder.Step... steps) {
        return new AskOrder.Definition("picks", "which drawing to take", null, true, null, null, List.of(steps));
    }

    private static AskOrder.Step step(int wait, String... people) {
        return new AskOrder.Step(List.of(people), null, wait, WaitCounts.ALWAYS);
    }

    private Ask ask(String asker, String subject) {
        return asks.start(new Asks.Request("conv-1", asker, null, "picks", subject, "A or B?")).ask();
    }

    private List<String> asked(Ask ask) {
        return asks.find(ask.id()).asked().stream().map(a -> a.step() + ":" + a.person()).toList();
    }

    private <T> List<T> together(List<Callable<T>> all) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(all.size());
        try {
            CyclicBarrier barrier = new CyclicBarrier(all.size());
            List<Future<T>> running = all.stream().map(c -> pool.submit(() -> {
                barrier.await();
                return c.call();
            })).toList();
            List<T> out = new ArrayList<>();
            for (Future<T> f : running) {
                out.add(f.get());
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theNextAreAskedOnlyAfterTheWaitAndTheEarlierCanStillAnswer() {
        Ask ask = ask("erin", null);
        assertThat(asked(ask)).containsExactly("1:bob");

        hands.pass(29);
        assertThat(asks.moveDue()).isZero();
        assertThat(asks.answer(ask.id(), "cleo", "A").outcome()).as("not asked yet").isEqualTo(Asks.Outcome.REFUSED);
        hands.pass(1);
        assertThat(asks.moveDue()).isEqualTo(1);
        assertThat(asked(ask)).containsExactly("1:bob", "2:cleo", "2:dana");

        Asks.Reply first = asks.answer(ask.id(), "bob", "B");
        assertThat(first.outcome()).isEqualTo(Asks.Outcome.TAKEN);
        Asks.Reply late = asks.answer(ask.id(), "cleo", "A");
        assertThat(late.outcome()).isEqualTo(Asks.Outcome.CLOSED);
        assertThat(late.ask().answeredBy()).as("the late one is told who answered").isEqualTo("bob");
        assertThat(late.ask().answer()).isEqualTo("B");
        hands.pass(600);
        assertThat(asks.moveDue()).isZero();
    }

    @Test
    void whenEveryWaitIsOverItIsSaidToBeUnansweredAndAnAnswerIsStillTaken() {
        Ask ask = ask("erin", null);
        hands.pass(30);
        asks.moveDue();
        hands.pass(60);
        asks.moveDue();

        assertThat(asks.find(ask.id()).state()).isEqualTo(Ask.State.UNANSWERED);
        assertThat(asks.answer(ask.id(), "dana", "A").outcome()).isEqualTo(Asks.Outcome.TAKEN);
        assertThat(asks.find(ask.id()).state()).isEqualTo(Ask.State.ANSWERED);
    }

    @Test
    void whoeverCannotBeAskedIsPassedOverAtOnce() {
        jdbc.update("DELETE FROM quvi_user WHERE user_id = 'bob'");
        assertThat(asked(ask("dana", null))).as("bob has no account, dana is the asker").containsExactly("2:cleo");

        jdbc.update("DELETE FROM quvi_user WHERE user_id = 'cleo'");
        assertThatThrownBy(() -> ask("dana", null)).isInstanceOf(AskOrders.Rejected.class)
                .hasMessageContaining("Nobody");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_ask", Integer.class)).isEqualTo(1);
    }

    @Test
    void aPersonWhoSaysItIsNotTheirsPassesItOnWithoutWaiting() {
        Ask ask = ask("erin", null);

        asks.pass(ask.id(), "bob");
        assertThat(asked(ask)).containsExactly("1:bob", "2:cleo", "2:dana");
        assertThat(asks.answer(ask.id(), "bob", "A").outcome()).isEqualTo(Asks.Outcome.REFUSED);

        asks.pass(ask.id(), "cleo");
        assertThat(asks.find(ask.id()).state()).as("dana was asked too").isEqualTo(Ask.State.OPEN);
        asks.pass(ask.id(), "dana");
        assertThat(asks.find(ask.id()).state()).isEqualTo(Ask.State.UNANSWERED);
    }

    @Test
    void anAnswerIsTakenOnlyFromSomeoneWhoMayStillGiveIt() {
        Ask ask = ask("erin", null);
        AskOrder without = orders.update("ada", order, of(step(5, "cleo")));
        assertThat(asks.answer(ask.id(), "bob", "A").outcome()).as("taken out of the Ask Order")
                .isEqualTo(Asks.Outcome.REFUSED);

        orders.update("ada", without, of(step(5, "bob")));
        jdbc.update("DELETE FROM quvi_user WHERE user_id = 'bob'");
        assertThat(asks.answer(ask.id(), "bob", "A").outcome()).as("the account is gone").isEqualTo(Asks.Outcome.REFUSED);

        orders.delete("ada", orders.list("ada").get(0));
        assertThat(asks.find(ask.id()).state()).isEqualTo(Ask.State.WITHDRAWN);
    }

    @Test
    void theSameThingIsAskedOnceWhileItIsOpen() throws Exception {
        List<Callable<Long>> four = IntStream.range(0, 4).<Callable<Long>>mapToObj(i -> () -> ask("erin", "screen-7").id())
                .toList();
        List<Long> ids = together(four);
        assertThat(ids).containsOnly(ids.get(0));

        assertThat(asks.withdraw(ids.get(0), "conv-2", "erin")).as("only from where it was asked").isFalse();
        assertThat(asks.withdraw(ids.get(0), "conv-1", "erin")).isTrue();
        assertThat(ask("erin", "screen-7").id()).isNotEqualTo(ids.get(0));
    }

    @Test
    void ofManyAnswersAndMovesAtOnceOneAnswerWinsAndAStepStandsOnce() throws Exception {
        for (int round = 0; round < 5; round++) {
            Ask ask = ask("erin", null);
            hands.pass(30);
            assertThat(together(List.<Callable<Integer>>of(asks::moveDue, asks::moveDue, asks::moveDue)).stream()
                    .mapToInt(Integer::intValue).sum()).isEqualTo(1);
            assertThat(asked(ask)).containsExactly("1:bob", "2:cleo", "2:dana");

            hands.pass(60);
            List<Asks.Reply> out = together(List.<Callable<Asks.Reply>>of(() -> asks.answer(ask.id(), "bob", "bob"),
                    () -> asks.answer(ask.id(), "cleo", "cleo"), () -> asks.answer(ask.id(), "dana", "dana"), () -> {
                        asks.moveDue();
                        return null;
                    })).stream().filter(Objects::nonNull).toList();
            assertThat(out).extracting(Asks.Reply::outcome)
                    .containsExactlyInAnyOrder(Asks.Outcome.TAKEN, Asks.Outcome.CLOSED, Asks.Outcome.CLOSED);
            Ask ended = asks.find(ask.id());
            assertThat(ended.state()).isEqualTo(Ask.State.ANSWERED);
            assertThat(ended.answer()).as("the answer kept is the winner's").isEqualTo(ended.answeredBy());
            assertThat(out).as("whoever came too late is told who answered").extracting(r -> r.ask().answeredBy())
                    .containsOnly(ended.answeredBy());
        }
    }

    @Test
    void aCardStandsOnceBeforeEachPersonAsked_andOnlyWhileTheAskIsOpen() throws Exception {
        Ask ask = ask("erin", null);
        assertThat(asks.uncarded(10)).extracting(Ask.Uncarded::person).containsExactly("bob");
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
        assertThat(together(List.of(() -> asks.carded(ask.id(), "bob", "c-1", now),
                () -> asks.carded(ask.id(), "bob", "c-2", now)))).containsOnlyOnce(true);
        assertThat(asks.uncarded(10)).isEmpty();
        assertThat(asks.standing("bob")).singleElement().satisfies(c -> {
            assertThat(c.sessionId()).isIn("c-1", "c-2");
            assertThat(c.at()).isEqualTo(now);
        });
        assertThat(asks.openIn("conv-1", "erin")).extracting(Ask::id).containsExactly(ask.id());

        asks.answer(ask.id(), "bob", "B");
        assertThat(asks.standing("bob")).isEmpty();
        assertThat(asks.openIn("conv-1", "erin")).isEmpty();
        assertThat(asks.answeredBy("bob", 5)).singleElement().satisfies(c -> assertThat(c.ask().answer()).isEqualTo("B"));
        assertThat(asks.answeredBy("cleo", 5)).isEmpty();
    }

    @Test
    void whileADecisionIsOnItsWayNothingElseHappens_andItEndsOrOpensAgain() throws Exception {
        Ask ask = ask("erin", "screen-8");
        hands.pass(30);
        asks.moveDue();
        assertThat(together(List.of(() -> asks.decide(ask.id(), "bob").outcome(), () -> asks.decide(ask.id(), "cleo").outcome(),
                () -> asks.decide(ask.id(), "dana").outcome()))).containsOnlyOnce(Asks.Outcome.TAKEN)
                .doesNotContain(Asks.Outcome.REFUSED);
        assertThat(asks.find(ask.id()).state()).isEqualTo(Ask.State.DECIDING);
        String by = jdbc.queryForObject("SELECT deciding_by FROM quring_ask", String.class);
        String other = by.equals("bob") ? "cleo" : "bob";

        hands.pass(60);
        assertThat(asks.moveDue()).as("it does not move on").isZero();
        assertThat(asks.mayAnswer(ask.id(), other).outcome()).isEqualTo(Asks.Outcome.CLOSED);
        assertThat(asks.withdraw(ask.id(), "conv-1", "erin")).isFalse();
        assertThat(ask("erin", "screen-8").id()).as("still the same ask").isEqualTo(ask.id());
        assertThat(asks.decided(ask.id(), other, "approved")).as("not theirs to end").isNull();

        asks.reopen(ask.id(), by);
        assertThat(asks.moveDue()).as("the wait that ran out meanwhile").isEqualTo(1);
        assertThat(asks.decide(ask.id(), other).outcome()).isEqualTo(Asks.Outcome.TAKEN);
        assertThat(asks.decided(ask.id(), other, "approved").answeredBy()).isEqualTo(other);
        assertThat(asks.find(ask.id()).state()).isEqualTo(Ask.State.ANSWERED);
    }

    @Test
    void ofManyDecisionsPressedAtOnceOneIsTakenAndTheOthersAreToldSo() throws Exception {
        for (int round = 0; round < 10; round++) {
            Ask ask = ask("erin", null);
            hands.pass(30);
            asks.moveDue();
            List<Asks.Reply> out = together(List.<Callable<Asks.Reply>>of(() -> asks.decide(ask.id(), "bob"),
                    () -> asks.decide(ask.id(), "cleo"), () -> asks.decide(ask.id(), "dana")));
            assertThat(out).extracting(Asks.Reply::outcome)
                    .containsExactlyInAnyOrder(Asks.Outcome.TAKEN, Asks.Outcome.CLOSED, Asks.Outcome.CLOSED);
            assertThat(out).as("whoever came too late sees it on its way").extracting(r -> r.ask().state())
                    .containsOnly(Ask.State.DECIDING);
        }
    }

    @Test
    void aDecisionCutOffOnItsWayEndsAsNotKnown_andIsNotTakenAgain() {
        Ask ask = ask("erin", null);
        asks.decide(ask.id(), "bob");
        hands.pass(5);
        assertThat(asks.endCutOff()).as("it may still be running").isZero();
        hands.pass(6);
        assertThat(asks.endCutOff()).isEqualTo(1);
        assertThat(asks.endCutOff()).isZero();

        Ask ended = asks.find(ask.id());
        assertThat(ended.state()).isEqualTo(Ask.State.UNSURE);
        assertThat(ended.answeredBy()).isEqualTo("bob");
        assertThat(asks.decided(ask.id(), "bob", "approved")).as("the answer that came too late").isNull();
        assertThat(asks.decide(ask.id(), "bob").outcome()).isEqualTo(Asks.Outcome.CLOSED);
    }

    @Test
    void whomTheServerTurnsAwayIsNotWaitedFor_andKeepsTheCard() {
        Ask ask = ask("erin", null);
        asks.carded(ask.id(), "bob", "c-1", LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS));

        asks.turnedAway(ask.id(), "bob");
        assertThat(asked(ask)).containsExactly("1:bob", "2:cleo", "2:dana");
        asks.turnedAway(ask.id(), "bob");
        asks.turnedAway(ask.id(), "cleo");
        assertThat(asks.find(ask.id()).state()).as("dana is still waited for").isEqualTo(Ask.State.OPEN);
        assertThat(asks.standing("bob")).hasSize(1);
        asks.pass(ask.id(), "dana");
        assertThat(asks.find(ask.id()).state()).isEqualTo(Ask.State.UNANSWERED);
        assertThat(asks.decide(ask.id(), "bob").outcome()).isEqualTo(Asks.Outcome.TAKEN);
    }

    private void bobIsAway(int fromDay, int toDay) {
        LocalDateTime today = LocalDateTime.ofInstant(hands.instant(), ZoneOffset.UTC);
        settings.save(new PersonKey("bob"), Map.of(UserSettingService.AWAY, today.plusDays(fromDay).toLocalDate() + "~"
                + today.plusDays(toDay).toLocalDate() + " Etc/UTC"));
    }

    private static AskOrder.Definition limited(Integer open, Integer day, AskOrder.Step... steps) {
        return new AskOrder.Definition("picks", "which drawing to take", null, true, null, null, List.of(steps), List.of(),
                open, day);
    }

    @Test
    void whoeverIsAwayIsPassedOver_butCanStillAnswerWhatTheyWereAsked() {
        Ask before = ask("erin", null);
        bobIsAway(0, 3);
        assertThat(asks.answer(before.id(), "bob", "A").outcome()).isEqualTo(Asks.Outcome.TAKEN);
        assertThat(asked(ask("erin", null))).containsExactly("2:cleo", "2:dana");

        order = orders.update("ada", order, of(step(30, "bob")));
        assertThatThrownBy(() -> ask("erin", null)).as("nobody else to turn to").isInstanceOf(AskOrders.Rejected.class)
                .hasMessageContaining("away");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_ask", Integer.class)).as("nothing is left of it").isEqualTo(2);

        bobIsAway(-5, -1);
        assertThat(asked(ask("erin", null))).as("back again").containsExactly("1:bob");
    }

    @Test
    void whoeverWasPassedOverInOneStepIsAskedInALaterStepOnceTheyCanBe() {
        long group = GroupRows.group(jdbc, "drawings");
        try {
            GroupRows.member(jdbc, group, "bob");
            GroupRows.member(jdbc, group, "cleo");
            AskOrder.Step members = new AskOrder.Step(List.of(), group, 24 * 60, WaitCounts.ALWAYS);

            order = orders.update("ada", order, of(members, step(60, "bob")));
            bobIsAway(0, 0);
            Ask named = ask("erin", null);
            assertThat(asked(named)).containsExactly("1:cleo");
            hands.pass(24 * 60);
            asks.moveDue();
            assertThat(asked(named)).as("back when the step that names them is asked").containsExactly("1:cleo", "2:bob");

            order = orders.update("ada", order, of(step(24 * 60, "bob", "dana"), members, members));
            bobIsAway(0, 1);
            Ask grouped = ask("erin", null);
            hands.pass(24 * 60);
            asks.moveDue();
            assertThat(asked(grouped)).as("still away").containsExactly("1:dana", "2:cleo");
            hands.pass(24 * 60);
            asks.moveDue();
            assertThat(asked(grouped)).as("whoever was asked is not asked again").containsExactly("1:dana", "2:cleo", "3:bob");
        } finally {
            jdbc.update("DELETE FROM quring_group_member WHERE group_id = ?", group);
            jdbc.update("DELETE FROM quring_group WHERE group_id = ?", group);
        }
    }

    @Test
    void aPersonIsAskedNoMoreOftenInADayThanTheOrderAllows() {
        order = orders.update("ada", order, limited(null, 2, step(30, "bob"), step(60, "cleo")));
        assertThat(asked(ask("erin", null))).containsExactly("1:bob");
        assertThat(asked(ask("erin", null))).containsExactly("1:bob");
        assertThat(asked(ask("erin", null))).containsExactly("2:cleo");
        hands.pass(24 * 60);
        assertThat(asked(ask("erin", null))).containsExactly("1:bob");
    }

    @Test
    void ofManyStartedAtOnceNoMoreRunThanTheOrderAllows_andAnUnansweredOneTakesNoRoom() throws Exception {
        order = orders.update("ada", order, limited(2, null, step(30, "bob")));
        List<Callable<Boolean>> six = IntStream.range(0, 6).<Callable<Boolean>>mapToObj(i -> () -> {
            try {
                ask("erin", null);
                return true;
            } catch (AskOrders.Rejected e) {
                return false;
            }
        }).toList();
        assertThat(together(six).stream().filter(made -> made)).hasSize(2);

        hands.pass(30);
        assertThat(asks.moveDue()).isEqualTo(2);
        assertThat(asks.openIn("conv-1", "erin")).as("both still take an answer").hasSize(2);
        assertThat(asked(ask("erin", null))).containsExactly("1:bob");
    }
}
