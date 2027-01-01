package com.daquv.quviagent.starterquestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.fixture.RefusingPort;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.McpPrompt;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolRules;
import com.sun.net.httpserver.HttpServer;

/**
 * invariant — the attached server's part of an empty conversation's Starter Questions is its prompts without arguments,
 * whatever their names, and it is absent, never an error, when no server is attached, when it cannot be reached, or when
 * the person's account cannot be used; lines past the limits are not taken. A server the person does not meet is not read.
 *
 * Rule: PST-I12, SQ-I3, PID-I31
 */
class ServerPromptStarterQuestionsTest {

    private static final PersonKey ADA = new PersonKey("ada");

    @Test
    void noAttachedQuviGivesNothing() {
        assertThat(new ServerPromptStarterQuestions(new Relay(), TestPeople.runs(), TestPeople.mcpTokens(), AttachedServers.NONE,
                p -> ToolRules.NONE).of(ADA))
                .isEqualTo(StarterQuestions.Universe.NONE);
    }

    @Test
    void anUnreachableQuviOrAnUnusableAccountGivesNothing() throws Exception {
        URI closed = URI.create("http://127.0.0.1:" + RefusingPort.take() + "/mcp");
        ServerPromptStarterQuestions source = new ServerPromptStarterQuestions(new Relay(), TestPeople.runs(), TestPeople.mcpTokens(),
                new AttachedServers(() -> List.of(new McpServer("data", closed, true, false))), p -> ToolRules.NONE);

        assertThat(source.of(ADA)).isEqualTo(StarterQuestions.Universe.NONE);
        assertThat(source.of(new PersonKey("Not-Usable-1"))).isEqualTo(StarterQuestions.Universe.NONE);
    }

    @Test
    void aServerKeptToAGroupThePersonIsNotInIsNotRead() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        HttpServer http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        http.createContext("/", exchange -> {
            asked.incrementAndGet();
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        http.start();
        try {
            URI address = URI.create("http://127.0.0.1:" + http.getAddress().getPort() + "/mcp");
            AttachedServers servers = new AttachedServers(() -> List.of(new McpServer("trial", address, true, false)));
            ToolRules kept = new ToolRules(Set.of(), Set.of(), Set.of("trial"));

            assertThat(new ServerPromptStarterQuestions(new Relay(), TestPeople.runs(), TestPeople.mcpTokens(), servers,
                    p -> kept).of(ADA)).isEqualTo(StarterQuestions.Universe.NONE);
            assertThat(asked).hasValue(0);

            new ServerPromptStarterQuestions(new Relay(), TestPeople.runs(), TestPeople.mcpTokens(), servers,
                    p -> ToolRules.NONE).of(ADA);
            assertThat(asked.get()).as("a person who meets it").isPositive();
        } finally {
            http.stop(0);
        }
    }

    @Test
    void aPromptWithArgumentsIsNoFirstQuestion_andLinesPastTheLimitsAreLeftOut() {
        Map<String, Object> redraw = Map.of(ServerPromptStarterQuestions.META_REDRAWABLE, true);
        List<McpPrompt> prompts = new ArrayList<>();
        prompts.add(new McpPrompt("branch", "Branch", "pick a branch", true, redraw));
        prompts.add(new McpPrompt("long", "x".repeat(StarterQuestionLimits.MAX_LENGTH + 1), null, false, redraw));
        prompts.add(new McpPrompt("blank", "  ", null, false, redraw));
        for (int i = 0; i < ServerPromptStarterQuestions.MAX_LINES + 3; i++) {
            prompts.add(new McpPrompt("p" + i, " q" + i + " ", null, false, redraw));
        }

        StarterQuestions.Universe read = ServerPromptStarterQuestions.of(prompts);

        assertThat(read.questions()).hasSize(ServerPromptStarterQuestions.MAX_LINES).startsWith("blank", "q0", "q1");
        assertThat(read.redrawable()).isTrue();
        assertThat(ServerPromptStarterQuestions.of(List.of())).isEqualTo(StarterQuestions.Universe.NONE);
    }
}
