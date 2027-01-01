package com.daquv.quviagent.adapter.codex;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quviagent.adapter.process.ProcessSpec;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * invariant — the person's quvi token and the agent's own LLM keys never reach the app-server: not in its environment, not in
 * its arguments, not on the wire, not in the log. The one credential the app-server meets tools with is the relay's workflow token,
 * and it goes in the configuration of the request that opens the thread — never in an argument, the environment or the log.
 * Rule: AGH-I19, AGH-I22, AGH-C14
 */
@Isolated
class CodexSecretsTest {

    private static final String WORKFLOW_TOKEN = "qrt1.turn-a";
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

    // 루트 로거는 다른 스레드(세션의 읽기 스레드 등)도 쓴다 — 들여다보는 동안 목록이 바뀌지 않게 appender 의 자물쇠 안에서 복사한다.
    private List<ILoggingEvent> logged() {
        synchronized (appender) {
            return List.copyOf(appender.list);
        }
    }

    @AfterEach
    void release() {
        root.detachAppender(appender);
        root.setLevel(before);
    }

    @Test
    void theAppServerSeesNeitherTheHumanTokenNorAnyLlmKeyWhateverTheAgentHolds() throws Exception {
        AtomicInteger humanTokenReads = new AtomicInteger();
        // What this agent's own environment holds: its provider keys and a token the person might have left in a variable.
        Map<String, String> agentEnv = Map.of("PATH", "/usr/bin", "HOME", "/home/agent", "ANTHROPIC_API_KEY", LLM_KEY,
                "OPENAI_API_KEY", OTHER_KEY, "CODEX_API_KEY", OTHER_KEY, "QUVI_TOKEN", AppServerScenarioRunner.HUMAN_TOKEN);
        AppServerScenarioRunner run = new AppServerScenarioRunner(CodexCredentials.singleHome(Path.of("/tmp/codex-lease")),
                agentEnv, () -> {
                    humanTokenReads.incrementAndGet();
                    return AppServerScenarioRunner.HUMAN_TOKEN;
                });

        run.run(AppServerScenarios.read("open-and-say"));
        run.session.close();

        List<String> secrets = List.of(AppServerScenarioRunner.HUMAN_TOKEN, LLM_KEY, OTHER_KEY);
        assertThat(run.launcher.specs).hasSize(1);
        for (ProcessSpec spec : run.launcher.specs) {
            List<String> everyArgumentAndValue = new ArrayList<>(spec.command());
            everyArgumentAndValue.addAll(spec.env().values());
            assertThat(spec.env().keySet()).as("only the names the settings pass, plus the lease").isSubsetOf("PATH", "HOME",
                    "CODEX_HOME");
            assertThat(everyArgumentAndValue).as("environment and arguments").noneMatch(v -> v.contains(WORKFLOW_TOKEN));
            for (String secret : secrets) {
                assertThat(everyArgumentAndValue).as("environment and arguments").noneMatch(v -> v.contains(secret));
            }
            assertThat(spec.toString()).doesNotContain(WORKFLOW_TOKEN);
        }
        List<String> wire = run.launcher.processes.stream().flatMap(p -> p.allWritten.stream()).toList();
        for (String secret : secrets) {
            assertThat(wire).as("lines on the wire").noneMatch(l -> l.contains(secret));
            assertThat(logged()).as("log").noneMatch(e -> e.getFormattedMessage().contains(secret));
        }
        assertThat(humanTokenReads.get()).as("the person's token was never even read").isZero();

        List<String> withWorkflowToken = wire.stream().filter(l -> l.contains(WORKFLOW_TOKEN)).toList();
        assertThat(withWorkflowToken).as("the relay's token is on one line: the request that opens the thread").hasSize(1);
        JsonNode line = JsonMappers.DEFAULT.readTree(withWorkflowToken.get(0));
        assertThat(line.get("method").asText()).isEqualTo("thread/start");
        assertThat(line.at("/params/config/mcp_servers/relay/http_headers/Authorization").asText()).isEqualTo("Bearer " + WORKFLOW_TOKEN);
        assertThat(logged()).as("log").noneMatch(e -> e.getFormattedMessage().contains(WORKFLOW_TOKEN));
    }
}
