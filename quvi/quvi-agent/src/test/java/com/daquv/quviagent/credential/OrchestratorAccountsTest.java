package com.daquv.quviagent.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.adapter.UsageWindows;
import com.daquv.quviagent.adapter.PoolCredentials;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.usage.AccountUsageHistory;
import com.daquv.quviagent.store.WorkflowLog;

/**
 * invariant — a conversation reassigned by hand takes its Claude record with it and rides the target from its next turn, a
 * conversation whose turn runs is left where it is, removing an account lets its conversations go, and the settings seed the
 * table once and only when it is empty.
 *
 * Rule: AGH-C12, AGH-A8, AGH-I32, AGH-I33
 */
@SpringBootTest
class OrchestratorAccountsTest {

    @Autowired
    private QuringClaudeAccountRepository repository;
    @Autowired
    private AtRestCipher cipher;
    @Autowired
    private SessionStore store;
    @Autowired
    private TransactionTemplate tx;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AccountUsageHistory history;

    private static final OrchestratorAccounts.Kind CLAUDE = OrchestratorAccounts.Kind.CLAUDE;
    private static final OrchestratorAccounts.Kind CODEX = OrchestratorAccounts.Kind.CODEX;

    private Path root;
    private OrchestratorAccounts accounts;

    @BeforeEach
    void fresh() throws IOException {
        jdbc.update("DELETE FROM quring_claude_account");
        root = Files.createTempDirectory("accounts");
        accounts = new OrchestratorAccounts(repository, cipher, store, tx, Clock.systemUTC(), root, history);
    }

    @Test
    void aReassignedConversationTakesItsRecordAndRidesTheTargetUnlessItsTurnRuns() throws IOException {
        accounts.add(CLAUDE, "root", "old", null);
        accounts.add(CLAUDE, "root", "next", null);
        Path oldDir = root.resolve(".claude-old");
        Path record = oldDir.resolve("projects/-work/rec-1.jsonl");
        Files.createDirectories(record.getParent());
        Files.writeString(record, "{\"turn\":1}");
        String idle = pinned("old", "rec-1");
        String busy = pinned("old", "rec-2");
        WorkflowLog log = store.beginWorkflow(busy, "turn-" + UUID.randomUUID(), e -> { });
        log.emit(new OrchestratorEvent.WorkflowStarted("turn-x"));

        OrchestratorAccounts.Moved moved = accounts.reassign(CLAUDE, "root", "old", "next");

        assertThat(moved.moved()).isEqualTo(1);
        assertThat(moved.running()).isEqualTo(1);
        assertThat(store.credentialAccount(idle)).contains("next");
        assertThat(store.credentialAccount(busy)).as("a running turn is not moved under").contains("old");
        assertThat(Files.readString(root.resolve(".claude-next/projects/-work/rec-1.jsonl"))).isEqualTo("{\"turn\":1}");
        assertThat(Files.exists(record)).as("the source record stays").isTrue();
        assertThat(accounts.list(CLAUDE)).filteredOn(v -> v.name().equals("old")).extracting(OrchestratorAccounts.View::sessions)
                .containsExactly(1L);
    }

    @Test
    void aReassignedConversationWithNoRecordIsCountedSoTheScreenCanSayItStartsNew() {
        accounts.add(CLAUDE, "root", "old", null);
        accounts.add(CLAUDE, "root", "next", null);
        pinned("old", "rec-missing");

        assertThat(accounts.reassign(CLAUDE, "root", "old", "next").withoutRecord()).isEqualTo(1);
    }

    @Test
    void theWindowsCodexReportsAreKeptAndAnUpdateOfOneLeavesTheOther() {
        accounts.add(CODEX, "root", "cx", null);
        Instant reset = Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.SECONDS);
        accounts.book(CODEX).observe("cx", new UsageWindows(new UsageWindows.Window(10, reset, 300),
                new UsageWindows.Window(20, null, null)));
        accounts.book(CODEX).observe("cx", new UsageWindows(new UsageWindows.Window(30, reset, 300), null));

        OrchestratorAccounts.View view = accounts.list(CODEX).get(0);

        assertThat(view.primary().usedPercent()).isEqualTo(30);
        assertThat(view.primary().resetsAt()).isEqualTo(reset);
        assertThat(view.primary().minutes()).isEqualTo(300);
        assertThat(view.secondary().usedPercent()).isEqualTo(20);
        assertThat(view.secondary().resetsAt()).isNull();
    }

    @Test
    void aWindowThatIsOverIsNotShown() {
        accounts.add(CODEX, "root", "cx", null);
        accounts.book(CODEX).observe("cx", new UsageWindows(
                new UsageWindows.Window(100, Instant.now().minusSeconds(1), 300), null));

        assertThat(accounts.list(CODEX).get(0).primary()).isNull();
        assertThat(accounts.list(CODEX).get(0).secondary()).isNull();
    }

    @Test
    void removingAnAccountLetsItsConversationsGoAndKeepsTheDirectory() {
        accounts.add(CLAUDE, "root", "gone", null);
        String session = pinned("gone", null);

        accounts.remove(CLAUDE, "root", "gone");

        assertThat(store.credentialAccount(session)).isEmpty();
        assertThat(Files.isDirectory(root.resolve(".claude-gone"))).isTrue();
        assertThat(accounts.book(CLAUDE).accounts()).isEmpty();
    }

    @Test
    void theLimitHeldInTheTableIsSeenByEveryReaderAndEndsOnItsOwn() {
        accounts.add(CLAUDE, "root", "a", null);
        Instant until = Instant.now().plusSeconds(3600);

        accounts.book(CLAUDE).hold("a", until);

        assertThat(accounts.book(CLAUDE).accounts().get(0).limitedAt(Instant.now())).isTrue();
        assertThat(accounts.book(CLAUDE).accounts().get(0).limitedAt(until.plusSeconds(1))).isFalse();
        assertThat(accounts.list(CLAUDE).get(0).limitedUntil()).isNotNull();
    }

    @Test
    void theSettingsSeedTheTableOnlyOnceAndOnlyWhenItIsEmpty() {
        List<PoolCredentials.Account> seeds = List.of(
                new PoolCredentials.Account("first", Path.of("/pool/first")),
                new PoolCredentials.Account("second", Path.of("/pool/second")));

        accounts.seed(CLAUDE, seeds);
        accounts.seed(CLAUDE, List.of(new PoolCredentials.Account("third", Path.of("/pool/third"))));

        assertThat(accounts.book(CLAUDE).accounts()).extracting(PoolCredentials.Entry::name).containsExactlyInAnyOrder("first",
                "second");
    }

    @Test
    void anAccountCannotBeAddedByNameWhereTheDeploymentSetsNoRoot() {
        OrchestratorAccounts none = new OrchestratorAccounts(repository, cipher, store, tx, Clock.systemUTC(), null, history);

        assertThatThrownBy(() -> none.add(CLAUDE, "root", "x", null)).isInstanceOfSatisfying(OrchestratorAccounts.Rejected.class,
                e -> assertThat(e.code()).isEqualTo("claudeAccount.rootMissing"));
        assertThat(none.canAddByName()).isFalse();
    }

    @Test
    void aSealedTokenThatTheKeyNoLongerOpensLeavesTheAccountSignedOutNotBroken() {
        accounts.add(CLAUDE, "root", "t", "tok");
        jdbc.update("UPDATE quring_claude_account SET token_sealed = ? WHERE name = 't'", AtRestCipher.MARKER + "AAAA");

        PoolCredentials.Entry entry = accounts.book(CLAUDE).accounts().get(0);

        assertThat(entry.token()).isNull();
        assertThat(entry.signedIn()).isFalse();
    }

    @Test
    void aCodexAccountLivesInItsOwnPoolWithItsOwnDirectoryAndSignsInByItsAuthFile() throws IOException {
        accounts.add(CODEX, "root", "cx", null);
        accounts.add(CLAUDE, "root", "cl", null);

        assertThat(accounts.list(CODEX)).extracting(OrchestratorAccounts.View::name).containsExactly("cx");
        assertThat(accounts.list(CLAUDE)).extracting(OrchestratorAccounts.View::name).containsExactly("cl");
        assertThat(accounts.list(CODEX).get(0).signIn()).isEqualTo(OrchestratorAccounts.SignIn.SIGNED_OUT);
        Files.writeString(root.resolve(".codex-cx").resolve("auth.json"), "{}");
        assertThat(accounts.list(CODEX).get(0).signIn()).isEqualTo(OrchestratorAccounts.SignIn.LOGIN);
        assertThat(accounts.book(CODEX).accounts()).extracting(PoolCredentials.Entry::name).containsExactly("cx");
    }

    @Test
    void aCodexAccountTakesNoTokenAndAnAccountNameIsOneAcrossPools() {
        assertThatThrownBy(() -> accounts.add(CODEX, "root", "cx", "tok")).isInstanceOfSatisfying(
                OrchestratorAccounts.Rejected.class, e -> assertThat(e.code()).isEqualTo("claudeAccount.tokenUnsupported"));
        accounts.add(CLAUDE, "root", "same", null);
        assertThatThrownBy(() -> accounts.add(CODEX, "root", "same", null)).isInstanceOfSatisfying(
                OrchestratorAccounts.Rejected.class, e -> assertThat(e.code()).isEqualTo("claudeAccount.exists"));
    }

    @Test
    void anAccountOfOnePoolIsNotReachedThroughTheOther() {
        accounts.add(CLAUDE, "root", "cl", null);
        accounts.add(CODEX, "root", "cx", null);

        assertThatThrownBy(() -> accounts.pause(CODEX, "root", "cl")).isInstanceOf(OrchestratorAccounts.Rejected.class);
        assertThatThrownBy(() -> accounts.reassign(CODEX, "root", "cx", "cl")).isInstanceOf(OrchestratorAccounts.Rejected.class);
    }

    @Test
    void aCodexConversationReassignedTakesItsRolloutAlong() throws IOException {
        accounts.add(CODEX, "root", "old", null);
        accounts.add(CODEX, "root", "next", null);
        Path rollout = root.resolve(".codex-old/sessions/2026/12/19/rollout-2026-12-19T00-00-00-thr-1.jsonl");
        Files.createDirectories(rollout.getParent());
        Files.writeString(rollout, "{}");
        String session = pinned("old", "thr-1");

        OrchestratorAccounts.Moved moved = accounts.reassign(CODEX, "root", "old", "next");

        assertThat(moved.moved()).isEqualTo(1);
        assertThat(store.credentialAccount(session)).contains("next");
        assertThat(root.resolve(".codex-next/sessions/2026/12/19/rollout-2026-12-19T00-00-00-thr-1.jsonl")).exists();
    }

    private String pinned(String account, String recordId) {
        String session = "s-" + UUID.randomUUID().toString().substring(0, 8);
        store.open(session, recordId, "claude", "person:user1");
        store.credentialAccount(session, account);
        return session;
    }
}
