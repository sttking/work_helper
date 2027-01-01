package com.daquv.quviagent.adapter.codex;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 예제 한 파일을 어댑터에 재생한다. 단계: {@code call} 어댑터에 하는 호출(open·say·answer·interrupt·interruptOnly·refresh·close — {@code card} 가
 * 붙은 say 는 기다리지 않은 질문의 카드에 한 답이다), {@code process}
 * 다시 띄운 app-server 로 옮긴다, {@code in} 어댑터가 쓴 다음 줄이 이 부분과 같아야 한다, {@code result}·{@code error} 마지막 요청에
 * 대한 app-server 의 답, {@code notify}·{@code request} app-server 가 먼저 하는 말, {@code out} 정규화 이벤트(순서대로 전부),
 * {@code settle} 호출이 돌아오기를 기다린다.
 */
final class AppServerScenarioRunner {

    static final String HUMAN_TOKEN = "human-quvi-token-0b7e";

    final FakeAppServer launcher = new FakeAppServer();
    final CodexEvents events = new CodexEvents();
    final CodexAdapter adapter;
    final Supplier<String> humanToken;
    CodexSession session;
    FakeAppServer.Process process;
    private JsonNode lastRequest;
    private CompletableFuture<CodexSession> opening;
    private final List<CompletableFuture<?>> calls = new ArrayList<>();
    private final List<String> expected = new ArrayList<>();
    private final CredentialSource credentials;

    AppServerScenarioRunner(CredentialSource credentials, Map<String, String> agentEnv, Supplier<String> humanToken) {
        this(CodexSettings.DEFAULT.withModel("gpt-5.5").withEffort("high"), credentials, agentEnv, humanToken);
    }

    AppServerScenarioRunner(CodexSettings settings, CredentialSource credentials, Map<String, String> agentEnv,
                            Supplier<String> humanToken) {
        this.adapter = new CodexAdapter(settings, launcher, agentEnv::get);
        this.credentials = credentials;
        this.humanToken = humanToken;
    }

    AppServerScenarioRunner() {
        this(CodexCredentials.singleHome(Path.of("/tmp/codex-lease")), Map.of("PATH", "/usr/bin"), () -> HUMAN_TOKEN);
    }

    OpenRequest request(String orchestratorSessionId) {
        return new OpenRequest("conv-1", Optional.ofNullable(orchestratorSessionId), TurnSetup.NONE,
                Workspace.none(), new McpEntry(URI.create("http://127.0.0.1:8020/mcp-relay"), humanToken), credentials,
                SandboxTier.TIER_1, "owner-1");
    }

    void run(List<JsonNode> steps) throws Exception {
        for (JsonNode step : steps) {
            if (step.has("call")) {
                call(step.get("call"));
            } else if (step.has("process")) {
                process = launcher.awaitStarted();
            } else if (step.has("in")) {
                in(step.get("in"));
            } else if (step.has("result")) {
                reply("result", step.get("result"));
            } else if (step.has("error")) {
                reply("error", step.get("error"));
            } else if (step.has("notify")) {
                process.feed(step.get("notify").toString());
            } else if (step.has("request")) {
                process.feed(step.get("request").toString());
            } else if (step.has("exit")) {
                process.exit();
            } else if (step.has("out")) {
                expected.add(step.get("out").asText());
            } else if (step.has("settle")) {
                settle();
            }
        }
        settle();
        assertEvents();
    }

    private void in(JsonNode want) throws Exception {
        JsonNode got = JsonMappers.DEFAULT.readTree(process.awaitWritten());
        assertThat(contains(got, want)).as("the line the adapter wrote: " + got + " should contain " + want).isTrue();
        if (got.has("method") && got.has("id")) {
            lastRequest = got;
        }
    }

    private void reply(String key, JsonNode body) {
        var m = JsonMappers.DEFAULT.createObjectNode();
        m.set("id", lastRequest.get("id"));
        m.set(key, body);
        process.feed(m.toString());
    }

    private void call(JsonNode c) throws Exception {
        if (c.has("open")) {
            String resume = c.get("open").hasNonNull("resume") ? c.get("open").get("resume").asText() : null;
            opening = CompletableFuture.supplyAsync(() -> (CodexSession) adapter.open(request(resume)));
            process = launcher.awaitStarted();
            return;
        }
        CodexSession s = session();
        // 앞의 줄을 어댑터가 다 읽은 뒤에 부른다 — 읽는 스레드가 늦으면 호출이 아직 모르는 질문을 만난다.
        awaitEvents();
        if (c.has("say")) {
            calls.add(CompletableFuture.runAsync(() -> s.say(new UserInput(c.get("say").asText()))));
        } else if (c.has("answer")) {
            JsonNode a = c.get("answer");
            List<String> selected = new ArrayList<>();
            a.path("selected").forEach(n -> selected.add(n.asText()));
            calls.add(CompletableFuture.runAsync(() -> s.answer(a.get("questionId").asText(),
                    new Answer(selected, a.hasNonNull("text") ? a.get("text").asText() : null))));
        } else if (c.has("interrupt")) {
            calls.add(CompletableFuture.runAsync(s::interrupt));
        } else if (c.has("interruptOnly")) {
            calls.add(CompletableFuture.runAsync(s::interruptOnly));
        } else if (c.has("refresh")) {
            s.refreshTurnCredentials(new WorkflowToken(c.get("refresh").asText()));
        } else if (c.has("close")) {
            calls.add(CompletableFuture.runAsync(s::close));
        } else {
            throw new AssertionError("a call the adapter has no method for: " + c);
        }
    }

    /** 열기가 끝나기를 기다려 세션을 받고, 이벤트를 구독한다. */
    CodexSession session() throws Exception {
        if (opening != null) {
            session = opening.get(5, TimeUnit.SECONDS);
            opening = null;
            session.events().subscribe(events);
        }
        return session;
    }

    void settle() throws Exception {
        if (opening != null) {
            session();
        }
        for (CompletableFuture<?> call : calls) {
            call.get(5, TimeUnit.SECONDS);
        }
        calls.clear();
    }

    private void awaitEvents() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (events.events.size() < expected.size() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
    }

    private void assertEvents() throws Exception {
        awaitEvents();
        Thread.sleep(50);
        assertThat(events.described()).as("normalized events").isEqualTo(expected);
    }

    /** {@code want} 의 모든 필드가 {@code got} 에 있고 같다 — 객체는 부분, 배열은 같은 길이로 원소마다. */
    static boolean contains(JsonNode got, JsonNode want) {
        if (want.isObject()) {
            if (!got.isObject()) {
                return false;
            }
            for (Iterator<Map.Entry<String, JsonNode>> it = want.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> f = it.next();
                if (!got.has(f.getKey()) || !contains(got.get(f.getKey()), f.getValue())) {
                    return false;
                }
            }
            return true;
        }
        if (want.isArray()) {
            if (!got.isArray() || got.size() != want.size()) {
                return false;
            }
            for (int i = 0; i < want.size(); i++) {
                if (!contains(got.get(i), want.get(i))) {
                    return false;
                }
            }
            return true;
        }
        return got.equals(want);
    }
}
