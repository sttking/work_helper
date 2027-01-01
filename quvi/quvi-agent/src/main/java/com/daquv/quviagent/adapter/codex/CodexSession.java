package com.daquv.quviagent.adapter.codex;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.UsageWindows;
import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.Lease;
import com.daquv.quviagent.adapter.LeaseOutcome;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.adapter.process.ProcessEnd;
import com.daquv.quviagent.adapter.process.SessionProcess;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;

/**
 * {@code codex} 세션 하나 — app-server 프로세스 하나({@link SessionProcess})와 줄 단위 JSON-RPC 를 말하고, 그 알림을 정규화
 * 이벤트로 낸다. thread 기록은 Codex 홈에 남으므로 이 객체가 사라져도 같은 {@code orchestratorSessionId}(thread id)로 다시 열면
 * 이어진다.
 *
 * <p>계약: 요청은 어느 스레드에서든 보낼 수 있고 답을 기다린다. 이벤트는 읽는 스레드에서 구독자에게 내므로 구독자가 느리면 읽기가
 * 늦어진다. 통로가 끊기면 도는 턴은 실패로 끝나고 이 객체는 더 쓰지 못한다 — 다시 여는 것은 호출한 쪽의 몫이다. 릴레이의 토큰은
 * thread 를 여는 요청의 설정으로만 간다(프로세스의 인자·환경·로그에 싣지 않는다).
 */
@Slf4j
final class CodexSession implements OrchestratorSession {

    /** app-server 를 띄운다 — 처음 열 때와 릴레이 토큰이 바뀌어 다시 띄울 때. */
    interface Starter {
        SessionProcess start() throws IOException;
    }

    /** 한도 판정 — 어댑터의 메서드 하나({@link CodexAdapter#judgeLimit}). */
    interface LimitJudge {
        Optional<CodexLimitJudge.Judgement> judge(JsonNode errorInfo, Instant resetAt);
    }

    /** app-server 가 요청을 거절했다. */
    static final class RpcError extends RuntimeException {

        private final int code;

        RpcError(int code, String message) {
            super(code + ": " + message);
            this.code = code;
        }

        int code() {
            return code;
        }
    }

    /** 답을 기다리는 질문 하나 — 답이 와야 멈춘 턴이 이어진다. */
    private record PendingQuestion(JsonNode rpcId, boolean elicitation, List<String> questionIds, Entry.Question entry,
                                   String workflowId, boolean secret) {
    }

    /** 비밀이라고 물은 질문의 답이 기록과 화면에 서는 모양 — 답은 Codex 에만 간다. */
    private static final String SECRET_ANSWER = "••••••";
    private static final String SECRET_NOT_GIVEN = "Not given. The person said something else instead, and it follows as"
            + " their message; the card is closed. Answer what they said. Ask for the secret again only when you still need it.";

    /** 프로세스 하나와 그 위의 요청 대기. 릴레이 토큰을 바꾸려고 프로세스를 갈아 끼우면 채널도 새로 생긴다. */
    private final class Channel {
        final SessionProcess process;
        final Map<Long, Pending> pending = new ConcurrentHashMap<>();
        final Thread reader;
        volatile boolean replaced;
        // 이쪽이 프로세스를 끝냈다 — 끝난 까닭을 찾을 일이 아니다.
        volatile boolean abandoned;

        Channel(SessionProcess process) {
            this.process = process;
            this.reader = new Thread(() -> readLoop(this), "codex-session-reader");
            this.reader.setDaemon(true);
        }
    }

    private record Pending(CompletableFuture<JsonNode> reply, Consumer<JsonNode> onResult) {
    }

    private record Sent(long id, CompletableFuture<JsonNode> reply) {
    }

    private record GoingOn(String ended, WorkflowStatus status, String error, List<String> words, CompletableFuture<Void> settled) {
    }

    private record Told(long input, long cached, long output) {
        static Told of(JsonNode n) {
            return new Told(n.path("inputTokens").asLong(), n.path("cachedInputTokens").asLong(), n.path("outputTokens").asLong());
        }
    }

    private static final Duration CLOSE_WAIT = Duration.ofSeconds(3);
    private static final Duration EXIT_WAIT = Duration.ofSeconds(2);
    // 앞의 app-server 는 통로가 끊긴 조금 뒤에 끝나고, 그때까지 thread 를 쥔다(0.179.0, 실행으로 확인).
    private static final Duration WRITER_WAIT = Duration.ofSeconds(10);
    private static final String HAS_WRITER = "already has an active writer";
    // 이 Codex 홈에 그 thread 의 기록이 없을 때의 거절(0.179.0, 실행으로 확인) — code 는 다른 거절과 같아 문구로 가른다.
    private static final String NO_RECORD = "no rollout found";
    // 기록이 있지만 앞이 잘렸거나 비었을 때의 거절들(0.179.0, 실행으로 확인).
    private static final List<String> CUT_RECORD = List.of("does not start with session metadata", ".jsonl is empty");
    private static final String CLIENT_NAME = "quring-agent";
    private static final Set<String> QUIET = Set.of("thread/started", "thread/status/changed", "thread/readState/changed",
            "thread/settings/updated", "thread/name/updated", "thread/closed", "thread/queue/changed", "thread/compacted", "thread/goal/cleared", "thread/goal/updated",
            "remoteControl/status/changed", "skills/changed", "app/list/updated", "account/updated", "turn/diff/updated",
            "hook/started", "hook/completed", "item/plan/delta", "item/commandExecution/outputDelta",
            "item/fileChange/outputDelta", "item/mcpToolCall/progress", "mcpServer/startupStatus/updated");

    // thread 가 도는 모델과, 이 턴에 Codex 가 바꿔 부른 모델 — 서브에이전트가 쓴 토큰도 이 모델의 것으로 센다.
    private volatile String threadModel;
    private volatile String rerouted;
    // thread 마다 Codex 가 마지막으로 말한 토큰의 합계. app-server 를 다시 띄워도 이어진다.
    private final Map<String, Told> toldTotals = new ConcurrentHashMap<>();
    // 앞의 합계를 모르는 채 이어 연 대화인가와, 그 안에서 새로 시작한 서브에이전트의 thread.
    private volatile boolean reopened;
    private final Set<String> begunSubagents = ConcurrentHashMap.newKeySet();
    private final Starter starter;
    private final CodexSettings settings;
    private final CredentialSource credentials;
    private final Lease lease;
    private final LimitJudge limitJudge;
    private final AtomicLong requestIds = new AtomicLong();
    private final SubmissionPublisher<OrchestratorEvent> publisher = new SubmissionPublisher<>(Runnable::run, 1024);
    private final AtomicBoolean leaseReleased = new AtomicBoolean();
    private final Map<String, PendingQuestion> questions = new ConcurrentHashMap<>();
    private final Object workflowLock = new Object();
    private final Object streamLock = new Object();
    // 첫 구독자가 붙기 전에 온 이벤트 — 열린 직후의 이벤트를 놓치지 않게 첫 구독자에게 준다.
    private final List<OrchestratorEvent> early = new ArrayList<>();
    private boolean subscribed;
    private boolean closeWhenSubscribed;

    private volatile Channel channel;
    private volatile String relayUrl;
    private volatile String threadId;
    private volatile boolean recordMissing;
    // app-server 가 릴레이를 만날 때 쥔 토큰과, 다음 턴부터 쥘 토큰.
    private volatile String appliedToken;
    private volatile String pendingToken;
    private volatile String pendingInstructions;
    // 자기 도구 가운데 끈 것도 thread 를 여는 설정에만 실린다 — 토큰처럼 쥔 것과 쥘 것이 있다.
    private volatile Set<String> appliedToolsOff = Set.of();
    private volatile Set<String> pendingToolsOff = Set.of();
    private volatile String runningWorkflow;
    private volatile String lastEndedWorkflow;
    private volatile String interruptAsked;
    // 멈춘 뒤 보탠 말로 이어 가지 않을 턴.
    private volatile String stopsFor;
    // 끝난 턴이 못 받은 말로 다음 턴을 여는 중 — 열릴 때까지 끝난 턴이 도는 것으로 남는다.
    private volatile GoingOn goingOn;
    // 앞 턴이 못 받은 말로 연 턴의 첫 말들. 읽는 스레드만 쓴다.
    private List<String> openedWith = List.of();
    private String openingEntry;
    private volatile long lastHeard = System.nanoTime();
    private volatile boolean closed;
    private volatile boolean broken;
    private volatile String sessionId;
    // 도는 턴에 보탰고 Codex 가 아직 대화에 넣지 않은 말, 보낸 차례대로. 읽는 스레드만 바꾼다.
    private final List<String> untaken = new CopyOnWriteArrayList<>();
    // 읽는 스레드만 쓴다.
    // 보탠다는 요청의 답보다 먼저 대화에 들어간 말 — 답이 오면 기다리는 말로 세지 않는다.
    private final List<String> takenBeforeReply = new ArrayList<>();
    private int userMessagesInWorkflow;
    private final Set<String> joinedEntries = new HashSet<>();
    // 도는 턴의 서브에이전트 — 그 thread 의 id 로.
    private final Map<String, Entry.Task> tasks = new LinkedHashMap<>();
    private final Map<String, Entry.ToolCall> openTaskCalls = new LinkedHashMap<>();
    private Instant resetHint;

    CodexSession(Starter starter, CodexSettings settings, CredentialSource credentials, Lease lease, LimitJudge limitJudge) {
        this.starter = starter;
        this.settings = settings;
        this.credentials = credentials;
        this.lease = lease;
        this.limitJudge = limitJudge;
    }

    // ── 열기 ───────────────────────────────────────────────────────────────────────────────────────────────────────────

    /**
     * app-server 를 띄운다. 이어 여는 thread 는 여기서 열어 id 를 확인하고, 새 thread(이을 기록이 없을 때도)는 첫 {@link #say} 가 연다 —
     * 릴레이의 토큰은 thread 를 여는 요청에만 실을 수 있어서, 토큰을 아직 모르는 지금 열면 토큰이 정해진 뒤 app-server 를 다시 띄워
     * 기록이 빈 thread 를 이어 열어야 하는데, 그 길은 Codex 자신의 서브에이전트 도구를 되살린다(실행으로 확인).
     */
    void handshake(OpenRequest request) {
        sessionId = request.sessionId();
        relayUrl = request.relay().address().toString();
        try {
            connect(settings.openTimeout());
            if (request.orchestratorSessionId().isPresent()) {
                // resume 의 답보다 토큰 알림을 먼저 읽을 수 있어 요청 전에 적는다.
                reopened = true;
                JsonNode resumed;
                try {
                    resumed = resume(resumeParams(request.orchestratorSessionId().get(), null, null, Set.of()));
                } catch (RpcError e) {
                    if (!e.getMessage().contains(NO_RECORD) && CUT_RECORD.stream().noneMatch(e.getMessage()::contains)) {
                        throw e;
                    }
                    reopened = false;
                    recordMissing = true;
                    return;
                }
                threadId = resumed.path("thread").path("id").asText(null);
                threadModel = resumed.path("model").asText(settings.model());
                if (threadId == null) {
                    throw new IllegalStateException("app-server 가 thread id 를 주지 않았다");
                }
            }
        } catch (RpcError e) {
            throw new IllegalStateException("app-server 가 thread 를 열지 못했다: " + e.getMessage(), e);
        }
    }

    private JsonNode resume(ObjectNode params) {
        long deadline = System.nanoTime() + WRITER_WAIT.toNanos();
        while (true) {
            try {
                return request("thread/resume", params, settings.openTimeout(), null);
            } catch (RpcError e) {
                if (!e.getMessage().contains(HAS_WRITER) || System.nanoTime() > deadline) {
                    throw e;
                }
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while the thread's last writer ended", e);
            }
        }
    }

    private void connect(Duration timeout) {
        SessionProcess process;
        try {
            process = starter.start();
        } catch (IOException e) {
            throw new IllegalStateException("app-server 를 띄우지 못했다", e);
        }
        Channel next = new Channel(process);
        channel = next;
        next.reader.start();
        ObjectNode init = JsonMappers.DEFAULT.createObjectNode();
        ObjectNode info = init.putObject("clientInfo");
        info.put("name", CLIENT_NAME);
        info.put("version", "0");
        // 질문 대기(entry/tool/requestUserInput)는 실험 기능이다.
        init.putObject("capabilities").put("experimentalApi", true);
        request("initialize", init, timeout, null);
        write(next, JsonMappers.DEFAULT.createObjectNode().put("method", "initialized"));
    }

    /** thread 를 열거나 이어 여는 요청. 승인·샌드박스는 Codex 가 아니라 릴레이와 바깥 샌드박스의 것이라 끈다. */
    private ObjectNode threadParams(String resumeId, String token, String instructions, Set<String> toolsOff, JsonNode codexConfig) {
        ObjectNode p = JsonMappers.DEFAULT.createObjectNode();
        if (resumeId != null) {
            p.put("threadId", resumeId);
            // 기록 전체를 실어 오지 않는다 — 이 어댑터는 지난 턴을 읽지 않는다.
            p.put("excludeTurns", true);
        }
        if (settings.model() != null) {
            p.put("model", settings.model());
        }
        if (settings.workDir() != null) {
            p.put("cwd", settings.workDir().toString());
        }
        // 지시는 thread 의 developer 지시 자리로 간다(AGH-I37).
        if (instructions != null && !instructions.isBlank()) {
            p.put("developerInstructions", instructions);
        }
        p.put("approvalPolicy", "never");
        p.put("sandbox", "danger-full-access");
        ObjectNode config = settings.ownTools() ? CodexConfig.inWall(relayUrl, token, toolsOff) : CodexConfig.relayOnly(relayUrl, token);
        CodexConfig.turnOffRegistered(config, codexConfig.path("mcp_servers"));
        p.set("config", config);
        return p;
    }

    /**
     * 이어 여는 요청. Codex 는 모델이 없는 resume 에 thread 가 마지막에 쓴 모델·effort 를 되살린다(0.179.0, 실행으로 확인) — 대화의
     * 고름을 거둬도 그대로 돌게 되므로, 고른 것도 배포의 설정도 없으면 Codex 설정의 모델을 말한다. 모델을 말한 resume 은 effort 를 되살리지
     * 않는다.
     */
    private ObjectNode resumeParams(String resumeId, String token, String instructions, Set<String> toolsOff) {
        JsonNode codexConfig = codexConfig();
        ObjectNode p = threadParams(resumeId, token, instructions, toolsOff, codexConfig);
        if (settings.model() == null) {
            String model = codexDefaultModel(codexConfig);
            if (model != null) {
                p.put("model", model);
            }
        }
        return p;
    }

    // Codex 가 읽은 설정. 못 읽으면 thread 를 열지 않는다 — 등록된 서버를 모르는 채 열면 그것이 붙는다.
    private JsonNode codexConfig() {
        ObjectNode where = JsonMappers.DEFAULT.createObjectNode();
        // cwd 가 없으면 작업 디렉토리의 설정을 빼고 답한다(0.179.0, 실행으로 확인).
        where.put("cwd", settings.workDir() == null ? "." : settings.workDir().toString());
        return request("config/read", where, settings.requestTimeout(), null).path("config");
    }

    // config.toml 의 model, 없으면 Codex 가 기본이라고 말하는 모델. 못 읽으면 null — 이어 여는 것은 막지 않는다.
    private String codexDefaultModel(JsonNode codexConfig) {
        // JSON 의 null 은 "null" 로 읽힌다.
        String configured = codexConfig.path("model").asText("");
        if (!configured.isBlank() && !"null".equals(configured)) {
            return configured;
        }
        try {
            for (JsonNode model : request("model/list", JsonMappers.DEFAULT.createObjectNode(), settings.requestTimeout(), null)
                    .path("data")) {
                if (model.path("isDefault").asBoolean(false)) {
                    return model.path("model").asText(null);
                }
            }
        } catch (RpcError | IllegalStateException e) {
            // 답이 없는 것(시간 초과)은 IllegalStateException 이다. 통로가 끊긴 것이면 뒤의 resume 이 그렇다고 실패한다.
            log.warn("codex did not say its default model; the thread keeps its last one: {}", e.getMessage());
        }
        return null;
    }

    // ── OrchestratorSession ────────────────────────────────────────────────────────────────────────────────────────────

    /** 새 세션은 첫 {@link #say} 가 thread 를 열기 전까지 null 이다 — 저장은 {@code say} 가 돌아온 뒤에 한다. */
    @Override
    public String orchestratorSessionId() {
        return threadId;
    }

    @Override
    public boolean recordMissing() {
        return recordMissing;
    }

    @Override
    public SayMode say(UserInput input) {
        synchronized (workflowLock) {
            awaitGoingOn();
            usable();
            String running = runningWorkflow;
            if (running != null) {
                ObjectNode steer = JsonMappers.DEFAULT.createObjectNode();
                steer.put("threadId", threadId);
                steer.put("expectedTurnId", running);
                steer.set("input", textInput(input.text()));
                try {
                    request("turn/steer", steer, settings.requestTimeout(), reply -> {
                        if (!takenBeforeReply.remove(input.text())) {
                            untaken.add(input.text());
                            publish(new OrchestratorEvent.UntakenChanged(running));
                        }
                    });
                    leaveOpen(running);
                    return SayMode.JOINED;
                } catch (RpcError e) {
                    // 턴이 그사이 끝났으면 새 턴을 연다. 아직 도는 턴이 거절했으면 그대로 알린다.
                    if (running.equals(runningWorkflow)) {
                        throw e;
                    }
                }
            }
            if (threadId == null) {
                startThread();
            } else {
                applyPendingToken();
            }
            // 답이 읽는 스레드에서 처리되어, 턴이 이미 끝났다는 알림보다 늦게 도는 턴으로 기록되는 일이 없다.
            request("turn/start", turnStart(List.of(input.text())), settings.requestTimeout(), this::turnStands);
            return SayMode.STARTED;
        }
    }

    private ObjectNode turnStart(List<String> texts) {
        ObjectNode start = JsonMappers.DEFAULT.createObjectNode();
        start.put("threadId", threadId);
        ArrayNode input = JsonMappers.DEFAULT.createArrayNode();
        texts.forEach(text -> input.addAll(textInput(text)));
        start.set("input", input);
        start.put("approvalPolicy", "never");
        start.putObject("sandboxPolicy").put("type", "externalSandbox").put("networkAccess", "restricted");
        if (settings.model() != null) {
            start.put("model", settings.model());
        }
        if (settings.effort() != null) {
            start.put("effort", settings.effort());
        }
        return start;
    }

    private void turnStands(JsonNode reply) {
        String id = reply.path("turn").path("id").asText(null);
        if (id != null && "inProgress".equals(reply.path("turn").path("status").asText()) && !id.equals(lastEndedWorkflow)) {
            runningWorkflow = id;
        }
    }

    /**
     * 끝난 턴이 못 받은 말로 다음 턴을 연다 — Codex 는 턴이 끝나면 아직 넣지 않은 말을 버린다(0.179.0, 실행으로 확인). 읽는 스레드에서 부르므로
     * 답을 기다리지 않는다. 열지 못하면 말은 끝난 턴에 남는다.
     */
    private void goOn(String ended, WorkflowStatus status, String error) {
        GoingOn next = new GoingOn(ended, status, error, List.copyOf(untaken), new CompletableFuture<>());
        goingOn = next;
        Channel ch = channel;
        send(ch, "turn/start", turnStart(next.words()), reply -> {
            wentOn();
            turnStands(reply);
        }).reply().whenComplete((reply, refused) -> {
            if (refused != null && goingOn == next) {
                log.warn("the next turn could not be opened with the words that waited: {}", refused.toString());
                goingOn = null;
                keepUntaken(ended);
                endWorkflow(ended, status, error);
                next.settled().complete(null);
            }
        });
    }

    // 다음 턴이 섰다 — 그 시작보다 먼저 앞 턴의 끝을 알린다.
    private void wentOn() {
        GoingOn next = goingOn;
        if (next == null) {
            return;
        }
        goingOn = null;
        next.words().forEach(untaken::remove);
        openedWith = next.words();
        endWorkflow(next.ended(), next.status(), next.error());
        next.settled().complete(null);
    }

    private void awaitGoingOn() {
        GoingOn next = goingOn;
        if (next == null) {
            return;
        }
        try {
            next.settled().get(settings.requestTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            log.warn("the next turn of session {} has not opened yet", sessionId);
        }
    }

    private void endWorkflow(String id, WorkflowStatus status, String error) {
        lastEndedWorkflow = id;
        if (id.equals(runningWorkflow)) {
            runningWorkflow = null;
        }
        publish(new OrchestratorEvent.WorkflowCompleted(id, status, error));
    }

    // 보탠 말은 질문의 호출이 끝나야 턴에 닿는다 — 기다리는 질문을 답 없이 풀고 카드는 열어 둔다.
    private void leaveOpen(String workflow) {
        for (Map.Entry<String, PendingQuestion> e : questions.entrySet()) {
            if (e.getValue().elicitation() || !e.getValue().workflowId().equals(workflow)) {
                continue;
            }
            try {
                answer(e.getKey(), Answer.leftOpen());
            } catch (IllegalArgumentException gone) {
                log.debug("a question was answered or withdrawn while words joined its turn");
            }
        }
    }

    private static ArrayNode textInput(String text) {
        ArrayNode input = JsonMappers.DEFAULT.createArrayNode();
        ObjectNode part = input.addObject();
        part.put("type", "text");
        part.put("text", text);
        part.putArray("text_elements");
        return input;
    }

    @Override
    public List<String> untakenWords() {
        return closed || broken ? List.of() : List.copyOf(untaken);
    }

    // Codex 는 한 thread 를 여는 프로세스를 하나로 막는다.
    @Override
    public boolean holdsRecordAlone() {
        return true;
    }

    @Override
    public OptionalLong lastHeardNanos() {
        return OptionalLong.of(lastHeard);
    }

    @Override
    public Optional<String> runningWorkflowId() {
        return Optional.ofNullable(runningWorkflow);
    }

    @Override
    public void answer(String questionId, Answer answer) {
        PendingQuestion q = questions.remove(questionId);
        if (q == null) {
            throw new IllegalArgumentException("모르는 questionId: " + questionId);
        }
        ObjectNode result = JsonMappers.DEFAULT.createObjectNode();
        if (q.elicitation()) {
            boolean accept = answer.selected().stream().anyMatch("accept"::equalsIgnoreCase)
                    || "accept".equalsIgnoreCase(answer.text() == null ? null : answer.text().strip());
            result.put("action", accept ? "accept" : "decline");
            result.putObject("content");
        } else {
            // 질문 카드가 질문마다 나눠 보낸 답이면 각 질문에 제 답을, 아니면 한 답을 모든 질문에.
            boolean perQuestion = answer.answers().size() == q.questionIds().size();
            ObjectNode answers = result.putObject("answers");
            for (int i = 0; i < q.questionIds().size(); i++) {
                ArrayNode values = answers.putObject(q.questionIds().get(i)).putArray("answers");
                if (answer.notYet()) {
                    values.add(q.secret() ? SECRET_NOT_GIVEN : answer.asToolResult());
                    continue;
                }
                List<String> selected = perQuestion ? answer.answers().get(i).selected() : answer.selected();
                String text = perQuestion ? answer.answers().get(i).text() : answer.text();
                selected.forEach(values::add);
                if (text != null && !text.isBlank()) {
                    values.add(text);
                }
            }
        }
        respond(channel, q.rpcId(), result);
        publish(new OrchestratorEvent.EntryCompleted(q.workflowId(), ended(q, answer)));
    }

    // 비밀을 물은 카드는 열어 두지 않는다 — 나중의 답은 사람의 말로 기록에 남는다.
    private static Entry.Question ended(PendingQuestion q, Answer answer) {
        if (answer.notYet()) {
            return q.secret() ? q.entry() : q.entry().leftOpen();
        }
        return answer.text() == null ? q.entry()
                : q.entry().answered(q.secret() ? SECRET_ANSWER : answer.asToolResult());
    }

    @Override
    public void interruptOnly() {
        awaitGoingOn();
        stopsFor = runningWorkflow;
        interrupt();
    }

    @Override
    public void interrupt() {
        awaitGoingOn();
        String workflow = runningWorkflow;
        if (workflow == null || closed || broken) {
            return;
        }
        ObjectNode p = JsonMappers.DEFAULT.createObjectNode();
        p.put("threadId", threadId);
        p.put("turnId", workflow);
        interruptAsked = workflow;
        try {
            request("turn/interrupt", p, settings.requestTimeout(), null);
        } catch (RpcError e) {
            // 턴이 그사이 끝났다.
            log.debug("interrupt was refused: {}", e.getMessage());
        }
    }

    /**
     * 릴레이의 토큰은 thread 를 여는 설정에만 실을 수 있고 도는 app-server 의 MCP 연결에서는 바꿀 수 없다 — 값이나 끈 도구가 바뀌면 다음 턴을
     * 시작할 때 app-server 를 다시 띄워 같은 thread 를 새 토큰으로 이어 연다. 값이 같으면(릴레이가 서버 쪽에서 신원을 바꾸는 한
     * 세션 토큰) 아무 일도 없다.
     */
    @Override
    public void refreshTurnCredentials(WorkflowToken token) {
        if (token != null && token.value() != null && !token.value().isBlank()) {
            pendingToken = token.value();
            pendingInstructions = token.instructions();
            pendingToolsOff = token.ownToolsOff();
        }
    }

    private void startThread() {
        String token = pendingToken;
        Set<String> toolsOff = pendingToolsOff;
        try {
            JsonNode started = request("thread/start", threadParams(null, token, pendingInstructions, toolsOff, codexConfig()),
                    settings.openTimeout(), null);
            threadId = started.path("thread").path("id").asText(null);
            threadModel = started.path("model").asText(settings.model());
        } catch (RpcError e) {
            throw new IllegalStateException("app-server 가 thread 를 열지 못했다: " + e.getMessage(), e);
        }
        if (threadId == null) {
            throw new IllegalStateException("app-server 가 thread id 를 주지 않았다");
        }
        appliedToken = token;
        appliedToolsOff = toolsOff;
    }

    /** 도는 턴이 없을 때만 부른다. */
    private void applyPendingToken() {
        String next = pendingToken;
        Set<String> toolsOff = pendingToolsOff;
        if (next == null || next.equals(appliedToken) && toolsOff.equals(appliedToolsOff)) {
            return;
        }
        Channel old = channel;
        old.replaced = true;
        old.process.destroy();
        try {
            connect(settings.openTimeout());
            resume(resumeParams(threadId, next, pendingInstructions, toolsOff));
        } catch (RuntimeException e) {
            broken = true;
            channel.abandoned = true;
            channel.process.destroy();
            throw e;
        }
        appliedToken = next;
        appliedToolsOff = toolsOff;
    }

    /** 계약: 첫 구독자는 구독 전에 온 이벤트부터 받는다. 둘째부터는 구독한 뒤의 것만 받는다. */
    @Override
    public Flow.Publisher<OrchestratorEvent> events() {
        return subscriber -> {
            synchronized (streamLock) {
                publisher.subscribe(subscriber);
                if (!subscribed) {
                    subscribed = true;
                    early.forEach(publisher::submit);
                    early.clear();
                    if (closeWhenSubscribed) {
                        publisher.close();
                    }
                }
            }
        };
    }

    @Override
    public boolean gone() {
        return broken;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        // 이미 멈추라고 한 턴이면 다시 묻지 않는다 — 답하지 않는 app-server 를 한 번 더 기다리게 된다.
        String running = runningWorkflow;
        if (running != null && !running.equals(interruptAsked) && !broken) {
            try {
                interruptOnly();
            } catch (RuntimeException e) {
                log.debug("close could not interrupt the turn: {}", e.getMessage());
            }
        }
        closed = true;
        Channel ch = channel;
        if (ch != null) {
            ch.process.destroy();
            try {
                if (Thread.currentThread() != ch.reader && ch.reader.isAlive()) {
                    ch.reader.join(CLOSE_WAIT.toMillis());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        releaseLease(LeaseOutcome.DONE);
    }

    // ── 요청 ───────────────────────────────────────────────────────────────────────────────────────────────────────────

    private void usable() {
        if (closed || broken) {
            throw new IllegalStateException(broken ? "app-server 통로가 끊겼다" : "세션이 닫혔다");
        }
    }

    /** 요청을 쓰고 돌아온다 — 답은 읽는 스레드가 놓는다. */
    private Sent send(Channel ch, String method, ObjectNode params, Consumer<JsonNode> onResult) {
        long id = requestIds.incrementAndGet();
        ObjectNode req = JsonMappers.DEFAULT.createObjectNode();
        req.put("id", id);
        req.put("method", method);
        req.set("params", params);
        CompletableFuture<JsonNode> reply = new CompletableFuture<>();
        ch.pending.put(id, new Pending(reply, onResult));
        try {
            ch.process.writeLine(req.toString());
        } catch (IOException e) {
            ch.pending.remove(id);
            broken = true;
            reply.completeExceptionally(new IllegalStateException("app-server 통로가 끊겼다", e));
        }
        return new Sent(id, reply);
    }

    private JsonNode request(String method, ObjectNode params, Duration timeout, Consumer<JsonNode> onResult) {
        Channel ch = channel;
        Sent sent = send(ch, method, params, onResult);
        long id = sent.id();
        CompletableFuture<JsonNode> reply = sent.reply();
        try {
            return reply.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            ch.pending.remove(id);
            throw new IllegalStateException("app-server 가 " + method + " 에 답하지 않았다", e);
        } catch (InterruptedException e) {
            ch.pending.remove(id);
            Thread.currentThread().interrupt();
            throw new IllegalStateException(method + " 을 기다리다 끊겼다", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RpcError rpc) {
                throw rpc;
            }
            throw new IllegalStateException("app-server 통로가 끊겼다", e.getCause());
        }
    }

    private void write(Channel ch, ObjectNode message) {
        try {
            ch.process.writeLine(message.toString());
        } catch (IOException e) {
            log.debug("a message to app-server was not written: {}", e.getMessage());
        }
    }

    private void respond(Channel ch, JsonNode id, ObjectNode result) {
        ObjectNode m = JsonMappers.DEFAULT.createObjectNode();
        m.set("id", id);
        m.set("result", result);
        write(ch, m);
    }

    private void respondError(Channel ch, JsonNode id, int code, String message) {
        ObjectNode m = JsonMappers.DEFAULT.createObjectNode();
        m.set("id", id);
        ObjectNode error = m.putObject("error");
        error.put("code", code);
        error.put("message", message);
        write(ch, m);
    }

    // ── 읽기 ───────────────────────────────────────────────────────────────────────────────────────────────────────────

    private void readLoop(Channel ch) {
        try {
            for (String line = ch.process.readLine(); line != null; line = ch.process.readLine()) {
                try {
                    handle(ch, line);
                } catch (RuntimeException e) {
                    log.warn("an app-server line was not handled: {}", e.toString());
                }
            }
        } catch (IOException e) {
            log.debug("the app-server's output ended: {}", e.getMessage());
        } finally {
            channelEnded(ch);
        }
    }

    private void channelEnded(Channel ch) {
        // 기다리던 요청을 깨우면 그쪽이 곧 이 프로세스를 거둔다 — 그 전에 본다.
        boolean unasked = !closed && !ch.abandoned;
        String running = runningWorkflow;
        IllegalStateException gone = new IllegalStateException("app-server 통로가 끊겼다");
        ch.pending.values().forEach(p -> p.reply().completeExceptionally(gone));
        ch.pending.clear();
        if (ch.replaced || ch != channel) {
            return;
        }
        if (!closed) {
            // app-server 가 끝났다 — thread 는 이어 열어 기록으로 이어진다. 도는 턴은 여기서 끝난다.
            broken = true;
            String workflow = runningWorkflow;
            if (workflow != null) {
                runningWorkflow = null;
                stopTasks(workflow);
                keepUntaken(workflow);
                publish(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.FAILED, "the session process ended"));
            }
        }
        synchronized (streamLock) {
            if (subscribed) {
                publisher.close();
            } else {
                closeWhenSubscribed = true;
            }
        }
        if (unasked) {
            log.warn("the codex session process of session {} ended: workflow={} {}", sessionId, running == null ? "none" : running,
                    ProcessEnd.describe(ch.process, EXIT_WAIT));
        }
    }

    private void handle(Channel ch, String line) {
        JsonNode n;
        try {
            n = JsonMappers.DEFAULT.readTree(line);
        } catch (IOException e) {
            publish(new OrchestratorEvent.Notice(workflowId(), "debug", "app-server line is not JSON"));
            return;
        }
        if (n == null || !n.isObject()) {
            publish(new OrchestratorEvent.Notice(workflowId(), "debug", "app-server line is not an object"));
            return;
        }
        boolean hasMethod = n.hasNonNull("method");
        if (hasMethod) {
            lastHeard = System.nanoTime();
        }
        if (hasMethod && n.has("id")) {
            serverRequest(ch, n);
        } else if (hasMethod) {
            notification(n.get("method").asText(), n.path("params"));
        } else if (n.has("id")) {
            reply(ch, n);
        }
    }

    private void reply(Channel ch, JsonNode n) {
        Pending p = n.get("id").canConvertToLong() ? ch.pending.remove(n.get("id").asLong()) : null;
        if (p == null) {
            return;
        }
        if (n.hasNonNull("error")) {
            p.reply().completeExceptionally(new RpcError(n.path("error").path("code").asInt(),
                    n.path("error").path("message").asText("")));
            return;
        }
        JsonNode result = n.path("result");
        if (p.onResult() != null) {
            p.onResult().accept(result);
        }
        p.reply().complete(result);
    }

    // ── 알림 → 정규화 이벤트 ─────────────────────────────────────────────────────────────────────────────────────────────

    // 서브에이전트는 자기 thread 에서 자기 턴을 돌고, 그 알림도 같은 통로로 온다.
    private boolean ofSubagent(JsonNode params) {
        return threadId != null && params.hasNonNull("threadId") && !threadId.equals(params.get("threadId").asText());
    }

    // 서브에이전트가 한 일은 이 대화의 도는 턴의 것이다.
    private String workflowOf(JsonNode params) {
        return params.hasNonNull("turnId") && !ofSubagent(params) ? params.get("turnId").asText() : workflowId();
    }

    /**
     * 서브에이전트의 thread 에서 온 알림. 그 턴의 시작·끝·말·계획은 이 대화의 것이 아니다 — 턴으로 읽으면 도는 턴이 바뀌거나 먼저 끝난다. 남기는
     * 것은 그 줄 아래에 설 도구 호출과 쓴 토큰, 경고다.
     *
     * @return 여기서 끝났으면 true. false 면 보통 알림으로 읽는다
     */
    private boolean subagentNotification(String method, JsonNode params) {
        if ("serverRequest/resolved".equals(method)) {
            return false;
        }
        if (runningWorkflow == null) {
            return true;
        }
        return switch (method) {
            case "turn/started", "turn/completed", "turn/plan/updated", "item/agentMessage/delta" -> true;
            case "item/started", "item/completed" -> {
                boolean started = "item/started".equals(method);
                JsonNode item = params.path("item");
                Entry.Task task = tasks.get(params.get("threadId").asText());
                if ("subAgentActivity".equals(item.path("type").asText(""))) {
                    subagentActivity(runningWorkflow, item);
                } else if (task != null && CodexItems.entry(item, false, !started).orElse(null) instanceof Entry.ToolCall call) {
                    Entry.ToolCall child = call.withParent(task.id());
                    if (started) {
                        openTaskCalls.put(child.id(), child);
                    } else {
                        openTaskCalls.remove(child.id());
                    }
                    publishEntry(started, runningWorkflow, child);
                }
                yield true;
            }
            default -> false;
        };
    }

    private void notification(String method, JsonNode params) {
        if (ofSubagent(params) && subagentNotification(method, params)) {
            return;
        }
        String workflow = workflowOf(params);
        switch (method) {
            case "turn/started" -> {
                wentOn();
                String id = params.path("turn").path("id").asText("");
                runningWorkflow = id;
                openingEntry = null;
                rerouted = null;
                userMessagesInWorkflow = 0;
                tasks.clear();
                openTaskCalls.clear();
                joinedEntries.clear();
                takenBeforeReply.clear();
                publish(new OrchestratorEvent.WorkflowStarted(id));
            }
            case "turn/completed" -> completed(params.path("turn"));
            case "item/started", "item/completed" -> entry(method.equals("item/started"), workflow, params.path("item"));
            case "item/agentMessage/delta" -> publish(new OrchestratorEvent.MessageDelta(workflow, params.path("itemId").asText(""),
                    params.path("delta").asText("")));
            case "thread/tokenUsage/updated" -> {
                // 한 번의 모델 호출이 쓴 만큼 — 더하면 턴의 합계다.
                JsonNode last = params.path("tokenUsage").path("last");
                publish(new OrchestratorEvent.Usage(workflow, last.path("inputTokens").asInt(), last.path("outputTokens").asInt(),
                        last.path("totalTokens").asInt(), spent(params)));
            }
            case "turn/plan/updated" -> CodexItems.plan(workflow, params.path("plan")).ifPresent(
                    plan -> publish(new OrchestratorEvent.EntryCompleted(workflow, plan)));
            case "account/rateLimits/updated" -> {
                rememberReset(params.path("rateLimits"));
                recordUsage(params.path("rateLimits"));
            }
            case "model/rerouted" -> {
                rerouted = params.path("toModel").asText(null);
                publish(new OrchestratorEvent.Notice(workflow, "warn", "model rerouted from "
                        + params.path("fromModel").asText("") + " to " + params.path("toModel").asText("") + " ("
                        + params.path("reason").asText("") + ")"));
            }
            case "serverRequest/resolved" -> resolved(params.path("requestId"));
            case "error" -> publish(new OrchestratorEvent.Notice(workflow, params.path("willRetry").asBoolean() ? "warn" : "debug",
                    params.path("error").path("message").asText("")));
            case "warning", "guardianWarning" -> publish(new OrchestratorEvent.Notice(workflow, "warn",
                    params.path("message").asText("")));
            case "configWarning", "deprecationNotice" -> publish(new OrchestratorEvent.Notice(workflow, "warn",
                    params.path("summary").asText("")));
            default -> {
                if ("mcpServer/startupStatus/updated".equals(method) && "failed".equals(params.path("status").asText())) {
                    publish(new OrchestratorEvent.Notice(workflow, "warn", "MCP server " + params.path("name").asText("")
                            + " did not start"));
                } else if (!QUIET.contains(method) && !method.startsWith("item/reasoning/")) {
                    publish(new OrchestratorEvent.Notice(workflow, "debug", "unknown app-server event: " + method));
                }
            }
        }
    }

    private void rememberReset(JsonNode snapshot) {
        // 가득 찬 창이 풀리는 때. 가득 찬 창이 없으면 그대로 둔다.
        for (String window : new String[] {"primary", "secondary"}) {
            JsonNode w = snapshot.path(window);
            if (w.path("usedPercent").asInt() >= 100 && w.path("resetsAt").canConvertToLong() && w.get("resetsAt").asLong() > 0) {
                resetHint = Instant.ofEpochSecond(w.get("resetsAt").asLong());
                return;
            }
        }
    }

    /** 앞의 알림 뒤로 그 thread 가 쓴 토큰. 새로 쓴 것이 없으면 null. */
    private OrchestratorEvent.ModelTokens spent(JsonNode params) {
        JsonNode usage = params.path("tokenUsage");
        Told now = Told.of(usage.path("last"));
        if (usage.hasNonNull("total")) {
            // Codex 는 새 호출 없이도(한도 소식·끊긴 스트림) 앞 호출의 last 를 다시 싣는다(0.179.0) — 합계가 늘어난 만큼만 새로 쓴 것이다.
            Told total = Told.of(usage.path("total"));
            String thread = params.path("threadId").asText("");
            Told before = toldTotals.put(thread, total);
            if (total.equals(before)) {
                return null;
            }
            // 이어 연 thread 의 첫 합계는 last 가 열기 전에 이미 센 호출인지 알 수 없다 — 세지 않고 다음의 기준으로만 둔다.
            if (before == null && reopened && !begunSubagents.contains(thread)) {
                return null;
            }
            if (before != null && total.input() >= before.input() && total.output() >= before.output()) {
                now = new Told(total.input() - before.input(), Math.max(0, total.cached() - before.cached()),
                        total.output() - before.output());
            }
        }
        return OrchestratorEvent.ModelTokens.call("codex", rerouted != null ? rerouted : threadModel, now.input(), now.cached(),
                now.output());
    }

    private void recordUsage(JsonNode snapshot) {
        // limitId 가 다른 것은 특정 모델의 따로 센 한도라 계정의 사용률이 아니다.
        if (lease == null || !"codex".equals(snapshot.path("limitId").asText("codex"))) {
            return;
        }
        UsageWindows windows = new UsageWindows(window(snapshot.path("primary")), window(snapshot.path("secondary")));
        if (windows.primary() == null && windows.secondary() == null) {
            return;
        }
        try {
            credentials.observe(lease, windows);
        } catch (RuntimeException e) {
            // 화면에 보이는 값일 뿐이다 — 남기지 못해도 읽기 스레드와 턴은 그대로 간다.
            log.warn("[codex] the usage of the account could not be recorded: {}", e.toString());
        }
    }

    private static UsageWindows.Window window(JsonNode w) {
        if (!w.path("usedPercent").isNumber()) {
            return null;
        }
        long resetsAt = w.path("resetsAt").asLong(0);
        int minutes = w.path("windowDurationMins").asInt(0);
        return new UsageWindows.Window(w.get("usedPercent").asInt(), resetsAt > 0 ? Instant.ofEpochSecond(resetsAt) : null,
                minutes > 0 ? minutes : null);
    }

    private void completed(JsonNode workflow) {
        String id = workflow.path("id").asText("");
        WorkflowStatus status = switch (workflow.path("status").asText("")) {
            case "interrupted" -> WorkflowStatus.INTERRUPTED;
            case "failed" -> WorkflowStatus.FAILED;
            default -> WorkflowStatus.COMPLETED;
        };
        String error = workflow.path("error").hasNonNull("message") ? workflow.path("error").get("message").asText() : null;
        if (status == WorkflowStatus.FAILED) {
            limitJudge.judge(workflow.path("error").get("codexErrorInfo"), resetHint).ifPresent(j -> {
                publish(new OrchestratorEvent.Limit(id, j.kind(), j.resetAt(), j.retryable()));
                if (!j.retryable()) {
                    releaseLease(LeaseOutcome.LIMITED);
                }
            });
        }
        // 턴이 끝났으면 그 턴의 답 못 받은 질문은 더 기다릴 수 없다.
        questions.entrySet().removeIf(e -> {
            if (!e.getValue().workflowId().equals(id)) {
                return false;
            }
            publish(new OrchestratorEvent.EntryCompleted(id, e.getValue().entry()));
            return true;
        });
        stopTasks(id);
        openedWith = List.of();
        if (status != WorkflowStatus.FAILED && !id.equals(stopsFor) && !closed && !untaken.isEmpty()) {
            goOn(id, status, error);
            return;
        }
        keepUntaken(id);
        endWorkflow(id, status, error);
    }

    // 다음 턴을 열 수 없을 때다 — 말은 대화에 남기고 사람에게 알린다.
    private void keepUntaken(String workflow) {
        List<String> left = List.copyOf(untaken);
        if (left.isEmpty()) {
            return;
        }
        untaken.clear();
        for (int i = 0; i < left.size(); i++) {
            publish(new OrchestratorEvent.EntryCompleted(workflow,
                    new Entry.UserMessage("untaken-" + workflow + "-" + (i + 1), left.get(i), true)));
        }
        publish(OrchestratorEvent.Notice.warn(workflow, "notice.untaken", "count", left.size()));
    }

    private void entry(boolean started, String workflow, JsonNode entry) {
        String type = entry.path("type").asText("");
        if ("subAgentActivity".equals(type)) {
            subagentActivity(workflow, entry);
            return;
        }
        boolean joined = false;
        if ("userMessage".equals(type)) {
            String id = entry.path("id").asText("");
            if (started && userMessagesInWorkflow == 0 && !openedWith.isEmpty()) {
                openingEntry = id;
            }
            if (id.equals(openingEntry)) {
                // 한 요청으로 연 여러 말은 한 항목으로 온다 — 사람이 보낸 대로 하나씩 세운다.
                userMessagesInWorkflow = 1;
                for (int i = 0; i < openedWith.size(); i++) {
                    publishEntry(started, workflow, new Entry.UserMessage(i == 0 ? id : id + "-" + (i + 1), openedWith.get(i), i > 0));
                }
                return;
            }
            if (started) {
                joined = userMessagesInWorkflow++ > 0;
                if (joined) {
                    joinedEntries.add(id);
                    String text = CodexItems.userText(entry.path("content"));
                    if (!untaken.remove(text)) {
                        takenBeforeReply.add(text);
                    }
                }
            } else {
                joined = joinedEntries.contains(id);
            }
        }
        Optional<Entry> mapped = CodexItems.entry(entry, joined, !started);
        if (mapped.isEmpty()) {
            // 모르는 종류는 버리지 않는다 — 끝났을 때 한 번만 알린다.
            if (!started) {
                publish(new OrchestratorEvent.Notice(workflow, "debug", (CodexItems.isInternal(type) ? "internal item: "
                        : "unknown item type: ") + type));
            }
            return;
        }
        if (mapped.get() instanceof Entry.Question && started) {
            // 턴이 기다리지 않는 질문은 시작이 곧 끝이다 — 시작을 내면 턴이 사람을 기다린다고 읽힌다.
            return;
        }
        publishEntry(started, workflow, mapped.get());
    }

    private void publishEntry(boolean started, String workflow, Entry entry) {
        publish(started ? new OrchestratorEvent.EntryStarted(workflow, entry) : new OrchestratorEvent.EntryCompleted(workflow, entry));
    }

    /** 같은 서브에이전트의 소식은 턴 안에서 한 줄이다. */
    private void subagentActivity(String workflow, JsonNode item) {
        // 턴이 끝난 뒤에 온 소식 — 그 줄은 턴과 함께 멈춘 것으로 닫혔고, 지금 도는 턴의 것도 아니다.
        if (!workflow.equals(runningWorkflow)) {
            return;
        }
        String thread = item.path("agentThreadId").asText("");
        if ("started".equals(item.path("kind").asText(""))) {
            begunSubagents.add(thread);
        }
        String state = CodexItems.taskState(item.path("kind").asText(""));
        Entry.Task known = tasks.get(thread);
        if (known != null && known.state().equals(state)) {
            return;
        }
        // 줄의 id 는 그 턴에서 처음 온 소식의 것이다. thread id 로 하면 다음 턴에 다시 부른 서브에이전트가 앞 턴의 줄을 덮는다 — 화면은 줄을 id 로만
        // 가린다.
        Entry.Task task = known != null ? known.withState(state)
                : new Entry.Task(item.path("id").asText(""), CodexItems.taskTitle(item.path("agentPath").asText("")), state, null);
        tasks.put(thread, task);
        publishEntry("run".equals(state), workflow, task);
    }

    // 턴이 끝났는데 끝난 소식이 없는 서브에이전트와 그 도구 호출을 도는 것으로 남기지 않는다 — 뒤에 오는 소식은 이 턴에 쓰지 않는다.
    private void stopTasks(String workflow) {
        for (Entry.ToolCall call : openTaskCalls.values()) {
            publishEntry(false, workflow, new Entry.ToolCall(call.id(), call.name(), call.arguments(), "failed",
                    ToolResponse.error(ToolResponse.RESULT_UNKNOWN, "The turn ended first; the result is unknown."),
                    call.startedAt(), Instant.now(), ToolResponse.RESULT_UNKNOWN, null, call.parentId()));
        }
        openTaskCalls.clear();
        for (Entry.Task task : tasks.values()) {
            if ("run".equals(task.state())) {
                publishEntry(false, workflow, task.withState("stopped"));
            }
        }
        tasks.clear();
    }

    // ── app-server 가 묻는 것 ───────────────────────────────────────────────────────────────────────────────────────────

    private void serverRequest(Channel ch, JsonNode n) {
        String method = n.get("method").asText();
        JsonNode id = n.get("id");
        JsonNode params = n.path("params");
        switch (method) {
            case "item/tool/requestUserInput" -> userInput(id, params);
            case "mcpServer/elicitation/request" -> elicitation(id, params);
            // Codex 자신의 승인은 꺼 두었다. 그래도 오면 승인하지 않는다 — 쓰기 확인은 릴레이의 것이다.
            case "item/commandExecution/requestApproval", "item/fileChange/requestApproval" -> {
                respond(ch, id, JsonMappers.DEFAULT.createObjectNode().put("decision", "decline"));
                refusedApproval(method);
            }
            case "applyPatchApproval", "execCommandApproval" -> {
                respond(ch, id, JsonMappers.DEFAULT.createObjectNode().put("decision", "denied"));
                refusedApproval(method);
            }
            case "item/permissions/requestApproval" -> {
                ObjectNode result = JsonMappers.DEFAULT.createObjectNode();
                result.putObject("permissions");
                respond(ch, id, result);
                refusedApproval(method);
            }
            default -> {
                respondError(ch, id, -32601, "not supported by this client: " + method);
                publish(new OrchestratorEvent.Notice(workflowId(), "debug", "unsupported app-server request: " + method));
            }
        }
    }

    private void refusedApproval(String method) {
        publish(new OrchestratorEvent.Notice(workflowId(), "warn", "Codex asked for its own approval (" + method
                + ") and it was declined"));
    }

    private void userInput(JsonNode rpcId, JsonNode params) {
        String workflow = workflowOf(params);
        List<String> ids = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        List<String> options = new ArrayList<>();
        List<UserQuestion> asked = new ArrayList<>();
        JsonNode qs = params.path("questions");
        boolean secret = false;
        for (JsonNode q : qs) {
            secret |= q.path("isSecret").asBoolean(false);
            ids.add(q.path("id").asText(""));
            texts.add(q.path("question").asText(""));
            List<UserQuestion.Option> choices = new ArrayList<>();
            for (JsonNode o : q.path("options")) {
                choices.add(new UserQuestion.Option(o.path("label").asText(""),
                        o.hasNonNull("description") && !o.get("description").asText().isBlank()
                                ? o.get("description").asText() : null));
            }
            if (qs.size() == 1) {
                choices.forEach(c -> options.add(c.label()));
            }
            asked.add(new UserQuestion(q.path("header").asText(""), q.path("question").asText(""), choices, false));
        }
        String prompt;
        if (texts.size() == 1) {
            prompt = texts.get(0);
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < texts.size(); i++) {
                sb.append(i == 0 ? "" : "\n").append(i + 1).append(". ").append(texts.get(i));
            }
            prompt = sb.toString();
        }
        ask(rpcId, false, ids, new Entry.Question(params.path("itemId").asText(""), prompt, options, true,
                List.copyOf(asked), null), workflow, secret);
    }

    private void elicitation(JsonNode rpcId, JsonNode params) {
        String workflow = workflowOf(params);
        String id = "elicitation-" + rpcId.asText();
        String prompt = params.path("message").asText("");
        ask(rpcId, true, List.of(), new Entry.Question(id, prompt, List.of("Accept", "Decline"), false), workflow, false);
    }

    private void ask(JsonNode rpcId, boolean elicitation, List<String> questionIds, Entry.Question entry, String workflow,
                     boolean secret) {
        questions.put(entry.id(), new PendingQuestion(rpcId, elicitation, List.copyOf(questionIds), entry, workflow, secret));
        publish(new OrchestratorEvent.EntryStarted(workflow, entry));
    }

    /** app-server 가 질문을 스스로 거뒀다(턴 중지 등) — 답을 더 기다리지 않는다. */
    private void resolved(JsonNode requestId) {
        questions.entrySet().removeIf(e -> {
            if (!e.getValue().rpcId().equals(requestId)) {
                return false;
            }
            publish(new OrchestratorEvent.EntryCompleted(e.getValue().workflowId(), e.getValue().entry()));
            return true;
        });
    }

    // ── 내기 ───────────────────────────────────────────────────────────────────────────────────────────────────────────

    private String workflowId() {
        String t = runningWorkflow;
        return t == null ? "" : t;
    }

    private void publish(OrchestratorEvent event) {
        synchronized (streamLock) {
            if (!subscribed) {
                early.add(event);
                return;
            }
            try {
                publisher.submit(event);
            } catch (IllegalStateException e) {
                // 이미 닫혔다.
            }
        }
    }

    private void releaseLease(LeaseOutcome outcome) {
        if (lease != null && leaseReleased.compareAndSet(false, true)) {
            credentials.release(lease, outcome);
        }
    }

    /** 임대를 돌려줬는가 — 시험이 본다. */
    boolean leaseReleased() {
        return leaseReleased.get();
    }
}
