package com.daquv.quviagent.pccall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.OpenableAddresses;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — the outcome of quring's own call that the sandbox's command collected is never told to the conversation; one nobody
 * collected is told once, as the app's notice, however many instances sweep; a refusal is told at once as well as answered to the
 * command, and only once. A pulled file whose outcome was told never enters the sandbox afterwards and is dropped by the instance
 * holding it, even when another instance told it. An instance that opens no turns tells nothing.
 *
 * Rule: RD-I12, RD-A15
 */
@SpringBootTest
class UncollectedOutcomeIsToldTest {

    private static final Instant START = Instant.parse("2026-12-21T00:00:00Z");

    @Autowired
    private QuringPcCallRepository repository;
    @Autowired
    private LongTexts texts;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactions;

    private final AtomicReference<Instant> now = new AtomicReference<>(START);
    private final SessionOwners owners = mock(SessionOwners.class);
    private final List<String> told = new CopyOnWriteArrayList<>();
    private final PcCallFiles oneFiles = new PcCallFiles();
    private PcCalls one;
    private PcCalls two;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM quring_pc_call");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'pc_call'");
        Clock clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        Supplier<AppNotices> notices = () -> (sessionId, owner, text) -> told.add(sessionId + "|" + owner + "|" + text);
        // two instances over one database
        one = new PcCalls(repository, texts, owners, mock(SessionStore.class), mock(NativeLinks.class), mock(AuditLog.class), clock,
                PcCallTargets.NONE, notices, oneFiles);
        two = new PcCalls(repository, texts, owners, mock(SessionStore.class), mock(NativeLinks.class), mock(AuditLog.class), clock,
                PcCallTargets.NONE, notices);
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ACTIVE)));
    }

    private <T> T tx(Supplier<T> work) {
        return new TransactionTemplate(transactions).execute(s -> work.get());
    }

    private String remote(String session, boolean unasked) {
        return tx(() -> one.create(new PcCalls.NewCall(session, "maker", "ship", PcCalls.REMOTE_EXEC, "acme",
                JsonMappers.DEFAULT.createObjectNode().put("command", "uptime").put("dir", "/srv/acme").put("alias", "web1"),
                unasked, null, List.of("remote"))));
    }

    private void ranAndAnswered(String id, String stdout) {
        tx(() -> one.decide(id, "maker", true, "laptop", null));
        tx(() -> one.result(id, "maker", new PcCallApi.Result(true, 0, stdout, null, null)));
    }

    private void at(Duration after) {
        now.set(START.plus(after));
    }

    private void bothSweep() {
        tx(() -> one.expire());
        tx(() -> two.expire());
    }

    @Test
    void anOutcomeNobodyCollectedIsToldOnceAsTheAppsNotice_whicheverInstanceSweeps() {
        String id = remote("s1", true);
        ranAndAnswered(id, "up 3 days");

        at(Duration.ofSeconds(30));
        bothSweep();
        assertThat(told).as("the command may still collect it").isEmpty();

        at(Duration.ofSeconds(61));
        bothSweep();
        at(Duration.ofMinutes(5));
        bothSweep();

        assertThat(told).singleElement().satisfies(t -> assertThat(t)
                .startsWith("s1|maker|" + OpenableAddresses.appNotice())
                .contains(OutcomeNotices.uncollected())
                .contains("도구: remote_exec · 도메인: acme")
                .contains("up 3 days")
                .contains("(exit 0)"));
        assertThat(tx(() -> one.collect(id, "s1"))).as("still readable once told").isPresent();
        bothSweep();
        assertThat(told).hasSize(1);
    }

    @Test
    void anInstanceThatOpensNoTurnsLeavesTheTellingToTheOneThatDoes() {
        InstanceRole leaving = mock(InstanceRole.class);
        InstanceRole staying = mock(InstanceRole.class);
        when(staying.opensTurns()).thenReturn(true);
        one.standsAs(new AgentInstance("a", "a1"), leaving);
        two.standsAs(new AgentInstance("b", "b1"), staying);
        ranAndAnswered(remote("s1", true), "up 3 days");
        at(Duration.ofSeconds(61));

        tx(() -> one.expire());
        assertThat(told).as("telling opens a turn").isEmpty();
        tx(() -> two.expire());
        assertThat(told).hasSize(1);
    }

    private String pulledOnOne() {
        String id = tx(() -> one.create(new PcCalls.NewCall("s1", "maker", "ship", PcCalls.REMOTE_PULL, "acme",
                JsonMappers.DEFAULT.createObjectNode().put("path", "/srv/acme/a.log").put("dir", "/srv/acme").put("alias", "web1"),
                true, null, List.of("remote"))));
        tx(() -> one.decide(id, "maker", true, "laptop", null));
        tx(() -> one.result(id, "maker", new PcCallApi.Result(true, 0, null, null, null, null, null,
                Base64.getEncoder().encodeToString("abc".getBytes(StandardCharsets.UTF_8)))));
        return id;
    }

    @Test
    void aPulledFileWhoseOutcomeWasToldIsNotHandedToTheSandbox_andItsHolderDropsIt() {
        String late = pulledOnOne();
        String left = pulledOnOne();
        assertThat(oneFiles.find(left, PcCallFiles.Way.PULL)).isPresent();

        at(Duration.ofSeconds(61));
        tx(() -> two.expire());
        assertThat(told).hasSize(2).allSatisfy(t -> assertThat(t).contains("가져온 파일(3 bytes)은 샌드박스에 들어가지 않았다"));

        assertThat(tx(() -> one.collect(late, "s1"))).isPresent();
        assertThat(tx(() -> one.takePulled(late))).as("told that it did not enter the sandbox").isEmpty();
        assertThat(tx(() -> one.sweepFiles())).as("well before the 30 minutes").isEqualTo(1);
        assertThat(oneFiles.held()).isEmpty();
    }

    @Test
    void anOutcomeTheCommandCollectedIsNeverTold_butReadingBeforeTheEndCollectsNothing() {
        String collected = remote("s1", true);
        ranAndAnswered(collected, "up 3 days");
        assertThat(tx(() -> one.collect(collected, "s1"))).get().extracting(PcCalls.Own::status).isEqualTo("done");

        String readEarly = remote("s1", true);
        assertThat(tx(() -> two.collect(readEarly, "s1"))).get().extracting(PcCalls.Own::status).isEqualTo("pending");
        ranAndAnswered(readEarly, "load average: 0.1");

        at(Duration.ofMinutes(5));
        bothSweep();

        assertThat(told).singleElement().satisfies(t -> assertThat(t).contains("load average").doesNotContain("up 3 days"));
    }

    @Test
    void aRefusalIsToldAtOnceAsWellAsAnsweredToTheCommand_andOnlyOnce() {
        String id = remote("s1", false);

        tx(() -> one.decide(id, "maker", false, "laptop", "운영 시간이라 안 돼요"));

        assertThat(told).singleElement().satisfies(t -> assertThat(t)
                .contains(OpenableAddresses.appNotice())
                .contains(OutcomeNotices.refusalAlsoTold())
                .contains("[거절]")
                .contains("사람이 적은 거절 이유: 운영 시간이라 안 돼요"));
        assertThat(tx(() -> one.collect(id, "s1"))).get().extracting(PcCalls.Own::refusal).isEqualTo("운영 시간이라 안 돼요");
        at(Duration.ofMinutes(5));
        bothSweep();
        assertThat(told).hasSize(1);
    }

    @Test
    void stopEverythingIsToldAtOnceAsTheAppsRefusal() {
        String id = remote("s1", false);

        tx(() -> one.refuseWaiting("maker", "the person stopped everything in the desktop app"));

        assertThat(told).singleElement().satisfies(t -> assertThat(t).contains("데스크톱 앱이 이 호출을 실행하지 않았다")
                .contains(OutcomeNotices.stopped()));
        assertThat(tx(() -> one.collect(id, "s1"))).get().extracting(PcCalls.Own::status).isEqualTo("rejected");
    }

    @Test
    void aCallClosedWaitingForItsResultIsToldThatWhetherItRanIsUnknown_andOneNeverDecidedThatItDidNotRun() {
        String approved = remote("s1", false);
        tx(() -> one.decide(approved, "maker", true, "laptop", null));
        remote("s1", false);

        at(Duration.ofMinutes(10).plusSeconds(1));
        bothSweep();
        assertThat(told).as("the command may still collect the expiry").isEmpty();
        at(Duration.ofMinutes(11).plusSeconds(2));
        bothSweep();
        assertThat(told).singleElement().satisfies(t -> assertThat(t).contains("10분 안에 데스크톱 앱에서 승인되지 않아"));

        at(Duration.ofMinutes(30).plusSeconds(1));
        bothSweep();
        at(Duration.ofMinutes(31).plusSeconds(2));
        bothSweep();
        assertThat(told).hasSize(2);
        assertThat(told.get(1)).contains("승인했지만(기기 laptop) 30분 안에 결과가 오지 않아 실패로 닫았다").contains("실행됐는지는 알 수 없다")
                .doesNotContain("결과: 실패");
        assertThat(tx(() -> one.collect(approved, "s1"))).get().extracting(PcCalls.Own::status).isEqualTo("failed");
    }

    @Test
    void aRegisteredServersCallAndAConversationThatCanNoLongerRunAreNotTold() {
        String theirs = tx(() -> one.create(new PcCalls.NewCall("s1", "maker", "ops", "exec", "web-1",
                JsonMappers.DEFAULT.createObjectNode().put("command", "ls"), false, null, List.of())));
        tx(() -> one.decide(theirs, "maker", false, "laptop", "no"));
        String ended = remote("s1", true);
        ranAndAnswered(ended, "up");
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ENDED)));

        at(Duration.ofMinutes(5));
        bothSweep();

        assertThat(told).isEmpty();
    }
}
