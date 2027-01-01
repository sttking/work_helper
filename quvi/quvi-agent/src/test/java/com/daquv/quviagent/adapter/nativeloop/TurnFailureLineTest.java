package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfigFactory;
import com.daquv.quviagent.llm.config.LlmSettings;
import com.daquv.quviagent.llm.config.RegisteredCredentials;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.runtime.llm.LlmCacheKey;
import com.daquv.quviagent.runtime.llm.LlmStub;

/**
 * invariant — a failure inside a turn reaches the person as one line saying which side failed and why, and never as
 * the other side's reply: an LLM that refuses the key ends the turn on "LLM authentication failed" with the provider's
 * name, while an MCP Server that refuses its tool list leaves one warning naming that server and the turn still
 * answers without its tools — and, beside other attached servers, with theirs.
 *
 * Rule: LLM-I29, PID-I31
 */
class TurnFailureLineTest {

    @TempDir
    Path dir;
    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    @Test
    void anLlmThatRefusesTheKeyEndsTheTurnOnOneLineNamingTheProviderAndNoneOfItsReply() throws Exception {
        try (LlmStub provider = new LlmStub()) {
            LlmClient client = new LlmClient(RegisteredCredentials.config(LlmSettings.builder().llmModelType("vllm")
                    .llmUrl(provider.url()).llmModelName("m").build(), "{\"credentials\":{\"vllm\":{\"api_key\":\"k-1\","
                    + "\"headers\":{\"x-session-id\":\"{cache_key}\"}}}}"),
                    new LlmHttpTransport());
            open(() -> client);

            session.say(new UserInput("hello"));
            OrchestratorEvent.WorkflowCompleted done = completed();

            assertThat(done.status()).isEqualTo(WorkflowStatus.FAILED);
            assertThat(done.error()).isEqualTo("LLM (vllm): authentication failed (401)");
            Entry.Failure failure = onlyFailure();
            assertThat(failure).isEqualTo(new Entry.Failure(failure.id(), "llm", "vllm", "auth", 401, false));
            assertThat(log.events).noneMatch(e -> e instanceof OrchestratorEvent.Limit)
                    .noneMatch(e -> e.toString().contains("sk-live-123"));
            // the gateway pins a conversation's requests by this header, from the key file's {cache_key}
            assertThat(provider.header("x-session-id")).isNotEmpty().containsOnly(LlmCacheKey.of("conv-1"));
        }
    }

    @Test
    void anMcpServerThatRefusesItsToolListLeavesOneWarningNamingItAndTheTurnStillAnswers() throws Exception {
        mcp.toolsListStatus = 401;
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("answered without it");
        open(() -> llm);

        session.say(new UserInput("hello"));
        OrchestratorEvent.WorkflowCompleted done = completed();

        assertThat(done.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(llm.requests.get(0).getTools()).extracting(t -> t.getName()).doesNotContain("lookup");
        Entry.Failure failure = onlyFailure();
        assertThat(failure).isEqualTo(new Entry.Failure(failure.id(), "mcp", mcp.address().getHost(), "auth", 401,
                true));
        assertThat(entries()).anyMatch(e -> e instanceof Entry.AgentMessage m && m.text().equals("answered without it"));
        assertThat(log.events).noneMatch(e -> e.toString().contains("tok-secret-123"));
    }

    @Test
    void aServerThePersonDoesNotMeetIsNeverTheOneNamed() throws Exception {
        mcp.toolsListStatus = 401;
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("answered without it");
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT)
                .withToolRules((person, universe) -> new ToolRules(Set.of(), Set.of(), Set.of("a-trial")))
                .open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                        List.of(new McpEntry("a-trial", URI.create("http://trial.example/mcp"), () -> "human-token", null),
                                new McpEntry("quvi-data", mcp.address(), () -> "human-token", null)),
                        CredentialSource.none(), SandboxTier.TIER_0, null, null));
        log = new EventLog();
        session.events().subscribe(log);

        session.say(new UserInput("hello"));

        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(onlyFailure().toString()).contains(mcp.address().getHost()).doesNotContain("trial.example");
    }

    @Test
    void withSeveralServersOneThatRefusesItsListTakesAwayOnlyItsOwnTools() throws Exception {
        try (FakeMcpServer down = new FakeMcpServer()) {
            down.toolsListStatus = 401;
            down.advertised = List.of("file_ticket");
            ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("answered with the rest");
            NativeLoopAdapter adapter = new NativeLoopAdapter(() -> llm, NativeLoopSettings.DEFAULT, new Relay(),
                    entry -> HttpMcpClient.stateless(entry.address(), entry.token()), Clock.systemUTC(), null);
            session = adapter.open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                    List.of(new McpEntry("tickets", down.address(), () -> "human-token", null),
                            new McpEntry("quvi-data", mcp.address(), () -> "human-token", null)),
                    CredentialSource.none(), SandboxTier.TIER_0, null, null));
            log = new EventLog();
            session.events().subscribe(log);

            session.say(new UserInput("hello"));

            assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);
            // Every server's tools wait by name under their own server (deferred), so what a refused list takes away is
            // the name in the listing, not a definition.
            assertThat(llm.requests.get(0).getSystemPrompt()).contains("- quvi-data: lookup")
                    .doesNotContain("file_ticket");
            Entry.Failure failure = onlyFailure();
            assertThat(failure).isEqualTo(new Entry.Failure(failure.id(), "mcp", down.address().getHost(), "auth",
                    401, true));
        }
    }

    private void open(Supplier<LlmClient> llm) {
        NativeLoopAdapter adapter = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(),
                entry -> HttpMcpClient.stateless(entry.address(), entry.token()), Clock.systemUTC(), null);
        session = adapter.open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                new McpEntry(mcp.address(), () -> "human-token"), CredentialSource.none(), SandboxTier.TIER_0));
        log = new EventLog();
        session.events().subscribe(log);
    }

    private OrchestratorEvent.WorkflowCompleted completed() throws InterruptedException {
        return (OrchestratorEvent.WorkflowCompleted) log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
    }

    private List<Entry> entries() {
        return log.of(OrchestratorEvent.EntryCompleted.class).stream().map(OrchestratorEvent.EntryCompleted::entry)
                .toList();
    }

    private Entry.Failure onlyFailure() {
        List<Entry> failures = entries().stream().filter(Entry.Failure.class::isInstance).toList();
        assertThat(failures).hasSize(1);
        return (Entry.Failure) failures.get(0);
    }

    /**
     * incident 2026-12 (#11422): a gateway's 400 for an output limit past the model's maximum ended the turn on "server
     * error (400)" alone; the reason was in the server log only.
     */
    @Test
    void aProvidersFourHundredEndsTheTurnOnOneLineWithItsOneLineReasonAndNothingElseOfItsBody() throws Exception {
        try (LlmStub provider = new LlmStub()) {
            provider.status = 400;
            provider.refusalBody = "{\"error\":{\"code\":400,\"message\":\"maxOutputTokens must be at most 1048576\","
                    + "\"status\":\"INVALID_ARGUMENT\",\"details\":[{\"echo\":\"hello there, secret-prompt\"}]}}";
            LlmClient client = new LlmClient(RegisteredCredentials.config(LlmSettings.builder().llmModelType("vllm")
                    .llmUrl(provider.url()).llmModelName("m").build(), "{\"credentials\":{\"vllm\":{\"api_key\":\"k-1\"}}}"),
                    new LlmHttpTransport());
            open(() -> client);

            session.say(new UserInput("hello"));
            OrchestratorEvent.WorkflowCompleted done = completed();

            assertThat(done.status()).isEqualTo(WorkflowStatus.FAILED);
            assertThat(done.error()).isEqualTo("LLM (vllm): server error (400) — maxOutputTokens must be at most 1048576");
            assertThat(onlyFailure().detail()).isEqualTo("maxOutputTokens must be at most 1048576");
            assertThat(done.error()).doesNotContain("secret-prompt");
        }
    }
}
