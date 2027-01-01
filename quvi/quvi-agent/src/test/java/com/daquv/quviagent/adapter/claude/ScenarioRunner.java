package com.daquv.quviagent.adapter.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.BackgroundTask;
import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.EventPosition;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.NumberedReading;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 예제 한 파일을 어댑터에 재생한다: `in` 은 어댑터가 쓴 줄과 같아야 하고, `out` 은 가짜 사이드카가 내는 줄이며, 나머지({@code claude}·
 * {@code expect}·{@code inRaw})는 사이드카 쪽의 것이라 건너뛴다.
 */
final class ScenarioRunner {

    /** 예제가 가정하는 시각 — 한도 문구의 리셋 시각이 이 시각 기준으로 읽힌다. */
    static final Instant NOW = Instant.parse("2026-12-15T00:00:00Z");
    static final String HUMAN_TOKEN = "human-quvi-token-0b7e";

    final FakeLauncher launcher = new FakeLauncher();
    final Events events = new Events();
    final ClaudeAdapter adapter;
    final Supplier<String> humanToken;
    ClaudeSession session;
    /** `withdraw` 마다 어댑터가 돌려준 것, 요청의 id 로 — 부른 스레드들이 깨는 차례는 답이 온 차례와 다를 수 있다. */
    final Map<String, Boolean> withdrawals = new ConcurrentHashMap<>();
    /** `tasks` 와 `stopTask` 에 어댑터가 돌려준 것 — 뒤의 것은 작업의 id 로. */
    volatile BackgroundTask.Running tasks;
    final Map<String, Boolean> stops = new ConcurrentHashMap<>();
    FakeSessionProcess process;
    long fed;
    private CompletableFuture<ClaudeSession> opening;
    private final List<CompletableFuture<?>> calls = new ArrayList<>();
    private CompletableFuture<?> refreshing = CompletableFuture.completedFuture(null);
    private final CredentialSource credentials;

    ScenarioRunner(CredentialSource credentials, Map<String, String> agentEnv, Supplier<String> humanToken) {
        ClaudeSettings settings = ClaudeSettings.DEFAULT.withModel("claude-sonnet-5-5").withEffort("high");
        this.adapter = new ClaudeAdapter(settings, launcher, Clock.fixed(NOW, ZoneOffset.UTC), agentEnv::get);
        this.credentials = credentials;
        this.humanToken = humanToken;
    }

    ScenarioRunner() {
        this(ClaudeCredentials.singleDirectory(Path.of("/tmp/claude-lease")), Map.of("PATH", "/usr/bin"), () -> HUMAN_TOKEN);
    }

    OpenRequest request(String orchestratorSessionId) {
        return new OpenRequest("conv-1", Optional.ofNullable(orchestratorSessionId), TurnSetup.NONE,
                Workspace.none(), new McpEntry(URI.create("http://127.0.0.1:8020/mcp-relay"), humanToken), credentials,
                SandboxTier.TIER_1, "owner-1");
    }

    void run(List<JsonNode> steps) throws Exception {
        for (JsonNode step : steps) {
            if (step.has("in")) {
                send(step.get("in"));
            } else if (step.has("out")) {
                feed(step.get("out"));
            } else if (step.has("reconnect")) {
                settle();
                session.detach();
                session = null;
            }
        }
        settle();
    }

    private void send(JsonNode req) throws Exception {
        String op = req.get("op").asText();
        if (op.equals("open")) {
            String resume = req.hasNonNull("orchestratorSessionId") ? req.get("orchestratorSessionId").asText() : null;
            opening = CompletableFuture.supplyAsync(() -> (ClaudeSession) adapter.open(request(resume).reading(reading(req))));
            process = launcher.awaitStarted();
            fed = 0;
        } else {
            // 도는 작업이 있다고 읽기 전에는 어댑터가 작업을 묻지 않는다.
            if (op.equals("tasks") || op.equals("stopTask")) {
                awaitRead();
            }
            // 다리는 토큰을 하나씩 건넨다 — 앞 호출이 늦게 깨어 뒤 호출이 받은 답을 덮지 않게 한다.
            if (op.equals("refreshTurnCredentials")) {
                refreshing.get(5, TimeUnit.SECONDS);
            }
            CompletableFuture<?> called = CompletableFuture.runAsync(() -> call(op, req));
            calls.add(called);
            if (op.equals("refreshTurnCredentials")) {
                refreshing = called;
            }
        }
        assertThat(JsonMappers.DEFAULT.readTree(process.awaitWritten())).as("the line the adapter wrote for " + op).isEqualTo(req);
    }

    private static NumberedReading reading(JsonNode open) {
        return !open.path("numbered").asBoolean() ? null : new NumberedReading(open.get("ownerEpoch").asLong(),
                open.hasNonNull("life") ? new EventPosition(open.get("life").asText(), "t1", open.get("afterSeq").asLong()) : null);
    }

    private void call(String op, JsonNode req) {
        switch (op) {
            case "say" -> session.say(new UserInput(req.get("text").asText()));
            case "answer" -> session.answer(req.get("questionId").asText(), new Answer(
                    selected(req.path("selected")), req.hasNonNull("text") ? req.get("text").asText() : null,
                    parts(req.path("answers")), false));
            case "interrupt" -> session.interrupt();
            case "refreshTurnCredentials" -> {
                if (req.has("model")) {
                    session.useModel(req.get("model").asText());
                }
                session.refreshTurnCredentials(new WorkflowToken(req.get("token").asText(),
                        req.hasNonNull("instructions") ? req.get("instructions").asText() : null,
                        Set.copyOf(selected(req.path("toolsOff"))), selected(req.path("heldTokens"))));
            }
            case "withdraw" -> withdrawals.put(req.get("id").asText(), session.withdraw(req.get("text").asText()));
            case "tasks" -> tasks = session.backgroundTasks();
            case "stopTask" -> stops.put(req.get("taskId").asText(), session.stopBackgroundTask(req.get("taskId").asText()));
            case "status" -> session.status();
            case "ack" -> session.ack(req.get("seq").asLong());
            case "close" -> session.close();
            default -> throw new AssertionError("an op the adapter has no call for: " + op);
        }
    }

    private static List<String> selected(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    private static List<Answer.Part> parts(JsonNode array) {
        List<Answer.Part> out = new ArrayList<>();
        array.forEach(n -> out.add(new Answer.Part(selected(n.path("selected")),
                n.hasNonNull("text") ? n.get("text").asText() : null)));
        return out;
    }

    private void feed(JsonNode line) throws Exception {
        process.feed(line.toString());
        fed++;
        if (opening != null && line.path("type").asText().equals("opened")) {
            session = opening.get(5, TimeUnit.SECONDS);
            opening = null;
            session.events().subscribe(events);
        }
    }

    /** 세션을 닫는다 — 사이드카가 `closed` 로 답하는 것까지. */
    void closeSession() throws Exception {
        CompletableFuture<Void> closing = CompletableFuture.runAsync(() -> session.close());
        String written = process.awaitWritten();
        process.feed("{\"type\":\"closed\",\"id\":\"" + JsonMappers.DEFAULT.readTree(written).get("id").asText() + "\"}");
        closing.get(5, TimeUnit.SECONDS);
    }

    /** 보낸 줄을 어댑터가 다 읽고 부른 호출이 다 돌아올 때까지. */
    void settle() throws Exception {
        awaitRead();
        for (CompletableFuture<?> call : calls) {
            call.get(5, TimeUnit.SECONDS);
        }
        calls.clear();
    }

    private void awaitRead() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (session != null && session.processedLines() < fed) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("the adapter did not read what was fed: " + session.processedLines() + " of " + fed);
            }
            Thread.sleep(5);
        }
    }
}
