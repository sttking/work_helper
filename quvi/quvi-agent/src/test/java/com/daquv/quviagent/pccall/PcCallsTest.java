package com.daquv.quviagent.pccall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — a PC call is its person's alone, one device decides it, it dies at its time, a result ends it once and is bounded, and
 * each step leaves one Audit Log line without the call's arguments or output. A file a call carries is at most 20 MB, stays in the
 * receiving process's scratch and never in the database, and goes when the call is over or once it is taken. A remote command of
 * 65,536 characters is taken whatever its characters weigh in bytes.
 *
 * Rule: SHL-C11, SHL-C12, RD-A15, RD-A20, DL-I14
 */
@SpringBootTest
class PcCallsTest {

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
    private final SessionStore sessions = mock(SessionStore.class);
    private final NativeLinks links = mock(NativeLinks.class);
    private final AuditLog audit = mock(AuditLog.class);
    private PcCalls calls;
    private Clock clock;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM quring_pc_call");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'pc_call'");
        clock = new Clock() {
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
        PcCalls plain = new PcCalls(repository, texts, owners, sessions, links, audit, clock);
        // the service's methods are transactional in the application; here one transaction per call, as the proxy would make
        calls = plain;
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ACTIVE)));
        when(sessions.find("s1", "maker")).thenReturn(Optional.of(new SessionStore.SessionInfo("s1", "idle", 0, "0", "maker", "Q4 numbers", 0, null, null, false)));
    }

    private <T> T tx(java.util.function.Supplier<T> work) {
        return new TransactionTemplate(transactions).execute(s -> work.get());
    }

    private PcCalls.NewCall call(String kind) {
        return new PcCalls.NewCall("s1", "maker", "ops", kind, "web-1", JsonMappers.DEFAULT.createObjectNode().put("command", "ls -l"),
                false, null, List.of());
    }

    private String create() {
        return tx(() -> calls.create(call("exec")));
    }

    private static PcCallApi.Result ok(String out) {
        return new PcCallApi.Result(true, 0, out, null, null);
    }

    @Test
    void theAppThatUsesThePcIsToldWhenNobodyWaitsForItAnyMore() {
        PcCalls.NewCall act = new PcCalls.NewCall("s1", "maker", "pc", PcCalls.PC_ACT, "pc", JsonMappers.DEFAULT.createObjectNode(), true, null, List.of());
        String waiting = tx(() -> calls.create(act));
        assertThat(tx(() -> calls.cancel(waiting, "pc", "s1"))).isTrue();
        verify(links, never()).send(any(), any(), contains("pc_call_over"));

        String running = tx(() -> calls.create(act));
        tx(() -> calls.decide(running, "maker", true, "PC-1", null));
        assertThat(tx(() -> calls.cancel(running, "pc", "s1"))).isTrue();
        verify(links).send("maker", "PC-1", "{\"type\":\"pc_call_over\",\"id\":\"" + running + "\"}");
    }

    @Test
    void aCallIsListedToItsPersonOnlyAndTheirAppIsToldOneIsWaiting() {
        String id = create();

        List<PcCallApi.Pending> mine = tx(() -> calls.pending("maker", Set.of()));
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).id()).isEqualTo(id);
        assertThat(mine.get(0).tool()).isEqualTo("exec");
        assertThat(mine.get(0).domain()).isEqualTo("web-1");
        assertThat(mine.get(0).kind()).isEqualTo("ops");
        assertThat(mine.get(0).args().path("command").asText()).isEqualTo("ls -l");
        assertThat(mine.get(0).conversation()).isEqualTo(new PcCallApi.Conversation("s1", "Q4 numbers"));
        assertThat(tx(() -> calls.pending("someone-else", Set.of()))).isEmpty();
        verify(links).send("maker", null, "{\"type\":\"pc_call_waiting\"}");
        assertThat(tx(() -> calls.isOf(id, "someone-else"))).isFalse();
    }

    @Test
    void aCallIsListedOnlyToAnAppThatCanDoWhatItRequires() {
        tx(() -> calls.create(new PcCalls.NewCall("s1", "maker", "ops", "exec", "web-1", JsonMappers.DEFAULT.createObjectNode(),
                false, null, List.of("secret"))));

        assertThat(tx(() -> calls.pending("maker", Set.of("net")))).isEmpty();
        assertThat(tx(() -> calls.pending("maker", Set.of("net", "secret")))).hasSize(1);
    }

    @Test
    void onlyTheFirstDeviceToDecideWins() {
        String id = create();

        assertThat(tx(() -> calls.decide(id, "maker", true, "pc", null))).contains(true);
        assertThat(tx(() -> calls.decide(id, "maker", true, "laptop", null))).as("a second approval").contains(false);
        assertThat(tx(() -> calls.decide(id, "maker", false, "laptop", "no"))).as("a refusal after it").contains(false);
        assertThat(tx(() -> calls.decide(id, "someone-else", true, "x", null))).as("not their call").isEmpty();
        assertThat(tx(() -> calls.pending("maker", Set.of()))).as("no longer waiting").isEmpty();
    }

    @Test
    void aRefusalCarriesThePersonsWordsBackToTheCreatorAndNoOneElsesCreatorReadsIt() {
        String id = create();

        tx(() -> calls.decide(id, "maker", false, "pc", "x".repeat(900)));

        PcCallApi.State state = tx(() -> calls.state(id, "ops", "s1")).orElseThrow();
        assertThat(state.status()).isEqualTo("rejected");
        assertThat(state.refusal()).hasSize(500);
        assertThat(tx(() -> calls.state(id, "other-server", "s1"))).as("another server").isEmpty();
        assertThat(tx(() -> calls.state(id, "ops", "s2"))).as("another conversation").isEmpty();
    }

    @Test
    void aResultEndsAnApprovedCallOnceAndIsBounded() {
        String id = create();
        assertThat(tx(() -> calls.result(id, "maker", ok("early")))).as("before any approval").contains(new PcCallApi.Resulted(false, null, null));
        tx(() -> calls.decide(id, "maker", true, "pc", null));

        PcCallApi.Resulted done = tx(() -> calls.result(id, "maker", ok("a".repeat(40_000)))).orElseThrow();

        assertThat(done.ok()).isTrue();
        assertThat(done.status()).isEqualTo("done");
        assertThat(done.cut()).isGreaterThan(20_000);
        PcCallApi.State state = tx(() -> calls.state(id, "ops", "s1")).orElseThrow();
        assertThat(state.status()).isEqualTo("done");
        assertThat(state.result().path("stdout").asText().getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThanOrEqualTo(16 * 1024);
        assertThat(state.result().path("stdout").asText()).contains("bytes cut");
        assertThat(tx(() -> calls.result(id, "maker", ok("again")))).as("a second result").contains(new PcCallApi.Resulted(false, null, null));
        assertThat(tx(() -> calls.result(id, "someone-else", ok("x")))).isEmpty();
    }

    @Test
    void aFailedRunIsFailed() {
        String id = create();
        tx(() -> calls.decide(id, "maker", true, "pc", null));

        PcCallApi.Resulted failed = tx(() -> calls.result(id, "maker", new PcCallApi.Result(false, 2, null, "boom", "exit 2"))).orElseThrow();

        assertThat(failed.status()).isEqualTo("failed");
        assertThat(tx(() -> calls.state(id, "ops", "s1")).orElseThrow().result().path("error").asText()).isEqualTo("exit 2");
    }

    @Test
    void aCallNotDecidedInTimeExpires_andOneApprovedWhoseResultNeverCameFails() {
        String waiting = create();
        String running = create();
        String forgotten = create();
        now.set(START.plus(Duration.ofMinutes(5)));
        // the approval gives the run thirty minutes of its own, counted from the decision
        tx(() -> calls.decide(running, "maker", true, "pc", null));
        tx(() -> calls.decide(forgotten, "maker", true, "pc", null));
        now.set(START.plus(Duration.ofMinutes(11)));

        assertThat(tx(() -> calls.decide(waiting, "maker", true, "pc", null))).as("too late to decide").contains(false);
        assertThat(tx(() -> calls.state(waiting, "ops", "s1")).orElseThrow().status()).as("said so before the sweep ran").isEqualTo("expired");
        assertThat(tx(() -> calls.expire())).isEqualTo(1);
        now.set(START.plus(Duration.ofMinutes(5 + 29)));
        assertThat(tx(() -> calls.expire())).as("a result still awaited at 29 minutes").isZero();
        assertThat(tx(() -> calls.result(running, "maker", ok("in time")))).contains(new PcCallApi.Resulted(true, "done", 0));
        now.set(START.plus(Duration.ofMinutes(5 + 30)));
        PcCallApi.State unswept = tx(() -> calls.state(forgotten, "ops", "s1")).orElseThrow();
        assertThat(unswept.status()).as("said so before the sweep ran").isEqualTo("failed");
        assertThat(unswept.result().path("error").asText()).isEqualTo("no result arrived — whether the command ran is unknown");
        assertThat(tx(() -> calls.expire())).isEqualTo(1);
        PcCallApi.State closed = tx(() -> calls.state(forgotten, "ops", "s1")).orElseThrow();
        assertThat(closed.status()).as("whether it ran is unknown: not expired").isEqualTo("failed");
        assertThat(closed.result().path("ok").asBoolean(true)).isFalse();
        assertThat(closed.result().path("error").asText()).isEqualTo("no result arrived — whether the command ran is unknown");
        assertThat(tx(() -> calls.result(forgotten, "maker", ok("too late")))).as("a result after the close")
                .contains(new PcCallApi.Resulted(false, null, null));
        assertThat(tx(() -> calls.state(running, "ops", "s1")).orElseThrow().status()).as("a result already in stays").isEqualTo("done");
    }

    @Test
    void aCallRunWithoutAskingMayBeFlaggedOnce() {
        String unasked = tx(() -> calls.create(new PcCalls.NewCall("s1", "maker", "ops", "exec", "web-1",
                JsonMappers.DEFAULT.createObjectNode(), true, null, List.of())));
        String asked = create();
        tx(() -> calls.decide(unasked, "maker", true, "pc", null));
        tx(() -> calls.decide(asked, "maker", true, "pc", null));

        assertThat(tx(() -> calls.flag(unasked, "maker", "should have asked"))).isTrue();
        assertThat(tx(() -> calls.flag(unasked, "maker", null))).as("twice").isFalse();
        assertThat(tx(() -> calls.flag(asked, "maker", null))).as("one that was asked").isFalse();
        assertThat(tx(() -> calls.flag(unasked, "someone-else", null))).isFalse();
    }

    @Test
    void stopAllRefusesThePersonsWaitingCallsWithWords() {
        String a = create();
        String b = create();
        tx(() -> calls.decide(b, "maker", true, "pc", null));

        assertThat(tx(() -> calls.refuseWaiting("maker", "stopped by the person"))).isEqualTo(1);

        assertThat(tx(() -> calls.state(a, "ops", "s1")).orElseThrow().status()).isEqualTo("rejected");
        assertThat(tx(() -> calls.state(a, "ops", "s1")).orElseThrow().refusal()).isEqualTo("stopped by the person");
        assertThat(tx(() -> calls.state(b, "ops", "s1")).orElseThrow().status()).as("one already approved is the app's to stop").isEqualTo("approved");
    }

    @Test
    void aServersOutputIsReadBackOnlyForItsPersonInItsConversationWithinTheHourAndOnlyWhenItSucceeded() {
        String id = tx(() -> calls.create(new PcCalls.NewCall("s1", "maker", PcCalls.FLEET, PcCalls.REMOTE_EXEC, "box-1",
                JsonMappers.DEFAULT.createObjectNode().put("command", "print-it"), false, null, List.of())));
        String failed = tx(() -> calls.create(new PcCalls.NewCall("s1", "maker", PcCalls.FLEET, PcCalls.REMOTE_EXEC, "box-1",
                JsonMappers.DEFAULT.createObjectNode().put("command", "fail"), false, null, List.of())));
        String other = create();
        for (String c : List.of(id, failed, other)) {
            tx(() -> calls.decide(c, "maker", true, "pc", null));
            tx(() -> calls.result(c, "maker", c.equals(failed) ? new PcCallApi.Result(false, 1, "partial", null, null) : ok("printed")));
        }

        assertThat(tx(() -> calls.recentOutputs("s1", "maker"))).containsExactly(new PcCalls.Output(id, "box-1", "print-it", "printed"));
        assertThat(tx(() -> calls.recentOutputs("s1", "someone-else"))).isEmpty();
        assertThat(tx(() -> calls.recentOutputs("s2", "maker"))).isEmpty();
        now.set(START.plus(Duration.ofMinutes(61)));
        assertThat(tx(() -> calls.recentOutputs("s1", "maker"))).isEmpty();
    }

    @Test
    void theCreatorCanCancelItsOwnUnfinishedCallOnly() {
        String id = create();

        assertThat(tx(() -> calls.cancel(id, "other-server", "s1"))).isFalse();
        assertThat(tx(() -> calls.cancel(id, "ops", "s1"))).isTrue();
        assertThat(tx(() -> calls.cancel(id, "ops", "s1"))).as("twice").isFalse();
        assertThat(tx(() -> calls.state(id, "ops", "s1")).orElseThrow().status()).isEqualTo("rejected");
    }

    @Test
    void aCallIsMadeOnlyForTheMakerOfAConversationThatCanStillRun() {
        when(owners.of("ended")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ENDED)));
        when(owners.of("theirs")).thenReturn(Optional.of(new SessionOwners.Standing("someone-else", null, SessionOwners.State.ACTIVE)));

        for (String session : new String[] {"ended", "theirs", "nothing"}) {
            assertThatThrownBy(() -> calls.create(new PcCalls.NewCall(session, "maker", "ops", "exec", "t",
                    JsonMappers.DEFAULT.createObjectNode(), false, null, List.of()))).as(session).isInstanceOf(PcCalls.Refused.class);
        }
        assertThat(repository.count()).isZero();
    }

    @Test
    void whatIsNotAWellFormedCallIsRefusedWithAReason() {
        for (PcCalls.NewCall bad : List.of(
                new PcCalls.NewCall("s1", "maker", "ops", "Exec Now", "t", JsonMappers.DEFAULT.createObjectNode(), false, null, List.of()),
                new PcCalls.NewCall("s1", "maker", "ops", "exec", "", JsonMappers.DEFAULT.createObjectNode(), false, null, List.of()),
                new PcCalls.NewCall("s1", "maker", "ops", "exec", "a\nb", JsonMappers.DEFAULT.createObjectNode(), false, null, List.of()),
                new PcCalls.NewCall("s1", "maker", "ops", "exec", "t", JsonMappers.DEFAULT.createArrayNode(), false, null, List.of()),
                new PcCalls.NewCall("s1", "maker", "ops", "exec", "t", JsonMappers.DEFAULT.createObjectNode().put("x", "y".repeat(70_000)), false, null, List.of()),
                new PcCalls.NewCall("s1", "maker", "ops", "exec", "t", JsonMappers.DEFAULT.createObjectNode(), false, null, List.of("Bad Cap")))) {
            assertThatThrownBy(() -> calls.create(bad)).isInstanceOf(PcCalls.Refused.class);
        }
        assertThat(repository.count()).isZero();
    }

    @Test
    void aRemoteCommandOfTheStatedLengthIsTakenWholeInAnyScriptAndOtherCallsKeepTheSmallerBound() {
        for (String letter : List.of("x", "가", "\"", "\u0001")) {
            String command = letter.repeat(65_536);
            PcCalls.NewCall exec = new PcCalls.NewCall("s1", "maker", "ship", PcCalls.REMOTE_EXEC, "acme", JsonMappers.DEFAULT.createObjectNode()
                    .put("command", command).put("dir", "/" + "가".repeat(511)).put("alias", "web1"), false, null, List.of("remote"));
            String id = tx(() -> calls.create(exec));
            assertThat(tx(() -> calls.own(id, "s1")).orElseThrow().arguments().path("command").asText().equals(command)).isTrue();
        }

        PcCalls.NewCall other = new PcCalls.NewCall("s1", "maker", "ops", "exec", "web-1",
                JsonMappers.DEFAULT.createObjectNode().put("command", "x".repeat(65_536)), false, null, List.of());
        assertThatThrownBy(() -> tx(() -> calls.create(other))).isInstanceOf(PcCalls.Refused.class).hasMessage("args is larger than 64 KB");
    }

    @Test
    void anAskedCallLeavesTheKindsOfItsReasonsAndNothingOfTheCommand() {
        tx(() -> calls.create(new PcCalls.NewCall("s1", "maker", "fleet", "remote_exec", "box-1",
                JsonMappers.DEFAULT.createObjectNode().put("command", "rm -rf /srv/x"), false, null, List.of(), List.of("files", "tmp"))));

        ArgumentCaptor<AuditEntry> lines = ArgumentCaptor.forClass(AuditEntry.class);
        verify(audit, org.mockito.Mockito.times(2)).record(lines.capture());
        assertThat(lines.getAllValues()).extracting(AuditEntry::code).containsExactly("created", "asked:files.tmp");
        assertThat(lines.getAllValues().toString()).doesNotContain("/srv/x");
    }

    @Test
    void kindsThatDoNotFitTheLineEndInMoreAndNoneIsCutShort() {
        assertThat(PcCalls.asked(java.util.Collections.nCopies(4, "substitution"))).hasSize(57).doesNotEndWith("more");
        assertThat(PcCalls.asked(java.util.Collections.nCopies(6, "substitution")))
                .isEqualTo("asked:substitution.substitution.substitution.substitution.more");
    }

    @Test
    void eachStepLeavesOneLineThatCarriesNeitherTheArgumentsNorTheOutput() {
        String id = create();
        tx(() -> calls.decide(id, "maker", true, "pc", null));
        tx(() -> calls.result(id, "maker", ok("SECRET-OUTPUT")));

        ArgumentCaptor<AuditEntry> lines = ArgumentCaptor.forClass(AuditEntry.class);
        verify(audit, org.mockito.Mockito.times(3)).record(lines.capture());
        assertThat(lines.getAllValues()).extracting(AuditEntry::code).containsExactly("created", "approved", "done");
        assertThat(lines.getAllValues()).allSatisfy(l -> {
            assertThat(l.action()).isEqualTo(AuditEntry.Action.PC_CALL);
            assertThat(l.tool()).isEqualTo("pc-call:exec:ops");
            assertThat(l.actor()).isEqualTo("maker");
            assertThat(l.sessionId()).isEqualTo("s1");
            assertThat(l.callId()).isEqualTo(id);
            assertThat(l.toString()).doesNotContain("ls -l").doesNotContain("SECRET-OUTPUT");
        });
    }

    @Test
    void deletingTheConversationDeletesItsCallsAndTheirLongText() {
        String id = create();

        tx(() -> {
            calls.forgetSession("s1");
            return null;
        });

        assertThat(repository.findById(id)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'pc_call'", Integer.class)).isZero();
    }

    @Test
    void theResultTextKeepsItsHeadAndTailAndGivesStderrItsOwnShare() {
        PcCalls.Capped small = PcCalls.cap("hello", "oops");
        assertThat(small).isEqualTo(new PcCalls.Capped("hello", "oops", 0));

        String big = "H".repeat(10_000) + "M".repeat(30_000) + "T".repeat(10_000);
        PcCalls.Capped capped = PcCalls.cap(big, "e".repeat(10_000));

        assertThat(capped.stdout()).startsWith("HHH").endsWith("TTT").contains("bytes cut");
        assertThat(capped.stderr().getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThanOrEqualTo(4 * 1024 + 64);
        assertThat(capped.stdout().getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                + capped.stderr().getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThanOrEqualTo(16 * 1024 + 128);
        assertThat(capped.cut()).isGreaterThan(40_000);
    }

    @Test
    void anOutputTheRunningSideAlreadyCutStatesAllThatIsMissing() {
        // what the app's and KeptSsh's capture leave of 10,000,000 bytes, a line of the same form in the output itself included
        String half = "a".repeat(4096) + "\n…[7 bytes cut]…\n" + "a".repeat(4096 - 21);
        String once = half + "\n…[9983616 bytes cut]…\n" + "b".repeat(8192);
        assertThat(half.getBytes(StandardCharsets.UTF_8)).hasSize(8192);

        for (PcCalls.Capped capped : List.of(PcCalls.capEach(once, null), PcCalls.cap(once, null), PcCalls.cap("ok", once))) {
            String text = capped.stderr() == null ? capped.stdout() : capped.stderr();
            long kept = text.replaceFirst("\n… \\d+ bytes cut …\n", "").getBytes(StandardCharsets.UTF_8).length;
            assertThat((long) capped.cut()).isEqualTo(10_000_000 - kept);
            assertThat(text).contains("\n… " + capped.cut() + " bytes cut …\n").doesNotContain("9983616");
            assertThat(text.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(16 * 1024);
        }

        assertThat(PcCalls.capEach("a".repeat(2_097_152) + "\n…[5000000 bytes not kept]…\n" + "b".repeat(2_097_152), "").cut())
                .as("a sudo command's capture").isBetween(9_177_000, 9_194_304);
    }

    @Test
    void quringsOwnCallsAreReadByTheirConversationAloneAndTheAppIsToldACustomerDomainsTargetAndNoSecretsServer() {
        PcCalls own = new PcCalls(repository, texts, owners, sessions, links, audit, Clock.fixed(START, ZoneOffset.UTC),
                (server, domain) -> "ship".equals(server) && "acme".equals(domain)
                        ? new PcCallTargets.Target(JsonMappers.DEFAULT.createObjectNode().put("host", "192.0.2.50").put("dir", "/srv/acme")
                                .putNull("jumpHost"), "key")
                        : null);
        String exec = tx(() -> own.create(new PcCalls.NewCall("s1", "maker", "ship", "remote_exec", "acme",
                JsonMappers.DEFAULT.createObjectNode().put("command", "ls").put("dir", "/srv/acme").put("alias", "web1"), true, null,
                List.of("remote"))));
        String secret = tx(() -> own.create(new PcCalls.NewCall("s1", "maker", "ship", "secret_request", "API_KEY",
                JsonMappers.DEFAULT.createObjectNode().put("name", "API_KEY"), false, null, List.of("secret"))));
        String box = tx(() -> own.create(new PcCalls.NewCall("s1", "maker", "fleet", "remote_exec", "box-1",
                JsonMappers.DEFAULT.createObjectNode(), false, null, List.of("remote", "ask-fleet"))));
        String theirs = create();

        List<PcCallApi.Pending> listed = tx(() -> own.pending("maker", Set.of("remote", "secret", "ask-fleet")));
        PcCallApi.Pending onDomain = listed.stream().filter(p -> p.id().equals(exec)).findFirst().orElseThrow();
        assertThat(onDomain.kind()).isEqualTo("ship");
        assertThat(onDomain.domain()).isEqualTo("acme");
        assertThat(onDomain.auth()).isEqualTo("key");
        assertThat(onDomain.target().path("dir").asText()).isEqualTo("/srv/acme");
        PcCallApi.Pending request = listed.stream().filter(p -> p.id().equals(secret)).findFirst().orElseThrow();
        assertThat(request.domain()).as("a secret request is on no server").isEmpty();
        assertThat(request.target()).isNull();
        PcCallApi.Pending onBox = listed.stream().filter(p -> p.id().equals(box)).findFirst().orElseThrow();
        assertThat(onBox.target()).as("a box's address is the app's, never the call's").isNull();
        assertThat(tx(() -> own.pending("maker", Set.of("remote"))).stream().map(PcCallApi.Pending::id))
                .as("an app that cannot ask a box's call or keep slots").doesNotContain(secret, box);

        assertThat(tx(() -> own.own(exec, "s1"))).isPresent();
        assertThat(tx(() -> own.own(exec, "s2"))).as("another conversation").isEmpty();
        assertThat(tx(() -> own.own(theirs, "s1"))).as("a registered server's call").isEmpty();
    }

    @Test
    void aRemoteCallKeepsEachStreamToItsOwnBoundAndASecretsResultKeepsOnlyItsLengthAndPrefixCheck() {
        String exec = tx(() -> calls.create(new PcCalls.NewCall("s1", "maker", "ship", "remote_exec", "acme",
                JsonMappers.DEFAULT.createObjectNode(), true, null, List.of("remote"))));
        String secret = tx(() -> calls.create(new PcCalls.NewCall("s1", "maker", "ship", "secret_request", "API_KEY",
                JsonMappers.DEFAULT.createObjectNode(), false, null, List.of("secret"))));
        tx(() -> calls.decide(exec, "maker", true, "pc", null));
        tx(() -> calls.decide(secret, "maker", true, "pc", null));

        tx(() -> calls.result(exec, "maker", new PcCallApi.Result(true, 0, "o".repeat(12_000), "e".repeat(12_000), null)));
        tx(() -> calls.result(secret, "maker", new PcCallApi.Result(true, null, "the value itself", "more", null, 40, true)));

        PcCalls.Own ran = tx(() -> calls.own(exec, "s1")).orElseThrow();
        assertThat(ran.result().path("stdout").asText()).hasSize(12_000);
        assertThat(ran.result().path("stderr").asText()).as("stderr keeps up to 16 KB of its own").hasSize(12_000);
        assertThat(ran.result().path("cut").asInt()).isZero();
        PcCalls.Own asked = tx(() -> calls.own(secret, "s1")).orElseThrow();
        assertThat(asked.result().toString()).doesNotContain("the value itself").doesNotContain("more");
        assertThat(asked.result().path("length").asInt()).isEqualTo(40);
        assertThat(asked.result().path("startsWithOk").asBoolean()).isTrue();
    }

    private String fileCall(PcCalls own, String kind, byte[] push) {
        return tx(() -> own.create(new PcCalls.NewCall("s1", "maker", "ship", kind, "acme",
                JsonMappers.DEFAULT.createObjectNode().put("path", "/srv/acme/a.txt").put("dir", "/srv/acme"), false, null,
                List.of("remote")), push));
    }

    private String storedText() {
        return String.join("\n", jdbc.queryForList("SELECT content FROM quring_text_store WHERE entity_type = 'pc_call'", String.class));
    }

    @Test
    void aPushedFileIsReadByItsPersonsAppWhileTheCallIsOpenAndGoesWhenItIsOverNeverReachingTheDatabase() throws Exception {
        PcCallFiles files = new PcCallFiles();
        PcCalls own = new PcCalls(repository, texts, owners, sessions, links, audit, clock, PcCallTargets.NONE, () -> AppNotices.NONE, files);
        String id = fileCall(own, "remote_push", "hello".getBytes(StandardCharsets.UTF_8));

        assertThat(tx(() -> own.pushContent(id, "maker"))).as("the app judges a script before the decision")
                .isInstanceOf(PcCalls.PushContent.Here.class);
        assertThat(tx(() -> own.pushContent(id, "someone-else"))).isInstanceOf(PcCalls.PushContent.None.class);
        tx(() -> own.decide(id, "maker", true, "pc", null));
        PcCalls.PushContent found = tx(() -> own.pushContent(id, "maker"));
        assertThat(found).isInstanceOf(PcCalls.PushContent.Here.class);
        assertThat(Files.readString(((PcCalls.PushContent.Here) found).file())).isEqualTo("hello");
        assertThat(tx(() -> own.pushContent(id, "someone-else"))).isInstanceOf(PcCalls.PushContent.None.class);
        assertThat(tx(() -> calls.pushContent(id, "maker"))).as("a process that does not hold the file")
                .isInstanceOf(PcCalls.PushContent.Elsewhere.class);
        assertThat(storedText()).doesNotContain("hello").doesNotContain("aGVsbG8=");

        tx(() -> own.result(id, "maker", ok("wrote it")));
        assertThat(files.find(id, PcCallFiles.Way.PUSH)).as("the call is over").isEmpty();

        String refused = fileCall(own, "remote_push", new byte[] {1, 2, 3});
        tx(() -> own.decide(refused, "maker", false, "pc", "no"));
        assertThat(files.held()).as("a refused push keeps nothing").isEmpty();
    }

    @Test
    void aPulledFileIsKeptBesideTheCallUntilTakenOnceOrHalfAnHourAfterTheCallEndedAndOnlyItsSizeIsStored() {
        PcCallFiles files = new PcCallFiles();
        PcCalls own = new PcCalls(repository, texts, owners, sessions, links, audit, clock, PcCallTargets.NONE, () -> AppNotices.NONE, files);
        String id = fileCall(own, "remote_pull", null);
        tx(() -> own.decide(id, "maker", true, "pc", null));

        tx(() -> own.result(id, "maker", new PcCallApi.Result(true, null, null, null, null, null, null, "d29ybGQ=")));

        PcCalls.Own done = tx(() -> own.own(id, "s1")).orElseThrow();
        assertThat(done.status()).isEqualTo("done");
        assertThat(done.result().path("bytes").asInt()).isEqualTo(5);
        assertThat(done.result().path("stdout").asText()).isEqualTo("5 bytes를 가져왔어요.");
        assertThat(storedText()).doesNotContain("d29ybGQ=").doesNotContain("world");
        assertThat(own.takePulled(id)).map(b -> new String(b, StandardCharsets.UTF_8)).contains("world");
        assertThat(own.takePulled(id)).as("taken once").isEmpty();

        String left = fileCall(own, "remote_pull", null);
        tx(() -> own.decide(left, "maker", true, "pc", null));
        tx(() -> own.result(left, "maker", new PcCallApi.Result(true, null, null, null, null, null, null, "d29ybGQ=")));
        now.set(START.plus(Duration.ofMinutes(29)));
        assertThat(tx(own::sweepFiles)).isZero();
        now.set(START.plus(Duration.ofMinutes(31)));
        assertThat(tx(own::sweepFiles)).isEqualTo(1);
        assertThat(files.held()).isEmpty();
    }

    @Test
    void aPulledFileThatIsNotBase64OrOver20MbEndsTheCallFailedWithWhy() {
        PcCallFiles files = new PcCallFiles();
        PcCalls own = new PcCalls(repository, texts, owners, sessions, links, audit, clock, PcCallTargets.NONE, () -> AppNotices.NONE, files);
        String bad = fileCall(own, "remote_pull", null);
        String big = fileCall(own, "remote_pull", null);
        String none = fileCall(own, "remote_pull", null);
        for (String id : List.of(bad, big, none)) {
            tx(() -> own.decide(id, "maker", true, "pc", null));
        }

        tx(() -> own.result(bad, "maker", new PcCallApi.Result(true, null, null, null, null, null, null, "not base64!")));
        tx(() -> own.result(big, "maker", new PcCallApi.Result(true, null, null, null, null, null, null,
                "A".repeat(PcCalls.base64Length(PcCalls.FILE_MAX_BYTES + 1)))));
        tx(() -> own.result(none, "maker", new PcCallApi.Result(true, null, null, null, null)));

        assertThat(tx(() -> own.own(bad, "s1")).orElseThrow().result().path("error").asText()).contains("base64가 아니에요");
        assertThat(tx(() -> own.own(big, "s1")).orElseThrow().result().path("error").asText()).contains("bytes를 넘어");
        assertThat(tx(() -> own.own(none, "s1")).orElseThrow().result().path("error").asText()).contains("보내지 않았어요");
        for (String id : List.of(bad, big, none)) {
            assertThat(tx(() -> own.own(id, "s1")).orElseThrow().status()).isEqualTo("failed");
        }
        assertThat(files.held()).isEmpty();
    }
}
