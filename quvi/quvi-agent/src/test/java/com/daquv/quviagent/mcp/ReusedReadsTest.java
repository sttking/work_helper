package com.daquv.quviagent.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.relay.TestClock;

/**
 * invariant — the start of a turn costs each attached server one reading, and as long as the slowest of them takes: the servers are
 * read side by side under the same call, in the order they are attached, and the list just read serves the turn that is starting.
 * A list that could not be read is asked for again.
 *
 * Rule: AGH-I29
 */
class ReusedReadsTest {

    private static class Server implements McpClient {
        final AtomicInteger reads = new AtomicInteger();
        volatile Runnable whileListing = () -> { };
        private final String tool;

        Server(String tool) {
            this.tool = tool;
        }

        @Override
        public List<McpToolSpec> listTools() {
            reads.incrementAndGet();
            whileListing.run();
            return List.of(new McpToolSpec(tool, "", Map.of()));
        }

        @Override
        public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    void theListJustReadServesTheTurnThatIsStarting_andALaterAskReadsAgain() {
        Server server = new Server("AskData");
        TestClock clock = new TestClock(Instant.parse("2026-12-24T00:00:00Z"));
        McpClient turn = new ReusedReads(server, clock);

        turn.listTools();
        assertThat(turn.listTools()).extracting(McpToolSpec::name).containsExactly("AskData");
        assertThat(server.reads).hasValue(1);

        clock.advance(Duration.ofMillis(ReusedReads.KEEP_MILLIS));
        turn.listTools();
        assertThat(server.reads).hasValue(2);
    }

    @Test
    void aListThatCouldNotBeReadIsAskedForAgain() {
        Server server = new Server("AskData");
        McpClient turn = new ReusedReads(server, new TestClock(Instant.parse("2026-12-24T00:00:00Z")));
        server.whileListing = () -> {
            throw new McpClientException("away");
        };

        assertThatThrownBy(turn::listTools).isInstanceOf(McpClientException.class);
        server.whileListing = () -> { };
        assertThat(turn.listTools()).hasSize(1);
    }

    @Test
    void theServersAreReadSideBySide_inTheOrderTheyAreAttached_underTheSameCall() {
        // 둘이 함께 와야 열린다 — 차례로 읽으면 첫 서버가 끝나지 않는다.
        CyclicBarrier both = new CyclicBarrier(2);
        List<String> ids = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        List<String> values = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        Runnable meet = () -> {
            ids.add(McpCall.requestId());
            values.add(McpCall.turnToken("https://server"));
            try {
                both.await(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new McpClientException("read one after the other");
            }
        };
        Server slow = new Server("First");
        slow.whileListing = meet;
        Server other = new Server("Second");
        other.whileListing = meet;
        McpClient set = McpServerSet.of(List.of(new McpServerSet.Member("a", "a.example", slow),
                new McpServerSet.Member("b", "b.example", other)), null);

        try (McpCall call = McpCall.open(audience -> "turn-value")) {
            assertThat(set.listTools()).extracting(McpToolSpec::name).containsExactly("First", "Second");
            assertThat(set.listFailures()).isEmpty();
            assertThat(ids).containsExactly(call.id(), call.id());
        }
        assertThat(values).containsExactly("turn-value", "turn-value");
    }
}
