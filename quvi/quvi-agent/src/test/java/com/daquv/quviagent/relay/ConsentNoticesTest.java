package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.mcp.McpConsentRequired;

/**
 * invariant — a person is told of a server they have not connected once a day, not on every turn of every conversation; one
 * they connected and lost again is told anew. The link's single-use ticket is made only when the link is read, and a log
 * line of the refusal holds no link.
 *
 * Rule: AGH-I29
 */
class ConsentNoticesTest {

    private final TestClock clock = new TestClock(Instant.parse("2026-12-27T00:00:00Z"));
    private final ConsentNotices notices = new ConsentNotices(clock);
    private final AtomicInteger issued = new AtomicInteger();

    private McpConsentRequired pending(String server) {
        return new McpConsentRequired(server, () -> "https://quring.example/link-" + issued.incrementAndGet());
    }

    private List<String> told(String person, String... servers) {
        return notices.due(person, java.util.Arrays.stream(servers).map(this::pending).toList()).stream()
                .map(McpConsentRequired::server).toList();
    }

    @Test
    void eachPersonIsToldOfEachServerOnceADay() {
        assertThat(told("ann", "a")).containsExactly("a");
        assertThat(told("ann", "a", "b")).containsExactly("b");
        assertThat(told("ann", "a", "b")).isEmpty();
        assertThat(told("ben", "a")).containsExactly("a");

        clock.advance(ConsentNotices.AGAIN_AFTER.minus(Duration.ofSeconds(1)));
        assertThat(told("ann", "a")).isEmpty();
        clock.advance(Duration.ofSeconds(1));
        assertThat(told("ann", "a")).containsExactly("a");
    }

    @Test
    void aServerConnectedAndLostAgainIsToldAnew() {
        told("ann", "a", "b");
        assertThat(told("ann", "b")).isEmpty();
        assertThat(told("ann", "a", "b")).containsExactly("a");
        told("ann");
        assertThat(told("ann", "b")).containsExactly("b");
    }

    @Test
    void theLinkIsMadeOnceAndOnlyWhenItIsRead() {
        McpConsentRequired refused = pending("a");
        assertThat(refused.toString()).contains("a").doesNotContain("https://");
        assertThat(McpConsentRequired.forModel(List.of(refused))).endsWith(": a").doesNotContain("https://");
        assertThat(issued).hasValue(0);

        assertThat(refused.getMessage()).contains("link-1");
        assertThat(refused.authorizeUrl()).endsWith("link-1");
    }
}
