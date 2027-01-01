package com.daquv.quviagent.pccall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.allowance.Allowances;
import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — whether the person may use a remote call's server is asked again when the app takes the call up, not only when it
 * is made: a call on a server they may no longer use is not listed to their app and is closed as not run, blocked by the limit and
 * not left to lapse as the person's silence, and an approval while a switch is off closes the
 * call as the app's refusal, not run, with the reason answered to the app, kept for the sandbox's command and told to the
 * conversation at once. A refusal asks no switch, and a call on no server or of a registered server is not asked — but a delivery,
 * which a registered server makes for a customer domain, is asked its domain and the domain's agent switch again, and closed as the
 * app's refusal when either fails. A command that runs by an Allowance runs unasked only on a PC the Allowance stands on.
 *
 * Rule: RD-I8, RD-I29, RD-I30, RD-I34, BND-I4, BND-I5, BND-I6, BND-A3
 */
@SpringBootTest
class TakeUpAsksAgainTest {

    private static final String OFF = "A box manager switched the internal boxes off for the speaker. Say so.";
    private static final String ENDED = "This person may no longer use it. Say so.";
    private static final String SHIP_OFF = "Domain beta is not a customer domain this person may use with its agent switch on.";

    @Autowired
    private QuringPcCallRepository repository;
    @Autowired
    private LongTexts texts;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactions;

    private final SessionOwners owners = mock(SessionOwners.class);
    private final List<String> told = new CopyOnWriteArrayList<>();
    private final Set<String> gone = new HashSet<>();
    private final List<AuditEntry> lines = new CopyOnWriteArrayList<>();
    private final Set<String> switchedOff = new HashSet<>();
    private PcCalls calls;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM quring_pc_call");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'pc_call'");
        PcCallUses uses = new PcCallUses() {
            @Override
            public boolean mayUse(String server, String target, String userId) {
                return !gone.contains(target);
            }

            @Override
            public String useEnded(String server, String target, String userId) {
                return gone.contains(target) ? ENDED : null;
            }

            @Override
            public String takeUpRefusal(String server, String target, String userId) {
                return switchedOff.contains(target) ? OFF : null;
            }

            @Override
            public String shipRefusal(String domain, String userId) {
                return switchedOff.contains(domain) || gone.contains(domain) ? SHIP_OFF : null;
            }
        };
        Supplier<AppNotices> notices = () -> (sessionId, owner, text) -> told.add(text);
        calls = new PcCalls(repository, texts, owners, mock(SessionStore.class), mock(NativeLinks.class), lines::add,
                Clock.systemUTC(), PcCallTargets.NONE, notices, new PcCallFiles(), uses);
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ACTIVE)));
    }

    private <T> T tx(Supplier<T> work) {
        return new TransactionTemplate(transactions).execute(s -> work.get());
    }

    private String call(String server, String kind, String target, boolean unasked) {
        return tx(() -> calls.create(new PcCalls.NewCall("s1", "maker", server, kind, target,
                JsonMappers.DEFAULT.createObjectNode().put("command", "uptime").put("dir", "~/app").put("alias", "box"),
                unasked, null, List.of())));
    }

    @Test
    void aCallOnAServerThePersonMayNoLongerUseIsNotListed_andNotUsable() {
        String box = call("fleet", PcCalls.REMOTE_EXEC, "box-1", true);
        String domain = call("ship", PcCalls.REMOTE_PULL, "acme", false);
        String secret = call("ship", PcCalls.SECRET_REQUEST, "acme", false);
        String theirs = call("ops", "exec", "acme", false);
        gone.add("box-1");
        gone.add("acme");

        assertThat(tx(() -> calls.pending("maker", Set.of()))).extracting(PcCallApi.Pending::id).containsExactly(secret, theirs);
        assertThat(tx(() -> calls.mayUse(box, "maker"))).isFalse();
        assertThat(tx(() -> calls.mayUse(domain, "maker"))).isFalse();
        assertThat(tx(() -> calls.mayAnswer(box, "maker"))).as("an internal box's command has run: its result is taken").isTrue();
        assertThat(tx(() -> calls.mayAnswer(domain, "maker"))).isFalse();
        assertThat(tx(() -> calls.mayUse(secret, "maker"))).as("a secret request is on no server").isTrue();
        assertThat(tx(() -> calls.mayUse(theirs, "maker"))).as("a registered server's call").isTrue();
        assertThat(tx(() -> calls.mayUse(box, "someone-else"))).isFalse();
    }

    @Test
    void aWaitingCallOnAServerThePersonMayNoLongerUseIsClosedAsBlockedByTheLimit() {
        String domain = call("ship", PcCalls.REMOTE_EXEC, "acme", false);
        String delivery = call("packager", PcCalls.SHIP_SEND, "acme", false);
        String secret = call("ship", PcCalls.SECRET_REQUEST, "acme", false);
        String other = call("ship", PcCalls.REMOTE_EXEC, "beta", false);
        String running = call("ship", PcCalls.REMOTE_EXEC, "acme", false);
        tx(() -> calls.decision(running, "maker", true, "laptop", null));
        lines.clear();
        assertThat(tx(() -> calls.closeEnded())).as("they may still use every server").isZero();
        gone.add("acme");

        assertThat(tx(() -> calls.closeEnded())).isEqualTo(2);

        assertThat(lines).extracting(AuditEntry::callId).containsExactlyInAnyOrder(domain, delivery);
        assertThat(lines).allSatisfy(l -> {
            assertThat(l.code()).isEqualTo("rejected");
            assertThat(l.blocked()).isTrue();
            assertThat(l.basis()).isEqualTo(AuditEntry.Basis.LIMIT);
        });
        PcCalls.Own own = tx(() -> calls.collect(domain, "s1")).orElseThrow();
        assertThat(own.status()).isEqualTo("rejected");
        assertThat(own.refusal()).isEqualTo(ENDED);
        assertThat(tx(() -> calls.state(delivery, "packager", "s1")).orElseThrow().refusal()).as("the creator reads why").isEqualTo(ENDED);
        assertThat(told).as("the delivery is told by its creator").singleElement().satisfies(t -> assertThat(t).contains(ENDED));
        for (String waiting : List.of(secret, other)) {
            assertThat(tx(() -> calls.own(waiting, "s1")).orElseThrow().status()).isEqualTo("pending");
        }
        assertThat(tx(() -> calls.own(running, "s1")).orElseThrow().status()).as("it may have run").isEqualTo("approved");
        assertThat(tx(() -> calls.closeEnded())).as("closed once").isZero();
    }

    @Test
    void anApprovalWhileASwitchIsOffClosesTheCallAsTheAppsRefusal_toldAtOnce() {
        String id = call("fleet", PcCalls.REMOTE_EXEC, "box-1", true);
        switchedOff.add("box-1");

        assertThat(tx(() -> calls.decision(id, "maker", true, "laptop", null))).contains(new PcCallApi.Decided(false, OFF));

        PcCalls.Own own = tx(() -> calls.collect(id, "s1")).orElseThrow();
        assertThat(own.status()).as("not run").isEqualTo("rejected");
        assertThat(own.refusal()).isEqualTo(OFF);
        assertThat(told).singleElement().satisfies(t -> assertThat(t)
                .contains(OutcomeNotices.refusalAlsoTold())
                .contains("데스크톱 앱이 이 호출을 실행하지 않았다")
                .contains("이유: " + OFF)
                .doesNotContain("[거절]"));
        assertThat(tx(() -> calls.decision(id, "maker", true, "laptop", null))).as("closed once").contains(new PcCallApi.Decided(false, OFF));
        assertThat(told).hasSize(1);
    }

    @Test
    void theLineOfADecisionTellsWhoLetItRunOrStoppedIt() {
        switchedOff.add("box-off");
        assertThat(decided("box-1", true, true, false)).isEqualTo("person allowed");
        assertThat(decided("box-1", true, false, true)).as("the person had said not to be asked again").isEqualTo("allowance allowed");
        assertThat(decided("box-1", true, false, false)).isEqualTo("rule allowed");
        assertThat(decided("box-1", false, true, false)).as("a person's no is an answer").isEqualTo("person allowed");
        assertThat(decided("box-1", false, false, false)).isEqualTo("app blocked");
        assertThat(decided("box-off", true, true, false)).as("the organization's switch").isEqualTo("limit blocked");
        assertThat(decided("box-1", true, null, false)).as("an app that does not say").isEqualTo("null allowed");
    }

    @Test
    void anAllowanceIsKeptWhenThePersonChoosesItAndOneThatEndedStopsTheCallAtTakeUp() {
        Allowances allowances = mock(Allowances.class);
        calls.keeps(allowances);
        String asked = call("fleet", PcCalls.REMOTE_EXEC, "box-1", false);
        tx(() -> calls.decision(asked, "maker", true, "laptop", null, true, true, false));
        verify(allowances).give(any(), eq("laptop"), eq(asked));

        String again = call("fleet", PcCalls.REMOTE_EXEC, "box-1", true);
        when(allowances.standsOn(any())).thenReturn(Set.of("desktop"));
        lines.clear();
        assertThat(tx(() -> calls.decision(again, "maker", true, "laptop", null, false, false, true)).orElseThrow().ok()).isFalse();
        assertThat(lines.get(0).blocked()).isTrue();
        assertThat(lines.get(0).basis()).isEqualTo(AuditEntry.Basis.PERSON);

        when(allowances.standsOn(any())).thenReturn(Set.of("laptop", "desktop"));
        String standing = call("fleet", PcCalls.REMOTE_EXEC, "box-1", true);
        assertThat(tx(() -> calls.decision(standing, "maker", true, "laptop", null, false, false, true)).orElseThrow().ok()).isTrue();
    }

    @Test
    void aCallAnAllowanceLetsRunIsListedToRunUnaskedOnlyToThePcItStandsOn() {
        Allowances allowances = mock(Allowances.class);
        calls.keeps(allowances);
        when(allowances.standsOn(any())).thenReturn(Set.of("desktop"));
        tx(() -> calls.create(new PcCalls.NewCall("s1", "maker", "fleet", PcCalls.REMOTE_EXEC, "box-1",
                JsonMappers.DEFAULT.createObjectNode().put("command", "uptime").put("dir", "~/app").put("alias", "box"), true,
                JsonMappers.DEFAULT.createObjectNode().put("verdict", "auto").put("autoBecause", "remembered"), List.of())));

        assertThat(listedUnasked("desktop")).isTrue();
        assertThat(listedUnasked("laptop")).as("asked there, whatever that app still keeps").isFalse();
    }

    private boolean listedUnasked(String device) {
        return tx(() -> calls.pending("maker", Set.of(PcShellTool.deviceCapability(device)))).get(0).auto();
    }

    private String decided(String box, boolean approve, Boolean asked, boolean remembered) {
        String id = call("fleet", PcCalls.REMOTE_EXEC, box, false);
        lines.clear();
        tx(() -> calls.decision(id, "maker", approve, "laptop", null, false, asked, remembered));
        AuditEntry line = lines.get(0);
        return (line.basis() == null ? "null" : line.basis().word()) + (line.blocked() ? " blocked" : " allowed");
    }

    @Test
    void aRefusalAsksNoSwitch_andAnApprovalWithTheSwitchOnRuns() {
        String refused = call("fleet", PcCalls.REMOTE_EXEC, "box-1", false);
        String approved = call("fleet", PcCalls.REMOTE_EXEC, "box-2", false);
        switchedOff.add("box-1");

        assertThat(tx(() -> calls.decision(refused, "maker", false, "laptop", "not now"))).contains(new PcCallApi.Decided(true));
        assertThat(told).singleElement().satisfies(t -> assertThat(t).contains("[거절]").contains("not now"));
        assertThat(tx(() -> calls.decision(approved, "maker", true, "laptop", null))).contains(new PcCallApi.Decided(true));
        assertThat(tx(() -> calls.collect(approved, "s1"))).get().extracting(PcCalls.Own::status).isEqualTo("approved");
    }

    @Test
    void aDeliveryIsAskedItsDomainAgainWhenTheAppTakesItUp_andAnotherDomainOrTheSwitchClosesItAsTheAppsRefusal() {
        String usable = call("packager", PcCalls.SHIP_SEND, "acme", false);
        String off = call("packager", PcCalls.SHIP_SEND, "beta", false);
        switchedOff.add("beta");

        assertThat(tx(() -> calls.decision(off, "maker", true, "laptop", null))).contains(new PcCallApi.Decided(false, SHIP_OFF));
        PcCallApi.State state = tx(() -> calls.state(off, "packager", "s1")).orElseThrow();
        assertThat(state.status()).as("not run").isEqualTo("rejected");
        assertThat(state.refusal()).as("the creator reads why").isEqualTo(SHIP_OFF);
        assertThat(told).as("a registered server's call is told by its creator, not by quring").isEmpty();

        gone.add("acme");
        assertThat(tx(() -> calls.pending("maker", Set.of("ship")))).extracting(PcCallApi.Pending::id).doesNotContain(usable);
        assertThat(tx(() -> calls.mayUse(usable, "maker"))).isFalse();
        gone.remove("acme");
        assertThat(tx(() -> calls.decision(usable, "maker", true, "laptop", null))).contains(new PcCallApi.Decided(true));
    }
}
