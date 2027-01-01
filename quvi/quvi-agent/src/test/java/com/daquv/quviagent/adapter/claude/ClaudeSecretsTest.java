package com.daquv.quviagent.adapter.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.process.ProcessSpec;
import com.daquv.quviagent.support.JsonMappers;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * invariant — the person's quvi token and the agent's own LLM keys never reach the sidecar: not in its environment, not in
 * its arguments, not on the wire, not in the log. The one credential the sidecar's session meets tools with is the relay's
 * one-off workflow token, and it travels as a request's field and nowhere else.
 * Rule: AGH-I19, AGH-I22
 */
@Isolated
class ClaudeSecretsTest {

    private static final String WORKFLOW_TOKEN = "qrt1.turn-token-9c41";
    private static final String LLM_KEY = "sk-ant-api03-LLM-KEY-77d2";
    private static final String OTHER_KEY = "sk-openai-OTHER-KEY-3be8";

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Logger root;
    private Level before;

    @BeforeEach
    void capture() {
        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        before = root.getLevel();
        root.setLevel(Level.ALL);
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void release() {
        root.detachAppender(appender);
        root.setLevel(before);
    }

    // 루트 로거는 다른 스레드(세션의 읽기 스레드 등)도 쓴다 — 들여다보는 동안 목록이 바뀌지 않게 appender 의 자물쇠 안에서 복사한다.
    private List<ILoggingEvent> logged() {
        synchronized (appender) {
            return List.copyOf(appender.list);
        }
    }


    @Test
    void theSidecarSeesNeitherTheHumanTokenNorAnyLlmKeyWhateverTheAgentHolds() throws Exception {
        AtomicInteger humanTokenReads = new AtomicInteger();
        // What this agent's own environment holds: its provider keys and a token the person might have left in a variable.
        Map<String, String> agentEnv = Map.of("PATH", "/usr/bin", "HOME", "/home/agent", "ANTHROPIC_API_KEY", LLM_KEY,
                "OPENAI_API_KEY", OTHER_KEY, "QUVI_TOKEN", ScenarioRunner.HUMAN_TOKEN);
        ScenarioRunner run = new ScenarioRunner(ClaudeCredentials.singleDirectory(Path.of("/tmp/claude-lease")), agentEnv, () -> {
            humanTokenReads.incrementAndGet();
            return ScenarioRunner.HUMAN_TOKEN;
        });

        run.run(WireScenarios.read("turn-join").subList(0, 2));
        CompletableFuture<Void> refreshed = CompletableFuture.runAsync(() -> run.session.refreshTurnCredentials(new WorkflowToken(WORKFLOW_TOKEN)));
        String refresh = run.process.awaitWritten();
        run.process.feed("{\"type\":\"refreshed\",\"id\":\"" + JsonMappers.DEFAULT.readTree(refresh).get("id").asText() + "\",\"applied\":true}");
        refreshed.get();
        CompletableFuture<?> said = CompletableFuture.runAsync(() -> run.session.say(new UserInput("hello")));
        String say = run.process.awaitWritten();
        run.process.feed("{\"type\":\"said\",\"id\":\"" + JsonMappers.DEFAULT.readTree(say).get("id").asText() + "\",\"mode\":\"started\"}");
        said.get();
        run.process.feed("{\"type\":\"turn.started\",\"turnId\":\"t1\"}");
        run.fed += 3;
        run.settle();
        run.closeSession();

        ProcessSpec spec = run.launcher.specs.get(0);
        List<String> everyArgumentAndValue = new ArrayList<>(spec.command());
        everyArgumentAndValue.addAll(spec.env().values());
        List<String> secrets = List.of(ScenarioRunner.HUMAN_TOKEN, LLM_KEY, OTHER_KEY);

        assertThat(spec.env().keySet()).as("only the names the settings pass, plus the socket and the lease")
                .isSubsetOf("PATH", "HOME", "QUVI_SIDECAR_SOCKET", "CLAUDE_CONFIG_DIR");
        for (String secret : secrets) {
            assertThat(everyArgumentAndValue).as("environment and arguments").noneMatch(v -> v.contains(secret));
            assertThat(run.process.allWritten()).as("lines on the wire").noneMatch(l -> l.contains(secret));
            assertThat(logged()).as("log").noneMatch(e -> e.getFormattedMessage().contains(secret));
        }
        assertThat(humanTokenReads.get()).as("the person's token was never even read").isZero();
        assertThat(refresh).contains(WORKFLOW_TOKEN);
        assertThat(spec.toString()).doesNotContain(WORKFLOW_TOKEN);
        assertThat(logged()).as("log").noneMatch(e -> e.getFormattedMessage().contains(WORKFLOW_TOKEN));
    }
}
