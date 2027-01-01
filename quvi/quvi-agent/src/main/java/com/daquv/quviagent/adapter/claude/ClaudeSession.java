package com.daquv.quviagent.adapter.claude;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.Map;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.BackgroundTask;
import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.EventPosition;
import com.daquv.quviagent.adapter.Lease;
import com.daquv.quviagent.adapter.LeaseOutcome;
import com.daquv.quviagent.adapter.NumberedReading;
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
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;

/**
 * {@code claude} 세션 하나 — 사이드카와 한 통로({@link SessionProcess})로 줄 단위 wire 를 말하고, 사이드카의 사건을 정규화 이벤트로
 * 낸다. Claude 세션은 사이드카가 쥐므로 이 객체가 사라져도(배포·장애) 같은 {@code orchestratorSessionId} 로 다시 열면 이어진다.
 *
 * <p>계약: 요청은 어느 스레드에서든 보낼 수 있고 답을 기다린다. 이벤트는 읽는 스레드에서 구독자에게 내므로 구독자가 느리면 읽기가
 * 늦어진다. 통로가 끊기면(사이드카가 끝났다) 도는 턴은 실패로 끝나고 이 객체는 더 쓰지 못한다 — 다시 여는 것은 호출한 쪽의 몫이다.
 * 사람의 quvi 토큰은 어떤 줄에도 싣지 않는다: 사이드카가 받는 토큰은 {@link #refreshTurnCredentials} 의 릴레이 턴 토큰뿐이다.
 */
@Slf4j
final class ClaudeSession implements OrchestratorSession {

    /** 한도 판정 — 어댑터의 메서드 하나({@link ClaudeAdapter#judgeLimit}). */
    interface LimitJudge {
        Optional<ClaudeLimitJudge.Judgement> judge(String text, Integer apiStatus);
    }

    /** 사이드카의 `status` 답. */
    record Status(String state, String workflowId) {
    }

    /** 사이드카가 요청을 거절했다. */
    static final class SidecarRefused extends RuntimeException {

        private final String code;

        SidecarRefused(String code, String message) {
            super(code + ": " + message);
            this.code = code;
        }

        String code() {
            return code;
        }
    }

    private static final Duration CLOSE_WAIT = Duration.ofSeconds(3);
    private static final Duration EXIT_WAIT = Duration.ofSeconds(2);
    /** 합류하지 못하고 끝난 턴의 마지막 말이 한 줄 안내(한도 문구)인지 보는 상한 — 그보다 긴 글은 사람이 읽으라고 쓴 글이다. */
    private static final int OUTAGE_LINE_MAX = 300;
    /** 적었다는 말을 이만큼 모아서 한다 — 사이드카가 들고 있는 양만 달라지고, 이어받는 자리는 기록이 말한다. 임의의 값이다. */
    static final int ACK_EVERY = 64;

    private final SessionProcess process;
    // 작업이 도는 동안에는 샌드박스가 옛 이미지로 남는다 — 그 사이드카는 이 요청을 모른다.
    private static final String OLDER_SIDECAR = "unknown_op";

    private final ClaudeSettings settings;
    private final CredentialSource credentials;
    private final Lease lease;
    private final Clock clock;
    private final LimitJudge limitJudge;
    private final AtomicInteger requestIds = new AtomicInteger();
    private final Map<String, CompletableFuture<JsonNode>> pending = new ConcurrentHashMap<>();
    private final SubmissionPublisher<OrchestratorEvent> publisher = new SubmissionPublisher<>(Runnable::run, 1024);
    private final AtomicBoolean leaseReleased = new AtomicBoolean();
    private final AtomicLong processed = new AtomicLong();
    private final Thread reader;
    private final Object streamLock = new Object();
    // 첫 구독자가 붙기 전에 온 이벤트 — 이어 열 때 사이드카가 그동안 쌓은 것이 열린 직후에 오므로, 버리지 않고 첫 구독자에게 준다.
    private final List<Early> early = new ArrayList<>();

    private record Early(OrchestratorEvent event, EventPosition position) {
    }

    private boolean subscribed;
    private boolean closeWhenSubscribed;

    private final String deploymentModel;
    // 열린 뒤에 고른 모델 — 빈 글이면 Claude Code 의 기본이고, null 이면 열 때의 것 그대로다.
    private volatile String chosenModel;
    private volatile boolean keptEarlierToken;
    private volatile String orchestratorSessionId;
    private volatile boolean recordMissing;
    // 컨테이너의 사이드카는 이미지가 바뀌기 전까지 옛 것이다 — 열 때 스스로 밝힌 것만 믿는다.
    private volatile boolean takesInstructions;
    private volatile boolean takesToolsOff;
    private volatile boolean takesViewOff;
    private volatile boolean takesWithdraw;
    private volatile boolean takesYield;
    private volatile boolean tellsActivity;
    private volatile long lastHeard = System.nanoTime();
    private volatile String runningWorkflow;
    private volatile int backgroundTasks;
    // 도는 턴에 보냈고 Claude 가 아직 받지 않은 말 — 사이드카가 쥔다.
    private volatile List<String> untakenWords = List.of();
    private volatile boolean closed;
    // 통로를 일부러 놓았다(detach·다른 agent 가 붙었다) — 세션은 사이드카에서 계속 산다.
    private volatile boolean letGo;
    private volatile boolean broken;
    // 이쪽이 프로세스를 끝냈다 — 끝난 까닭을 찾을 일이 아니다.
    private volatile boolean abandoned;
    private volatile String sessionId;
    // 번호로 읽을 때 사이드카가 밝힌 자기 이름. 번호로 읽지 않거나 사이드카가 옛 것이면 null.
    private volatile String life;
    // 읽는 스레드만 쓴다: 읽고 있는 줄의 자리와 그 줄이 말한 마지막 턴.
    private EventPosition reading;
    private String sidecarTurn;
    // streamLock 이 지킨다: 구독자에게 주고 있는 이벤트의 자리.
    private EventPosition delivering;
    private final AtomicLong acked = new AtomicLong();
    // 읽는 스레드만 쓴다.
    private String lastAgentText;
    // 사이드카의 턴 번호 → 이 턴의 id. 사이드카는 뜰 때마다 t1 부터 세므로 다른 대화의 턴과도, 컨테이너가 다시 뜨기 전 같은 대화의 턴과도
    // 겹친다 — 저장소의 열쇠로 쓰면 남의 턴에 적힌다. 읽는 스레드만 쓴다.
    private final Map<String, String> workflowOfTurn = new HashMap<>();

    /** @param deploymentModel 대화가 고른 것이 없을 때의 모델. 배포도 정하지 않았으면 null */
    ClaudeSession(SessionProcess process, ClaudeSettings settings, String deploymentModel, CredentialSource credentials,
                  Lease lease, Clock clock, LimitJudge limitJudge) {
        this.process = process;
        this.settings = settings;
        this.deploymentModel = deploymentModel;
        this.credentials = credentials;
        this.lease = lease;
        this.clock = clock;
        this.limitJudge = limitJudge;
        this.reader = new Thread(this::readLoop, "claude-session-reader");
        this.reader.setDaemon(true);
        this.reader.start();
    }

    // ── 열기 ───────────────────────────────────────────────────────────────────────────────────────────────────────────

    /** 사이드카에 세션을 연다 — 이어 열면 사이드카가 쥔 세션에 붙고, 없으면 기록으로 이어 연다. */
    void handshake(OpenRequest request) {
        sessionId = request.sessionId();
        try {
            JsonNode opened = call("open", req -> {
                req.put("conversationId", request.sessionId());
                request.orchestratorSessionId().ifPresent(id -> req.put("orchestratorSessionId", id));
                if (request.newRecord()) {
                    req.put("newRecord", true);
                }
                req.putObject("relay").put("url", request.relay().address().toString());
                if (settings.model() != null) {
                    req.put("model", settings.model());
                }
                if (settings.effort() != null) {
                    req.put("effort", settings.effort());
                }
                if (settings.workDir() != null) {
                    req.put("cwd", settings.workDir().toString());
                }
                NumberedReading numbered = request.reading();
                if (numbered != null) {
                    req.put("numbered", true);
                    req.put("ownerEpoch", numbered.epoch());
                    if (numbered.after() != null) {
                        req.put("life", numbered.after().life());
                        req.put("afterSeq", numbered.after().seq());
                    }
                }
            }, settings.openTimeout());
            orchestratorSessionId = opened.path("orchestratorSessionId").asText(null);
            if (orchestratorSessionId == null) {
                throw new IllegalStateException("사이드카가 세션 id 를 주지 않았다");
            }
            if (request.newRecord() && opened.path("attached").asBoolean(false)) {
                log.warn("the claude sidecar of session {} is older than this agent: it goes on with the record from before the "
                        + "conversation moved away. Rebuild the orchestrator image", request.sessionId());
            }
            recordMissing = opened.path("recordMissing").asBoolean(false);
            takesInstructions = opened.path("takesInstructions").asBoolean(false);
            takesToolsOff = opened.path("takesToolsOff").asBoolean(false);
            takesViewOff = opened.path("takesViewOff").asBoolean(false);
            takesWithdraw = opened.path("takesWithdraw").asBoolean(false);
            takesYield = opened.path("takesYield").asBoolean(false);
            tellsActivity = opened.path("tellsActivity").asBoolean(false);
            if (!takesInstructions) {
                log.warn("the claude sidecar of session {} is older than this agent: the instructions also go as the relay server's, "
                        + "which Claude Code cuts short. Rebuild the orchestrator image", request.sessionId());
            }
        } catch (RuntimeException e) {
            abandon(false);
            throw e;
        }
    }

    // ── OrchestratorSession ────────────────────────────────────────────────────────────────────────────────────────────

    @Override
    public boolean takesInstructions() {
        return takesInstructions;
    }

    @Override
    public String orchestratorSessionId() {
        return orchestratorSessionId;
    }

    @Override
    public boolean recordMissing() {
        return recordMissing;
    }

    @Override
    public SayMode say(UserInput input) {
        JsonNode said = call("say", req -> req.put("text", input.text()), settings.requestTimeout());
        return "joined".equals(said.path("mode").asText()) ? SayMode.JOINED : SayMode.STARTED;
    }

    @Override
    public Optional<String> runningWorkflowId() {
        return Optional.ofNullable(runningWorkflow);
    }

    @Override
    public List<String> untakenWords() {
        return closed || broken || letGo ? List.of() : untakenWords;
    }

    @Override
    public boolean canWithdraw() {
        return takesWithdraw && !closed && !broken && !letGo;
    }

    @Override
    public boolean withdraw(String text) {
        return canWithdraw() && call("withdraw", req -> req.put("text", text), settings.requestTimeout())
                .path("withdrawn").asBoolean(false);
    }

    // 옛 사이드카는 생각이나 서브에이전트의 글이 이어지는 동안 아무것도 알리지 않는다 — 일하는 턴이 멈춘 것으로 보인다.
    @Override
    public OptionalLong lastHeardNanos() {
        return tellsActivity ? OptionalLong.of(lastHeard) : OptionalLong.empty();
    }

    @Override
    public boolean hasBackgroundWork() {
        return backgroundTasks > 0 && !closed && !broken && !letGo;
    }

    @Override
    public BackgroundTask.Running backgroundTasks() {
        if (!hasBackgroundWork()) {
            return BackgroundTask.Running.NONE;
        }
        try {
            List<BackgroundTask> tasks = new ArrayList<>();
            call("tasks", req -> {
            }, settings.requestTimeout()).path("tasks").forEach(task -> tasks.add(ClaudeWire.backgroundTask(task)));
            return new BackgroundTask.Running(tasks, 0);
        } catch (SidecarRefused e) {
            if (OLDER_SIDECAR.equals(e.code())) {
                return new BackgroundTask.Running(List.of(), backgroundTasks);
            }
            throw e;
        }
    }

    @Override
    public boolean stopBackgroundTask(String taskId) {
        return hasBackgroundWork() && call("stopTask", req -> req.put("taskId", taskId), settings.requestTimeout())
                .path("stopped").asBoolean(false);
    }

    @Override
    public boolean gone() {
        return broken || letGo;
    }

    @Override
    public void answer(String questionId, Answer answer) {
        try {
            call("answer", req -> {
                req.put("questionId", questionId);
                ArrayNode selected = req.putArray("selected");
                answer.selected().forEach(selected::add);
                if (answer.text() != null && !answer.text().isBlank()) {
                    req.put("text", answer.text());
                }
                if (!answer.answers().isEmpty()) {
                    ArrayNode answers = req.putArray("answers");
                    for (Answer.Part part : answer.answers()) {
                        ObjectNode one = answers.addObject();
                        part.selected().forEach(one.putArray("selected")::add);
                        if (part.text() != null && !part.text().isBlank()) {
                            one.put("text", part.text());
                        }
                    }
                }
            }, settings.requestTimeout());
        } catch (SidecarRefused e) {
            if ("unknown_question".equals(e.code())) {
                throw new IllegalArgumentException("모르는 questionId: " + questionId, e);
            }
            throw e;
        }
    }

    @Override
    public void interrupt() {
        if (closed || broken || letGo) {
            return;
        }
        call("interrupt", req -> {
        }, settings.requestTimeout());
    }

    @Override
    public boolean yieldToWords() {
        return takesYield && !closed && !broken && !letGo && call("yield", req -> {
        }, settings.requestTimeout()).path("yielded").asBoolean(false);
    }

    @Override
    public void useModel(String model) {
        String next = model != null ? model : deploymentModel;
        chosenModel = next == null ? "" : next;
    }

    @Override
    public void refreshTurnCredentials(WorkflowToken token) {
        if (!takesToolsOff && !token.ownToolsOff().isEmpty()) {
            log.warn("the claude sidecar of session {} is older than this agent: Claude Code keeps its own tools for {}, which "
                    + "are turned off. Rebuild the orchestrator image", orchestratorSessionId, token.ownToolsOff());
        } else if (!takesViewOff && token.ownToolsOff().contains(WorkflowToken.VIEW)) {
            log.warn("the claude sidecar of session {} is older than this agent: Claude Code can still open images, though image "
                    + "attachment is closed for the person. Rebuild the orchestrator image", orchestratorSessionId);
        }
        keptEarlierToken = false;
        // 지시는 시스템 프롬프트로 간다 — 릴레이의 서버 지시는 Claude Code 가 길이에서 자른다. 옛 사이드카는 이 칸을 읽지 않는다.
        JsonNode refreshed = call("refreshTurnCredentials", req -> {
            req.put("token", token.value());
            if (token.instructions() != null) {
                req.put("instructions", token.instructions());
            }
            if (!token.ownToolsOff().isEmpty()) {
                ArrayNode off = req.putArray("toolsOff");
                token.ownToolsOff().stream().sorted().forEach(off::add);
            }
            if (chosenModel != null) {
                req.put("model", chosenModel);
            }
            if (!token.held().isEmpty()) {
                token.held().forEach(req.putArray("heldTokens")::add);
            }
        }, settings.requestTimeout());
        keptEarlierToken = refreshed.path("kept").asBoolean(false);
    }

    @Override
    public boolean keptEarlierToken() {
        return keptEarlierToken;
    }

    /**
     * 계약: 첫 구독자는 구독 전에 온 이벤트(이어 열기가 사이드카에서 받은 것)부터 받는다. 둘째부터는 구독한 뒤의 것만 받는다.
     */
    @Override
    public Flow.Publisher<OrchestratorEvent> events() {
        return subscriber -> {
            synchronized (streamLock) {
                publisher.subscribe(subscriber);
                if (!subscribed) {
                    subscribed = true;
                    early.forEach(e -> submit(e.event(), e.position()));
                    early.clear();
                    if (closeWhenSubscribed) {
                        publisher.close();
                    }
                }
            }
        };
    }

    @Override
    public Optional<EventPosition> position() {
        return Optional.ofNullable(delivering);
    }

    @Override
    public void recorded(EventPosition position) {
        if (closed || broken || letGo || !position.life().equals(life)) {
            return;
        }
        long before = acked.get();
        if (position.seq() - before < ACK_EVERY && (runningWorkflow != null || position.seq() <= before)) {
            return;
        }
        if (acked.compareAndSet(before, position.seq())) {
            ack(position.seq());
        }
    }

    // 답을 기다리지 않는다: 답을 읽을 스레드가 이것을 부른다. 닿지 않아도 다음 말이 더 큰 번호를 싣는다.
    void ack(long seq) {
        ObjectNode req = JsonMappers.DEFAULT.createObjectNode();
        req.put("op", "ack");
        req.put("id", "a" + seq);
        req.put("seq", seq);
        try {
            process.writeLine(req.toString());
        } catch (IOException e) {
            log.debug("the sidecar was not told what is recorded: {}", e.getMessage());
        }
    }

    /** 사이드카에 세션의 상태를 묻는다. */
    Status status() {
        JsonNode s = call("status", req -> {
        }, settings.requestTimeout());
        return new Status(s.path("state").asText(), ClaudeWire.text(s, "turnId"));
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (!broken && !letGo) {
            try {
                call("close", req -> {
                }, CLOSE_WAIT, true);
            } catch (RuntimeException e) {
                log.debug("close was not answered: {}", e.getMessage());
            }
        }
        abandon(true);
        releaseLease(LeaseOutcome.DONE);
    }

    /**
     * 통로만 놓는다 — 세션은 사이드카에서 계속 살고 도는 턴도 이어진다. 배포의 비우기처럼 이 agent 가 물러날 때 쓴다. 임대는 세션이
     * 아직 쓰고 있으므로 돌려주지 않는다.
     */
    void detach() {
        letGo = true;
        closed = true;
        abandon(false);
    }

    // 임대는 돌려준다: 물러나는 agent 와 달리 이 프로세스의 장부에 남고, 이어 열 때 같은 계정의 임대를 다시 받는다.
    @Override
    public void letGo() {
        if (closed) {
            return;
        }
        detach();
        releaseLease(LeaseOutcome.DONE);
    }

    /** 읽는 스레드가 처리한 줄 수 — 시험이 "보낸 줄을 다 읽었다"를 기다리는 데 쓴다. */
    long processedLines() {
        return processed.get();
    }

    // ── 요청 ───────────────────────────────────────────────────────────────────────────────────────────────────────────

    private JsonNode call(String op, Consumer<ObjectNode> fill, Duration timeout) {
        return call(op, fill, timeout, false);
    }

    private JsonNode call(String op, Consumer<ObjectNode> fill, Duration timeout, boolean closing) {
        if (((closed || letGo) && !closing) || broken) {
            throw new IllegalStateException(closed && !broken ? "세션이 닫혔다" : "사이드카 통로가 끊겼다");
        }
        String id = "r" + requestIds.incrementAndGet();
        ObjectNode req = JsonMappers.DEFAULT.createObjectNode();
        req.put("op", op);
        req.put("id", id);
        fill.accept(req);
        CompletableFuture<JsonNode> reply = new CompletableFuture<>();
        pending.put(id, reply);
        try {
            process.writeLine(req.toString());
        } catch (IOException e) {
            pending.remove(id);
            broken = true;
            throw new IllegalStateException("사이드카 통로가 끊겼다", e);
        }
        try {
            JsonNode node = reply.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if ("error".equals(node.path("type").asText())) {
                throw new SidecarRefused(node.path("code").asText("error"), node.path("message").asText(""));
            }
            return node;
        } catch (TimeoutException e) {
            pending.remove(id);
            throw new IllegalStateException("사이드카가 " + op + " 에 답하지 않았다", e);
        } catch (InterruptedException e) {
            pending.remove(id);
            Thread.currentThread().interrupt();
            throw new IllegalStateException(op + " 을 기다리다 끊겼다", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("사이드카 통로가 끊겼다", e.getCause());
        }
    }

    // ── 읽기 ───────────────────────────────────────────────────────────────────────────────────────────────────────────

    private void readLoop() {
        try {
            for (String line = process.readLine(); line != null; line = process.readLine()) {
                try {
                    handle(line);
                } catch (RuntimeException e) {
                    log.warn("a sidecar line was not handled: {}", e.toString());
                } finally {
                    processed.incrementAndGet();
                }
            }
        } catch (IOException e) {
            log.debug("the sidecar's output ended: {}", e.getMessage());
        } finally {
            channelEnded();
        }
    }

    private void channelEnded() {
        reading = null;
        // 기다리던 요청을 깨우면 그쪽이 곧 이 프로세스를 거둔다 — 그 전에 본다.
        boolean unasked = !letGo && !closed && !abandoned;
        String running = runningWorkflow;
        IllegalStateException gone = new IllegalStateException("사이드카 통로가 끊겼다");
        pending.values().forEach(f -> f.completeExceptionally(gone));
        pending.clear();
        if (!letGo && !closed) {
            // 사이드카가 끝났다 — 세션은 이어 열어 기록으로 이어진다. 도는 턴은 여기서 끝난다.
            broken = true;
            String workflow = runningWorkflow;
            if (workflow != null) {
                runningWorkflow = null;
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
            log.warn("the claude session process of session {} ended: workflow={} {}", sessionId, running == null ? "none" : running,
                    ProcessEnd.describe(process, EXIT_WAIT));
        }
    }

    private void handle(String line) {
        JsonNode n;
        try {
            n = JsonMappers.DEFAULT.readTree(line);
        } catch (IOException e) {
            publish(new OrchestratorEvent.Notice(workflowId(), "debug", "sidecar line is not JSON"));
            return;
        }
        if (n == null || !n.isObject()) {
            publish(new OrchestratorEvent.Notice(workflowId(), "debug", "sidecar line is not an object"));
            return;
        }
        if (ClaudeWire.isReply(n)) {
            if ("opened".equals(n.path("type").asText())) {
                life = ClaudeWire.text(n, "life");
                sidecarTurn = ClaudeWire.text(n, "turnId");
                backgroundTasks = n.path("backgroundTasks").asInt(0);
                untakenWords = texts(n.path("untaken"));
                if (n.hasNonNull("turnId")) {
                    runningWorkflow = workflowOf(n.get("turnId").asText());
                }
            }
            CompletableFuture<JsonNode> f = pending.remove(n.get("id").asText());
            if (f != null) {
                f.complete(n);
            }
            return;
        }
        String turn = ClaudeWire.text(n, "turnId");
        if (turn != null) {
            sidecarTurn = turn;
        }
        reading = life != null && sidecarTurn != null && n.hasNonNull("seq")
                ? new EventPosition(life, sidecarTurn, n.get("seq").asLong()) : null;
        event(n);
    }

    private static List<String> texts(JsonNode list) {
        List<String> texts = new ArrayList<>();
        list.forEach(text -> texts.add(text.asText()));
        return List.copyOf(texts);
    }

    private void event(JsonNode n) {
        lastHeard = System.nanoTime();
        String type = n.path("type").asText("");
        String workflow = n.hasNonNull("turnId") ? workflowOf(n.get("turnId").asText()) : workflowId();
        switch (type) {
            case "turn.started" -> {
                runningWorkflow = workflow;
                lastAgentText = null;
                publish(new OrchestratorEvent.WorkflowStarted(workflow));
            }
            case "turn.completed" -> completed(n, workflow);
            case "item.started", "item.completed" -> {
                Optional<Entry> entry = ClaudeWire.entry(workflow, n.path("item"));
                if (entry.isEmpty()) {
                    publish(new OrchestratorEvent.Notice(workflow, "debug", "unknown item type: " + n.path("item").path("type").asText("")));
                    return;
                }
                if (type.equals("item.completed") && entry.get() instanceof Entry.AgentMessage m) {
                    lastAgentText = m.text();
                }
                publish(type.equals("item.started") ? new OrchestratorEvent.EntryStarted(workflow, entry.get())
                        : new OrchestratorEvent.EntryCompleted(workflow, entry.get()));
            }
            case "item.delta" -> publish(new OrchestratorEvent.MessageDelta(workflow, n.path("itemId").asText(""),
                    n.path("text").asText("")));
            case "usage" -> publish(new OrchestratorEvent.Usage(workflow, n.path("inputTokens").asInt(),
                    n.path("outputTokens").asInt(), n.path("totalTokens").asInt(), ClaudeWire.models(n)));
            case "notice" -> publish(notice(n, workflow));
            case "background" -> backgroundTasks = n.path("tasks").asInt(0);
            case "untaken" -> {
                untakenWords = texts(n.path("texts"));
                publish(new OrchestratorEvent.UntakenChanged(workflow));
            }
            case "refused" -> log.info("Claude Code wanted an approval in session {} and was refused: tool={} reason={}",
                    orchestratorSessionId, n.path("tool").asText(""), n.path("reason").asText(""));
            case "gap" -> log.warn("the claude sidecar of session {} no longer had events {} to {}", sessionId,
                    n.path("from").asLong(), n.path("to").asLong());
            case "active" -> {
                // 때만 센다.
            }
            case "detached" -> {
                // 다른 agent 가 이 세션에 붙었다 — 턴은 그쪽이 이어 받는다.
                letGo = true;
                publish(new OrchestratorEvent.Notice(workflow, "warn", "another agent took over the session"));
                // 여기서 도는 턴으로 남으면 다음 말이 끝난 통로로 간다. letGo 뒤에 지운다: 도는 턴이 없다고 본 쪽은 gone 도 본다.
                runningWorkflow = null;
            }
            case "error" -> publish(new OrchestratorEvent.Notice(workflow, "warn",
                    n.path("code").asText("error") + ": " + n.path("message").asText("")));
            // 알 수 없는 사건은 버리지 않는다.
            default -> publish(new OrchestratorEvent.Notice(workflow, "debug", "unknown wire event: " + type));
        }
    }

    // 옛 사이드카는 code 없이 글만 준다.
    private static OrchestratorEvent.Notice notice(JsonNode n, String workflow) {
        return switch (n.path("code").asText("")) {
            case "untaken" -> OrchestratorEvent.Notice.warn(workflow, "notice.untaken", "count", n.path("count").asInt());
            case "background_ended" -> OrchestratorEvent.Notice.warn(workflow, "notice.backgroundEnded");
            default -> new OrchestratorEvent.Notice(workflow, n.path("level").asText("debug"), n.path("text").asText(""));
        };
    }

    private void completed(JsonNode n, String workflow) {
        WorkflowStatus status = switch (n.path("status").asText("")) {
            case "interrupted" -> WorkflowStatus.INTERRUPTED;
            case "failed" -> WorkflowStatus.FAILED;
            default -> WorkflowStatus.COMPLETED;
        };
        String error = ClaudeWire.text(n, "error");
        Integer apiStatus = n.hasNonNull("apiErrorStatus") ? n.get("apiErrorStatus").asInt() : null;
        // 장애는 예외가 아니라 응답 글로 온다 — 실패한 턴은 그 글을, 정상으로 끝난 턴은 마지막 말이 한 줄 안내일 때만 본다.
        String said = status == WorkflowStatus.FAILED ? error
                : status == WorkflowStatus.COMPLETED && isOneLine(lastAgentText) ? lastAgentText : null;
        if (said != null || apiStatus != null) {
            limitJudge.judge(said, apiStatus).ifPresent(j -> {
                // 이 줄에는 턴의 끝이 더 있다 — 자리는 그것이 싣는다.
                publish(new OrchestratorEvent.Limit(workflow, j.kind(), j.resetAt(), j.retryable()), null);
                if (!j.retryable()) {
                    releaseLease(LeaseOutcome.LIMITED);
                }
            });
        }
        runningWorkflow = null;
        String reason = status != WorkflowStatus.FAILED ? null
                : apiStatus != null ? OrchestratorEvent.WorkflowCompleted.PROVIDER : ClaudeWire.text(n, "reason");
        publish(new OrchestratorEvent.WorkflowCompleted(workflow, status, error, reason));
    }

    private static boolean isOneLine(String text) {
        return text != null && !text.isBlank() && text.length() <= OUTAGE_LINE_MAX && text.indexOf('\n') < 0;
    }

    private String workflowOf(String turn) {
        return turn.isEmpty() ? "" : workflowOfTurn.computeIfAbsent(turn, t -> UUID.randomUUID().toString());
    }

    private String workflowId() {
        String t = runningWorkflow;
        return t == null ? "" : t;
    }

    private void publish(OrchestratorEvent event) {
        publish(event, reading);
    }

    private void publish(OrchestratorEvent event, EventPosition position) {
        synchronized (streamLock) {
            if (!subscribed) {
                early.add(new Early(event, position));
                return;
            }
            submit(event, position);
        }
    }

    // 구독자는 submit 안에서 이 스레드로 받는다.
    private void submit(OrchestratorEvent event, EventPosition position) {
        delivering = position;
        try {
            publisher.submit(event);
        } catch (IllegalStateException e) {
            // 이미 닫혔다.
        } finally {
            delivering = null;
        }
    }

    // ── 끝내기 ─────────────────────────────────────────────────────────────────────────────────────────────────────────

    /**
     * 통로를 닫는다. 세션이 사이드카에서 끝나는 것은 `close` 요청의 일이고, 여기서는 통로의 프로세스를 끝내고 읽기가 끝나기를 잠깐
     * 기다린다.
     *
     * @param graceful 프로세스가 스스로 끝나기를 먼저 기다린다 — `close` 를 보낸 뒤
     */
    private void abandon(boolean graceful) {
        abandoned = true;
        try {
            if (!graceful || !process.waitForExit(CLOSE_WAIT)) {
                process.destroy();
            }
            if (Thread.currentThread() != reader) {
                reader.join(CLOSE_WAIT.toMillis());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroy();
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
