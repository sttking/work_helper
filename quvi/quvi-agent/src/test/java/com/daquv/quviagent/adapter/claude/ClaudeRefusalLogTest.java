package com.daquv.quviagent.adapter.claude;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * boundary — a call Claude Code wanted approved and the sidecar refused is one line of the agent's own log, with the kind of the
 * reason, and nothing in the conversation: the sidecar's log stays in its container, so refusals could not be counted (#12787).
 */
@Isolated
class ClaudeRefusalLogTest {

    @Test
    void aRefusalIsALineOfTheAgentsLogAndNoEventOfTheConversation() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(ClaudeSession.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        ScenarioRunner run = new ScenarioRunner();
        try {
            run.run(WireScenarios.read("turn-refused"));
        } finally {
            logger.detachAppender(logs);
        }

        assertThat(logs.list).filteredOn(e -> e.getLevel().isGreaterOrEqual(Level.INFO))
                .extracting(ILoggingEvent::getFormattedMessage)
                .containsExactly("Claude Code wanted an approval in session " + run.session.orchestratorSessionId()
                        + " and was refused: tool=Bash reason=removal");
        assertThat(run.events.described()).containsExactly(
                "turn.started t1",
                "item.completed t1 userMessage u1 joined=false 'clean up'",
                "turn.completed t1 COMPLETED");
    }
}
