package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.Elicitation;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.runtime.tool.webpage.LocalWeb;
import com.daquv.quviagent.runtime.tool.websearch.WebSearch;
import com.daquv.quviagent.runtime.tool.websearch.WebSearchBackend;
import com.daquv.quviagent.runtime.tool.websearch.WebSearchBackends;
import com.daquv.quviagent.runtime.tool.websearch.WebSearchChoice;

/**
 * boundary — 웹 검색({@code SearchWeb})은 배포가 백엔드를 골랐을 때만 자체 루프의 도구 목록에 서고, 고른 것이 바뀌면 다음 턴부터
 * 그것이다. 결과는 출처와 함께, 돌지 못한 검색은 "찾은 것 없음"이 아니라 {@code WEB_SEARCH_FAILED} 로 모델에게 가며, 백엔드인 MCP
 * 검색 도구는 모델의 목록에 없고 그것이 계정 연결을 요구하면 턴이 그 안내로 끝난다.
 *
 * Rule: WS-I2, WS-I5, WS-I6, WS-I8, WS-I11, WS-A1
 */
class NativeLoopWebSearchTest {

    private static final Map<String, Object> QUERY_SCHEMA = Map.of("type", "object",
            "properties", Map.of("query", Map.of("type", "string")));

    private OrchestratorSession session;
    private EventLog log;

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    private ScriptedLlm open(ScriptedLlm llm, WebSearch webSearch, McpClient server) {
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(), entry -> server)
                .withWebSearch(webSearch).open(new OpenRequest("conv-web", Optional.empty(), TurnSetup.NONE,
                        Workspace.none(), new McpEntry(URI.create("http://mcp.example/mcp"), () -> "tok"),
                        CredentialSource.none(), SandboxTier.TIER_0));
        log = new EventLog();
        session.events().subscribe(log);
        return llm;
    }

    private ScriptedLlm open(ScriptedLlm llm, WebSearch webSearch) {
        return open(llm, webSearch, McpClient.none());
    }

    private void run(String text) throws Exception {
        int done = log.of(OrchestratorEvent.WorkflowCompleted.class).size();
        session.say(new UserInput(text));
        log.await(e -> log.of(OrchestratorEvent.WorkflowCompleted.class).size() > done);
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    private static List<String> offered(ScriptedLlm llm, int request) {
        // 이름만 서는 도구(quvi 처럼 LoadTools 로 펼친다)까지 붙어 있는 것으로 본다.
        return ScriptedLlm.linkedTools(llm.requests.get(request));
    }

    /** {@code search} 를 내놓는 MCP 서버 — 부르면 {@code answer} 를 돌려준다. */
    private static McpClient searchServer(McpCallResult answer) {
        return new McpClient() {
            public List<McpToolSpec> listTools() {
                return List.of(new McpToolSpec("search", "web search", QUERY_SCHEMA),
                        new McpToolSpec("AskData", "data", QUERY_SCHEMA));
            }

            public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer reply) {
                return reply != null ? new McpCallResult.Done("") : answer;
            }
        };
    }

    @Test
    void searchWebIsOfferedOnlyWhileTheDeploymentHasABackendAndAChangeHoldsFromTheNextTurn() throws Exception {
        WebSearchChoice[] chosen = {WebSearchChoice.OFF};
        WebSearch webSearch = WebSearchBackends.deployment(() -> chosen[0], () -> "vllm", null, () -> null);
        ScriptedLlm llm = open(llm().thenText("a").thenText("b"), webSearch);

        run("hello");
        chosen[0] = new WebSearchChoice("claude", null, null);
        run("hello again");

        assertThat(offered(llm, 0)).doesNotContain("SearchWeb");
        assertThat(offered(llm, 1)).contains("SearchWeb");
    }

    @Test
    void fetchWebStandsAndFallsWithWebSearchAndAGroupTurnsEitherOffAlone() throws Exception {
        try (LocalWeb web = new LocalWeb()) {
            web.html("/a", "<p>From the page</p>");

            assertThat(offered(fetching(web, false, Set.of(), llm().thenText("a")), 0)).doesNotContain("SearchWeb", "FetchWeb");
            assertThat(offered(fetching(web, true, Set.of("FetchWeb"), llm().thenText("a")), 0)).contains("SearchWeb")
                    .doesNotContain("FetchWeb");
            ScriptedLlm llm = fetching(web, true, Set.of("SearchWeb"), llm().thenLoad("FetchWeb")
                    .thenTool("c1", "FetchWeb", Map.of("url", "http://site.example/a")).thenText("done"));

            assertThat(offered(llm, 0)).contains("FetchWeb").doesNotContain("SearchWeb");
            assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("From the page")
                    .contains("http://site.example/a");
        }
    }

    private ScriptedLlm fetching(LocalWeb web, boolean on, Set<String> toolsOff, ScriptedLlm llm) throws Exception {
        tearDown();
        WebSearchChoice choice = on ? new WebSearchChoice("claude", null, null) : WebSearchChoice.OFF;
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(), entry -> McpClient.none())
                .withWebSearch(WebSearchBackends.deployment(() -> choice, () -> "vllm", null, () -> null))
                .withWebPages(web.pages(10_000))
                .withToolRules((person, universe) -> new ToolRules(toolsOff, Set.of())).open(new OpenRequest("conv-web", Optional.empty(),
                        TurnSetup.NONE, Workspace.none(),
                        new McpEntry(URI.create("http://mcp.example/mcp"), () -> "tok"), CredentialSource.none(),
                        SandboxTier.TIER_0));
        log = new EventLog();
        session.events().subscribe(log);
        run("read http://site.example/a");
        return llm;
    }

    @Test
    void aSearchAnswersWithItsSources() throws Exception {
        ScriptedLlm llm = open(llm().thenLoad("SearchWeb").thenTool("c1", "SearchWeb", Map.of("query", "weather in Seoul today"))
                .thenText("done"), WebSearch.of(query -> new WebSearchBackend.Result("Sunny, 3°C.",
                List.of(new WebSearchBackend.Source("Forecast", "https://weather.example/seoul", null)), false)));

        run("what is the weather in Seoul today");

        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("\"success\":true")
                .contains("Sunny, 3°C.").contains("https://weather.example/seoul").contains("\"grounded\":true");
    }

    @Test
    void anAnswerWithoutSourcesSaysItIsUngroundedAndATruncatedOneSaysSo() throws Exception {
        ScriptedLlm llm = open(llm().thenLoad("SearchWeb").thenTool("c1", "SearchWeb", Map.of("query", "q")).thenText("done"),
                WebSearch.of(query -> new WebSearchBackend.Result("From memory.", List.of(), true)));

        run("search something");

        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("\"grounded\":false")
                .contains("\"truncated\":true");
    }

    @Test
    void aSearchThatDidNotRunIsAFailureNotAnEmptyResult() throws Exception {
        ScriptedLlm llm = open(llm().thenLoad("SearchWeb").thenTool("c1", "SearchWeb", Map.of("query", "q")).thenText("done"),
                WebSearch.of(query -> {
                    throw new WebSearchBackend.WebSearchException("HTTP 503: unavailable");
                }));

        run("search something");

        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("WEB_SEARCH_FAILED")
                .contains("HTTP 503").doesNotContain("\"sources\"");
    }

    @Test
    void theMcpSearchToolIsCalledOnlyThroughSearchWeb() throws Exception {
        WebSearch webSearch = WebSearchBackends.deployment(() -> new WebSearchChoice("mcp", null, "search"),
                () -> "vllm", null, () -> null);
        ScriptedLlm llm = open(llm().thenLoad("SearchWeb").thenTool("c1", "SearchWeb", Map.of("query", "steel price")).thenText("done"),
                webSearch, searchServer(new McpCallResult.Done(
                        "{\"answer\":\"Up 3%.\",\"results\":[{\"title\":\"T\",\"url\":\"https://f.example\"}]}")));

        run("steel price trend");

        assertThat(offered(llm, 0)).contains("SearchWeb", "AskData").doesNotContain("search");
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("Up 3%.")
                .contains("https://f.example");
    }

    @Test
    void anAccountLinkTheMcpSearchToolAsksForEndsTheTurnWithItsNotice() throws Exception {
        WebSearch webSearch = WebSearchBackends.deployment(() -> new WebSearchChoice("mcp", null, "search"),
                () -> "vllm", null, () -> null);
        ScriptedLlm llm = open(llm().thenLoad("SearchWeb").thenTool("c1", "SearchWeb", Map.of("query", "steel price")).thenText("never"),
                webSearch, searchServer(new McpCallResult.InputRequired("link",
                        new Elicitation(Elicitation.URL, "Link your search account first.", Map.of()), "s1")));

        run("steel price trend");

        assertThat(llm.requests).hasSize(2);
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .filteredOn(Entry.AgentMessage.class::isInstance).map(e -> ((Entry.AgentMessage) e).text())
                .containsExactly("Link your search account first.");
    }
}
