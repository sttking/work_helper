package com.daquv.quviagent.ops;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.nativeapp.NativeLinks;

/**
 * invariant — a person reads the log of their own desktop app and nobody else's; what their app sent stays readable while
 * the app is gone; sending the same lines again adds none; a secret value is neither kept nor returned.
 *
 * Rule: SHL-C19
 */
@SpringBootTest
class DesktopLogsTest {

    @Autowired
    private DesktopLogs logs;
    @Autowired
    private NativeLinks links;
    @Autowired
    private PlatformTransactionManager transactions;

    private final String alice = "alice-" + UUID.randomUUID();
    private final String bob = "bob-" + UUID.randomUUID();

    private String read(String person, String command) {
        return new GetDesktopAppLogTool(logs, links, () -> "9.9.9", person, () -> 20_000).execute(null, "call", GetDesktopAppLogTool.NAME,
                command == null ? Map.of() : Map.of("command", command));
    }

    @Test
    void eachPersonReadsOnlyTheirOwnAndReadsItWithNoAppLinked() {
        logs.ingest(alice, "PC-1", List.of("2026-01-01T00:00:02.000Z ERROR [PC-1] alice crashed"));
        logs.ingest(bob, "PC-2", List.of("2026-01-01T00:00:01.000Z INFO [PC-2] bob started"));

        assertThat(read(alice, null)).contains("alice crashed").doesNotContain("bob started");
        assertThat(read(bob, null)).contains("bob started").doesNotContain("alice crashed");
        assertThat(links.isLinked(alice)).isFalse();
        assertThat(read(alice, null)).contains("\"newestVersion\":\"9.9.9\"");
    }

    @Test
    void aBatchSentAgainIsKeptOnceAndLinesReadOldestFirst() {
        logs.linkEvent(alice, "PC-1", "app unlinked — socket closed (1006)");
        logs.ingest(alice, "PC-1", List.of("2026-01-01T00:00:01.000Z INFO [PC-1] one"));
        logs.ingest(alice, "PC-1", List.of("2026-01-01T00:00:01.000Z INFO [PC-1] one", "2026-01-01T00:00:02.000Z INFO [PC-1] two"));

        assertThat(logs.lines(alice)).hasSize(3);
        assertThat(logs.lines(alice).get(0)).endsWith("one");
        assertThat(logs.lines(alice).get(1)).endsWith("two");
        assertThat(logs.lines(alice).get(2)).contains("server: app unlinked");
    }

    @Test
    void aSecretIsMaskedBeforeItIsKept() {
        logs.ingest(alice, "PC-1", List.of("2026-01-01T00:00:01.000Z WARN [PC-1] password=hunter2"));

        assertThat(logs.lines(alice)).singleElement().asString().contains("password=***");
        assertThat(read(alice, "grep -c hunter2")).doesNotContain("hunter2");
    }

    @Test
    void theLinesGoWithTheAccount() {
        logs.ingest(alice, "PC-1", List.of("2026-01-01T00:00:01.000Z INFO [PC-1] one"));

        new TransactionTemplate(transactions).executeWithoutResult(s -> logs.accountDeleted(alice));

        assertThat(logs.lines(alice)).isEmpty();
    }
}
