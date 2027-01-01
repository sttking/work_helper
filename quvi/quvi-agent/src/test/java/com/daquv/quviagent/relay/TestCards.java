package com.daquv.quviagent.relay;

import java.time.Clock;
import java.time.Duration;

import com.daquv.quviagent.mcp.McpClient;

/** The real gate and its real cards, for tests of the tools that put one up. */
public final class TestCards {

    private final InMemoryConfirmationBroker broker;
    public final ToolGate gate;

    /** @param stands how long a card waits for an answer */
    public TestCards(String person, Duration stands) {
        this.broker = new InMemoryConfirmationBroker(Clock.systemUTC(),
                new RelaySettings(100_000, stands, Duration.ofHours(1), Duration.ofMillis(20)), AuditLog.none());
        this.gate = new ToolGate(McpClient.none(), person, "chat-1", broker, AuditLog.none(), RelaySettings.DEFAULT, Clock.systemUTC());
    }

    public void decide(String card, boolean approve, String person) {
        broker.decide(card, approve ? Decision.APPROVE : Decision.REJECT, person);
    }
}
