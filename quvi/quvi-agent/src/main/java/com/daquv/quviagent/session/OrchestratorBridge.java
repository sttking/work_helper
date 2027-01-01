package com.daquv.quviagent.session;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Flow;
import java.util.concurrent.SubmissionPublisher;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.AttachedNote;
import com.daquv.quviagent.adapter.BackgroundTask;
import com.daquv.quviagent.adapter.EventPosition;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.StopCause;
import com.daquv.quviagent.adapter.TurnNotStarted;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.BuiltinTools;
import com.daquv.quviagent.relay.GateWorkflow;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.relay.WorkflowBinding;
import com.daquv.quviagent.relay.WorkflowGrant;
import com.daquv.quviagent.runtime.loop.RecentWords;
import com.daquv.quviagent.runtime.loop.TurnFailures;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.loop.WorkflowRecorder;
import com.daquv.quviagent.runtime.tool.SearchWebTool;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.sandbox.NotBrought;
import com.daquv.quviagent.store.AnswerBubbles;
import com.daquv.quviagent.store.NoReplyMark;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;
import com.daquv.quviagent.workspace.Workspace;
import com.daquv.quviagent.workspace.WorkspaceExtracts;

import lombok.extern.slf4j.Slf4j;

/**
 * Claude·Codex 의 세션을 화면의 세션으로 만든다 — 어댑터가 내는 이벤트는 대화 기록(항목 로그와 스트림)을 거쳐 나가고, 턴마다 릴레이의
 * 일회용 토큰이 서서 오케스트레이터가 도구를 사람의 권한으로 만난다. 자체 루프는 이 일을 스스로 하므로(자기 저장소와 게이트를 쥔다) 이 객체를
 * 거치지 않는다.
 *
 * <p>계약: 이벤트는 {@link WorkflowLog} 가 DB 에 쓴 다음에야 구독자에게 간다. 턴의 토큰은 턴을 시작하는 말에 만들고 그 턴이 끝나면
 * 재운다 — 턴 사이에는 도구를 만나는 길이 없다. 오케스트레이터가 스스로 연 턴(백그라운드 작업이 끝났거나, 보탠 말을 앞 턴이 다 읽지 못하고
 * 끝났다)은 새 토큰을 받을 자리가 없어 그 토큰이 다시 묶인다. 다음 말의 토큰이 서거나 말이 거절되면 거둔다. 백그라운드 작업이 도는 동안의 말은
 * 앞 토큰이 그대로 이어 받고, 새로 만든 토큰은 그 턴이 끝날 때 거둔다. 쓰기 확인 같은 릴레이의 이벤트는 그 턴의 같은 기록으로 나간다.
 */
@Slf4j
final class OrchestratorBridge implements OrchestratorSession {

    private final OrchestratorSession inner;
    private final SessionStore store;
    private final String sessionId;
    private final String owner;
    private final Relay relay;
    private final Function<String, ToolGate> gates;
    private final Supplier<List<NotBrought>> syncFiles;
    private final Runnable prepareFiles;
    private final TurnFiles files;
    private final BuiltinsFactory builtins;
    private final SubmissionPublisher<OrchestratorEvent> out = new SubmissionPublisher<>(Runnable::run, 1024);
    private final Object lock = new Object();
    private static final long LEFT_OVER_STOP_WAIT_MS = 10_000;
    // 오케스트레이터는 말을 받은 답 바로 뒤에 턴의 시작을 보낸다 — 이만큼 기다려도 오지 않으면 기록을 확인하지 못한 채 보낸 것으로 답한다.
    private static final long START_RECORDED_WAIT_MS = 3_000;
    private static final int LEFT_BEHIND_TOLD = 10;
    private static final int UNDRAWN_TOLD = 20;
    private static final Duration SILENT_STOP_WAIT = Duration.ofSeconds(10);
    // 세션을 열 때 이미 돌고 있던 턴 — 앞 프로세스의 것이라 그 기록은 끊긴 것으로 닫혔고 토큰도 사라졌다. 여기서 하는 일은 대화에 남지 않는다.
    private volatile String leftOver;
    // 첫 구독자가 붙기 전에 온 이벤트 — 열린 직후의 이벤트를 놓치지 않게 첫 구독자에게 준다.
    private final List<OrchestratorEvent> early = new ArrayList<>();
    private boolean subscribed;
    private boolean closed;

    private WorkflowLog turnLog;
    private String initiator;
    private WorkflowControl control;
    // 오케스트레이터가 붙어 있을 수 있는 토큰들, 오래된 것부터 — 도는 턴에 묶여 있고 턴 사이에는 쉰다.
    private final List<String> grants = new ArrayList<>();
    // 토큰의 이름 → 오케스트레이터에 건넨 값. lock 이 지킨다.
    private final Map<String, String> handed = new HashMap<>();
    // 오케스트레이터가 앞 토큰에 그대로 서서 쓰지 않는 토큰들. lock 이 지킨다.
    private final Set<String> unused = new HashSet<>();
    // 마지막으로 돈 턴의 사람 — 오케스트레이터가 이어서 스스로 연 턴은 이 사람의 일이다.
    private String lastInitiator;
    // 연 말은 왔고 아직 서지 않은 턴의 토큰과 사람. 앞 턴의 끝은 파일을 가져온 뒤에야 기록되므로 그 사이에 다음 말이 올 수 있다 — 앞 턴의 끝이
    // 다음 턴의 것을 거두지 않게 따로 둔다.
    private final Map<String, TurnWorkflow> nextGrants = new LinkedHashMap<>();
    private String nextInitiator;
    // opening 이 지킨다.
    private int grantSeq;
    // 토큰은 이 이름으로 거둔다 — 같은 대화를 다른 인스턴스나 다음 세션이 열어도 그쪽 토큰의 이름과 겹치지 않게 연 때마다 다르다.
    private final String opened = UUID.randomUUID().toString().substring(0, 8);
    private final Object opening = new Object();
    private volatile String currentWorkflowId;
    private final Set<String> ran = ConcurrentHashMap.newKeySet();
    // 도는 턴이 섰을 때의 작업 공간. 이벤트를 받는 스레드만 바꾼다.
    private volatile List<Workspace.Entry> filesBefore = List.of();
    // 앞 턴의 끝에 나오지 못한 파일 — 그대로 있는 동안 같은 말을 되풀이하지 않는다. 턴의 끝을 다루는 스레드만 바꾼다.
    private Set<NotBrought> leftBehind = Set.of();
    // 모델은 답을 마친 뒤에야 나오지 못한 것이 정해진다 — 다음 말 앞에 싣는다. lock 이 지킨다.
    private String leftBehindDue = "";
    // 이 오케스트레이터에 없는 지금까지의 대화 — 첫 턴의 말 앞에 싣는다. null 이면 자기 기록으로 이어진다.
    private final String handover;
    // 오케스트레이터가 그 말에 무엇이든 답할 때까지 참이다: 받기 전에 끊긴 턴은 기록에 남지 않을 수 있어 다음 말에 다시 싣는다. lock 이 지킨다.
    private boolean handoverDue;
    // 이어 갈 기록을 잃어 새로 시작했고 사람에게 아직 알리지 않았다. lock 이 지킨다.
    private boolean startedOverDue;
    // 턴을 연 말 앞에 실어 보낸 것들, 보낸 차례대로 — 되돌아온 말에서 걷어 낸다. lock 이 지킨다.
    private final List<String> preambles = new ArrayList<>();
    // preambles 가운데 도는 턴에 보탠 말의 화면뿐인 것.
    private final Set<String> screens = new HashSet<>();
    private final FollowUps followUps;
    private final String orchestrator;
    // 도는 턴의 마지막 질문과 답 — 끝난 뒤 이어 물을 질문을 짓는 데 쓴다. lock 이 지킨다.
    private UserInput nextInput;
    private UserInput opener;
    private final RecentWords recentWords = new RecentWords();
    private String asked;
    private String answered;
    private boolean waitsOnPerson;
    // 이 턴이 답을 기다리지 않고 물은 질문이 있다 — 이어 물을 질문이 그 카드와 나란히 서지 않게 한다.
    private boolean askedLater;
    // 도는 턴의 사람이 붙은 서버에 동의하지 않았다는 안내. lock 이 지킨다.
    private String consentNotice;
    // 도는 턴의 웹 검색이 기다리는 계정 연결의 안내와, 두 안내 가운데 하나를 이미 답으로 냈는가. lock 이 지킨다.
    private String accountLink;
    private boolean linkAnswered;
    private String endedWorkflowId;
    // 지금까지 본 턴의 시작의 수와, 마지막으로 본 시작이 기록에 섰는가. lock 이 지킨다.
    private long starts;
    private String startedId;
    private boolean startStored;
    // 도는 턴에서 사람의 답·승인을 기다리는 것들 — 하나라도 있으면 침묵을 재지 않는다. lock 이 지킨다.
    private final Set<String> waitingOnPerson = new HashSet<>();
    // 이 다리를 지난 마지막 이벤트의 때 — 릴레이의 것은 오케스트레이터에게서 오지 않는다. lock 이 지킨다.
    private long lastEvent = System.nanoTime();
    // 말이 없어 멈추는 턴과 그 까닭. lock 이 지킨다.
    private String silentWorkflowId;
    private String silentFor;
    // 멈추라는 말에도 끝나지 않은 턴을 끊었다 — 뒤에 오는 이벤트는 버리고, 이 세션은 더 쓰지 않는다.
    private volatile boolean cut;
    private final Object closing = new Object();

    /** 끝난 턴 뒤에 이어 물을 질문을 짓는 일 — 이벤트를 읽는 스레드가 아닌 곳에서 돌고, 지었으면 {@code then} 을 부른다. */
    @FunctionalInterface
    interface FollowUps {

        void ask(String asked, String answer, List<String> styleSamples, String language, String workflowId,
                 WorkflowRecorder recorder, Consumer<List<String>> then);

        FollowUps NONE = (asked, answer, styleSamples, language, workflowId, recorder, then) -> { };
    }

    /** 작업 공간의 파일 목록. 던지지 않는다. */
    @FunctionalInterface
    interface TurnFiles {

        List<Workspace.Entry> now();

        /** 턴이 시작할 때 한 번 부른다 — 그때부터 고치는 파일은 앞 판이 남는다. */
        default List<Workspace.Entry> atStart() {
            return now();
        }

        /** 도는 턴에 첨부가 합류하기 전에 부른다 — 턴이 선 뒤에 올린 파일을 오케스트레이터의 컨테이너에 넣는다. */
        default void placeUploads() {
        }

        /**
         * 올린 문서의 글을 뽑는다 — 파일을 컨테이너에 넣기 전에 부른다.
         *
         * @return 글을 뽑지 못했고 아직 알리지 않은 파일. {@link #undrawnTold} 를 부를 때까지 다시 싣는다
         */
        default List<WorkspaceExtracts.Unreadable> drawUploads() {
            return List.of();
        }

        default void undrawnTold(List<WorkspaceExtracts.Unreadable> told) {
        }
    }

    /**
     * 그 턴의 사람과 게이트로 quring 에만 있는 도구를 짓는다 — {@code control} 은 턴이 서면 그 턴의 문이고, {@code appScreen} 은
     * {@link UserInput#appScreen} 이다.
     */
    @FunctionalInterface
    interface BuiltinsFactory {

        BuiltinTools forTurn(String person, ToolGate gate, Supplier<WorkflowControl> control, boolean appScreen);

        BuiltinsFactory NONE = (person, gate, control, appScreen) -> BuiltinTools.NONE;
    }

    /**
     * @param prepareFiles 새 턴이 서기 전에 작업 공간의 새 파일을 오케스트레이터의 컨테이너에 넣는다. 던지지 않는다
     * @param handover 이 오케스트레이터의 기록에 없는 지금까지의 대화({@link ConversationHandover}). 새 기록인데 앞선 대화가 없으면 빈 글, 자기 기록으로
     *                 이어지면 null
     * @param syncFiles 오케스트레이터가 컨테이너에 쓴 것을 agent 쪽으로 가져온다 — 턴이 끝났다고 화면이 알기 전에 부른다. 나오지 못한 파일을 돌려준다. 던지지
     *                  않는다
     * @param orchestrator 오케스트레이터의 계약 이름({@code claude|codex}) — 실패한 턴의 기록에 적는다
     * @param files 작업 공간의 지금 파일 — 턴 전후를 견줘 그 턴의 결과 파일을 기록에 남긴다. 작업 공간이 없으면 빈 목록. 던지지 않는다
     */
    OrchestratorBridge(OrchestratorSession inner, SessionStore store, String sessionId, String owner, Relay relay,
                       Function<String, ToolGate> gates, Runnable prepareFiles, Supplier<List<NotBrought>> syncFiles,
                       TurnFiles files, BuiltinsFactory builtins, String handover, FollowUps followUps,
                       String orchestrator) {
        this.orchestrator = orchestrator;
        this.handover = handover;
        this.handoverDue = handover != null;
        this.startedOverDue = inner.recordMissing() && handover != null && !handover.isEmpty();
        this.followUps = followUps;
        this.prepareFiles = prepareFiles;
        this.syncFiles = syncFiles;
        this.files = files;
        this.builtins = builtins;
        this.inner = inner;
        this.store = store;
        this.sessionId = sessionId;
        this.owner = owner;
        this.relay = relay;
        this.gates = gates;
        this.leftOver = inner.runningWorkflowId().orElse(null);
        inner.events().subscribe(new Flow.Subscriber<OrchestratorEvent>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(OrchestratorEvent event) {
                if (cut) {
                    return;
                }
                EventPosition position = inner.position().orElse(null);
                if (event instanceof OrchestratorEvent.WorkflowCompleted) {
                    // 화면이 턴이 끝났다고 알 때 그 턴이 만든 파일이 작업 공간에 있게 한다 — 기록의 잠금 밖에서(도커를 부른다).
                    bringFiles(event.workflowId(), OrchestratorBridge.this::record);
                }
                guarded("이벤트 기록", () -> record(event, position));
                if (event instanceof OrchestratorEvent.WorkflowStarted started) {
                    startSeen(started.workflowId());
                    // 앞 턴의 파일은 앞 턴의 끝에서 이미 들어왔다 — 말을 받을 때 재면 아직 들어오는 중일 수 있다.
                    guarded("파일 목록 읽기", () -> filesBefore = files.atStart());
                }
            }

            @Override
            public void onError(Throwable error) {
                log.warn("[session] {} 의 오케스트레이터 이벤트가 끊겼다: {}", sessionId, error.toString());
            }

            @Override
            public void onComplete() {
                synchronized (lock) {
                    out.close();
                }
            }
        });
    }

    // 여기서 하나라도 던지면 구독이 끊겨, 그 뒤의 모든 턴이 기록 없이 돈다. 프로세스 한도가 차면 스레드를 만들지 못하는 것이 Error 로
    // 온다 — 그래서 Error 도 잡는다.
    private void guarded(String what, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException | Error e) {
            log.error("[session] {} 의 이벤트를 다루지 못했다({})", sessionId, what, e);
        }
    }

    // 턴의 시작을 다룬 뒤에 부른다 — 기록이 섰는지를 그 턴을 연 say 에 알린다.
    private void startSeen(String workflowId) {
        synchronized (lock) {
            startedId = workflowId;
            startStored = turnLog != null && workflowId.equals(currentWorkflowId) && !turnLog.failed();
            starts++;
            lock.notifyAll();
        }
    }

    // 턴이 시작되면 기록을 열고, 이벤트는 그 기록을 거쳐 나간다. 턴 밖의 이벤트는 기록 없이 나간다.
    private void record(OrchestratorEvent raw) {
        record(raw, null);
    }

    private void record(OrchestratorEvent raw, EventPosition position) {
        OrchestratorEvent event = asSaid(raw);
        synchronized (lock) {
            if (!cut) {
                write(event, position);
            }
        }
    }

    // 번호로 읽지 않는 턴은 자리 없는 쓰기 그대로다.
    private void emit(OrchestratorEvent event, EventPosition position) {
        if (position == null) {
            turnLog.emit(event);
        } else {
            turnLog.emit(event, position);
        }
    }

    private void write(OrchestratorEvent event) {
        write(event, null);
    }

    private void write(OrchestratorEvent event, EventPosition position) {
        synchronized (lock) {
            lastEvent = System.nanoTime();
            if (event instanceof OrchestratorEvent.WorkflowStarted started) {
                String who = nextInitiator != null ? nextInitiator
                        : inner.runningInitiator().orElse(lastInitiator != null ? lastInitiator : owner);
                initiator = who;
                lastInitiator = who;
                nextInitiator = null;
                if (started.workflowId().equals(leftOver)) {
                    // 시작을 여기서 받은 턴은 기록이 있다.
                    leftOver = null;
                }
                consentNotice = null;
                nextGrants.values().forEach(turn -> {
                    turn.started = started.workflowId();
                    if (turn.consentBeforeStart != null) {
                        consentNotice = turn.consentBeforeStart;
                    }
                });
                // 앞 토큰에 그대로 선 채 말을 받은 턴은 그 말의 게이트와 도구로 묶는다.
                Function<String, WorkflowBinding> kept = nextGrants.values().stream().map(turn -> turn.onKept)
                        .filter(Objects::nonNull).findFirst().orElse(null);
                grants.forEach(key -> relay.resumeWorkflow(key, () -> kept != null ? kept.apply(key)
                        : bindingOf(key, who, started.workflowId())));
                grants.addAll(nextGrants.keySet());
                nextGrants.clear();
                currentWorkflowId = started.workflowId();
                ran.add(started.workflowId());
                waitingOnPerson.clear();
                control = null;
                turnLog = store.beginWorkflow(sessionId, started.workflowId(), who, this::publish);
                // 오케스트레이터가 스스로 연 턴에는 사람의 말이 없다.
                opener = nextInput;
                nextInput = null;
                asked = null;
                answered = null;
                waitsOnPerson = false;
                askedLater = false;
                accountLink = null;
                linkAnswered = false;
                emit(event, position);
                if (opener != null) {
                    if (startedOverDue) {
                        startedOverDue = false;
                        turnLog.emit(new OrchestratorEvent.EntryCompleted(started.workflowId(), TurnFailures.startedOver()));
                    }
                    for (Entry.Failure notice : opener.notices()) {
                        turnLog.emit(new OrchestratorEvent.EntryCompleted(started.workflowId(), notice));
                    }
                }
                return;
            }
            if (turnLog == null) {
                publish(event);
                return;
            }
            if (isAgentsWords(event)) {
                answerWithConsent();
            }
            if (linkAnswered && isAgentsWords(event)) {
                return;
            }
            noteWaiting(event);
            event = asLinkAnswered(asSilent(event));
            if (event instanceof OrchestratorEvent.WorkflowCompleted end && end.status() == WorkflowStatus.FAILED) {
                // 턴의 끝에 실은 글은 저장되지 않는다 — 이유는 기록의 한 줄로 남긴다.
                turnLog.emit(new OrchestratorEvent.EntryCompleted(end.workflowId(),
                        TurnFailures.orchestrator(orchestrator, end.failureReason(), end.error())));
            }
            // 이 이벤트에 딸린 것들은 위에서 자리 없이 썼다 — 자리는 이벤트 자신이 써질 때 선다.
            emit(event, position);
            if (position != null) {
                turnLog.recorded().ifPresent(inner::recorded);
            }
            follow(event);
            answerWithLink(event);
            if (asked != null) {
                answerWithConsent();
            }
            if (event instanceof OrchestratorEvent.WorkflowCompleted completed) {
                if (completed.status() == WorkflowStatus.FAILED) {
                    noteFailure(completed);
                }
                WorkflowLog ended = turnLog;
                UserInput by = opener;
                String person = initiator;
                endTurn();
                endedWorkflowId = completed.workflowId();
                if (completed.status() == WorkflowStatus.COMPLETED && by != null && by.followUps() && !waitsOnPerson
                        && !askedLater && asked != null && answered != null) {
                    followUps.ask(asked, answered, recentWords.styleSamplesOf(person), by.language(), completed.workflowId(),
                            ended, questions -> showFollowUps(ended, completed.workflowId(), questions));
                }
            }
        }
    }

    // 안내를 도구 결과로만 두면 모델이 무시하고 찾은 것 없이 답한다 — 검색 호출이 기록에 선 다음 안내를 답으로 내고 턴을 멈춘다.
    private void answerWithLink(OrchestratorEvent event) {
        if (accountLink == null || linkAnswered || !(event instanceof OrchestratorEvent.EntryCompleted done)
                || !(done.entry() instanceof Entry.ToolCall call) || call.parentId() != null
                || !SearchWebTool.NAME.equals(call.name())) {
            return;
        }
        endWith(accountLink);
    }

    // 동의한 서버가 하나도 없는 턴은 안내가 답이다. 오케스트레이터가 말을 받기도 전에 멈출 수 있어, 답하지 못한 말은 다음 말 앞에 싣는다.
    private void answerWithConsent() {
        if (consentNotice == null || linkAnswered) {
            return;
        }
        if (asked != null) {
            leftBehindDue = "[Your last turn ended before you answered: the person had to connect an MCP server first, and was "
                    + "given the link. They had said:\n" + asked + "]\n\n";
        }
        answered = null;
        endWith(consentNotice);
    }

    private void endWith(String notice) {
        linkAnswered = true;
        String workflowId = currentWorkflowId;
        turnLog.emit(new OrchestratorEvent.EntryCompleted(workflowId, new Entry.AgentMessage("msg-" + UUID.randomUUID(), notice)));
        // 멈추라는 요청의 답은 지금 이 이벤트를 다루는 스레드가 읽는다 — 여기서 기다리면 서로를 기다린다.
        daemon("account-link-stop", () -> guarded("계정 연결을 기다리는 턴 멈추기", () -> {
            synchronized (lock) {
                if (closed || !workflowId.equals(currentWorkflowId)) {
                    return;
                }
            }
            interrupt();
        }));
    }

    private static boolean isAgentsWords(OrchestratorEvent event) {
        return event instanceof OrchestratorEvent.MessageDelta
                || event instanceof OrchestratorEvent.EntryStarted begun && begun.entry() instanceof Entry.AgentMessage
                || event instanceof OrchestratorEvent.EntryCompleted done && done.entry() instanceof Entry.AgentMessage;
    }

    // 안내를 답으로 낸 턴은 답을 마친 것이다 — 멈춘 것은 오케스트레이터뿐이다.
    private OrchestratorEvent asLinkAnswered(OrchestratorEvent event) {
        return linkAnswered && event instanceof OrchestratorEvent.WorkflowCompleted end
                && end.status() == WorkflowStatus.INTERRUPTED
                ? new OrchestratorEvent.WorkflowCompleted(end.workflowId(), WorkflowStatus.COMPLETED, null) : event;
    }

    private void noteWaiting(OrchestratorEvent event) {
        if (event instanceof OrchestratorEvent.EntryStarted begun && (begun.entry() instanceof Entry.Confirmation
                || begun.entry() instanceof Entry.Question question && !question.async())) {
            waitingOnPerson.add(begun.entry().id());
        } else if (event instanceof OrchestratorEvent.EntryCompleted done) {
            waitingOnPerson.remove(done.entry().id());
        }
    }

    // 말이 없어 멈춘 턴은 사람이 멈춘 턴과 같은 끝을 알린다 — 까닭을 실어 가른다. 그 사이 제 답을 마친 턴은 그대로 둔다.
    private OrchestratorEvent asSilent(OrchestratorEvent event) {
        return event instanceof OrchestratorEvent.WorkflowCompleted end && end.workflowId().equals(silentWorkflowId)
                && end.status() != WorkflowStatus.COMPLETED
                ? new OrchestratorEvent.WorkflowCompleted(end.workflowId(), WorkflowStatus.FAILED, silentFor,
                        OrchestratorEvent.WorkflowCompleted.SILENCE) : event;
    }

    /**
     * 도는 턴이 {@code timeout} 넘게 아무 말이 없으면 멈춘 것으로 보고 끝낸다 — 멈추라고 하고, 10초 안에 끝나지 않으면 끊는다. 사람의 답·승인을
     * 기다리는 동안은 세지 않는다. 끝나기를 기다리지 않고 돌아온다.
     */
    void stopIfSilent(Duration timeout) {
        stopIfSilent(timeout, SILENT_STOP_WAIT);
    }

    void stopIfSilent(Duration timeout, Duration stopWait) {
        OptionalLong heard = inner.lastHeardNanos();
        if (heard.isEmpty()) {
            return;
        }
        synchronized (lock) {
            long now = System.nanoTime();
            if (closed || turnLog == null || currentWorkflowId.equals(silentWorkflowId) || !waitingOnPerson.isEmpty()
                    || now - heard.getAsLong() < timeout.toNanos() || now - lastEvent < timeout.toNanos()) {
                return;
            }
            String workflowId = currentWorkflowId;
            daemon("silent-turn-stop", () -> stopSilent(workflowId, stopWait));
            silentWorkflowId = workflowId;
            silentFor = "no event for " + timeout.toMinutes() + " minutes";
            log.warn("[session] {} 의 턴 {} 이 {}분 넘게 말이 없어 멈춘다", sessionId, workflowId, timeout.toMinutes());
        }
    }

    private static void daemon(String name, Runnable work) {
        Thread thread = new Thread(work, name);
        thread.setDaemon(true);
        thread.start();
    }

    private void stopSilent(String workflowId, Duration stopWait) {
        long deadline = System.nanoTime() + stopWait.toNanos();
        // 멈춘 오케스트레이터는 이 요청에도 답하지 않을 수 있다 — 기다림은 따로 잰다.
        guarded("말 없는 턴 멈추기", () -> daemon("silent-turn-interrupt", () -> guarded("말 없는 턴 멈추기", this::interrupt)));
        List<String> untaken;
        synchronized (lock) {
            while (!closed && workflowId.equals(currentWorkflowId)) {
                long left = (deadline - System.nanoTime()) / 1_000_000L;
                if (left <= 0) {
                    break;
                }
                try {
                    lock.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            if (closed || !workflowId.equals(currentWorkflowId)) {
                return;
            }
            untaken = inner.untakenWords();
            cut = true;
        }
        log.warn("[session] {} 의 턴 {} 이 멈추라는 말에도 끝나지 않아 끊는다", sessionId, workflowId);
        bringFiles(workflowId, this::write);
        guarded("이벤트 기록", () -> keepUntaken(workflowId, untaken));
        guarded("이벤트 기록", () -> write(new OrchestratorEvent.WorkflowCompleted(workflowId, WorkflowStatus.INTERRUPTED, null)));
        guarded("끊은 세션 닫기", () -> endInner(inner::close));
    }

    // 끊은 세션이 쥔 말은 함께 사라진다 — 대화에 남기고 사람에게 알린다.
    private void keepUntaken(String workflowId, List<String> untaken) {
        if (untaken.isEmpty()) {
            return;
        }
        for (int i = 0; i < untaken.size(); i++) {
            write(new OrchestratorEvent.EntryCompleted(workflowId,
                    asTyped(new Entry.UserMessage("untaken-" + workflowId + "-" + (i + 1), untaken.get(i), true))));
        }
        write(OrchestratorEvent.Notice.warn(workflowId, "notice.untaken", "count", untaken.size()));
    }

    @Override
    public boolean gone() {
        return cut || inner.gone();
    }

    // 닫는 중에 또 부르면 끝날 때까지 기다린다 — 앞 프로세스가 기록을 쥔 채로는 같은 대화를 다시 열지 못한다.
    private void endInner(Runnable how) {
        synchronized (closing) {
            how.run();
        }
    }

    // 턴 줄이 끝난 뒤에 쓴다 — 못 써도 턴은 이미 끝났다.
    private void noteFailure(OrchestratorEvent.WorkflowCompleted end) {
        String kind = OrchestratorEvent.WorkflowCompleted.PROVIDER.equals(end.failureReason()) ? "llm" : "crash";
        String cause = (end.failureReason() == null ? "" : end.failureReason() + ": ") + end.error();
        log.warn(TurnFailures.logLine(end.workflowId(), sessionId, initiator, kind, orchestrator + ": " + cause));
        try {
            store.noteFailure(end.workflowId(), kind);
        } catch (RuntimeException e) {
            log.warn("the failure kind of workflow {} could not be recorded: {}", end.workflowId(), e.toString());
        }
    }

    private void bringFiles(String workflowId, Consumer<OrchestratorEvent> to) {
        guarded("파일 가져오기", () -> tellLeftBehind(workflowId, syncFiles.get(), to));
        guarded("결과 파일 기록", () -> recordMadeFiles(workflowId, to));
    }

    private void tellLeftBehind(String workflowId, List<NotBrought> now, Consumer<OrchestratorEvent> to) {
        Set<NotBrought> before = leftBehind;
        leftBehind = new LinkedHashSet<>(now);
        if (now.stream().anyMatch(file -> file.reason() == NotBrought.Reason.UNAVAILABLE)) {
            // 이번에는 보지 못했을 뿐이다 — 이미 알린 파일을 다음에 새것으로 알리지 않는다.
            leftBehind.addAll(before);
        }
        List<NotBrought> fresh = leftBehind.stream().filter(file -> !before.contains(file)).toList();
        synchronized (lock) {
            if (fresh.isEmpty() || !owner.equals(initiator)) {
                return;
            }
            leftBehindDue = "[Files you left under outputs/ did not reach the person as you wrote them at the end of your last turn, and "
                    + "the person was told so:\n" + fresh.stream().limit(LEFT_BEHIND_TOLD).map(NotBrought::note).collect(Collectors.joining("\n"))
                    + (fresh.size() > LEFT_BEHIND_TOLD ? "\nand " + (fresh.size() - LEFT_BEHIND_TOLD) + " more" : "") + "]\n\n";
        }
        TurnFailures.notBrought(fresh).forEach(line -> to.accept(new OrchestratorEvent.EntryCompleted(workflowId, line)));
    }

    // 결과 파일은 작업 공간을 연 사람의 턴에만 남긴다(SBX-I8). 중지·실패한 턴이 쓴 것도 남는다 — 자체 루프와 같다.
    private void recordMadeFiles(String workflowId, Consumer<OrchestratorEvent> to) {
        String who;
        synchronized (lock) {
            who = initiator;
        }
        if (!owner.equals(who)) {
            return;
        }
        for (Workspace.Entry made : Workspace.resultsSince(filesBefore, files.now())) {
            to.accept(new OrchestratorEvent.EntryCompleted(workflowId,
                    new Entry.File("file-" + UUID.randomUUID(), made.name(), made.sizeBytes())));
        }
    }

    // 사람의 말 앞에 실은 것(지금까지의 대화, 이 턴에만 맞는 것)과 끝에 실은 첨부의 이름은 오케스트레이터가 그대로 되돌려 준다 — 대화에는 사람이 한 말만 남긴다.
    private OrchestratorEvent asSaid(OrchestratorEvent event) {
        if (event instanceof OrchestratorEvent.EntryCompleted done && done.entry() instanceof Entry.UserMessage m) {
            return new OrchestratorEvent.EntryCompleted(done.workflowId(), asTyped(m));
        }
        if (event instanceof OrchestratorEvent.EntryStarted begun && begun.entry() instanceof Entry.UserMessage m) {
            return new OrchestratorEvent.EntryStarted(begun.workflowId(), asTyped(m));
        }
        return event;
    }

    private Entry.UserMessage asTyped(Entry.UserMessage m) {
        if (m.text() == null) {
            return m;
        }
        AttachedNote.Words words = AttachedNote.read(m.text());
        String text = words.text();
        if (handover != null && text.startsWith(handover)) {
            text = text.substring(handover.length());
        }
        synchronized (lock) {
            for (int i = 0; i < preambles.size(); i++) {
                if (text.startsWith(preambles.get(i))) {
                    text = text.substring(preambles.get(i).length());
                    // 같은 말이 시작과 끝으로 두 번 온다 — 찾은 것은 남기고 그보다 먼저 보낸 것만 버린다.
                    preambles.subList(0, i).clear();
                    break;
                }
            }
        }
        return text.equals(m.text()) ? m : new Entry.UserMessage(m.id(), text, m.joined(), m.authorId(),
                words.attachments().isEmpty() ? m.attachments() : attached(words.attachments(), m.joined()));
    }

    // 크기는 작업 공간을 연 사람의 턴에만 안다(SBX-I8). 합류한 말의 파일은 턴이 선 뒤에 올랐을 수 있어 지금 것을 본다.
    private List<Entry.Attached> attached(List<String> names, boolean joined) {
        String who;
        synchronized (lock) {
            who = initiator;
        }
        List<Workspace.Entry> seen = !owner.equals(who) ? List.of() : joined ? files.now() : filesBefore;
        return names.stream().map(name -> new Entry.Attached(name, seen.stream()
                .filter(file -> file.name().equals(name)).map(file -> (Long) file.sizeBytes()).findFirst().orElse(null)))
                .toList();
    }

    // 보내는 사이 오케스트레이터가 스스로 연 턴에 합류한 말은 앞에 실은 것을 단 채 기다린다.
    private String typed(String text) {
        String said = handover != null && text.startsWith(handover) ? text.substring(handover.length()) : text;
        synchronized (lock) {
            return preambles.stream().filter(said::startsWith).findFirst().map(p -> said.substring(p.length())).orElse(said);
        }
    }

    private void follow(OrchestratorEvent event) {
        Entry entry = event instanceof OrchestratorEvent.EntryCompleted done ? done.entry()
                : event instanceof OrchestratorEvent.EntryStarted begun ? begun.entry() : null;
        if (handoverDue && (entry instanceof Entry.AgentMessage || entry instanceof Entry.ToolCall
                || event instanceof OrchestratorEvent.MessageDelta
                || event instanceof OrchestratorEvent.WorkflowCompleted end && end.status() == WorkflowStatus.COMPLETED
                        && !linkAnswered)) {
            // 안내로 끝낸 턴의 COMPLETED 는 오케스트레이터의 답이 아니다 — 말을 받기 전에 멈췄을 수 있다.
            handoverDue = false;
            String id = inner.orchestratorSessionId();
            if (id != null && !id.isBlank()) {
                store.orchestratorSessionId(sessionId, id);
            }
        }
        if (!(event instanceof OrchestratorEvent.EntryCompleted)) {
            return;
        }
        if (entry instanceof Entry.UserMessage said) {
            asked = said.text();
            recentWords.note(initiator, event);
        } else if (entry instanceof Entry.AgentMessage said && said.text() != null
                && !NoReplyMark.without(said.text()).isBlank()) {
            answered = AnswerBubbles.joined(NoReplyMark.without(said.text()));
        } else if (entry instanceof Entry.Question question && question.async()) {
            askedLater = true;
        } else if (entry instanceof Entry.ToolCall call && call.parentId() == null) {
            // 사람을 기다리며 끝난 턴의 말은 답이 아니라 사람에게 할 일을 알리는 말이다.
            waitsOnPerson = ToolResponse.USER_ACTION_REQUIRED.equals(call.errorCode())
                    || ToolResponse.USER_ACTION_REQUIRED.equals(ToolResponse.errorCode(call.result()));
            answered = null;
        }
    }

    // 턴이 끝난 뒤에 온다 — 그 사이 사람이 말했으면 내지 않는다.
    private void showFollowUps(WorkflowLog ended, String workflowId, List<String> questions) {
        synchronized (lock) {
            if (questions.isEmpty() || closed || !workflowId.equals(endedWorkflowId) || currentWorkflowId != null
                    || nextInitiator != null) {
                return;
            }
            ended.emit(new OrchestratorEvent.EntryCompleted(workflowId, new Entry.FollowUps(
                    "followups-" + UUID.randomUUID().toString().substring(0, 8), questions)));
        }
    }

    private void publish(OrchestratorEvent event) {
        synchronized (lock) {
            if (!subscribed) {
                early.add(event);
                return;
            }
        }
        out.submit(event);
    }

    private void endTurn() {
        turnLog = null;
        initiator = null;
        currentWorkflowId = null;
        if (control != null) {
            // 턴이 끝났다 — 도구가 아직 기다리는 질문이 있으면 풀어 준다.
            control.cancel();
            control = null;
        }
        List.copyOf(grants).stream().filter(unused::contains).forEach(this::takeBack);
        grants.forEach(relay::restWorkflow);
        waitingOnPerson.clear();
        lock.notifyAll();
    }

    // 스스로 연 턴의 묶임 — 그 사람의 서버와 동의는 앞 턴과 다를 수 있어 게이트를 새로 짓는다. 지시는 세션이 이미 쥐고 있다.
    private WorkflowBinding bindingOf(String grantKey, String person, String workflowId) {
        TurnWorkflow turn = new TurnWorkflow(grantKey);
        turn.started = workflowId;
        ToolGate gate = gates.apply(person);
        return new WorkflowBinding(person, sessionId, grantKey, gate, turn, toolsOf(person, gate));
    }

    private BuiltinTools toolsOf(String person, ToolGate gate) {
        BuiltinTools own = builtins.forTurn(person, gate, this::control, false);
        return inner.takesInstructions() ? new WithoutInstructions(own) : own;
    }

    private void takeBack(String grantKey) {
        synchronized (lock) {
            relay.closeWorkflow(grantKey);
            grants.remove(grantKey);
            handed.remove(grantKey);
            unused.remove(grantKey);
        }
    }

    // 건넨 토큰 가운데 이 사람의 말에도 이어 쓸 수 있는 것 — 다른 사람의 턴에는 앞사람이 남긴 작업이 그 턴의 게이트를 지나지 않게 주지 않는다.
    private List<String> heldFor(String speaker) {
        synchronized (lock) {
            return speaker.equals(lastInitiator)
                    ? grants.stream().map(handed::get).filter(Objects::nonNull).toList() : List.of();
        }
    }

    // 이 말의 토큰으로 턴이 섰다 — 앞의 토큰에는 이제 아무도 붙어 있지 않다.
    private void dropOlderThan(String grantKey) {
        synchronized (lock) {
            int at = grants.indexOf(grantKey);
            if (at < 0 && !nextGrants.containsKey(grantKey)) {
                return;
            }
            List.copyOf(grants.subList(0, at < 0 ? grants.size() : at)).forEach(this::takeBack);
        }
    }

    // 말을 보내는 사이 오케스트레이터가 스스로 턴을 열어 그 턴에 합류했다 — 건넨 토큰은 다음 턴에야 서므로 앞의 토큰과 함께 쥔다.
    private void joinedInstead(String grantKey) {
        synchronized (lock) {
            TurnWorkflow turn = nextGrants.remove(grantKey);
            if (turn == null) {
                return;
            }
            nextInitiator = null;
            nextInput = null;
            if (unused.contains(grantKey)) {
                takeBack(grantKey);
                return;
            }
            grants.add(grantKey);
            if (currentWorkflowId == null) {
                relay.restWorkflow(grantKey);
            } else {
                turn.started = currentWorkflowId;
            }
        }
    }

    // 이 턴의 문 — 턴이 서야 만든다(문은 턴의 id 를 쥔다). 도구가 기다리는 질문·화면의 답과 취소가 여기 선다.
    private WorkflowControl control() {
        synchronized (lock) {
            if (control == null) {
                String id = currentWorkflowId != null ? currentWorkflowId : "pending-" + sessionId;
                control = new WorkflowControl(id, this::emitToTurn);
            }
            return control;
        }
    }

    private void emitToTurn(OrchestratorEvent event) {
        synchronized (lock) {
            lastEvent = System.nanoTime();
            if (turnLog != null) {
                noteWaiting(event);
                turnLog.emit(event);
            } else {
                publish(event);
            }
        }
    }

    /** 릴레이가 쓰기 확인 같은 이벤트를 내는 문 — 그 턴의 문으로 간다. */
    private final class TurnWorkflow implements GateWorkflow {
        private final String grantKey;
        private volatile String started;
        // 오케스트레이터는 턴의 시작을 알리기 전에도 도구 목록을 묻는다. lock 이 지킨다.
        private String consentBeforeStart;
        // 오케스트레이터가 앞 토큰에 그대로 섰을 때, 그 토큰을 이 말의 턴에 묶는 것. lock 이 지킨다.
        private Function<String, WorkflowBinding> onKept;

        TurnWorkflow(String grantKey) {
            this.grantKey = grantKey;
        }

        // 토큰을 만들 때는 턴이 아직 서지 않았다 — 그때는 토큰의 이름이고(거둘 때 부르는 이름이다), 턴이 서면 그 턴의 id 다. 앞 턴의 id 는 쓰지
        // 않는다: 앞 턴의 끝이 아직 기록되는 중일 수 있다.
        @Override
        public String workflowId() {
            String turn = started;
            return turn != null ? turn : grantKey;
        }

        @Override
        public boolean isCancelled() {
            return control().isCancelled();
        }

        @Override
        public StopCause stopCause() {
            return control().stopCause();
        }

        @Override
        public void emit(OrchestratorEvent event) {
            emitToTurn(event);
        }

        @Override
        public void needsAccountLink(String notice) {
            synchronized (lock) {
                if (workflowId().equals(currentWorkflowId)) {
                    accountLink = notice;
                }
            }
        }

        @Override
        public void needsConsent(String notice) {
            synchronized (lock) {
                if (started == null) {
                    consentBeforeStart = notice;
                } else if (turnLog != null && started.equals(currentWorkflowId)) {
                    consentNotice = notice;
                    // 사람의 말이 아직 기록에 서지 않았으면 그 다음에 선다.
                    if (asked != null || opener == null) {
                        answerWithConsent();
                    }
                }
            }
        }

        @Override
        public String modelNote(String toolCallId) {
            return null;
        }
    }

    /** 지시를 다른 자리로 보낸 턴의 도구 — 릴레이의 서버 지시로는 같은 글이 두 번 가지 않는다. */
    private record WithoutInstructions(BuiltinTools own) implements BuiltinTools {

        @Override
        public List<McpToolSpec> specs() {
            return own.specs();
        }

        @Override
        public boolean offers(String name) {
            return own.offers(name);
        }

        @Override
        public String call(String toolCallId, String name, Map<String, Object> arguments) {
            return own.call(toolCallId, name, arguments);
        }

        @Override
        public boolean showsImages() {
            return own.showsImages();
        }

        @Override
        public List<McpCallResult.Image> takeImages(String toolCallId) {
            return own.takeImages(toolCallId);
        }

        @Override
        public Set<String> ownToolsOff() {
            return own.ownToolsOff();
        }

        @Override
        public boolean hides(String servedTool) {
            return own.hides(servedTool);
        }
    }

    // ===== OrchestratorSession =====

    @Override
    public String orchestratorSessionId() {
        // 답하기 전에는 그 이름의 기록이 없거나 지금까지의 대화가 빠져 있을 수 있다 — 답한 뒤에야 이어 열 이름이 된다.
        synchronized (lock) {
            return handoverDue ? null : inner.orchestratorSessionId();
        }
    }

    @Override
    public SayMode say(UserInput input) {
        String speaker = input.speaker() != null ? input.speaker() : owner;
        String grantKey = null;
        boolean kept = false;
        String leftBehindTold = "";
        List<WorkspaceExtracts.Unreadable> undrawn = List.of();
        String said = AttachedNote.with(input.text(), input.attachments());
        UserInput sent = input.withText(said);
        long startsBefore;
        // 턴을 여는 일은 하나씩 한다. 기록의 잠금(lock)은 쥐지 않는다: 오케스트레이터는 토큰을 받는 동안 릴레이에 붙고, 릴레이는 그 턴의 문으로
        // 이 다리를 부른다 — 잠금을 쥔 채 오케스트레이터의 답을 기다리면 둘이 서로를 기다린다.
        synchronized (opening) {
            try {
                stopLeftOver();
            } catch (RuntimeException e) {
                throw TurnNotStarted.of(e);
            }
            if (inner.runningWorkflowId().isEmpty()) {
                undrawn = drawUploads(speaker);
                // 그 사이에 올린 첨부가 컨테이너에 있게 한다 — 새 턴이 서기 전에.
                try {
                    prepareFiles.run();
                } catch (RuntimeException e) {
                    log.warn("[session] {} 의 파일을 컨테이너에 넣지 못했다: {}", sessionId, e.toString());
                }
                grantKey = "grant-" + sessionId + "-" + opened + "-" + (++grantSeq);
                TurnWorkflow turn = new TurnWorkflow(grantKey);
                String ahead;
                synchronized (lock) {
                    nextInitiator = speaker;
                    nextGrants.put(grantKey, turn);
                    nextInput = input;
                    ahead = handoverDue ? handover : "";
                    leftBehindTold = leftBehindDue;
                }
                try {
                    ToolGate gate = gates.apply(speaker);
                    BuiltinTools own = builtins.forTurn(speaker, gate, this::control, input.appScreen());
                    String told = own.instructions();
                    BuiltinTools tools = inner.takesInstructions() ? new WithoutInstructions(own) : own;
                    WorkflowGrant grant = relay.openWorkflow(speaker, sessionId, turn, gate, tools);
                    inner.refreshTurnCredentials(new WorkflowToken(grant.token(), told, own.ownToolsOff(), heldFor(speaker)));
                    kept = inner.keptEarlierToken();
                    synchronized (lock) {
                        handed.put(grantKey, grant.token());
                        if (kept) {
                            unused.add(grantKey);
                            turn.onKept = key -> new WorkflowBinding(speaker, sessionId, key, gate, turn, tools);
                        }
                    }
                    String preamble = leftBehindTold + undrawnNote(undrawn) + own.preamble() + input.ahead() + input.screen();
                    if (!preamble.isEmpty()) {
                        synchronized (lock) {
                            preambles.add(preamble);
                        }
                        ahead += preamble;
                    }
                    sent = input.withText(ahead + said);
                } catch (RuntimeException e) {
                    notStarted(grantKey);
                    throw TurnNotStarted.of(e);
                }
            } else {
                if (!input.attachments().isEmpty()) {
                    undrawn = drawUploads(speaker);
                    files.placeUploads();
                }
                String ahead = undrawnNote(undrawn) + input.screen();
                if (!ahead.isEmpty()) {
                    synchronized (lock) {
                        screens.retainAll(preambles);
                        preambles.add(ahead);
                        // 뽑지 못한 파일은 한 번만 알린다 — 그것을 단 말은 거두지 않는다.
                        if (undrawn.isEmpty()) {
                            screens.add(ahead);
                        }
                        sent = input.withText(ahead + said);
                    }
                }
            }
        }
        try {
            synchronized (lock) {
                startsBefore = starts;
            }
            SayMode mode = inner.say(sent);
            if (!undrawn.isEmpty()) {
                files.undrawnTold(undrawn);
            }
            synchronized (lock) {
                // 이 말이 연 턴이 벌써 끝나 새 소식을 남겼을 수 있다 — 실어 보낸 것만 지운다.
                if (leftBehindDue.equals(leftBehindTold)) {
                    leftBehindDue = "";
                }
            }
            if (grantKey != null) {
                if (mode == SayMode.JOINED) {
                    joinedInstead(grantKey);
                } else if (!kept) {
                    dropOlderThan(grantKey);
                }
            }
            if (mode == SayMode.STARTED) {
                requireRecorded(startsBefore);
            }
            return mode;
        } catch (RuntimeException e) {
            if (grantKey != null) {
                notStarted(grantKey);
            }
            throw e;
        }
    }

    // 파일의 이름은 작업 공간을 연 사람의 턴에만 알린다(SBX-I8) — 다른 사람의 턴이면 그 사람의 다음 말까지 남는다.
    private List<WorkspaceExtracts.Unreadable> drawUploads(String speaker) {
        List<WorkspaceExtracts.Unreadable> undrawn = files.drawUploads();
        return owner.equals(speaker) ? undrawn : List.of();
    }

    private static String undrawnNote(List<WorkspaceExtracts.Unreadable> undrawn) {
        if (undrawn.isEmpty()) {
            return "";
        }
        return "[No text could be drawn from these files in the working directory, so none stands beside them:\n"
                + undrawn.stream().limit(UNDRAWN_TOLD).map(file -> file.name() + ": " + file.reason()).collect(Collectors.joining("\n"))
                + (undrawn.size() > UNDRAWN_TOLD ? "\nand " + (undrawn.size() - UNDRAWN_TOLD) + " more" : "") + "]\n\n";
    }

    // 받아들였다고 답한 말이 대화에 없으면 부른 쪽은 잃은 것을 모른다 — 시작이 기록에 서지 못한 턴은 멈추고 오류를 낸다.
    private void requireRecorded(long startsBefore) {
        long deadline = System.nanoTime() + START_RECORDED_WAIT_MS * 1_000_000L;
        synchronized (lock) {
            while (starts == startsBefore) {
                long left = (deadline - System.nanoTime()) / 1_000_000L;
                if (left <= 0) {
                    log.warn("[session] {} 에 보낸 말의 턴이 {}ms 안에 시작을 알리지 않았다", sessionId, START_RECORDED_WAIT_MS);
                    return;
                }
                try {
                    lock.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            if (startStored) {
                return;
            }
        }
        log.error("[session] {} 의 턴 {} 이 기록에 서지 못해 멈춘다", sessionId, startedId);
        try {
            inner.interrupt();
        } catch (RuntimeException e) {
            log.warn("[session] {} 의 기록 없는 턴을 멈추지 못했다: {}", sessionId, e.toString());
        }
        throw new NotRecorded();
    }

    /** 말은 오케스트레이터에 갔지만 그 턴을 대화에 기록하지 못했다 — 턴은 멈췄고 대화에는 아무것도 남지 않았다. */
    static final class NotRecorded extends RuntimeException {
        NotRecorded() {
            super("the turn could not be recorded, so it was stopped and the words are not in the conversation");
        }
    }

    // 남은 턴에 보탠 말은 답과 함께 사라진다 — 그 턴을 멈추고 끝난 다음에 새 턴을 연다. 한 일은 오케스트레이터의 기록에 있어 새 턴이 이어 안다.
    private void stopLeftOver() {
        if (!leftOverRuns()) {
            return;
        }
        log.warn("[session] {} 에 앞 프로세스의 턴이 기록 없이 돌고 있어 멈춘다", sessionId);
        inner.interrupt();
        long deadline = System.nanoTime() + LEFT_OVER_STOP_WAIT_MS * 1_000_000L;
        while (leftOverRuns()) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("the turn left by the previous process did not stop");
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while the turn left by the previous process was stopping", e);
            }
        }
    }

    private boolean leftOverRuns() {
        String left = leftOver;
        return left != null && inner.runningWorkflowId().filter(left::equals).isPresent();
    }

    // 턴이 서지 못했다 — 연 토큰을 거두고, 이 사람의 턴이 돈다고 보이지 않게 한다.
    private void notStarted(String grantKey) {
        synchronized (lock) {
            boolean stood = grants.contains(grantKey);
            takeBack(grantKey);
            if (nextGrants.remove(grantKey) != null) {
                nextInitiator = null;
            } else if (stood) {
                initiator = null;
            }
        }
    }

    @Override
    public Optional<String> runningInitiator() {
        synchronized (lock) {
            if (initiator != null) {
                return Optional.of(initiator);
            }
            return nextInitiator != null ? Optional.of(nextInitiator) : inner.runningInitiator();
        }
    }

    @Override
    public Optional<String> runningWorkflowId() {
        if (cut) {
            return Optional.ofNullable(currentWorkflowId);
        }
        return leftOverRuns() ? Optional.empty() : inner.runningWorkflowId();
    }

    @Override
    public boolean ran(String workflowId) {
        return ran.contains(workflowId);
    }

    @Override
    public boolean hasBackgroundWork() {
        return inner.hasBackgroundWork();
    }

    @Override
    public BackgroundTask.Running backgroundTasks() {
        return inner.backgroundTasks();
    }

    @Override
    public boolean stopBackgroundTask(String taskId) {
        return inner.stopBackgroundTask(taskId);
    }

    @Override
    public List<String> untakenWords() {
        return untaken().stream().map(AttachedNote.Words::text).toList();
    }

    @Override
    public List<AttachedNote.Words> untaken() {
        return cut ? List.of() : inner.untakenWords().stream().map(AttachedNote::read)
                .map(words -> new AttachedNote.Words(typed(words.text()), words.attachments())).toList();
    }

    @Override
    public boolean canWithdraw() {
        return inner.canWithdraw();
    }

    // 앞에 실은 것을 단 채 기다리는 말은 거두지 않는다 — 실은 것(지금까지의 대화, 끝난 일의 소식)까지 사라진다. 화면만 단 말은 거둔다.
    @Override
    public boolean withdraw(String text) {
        List<String> sent;
        synchronized (lock) {
            Set<String> whole = Stream.concat(Stream.of(""), screens.stream()).map(s -> s + text).collect(Collectors.toSet());
            sent = inner.untakenWords().stream().filter(w -> whole.contains(AttachedNote.read(w).text())).toList();
        }
        return !sent.isEmpty() && inner.withdraw(sent.get(sent.size() - 1));
    }

    @Override
    public boolean holdsRecordAlone() {
        return inner.holdsRecordAlone();
    }

    @Override
    public void answer(String questionId, Answer answer) {
        // 릴레이의 도구가 기다리는 질문·화면의 답이면 그 턴의 문이 받고, 아니면 오케스트레이터의 질문이다.
        WorkflowControl turn;
        synchronized (lock) {
            turn = control;
        }
        if (turn != null && turn.isWaitingFor(questionId)) {
            turn.answer(questionId, answer);
            return;
        }
        inner.answer(questionId, answer);
    }

    @Override
    public void interrupt() {
        interrupt(StopCause.UNKNOWN);
    }

    @Override
    public void interrupt(StopCause cause) {
        control().cancel(cause);
        inner.interrupt(cause);
    }

    @Override
    public void interruptOnly() {
        control().cancel();
        inner.interruptOnly();
    }

    @Override
    public boolean yieldToWords() {
        return inner.yieldToWords();
    }

    @Override
    public boolean interruptTool(String toolCallId) {
        return inner.interruptTool(toolCallId);
    }

    @Override
    public boolean takesInstructions() {
        return inner.takesInstructions();
    }

    @Override
    public void useModel(String model) {
        inner.useModel(model);
    }

    @Override
    public void refreshTurnCredentials(WorkflowToken token) {
        inner.refreshTurnCredentials(token);
    }

    @Override
    public boolean keptEarlierToken() {
        return inner.keptEarlierToken();
    }

    @Override
    public Flow.Publisher<OrchestratorEvent> events() {
        return subscriber -> {
            List<OrchestratorEvent> replay;
            synchronized (lock) {
                out.subscribe(subscriber);
                replay = subscribed ? List.of() : new ArrayList<>(early);
                subscribed = true;
                early.clear();
            }
            replay.forEach(out::submit);
        };
    }

    /**
     * 마지막 이벤트 뒤로 {@code rest} 넘게 쉬었고, 놓아도 잃을 것이 없는가 — 도는 턴·백그라운드 작업·받지 않은 말이 없고, 이 다리만 쥔 것(다음
     * 말 앞에 실을 글)도 없다.
     */
    boolean restedFor(Duration rest) {
        synchronized (lock) {
            return !closed && !cut && currentWorkflowId == null && leftOver == null && nextGrants.isEmpty() && nextInput == null
                    && !handoverDue && !startedOverDue && leftBehindDue.isEmpty()
                    && System.nanoTime() - lastEvent >= rest.toNanos()
                    && inner.runningWorkflowId().isEmpty() && !inner.hasBackgroundWork() && inner.untakenWords().isEmpty();
        }
    }

    @Override
    public void letGo() {
        end(inner::letGo);
    }

    @Override
    public void close() {
        end(inner::close);
    }

    private void end(Runnable how) {
        synchronized (lock) {
            closed = true;
            lock.notifyAll();
            grants.forEach(relay::closeWorkflow);
            grants.clear();
            nextGrants.keySet().forEach(relay::closeWorkflow);
            nextGrants.clear();
            handed.clear();
            unused.clear();
        }
        endInner(how);
        out.close();
    }
}
