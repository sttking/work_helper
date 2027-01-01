package com.daquv.quviagent.store;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.adapter.claude.ClaudeAdapter;
import com.daquv.quviagent.adapter.codex.CodexAdapter;
import com.daquv.quviagent.adapter.EventPosition;
import com.daquv.quviagent.adapter.NumberedReading;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.relay.OpenableAddresses;
import com.daquv.quviagent.runtime.loop.EventSink;
import com.daquv.quviagent.runtime.loop.PersonSentence;
import com.daquv.quviagent.runtime.loop.WorkflowRecorder;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.PersonTags;
import com.daquv.quviagent.usage.ModelUsageHistory;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.extern.slf4j.Slf4j;

/**
 * Session·Workflow·Node·Generation 과 스트림 사건을 한 DB 에 두는 {@link SessionStore}. 메시지 표가 없다 — 한 턴의 말과 답은 그
 * Workflow 의 글이고, 화면 모양은 Workflow·Node·사건에서 다시 짓는다. 모든 쓰기는 같은 키로 다시 써도 같은 줄이 갱신된다(멱등).
 */
@Slf4j
final class DbSessionStore implements SessionStore {

    static final String KIND_LLM_MESSAGE = "llmMessage";
    static final String KIND_LLM_COMPACTION = "llmCompaction";
    static final String KIND_LLM_CALL = "llmCall";
    static final String STATUS_RUNNING = "running";
    static final String STATUS_INTERRUPTED = "interrupted";
    static final String STATUS_COMPLETED = "completed";
    static final String SESSION_ACTIVE = "active";
    static final String TYPE_AGENT = "AGENT";
    static final String TYPE_POSTED = "POSTED";
    /** 방의 일(초대·나감·에이전트 읽기 바뀜) — 말 사이에 서지만 말이 아니다. 스트림 사건은 없다. */
    static final String TYPE_NOTICE = "NOTICE";
    /**
     * 방에서 도는 턴에 보탠 말의 자리 — 글은 {@code parentWorkflowId} 의 턴이 가지고, 이 줄은 방 안의 차례와 때만 가진다. id 는
     * {@link #placeOf} 다.
     */
    static final String TYPE_JOINED = "JOINED";
    // NOTICE 가운데 에이전트가 CallHuman 으로 한 말.
    private static final String STARTED_BY_CALL = "call";
    /** 에이전트를 아직 부르지 않은 방의 orchestrator_adapter — 칸이 비지 못해 두는 값이고 어떤 어댑터의 이름도 아니다. */
    static final String NO_ORCHESTRATOR = "none";
    static final String DEFAULT_AGENT_NAME = "default";
    static final String REQUESTER = "requester";
    static final String SESSION = "session";
    /** 아무에게도 보이지 않는 사람 — Session 전체에 보이는 것만 읽는다. */
    private static final String NO_VIEWER = "";
    private static final String KIND_QUESTION = "question";
    // 턴이 기다리지 않는 질문의 Node 상태 — 답을 받는 일은 여기서 여기로 옮긴 한 쪽만 한다.
    private static final String QUESTION_OPEN = "open";
    private static final String QUESTION_ANSWERED = "answered";
    private static final String KIND_CONFIRMATION = "confirmation";
    private static final String CONFIRMATION_WAITING = "waiting";
    private static final String KIND_TOOL_CALL = "toolCall";
    private static final List<String> ORIGINS = List.of(QuringEvent.MESSAGE_STARTED, QuringEvent.MESSAGE_COMPLETED,
            QuringEvent.NODE_STARTED, QuringEvent.NODE_COMPLETED);
    static final LocalDateTime FAR_FUTURE = LocalDateTime.of(9999, 1, 1, 0, 0);
    // 두 인스턴스가 같은 Session 에 같은 순서 번호로 Workflow 를 세우려 했을 때 다시 해 보는 횟수 — 진 쪽은 키 위반으로 안다.
    private static final int SEQ_ATTEMPTS = 3;
    // 사람의 방은 두 인스턴스에서 동시에 말하는 것이 예사다 — 사건 번호까지 새로 받아 다시 한다.
    private static final int WORDS_ATTEMPTS = 8;
    static final String REASON_OWNER_LOST = "owner_lost";
    static final String REASON_RESTARTED = "restarted";
    // 도는 턴에만 선다 — 끝날 때 지워진다.
    static final String STOP_REQUESTED = "stop_requested";
    static final long DEFAULT_STALE_SECONDS = 90;
    private static final int IN_CHUNK = 200;
    // 턴의 처음을 뒤에서부터 찾을 때 처음 읽는 사건의 수 — 어림이다. 모자라면 두 배씩 더 읽는다.
    private static final int EVENTS_AT_ONCE = 200;
    // 끝난 카드의 번호를 다시 쓰지 않는 동안.
    private static final Duration NUMBER_REST = Duration.ofHours(1);

    private final QuringSessionRepository sessions;
    private final QuringWorkflowRepository workflows;
    private final QuringNodeRepository nodes;
    private final QuringSessionMemberRepository members;
    private final QuringEventRepository events;
    private final QuringGenerationRepository generations;
    private final QuringTexts texts;
    private final TransactionTemplate tx;
    private final TransactionTemplate reads;
    private final Clock clock;
    private final AgentInstance instance;
    private final Map<String, SessionFeed> feeds = new ConcurrentHashMap<>();
    private final long staleSeconds;
    private final TurnWatches turnWatches = new TurnWatches();
    private final SessionListFeed listFeed;
    // 트리거가 막 연 대화 → 그 트리거. 그 대화의 다음 턴이 설 때 한 번 꺼내 턴 줄에 적는다 — 턴은 이 프로세스가 연 대화에서 선다.
    private final Map<String, Long> nextTurnTrigger = new ConcurrentHashMap<>();
    private final Map<String, TurnStarter> nextTurnStarter = new ConcurrentHashMap<>();
    private final Map<NextReply, String> nextTurnReply = new ConcurrentHashMap<>();
    private final SpokenWords spokenWords = new SpokenWords();
    private final PutInWords putInWords = new PutInWords();
    // 곧 설 턴 → 그 턴이 이어받는 턴. 설 때 한 번 꺼낸다.
    private final Map<String, String> continued = new ConcurrentHashMap<>();
    private QuringSessionReportRepository reports;
    private volatile Predicate<String> ofAgent = text -> false;
    private volatile BiPredicate<Entry.Question, String> ofAnswer = (question, text) -> false;
    private volatile ModelUsageHistory modelUsage;
    private UnaryOperator<String> languageOf = person -> null;
    private Unanswered unanswered;
    // 그 사람이 지금 그 Group 의 구성원인가 — 공지방의 참가자 줄은 뒤늦게 맞춰지므로 읽을 때마다 이것으로 다시 본다. 없으면 아무도 아니다.
    private BiPredicate<Long, String> audience = (groupId, person) -> false;
    private Predicate<String> roomsClosed = person -> false;
    private Function<Collection<String>, Map<String, Accounts.Known>> accounts;
    private SessionDepartures departures = (sessionId, person, actor) -> { };

    DbSessionStore(QuringSessionRepository sessions, QuringWorkflowRepository workflows,
                   QuringNodeRepository nodes, QuringSessionMemberRepository members,
                   QuringEventRepository events, QuringGenerationRepository generations,
                   QuringTextStoreRepository textRepository, PlatformTransactionManager transactionManager,
                   Clock clock, AgentInstance instance) {
        this(sessions, workflows, nodes, members, events, generations, textRepository, transactionManager, clock,
                instance, DEFAULT_STALE_SECONDS);
    }

    /** @param staleSeconds 인스턴스의 heartbeat 가 이보다 늦으면 그 소유자의 도는 Workflow 는 끊긴 것이다 */
    DbSessionStore(QuringSessionRepository sessions, QuringWorkflowRepository workflows,
                   QuringNodeRepository nodes, QuringSessionMemberRepository members,
                   QuringEventRepository events, QuringGenerationRepository generations,
                   QuringTextStoreRepository textRepository, PlatformTransactionManager transactionManager,
                   Clock clock, AgentInstance instance, long staleSeconds) {
        this.sessions = sessions;
        this.workflows = workflows;
        this.nodes = nodes;
        this.members = members;
        this.events = events;
        this.generations = generations;
        this.texts = new QuringTexts(textRepository);
        this.tx = new TransactionTemplate(transactionManager);
        // 대화 하나를 다시 읽으면 글 조각이 수만 줄이다 — 쓰는 트랜잭션에서는 질의마다 앞서 읽은 줄이 바뀌었는지 모두 다시 본다.
        this.reads = new TransactionTemplate(transactionManager);
        this.reads.setReadOnly(true);
        this.clock = clock;
        this.instance = instance;
        this.staleSeconds = staleSeconds;
        this.listFeed = new SessionListFeed(members, tx);
    }

    @Override
    public void languageOf(UnaryOperator<String> languageOf) {
        this.languageOf = languageOf;
    }

    @Override
    public void whenUnanswered(Unanswered unanswered) {
        this.unanswered = unanswered;
    }

    /** 말없이 끝날 수 없는 턴의 답이 할 말이 없다는 표시뿐일 때 그 자리에 설 글. 세울 것이 없으면 null */
    String unanswered(String sessionId, String workflowId, String person, List<String> words) {
        try {
            if (person != null && unanswered != null) {
                return unanswered.instead(sessionId, workflowId, person, words);
            }
        } catch (RuntimeException e) {
            log.warn("답이 없는 턴 {} 을 넘기지 못해 문장을 세운다: {}", workflowId, e.toString());
        }
        return noAnswer(person);
    }

    private String noAnswer(String person) {
        return PersonSentence.NO_ANSWER.in(screenLanguage(person));
    }

    /** 그 사람의 화면 언어. 사람을 모르거나 읽지 못하면 null */
    String screenLanguage(String person) {
        try {
            return person == null ? null : languageOf.apply(person);
        } catch (RuntimeException e) {
            log.warn("화면 언어를 읽지 못해 한국어로 쓴다: {}", e.toString());
            return null;
        }
    }

    void audience(BiPredicate<Long, String> audience) {
        this.audience = audience;
    }

    void roomsClosed(Predicate<String> closed) {
        this.roomsClosed = closed;
    }

    /** 참가자의 이름과 쓸 수 있는지를 읽을 계정. 정하지 않으면 줄의 사본이 이름이고 아무도 멈춘 계정이 아니다. */
    void accounts(Function<Collection<String>, Map<String, Accounts.Known>> accounts) {
        this.accounts = accounts;
    }

    void departures(SessionDepartures departures) {
        this.departures = departures;
    }

    /** 참가자 줄에 나감을 적거나 지우는 트랜잭션 안에서 부른다. */
    void departed(String sessionId, String person, String actor) {
        departures.left(sessionId, person, actor);
    }

    SessionListFeed listFeed() {
        return listFeed;
    }

    private record Row(String orchestratorSession, boolean existed) {
    }

    @Override
    public Opened open(String sessionId, String orchestratorSessionId, String adapter, String owner) {
        Row row = tx.execute(status -> {
            LocalDateTime now = now();
            Optional<QuringSession> found = sessions.findById(sessionId);
            if (found.isEmpty()) {
                String name = orchestratorSessionId != null ? orchestratorSessionId : UUID.randomUUID().toString();
                sessions.save(QuringSession.builder().sessionId(sessionId).userId(owner)
                        .sessionStatus(SESSION_ACTIVE).orchestratorAdapter(adapter).orchestratorSessionId(name)
                        .now(now).build());
                // 만든 사람은 첫 사람 참가자, 기본 에이전트는 에이전트 참가자다 — 이름은 만든 사람이 정해 주면 그때 채운다.
                if (owner != null) {
                    members.save(personRow(sessionId, owner, null, now));
                }
                members.save(agentRow(sessionId, DEFAULT_AGENT_NAME, now));
                return new Row(name, false);
            }
            QuringSession existing = found.get();
            if (NO_ORCHESTRATOR.equals(existing.getOrchestratorAdapter())) {
                existing.setOrchestratorAdapter(adapter);
            }
            if (!adapter.equals(existing.getOrchestratorAdapter())) {
                throw new IllegalArgumentException("Session " + sessionId + " 는 다른 어댑터가 열었다: "
                        + existing.getOrchestratorAdapter());
            }
            if (orchestratorSessionId != null && !orchestratorSessionId.equals(existing.getOrchestratorSessionId())) {
                log.warn("session {} reopened with another orchestrator session name; the stored one is used",
                        sessionId);
            }
            existing.setUpdatedAt(now);
            sessions.save(existing);
            return new Row(existing.getOrchestratorSessionId(), true);
        });
        if (!row.existed()) {
            return new Opened(row.orchestratorSession(), List.of());
        }
        takeOver(sessionId);
        // 이어 여는 쪽의 사람을 모른다 — Session 전체에 보이는 기록만 되살리고, Workflow 마다 그것을 일으킨 사람의 기록을 다시 읽는다.
        return tx.execute(status -> new Opened(row.orchestratorSession(), restore(sessionId, NO_VIEWER),
                cutOffWorkflowOf(sessionId)));
    }

    @Override
    public void watchTurns(TurnWatch watch) {
        turnWatches.add(watch);
    }

    @Override
    public void wordsOfAgent(Predicate<String> ofAgent) {
        this.ofAgent = ofAgent;
    }

    @Override
    public void wordsOfAnswer(BiPredicate<Entry.Question, String> ofAnswer) {
        this.ofAnswer = ofAnswer;
    }

    /** {@code person} 만 보는, 턴이 기다리지 않은 질문에 그 사람이 한 답인가 — 글에 질문이 적혀 있어 질문처럼 그 사람만 본다. */
    boolean answersOwnQuestion(String sessionId, String person, String text) {
        // 질문을 앞에 적은 답에는 반드시 있다 — 여느 말은 질문을 읽지 않는다.
        if (person == null || text == null || !text.contains(": ")) {
            return false;
        }
        return laterQuestions(sessionId, person, QUESTION_ANSWERED).stream()
                .filter(n -> onlyRequester(n.getVisibility()))
                .anyMatch(n -> ofAnswer.test(MessageJson.read(bodyOf(n.getNodeId()), Entry.Question.class), text));
    }

    boolean ofAgent(String text) {
        return ofAgent.test(text);
    }

    TurnWatch turnWatch() {
        return turnWatches;
    }

    @Override
    public WorkflowLog beginWorkflow(String sessionId, String workflowId, String initiatorId, EventSink downstream) {
        return new DbWorkflowLog(this, feed(sessionId), sessionId, workflowId, initiatorId, downstream,
                unlisted(sessionId));
    }

    @Override
    public void unlist(String sessionId, String purpose) {
        tx.executeWithoutResult(status -> sessions.findById(sessionId).ifPresent(session -> {
            session.setUnlistedFor(purpose);
            sessions.save(session);
        }));
    }

    boolean unlisted(String sessionId) {
        return Boolean.TRUE.equals(tx.execute(status -> sessions.findById(sessionId)
                .map(s -> s.getUnlistedFor() != null).orElse(false)));
    }

    @Override
    public void stampNextTurn(String sessionId, Long triggerId) {
        if (triggerId == null) {
            nextTurnTrigger.remove(sessionId);
        } else {
            nextTurnTrigger.put(sessionId, triggerId);
        }
    }

    /** 기본 채팅에 전할 것을 적는 표 — 없으면(시험의 손 조립) 전하지 않는다. */
    void modelUsage(ModelUsageHistory modelUsage) {
        this.modelUsage = modelUsage;
    }

    void countTokens(String sessionId, OrchestratorEvent.ModelTokens tokens) {
        if (modelUsage != null) {
            modelUsage.record(sessionId, tokens, clock.instant());
        }
    }

    void reports(QuringSessionReportRepository reports) {
        this.reports = reports;
    }

    @Override
    public void stampNextStarter(String sessionId, TurnStarter starter) {
        if (starter == null) {
            nextTurnStarter.remove(sessionId);
        } else {
            nextTurnStarter.put(sessionId, starter);
        }
    }

    @Override
    public void stampNextReply(String sessionId, String person, String original) {
        if (original == null) {
            nextTurnReply.remove(new NextReply(sessionId, person));
        } else {
            nextTurnReply.put(new NextReply(sessionId, person), original);
        }
    }

    private record NextReply(String sessionId, String person) {
    }

    @Override
    public String keepSpoken(String sessionId, String text, String spoken) {
        return spokenWords.keep(sessionId, text, spoken);
    }

    @Override
    public void putInFor(String sessionId, String person, String text) {
        putInWords.add(sessionId, person, text);
    }

    @Override
    public void notPutIn(String sessionId, String person, String text) {
        putInWords.take(sessionId, person, text);
    }

    @Override
    public Entry.UserMessage spokenWords(String sessionId, String whole) {
        return spokenWords.find(sessionId, whole);
    }

    @Override
    public String spokenWith(String sessionId, String person, String entryId) {
        return tx.execute(status -> events.findOf(sessionId, List.of(entryId)).stream()
                .map(e -> storedWords(e.getWorkflowId(), entryId)).filter(Objects::nonNull)
                .filter(m -> person.equals(m.authorId())).map(Entry.UserMessage::spoken).filter(Objects::nonNull)
                .findFirst().orElse(null));
    }

    // 사람에게 보일 부탁과 에이전트에게만 간 것을 가른다. 턴을 이어받은 프로세스는 무엇을 보냈는지 모르므로 이미 가른 기록을 지킨다.
    Entry.UserMessage apart(String sessionId, String workflowId, Entry.UserMessage message) {
        if (message.spoken() != null || message.text() == null) {
            return message;
        }
        Entry.UserMessage sent = spokenWords.find(sessionId, message.text());
        if (sent == null) {
            Entry.UserMessage stored = tx.execute(status -> storedWords(workflowId, message.id()));
            sent = stored != null && stored.spoken() != null && stored.whole().strip().equals(message.text().strip())
                    ? stored : null;
        }
        return sent == null ? message : message.withSpoken(sent.text(), sent.spoken());
    }

    private Entry.UserMessage storedWords(String workflowId, String entryId) {
        String body = texts.read(QuringTexts.WORKFLOW, workflowId, entryId);
        return body != null && readMessage(body) instanceof Entry.UserMessage said ? said : null;
    }

    @Override
    public void stampNextAsContinuing(String sessionId, String workflowId) {
        QuringWorkflow w = workflowId == null ? null : tx.execute(status -> workflows.findById(workflowId).orElse(null));
        stampNextTurn(sessionId, w == null ? null : w.getTriggerId());
        String reportTo = w == null || reports == null ? null : tx.execute(status -> reports.findById(workflowId)
                .map(QuringSessionReport::getParentSessionId).orElse(null));
        stampNextStarter(sessionId, w == null || w.getStartedBy() == null && reportTo == null ? null
                : new TurnStarter(w.getStartedBy(), reportTo));
    }

    @Override
    public List<CutOffTurn> cutOffTurns(Instant since, int inARow) {
        return tx.execute(status -> workflows.continuable(utc(since), staleSeconds).stream()
                .filter(w -> !cutOffAgain(w.getSessionId(), inARow)).map(this::cutOffTurnOf).toList());
    }

    @Override
    public Optional<AgentInstance> runningOn(String sessionId) {
        return tx.execute(status -> workflows.runningOf(sessionId, staleSeconds).stream().findFirst()
                .map(w -> new AgentInstance(w.getOwnerInstance(), w.getOwnerBootId())));
    }

    @Override
    public Optional<AgentInstance> lastRunOn(String sessionId) {
        return tx.execute(status -> workflows.latestRuns(sessionId, PageRequest.of(0, 1)).stream().findFirst()
                .filter(w -> w.getOwnerInstance() != null && w.getOwnerBootId() != null)
                .map(w -> new AgentInstance(w.getOwnerInstance(), w.getOwnerBootId())));
    }

    @Override
    public boolean cutOff(String workflowId) {
        return Boolean.TRUE.equals(tx.execute(status -> workflows.findById(workflowId)
                .filter(w -> STATUS_INTERRUPTED.equals(w.getWorkflowStatus())).isPresent()));
    }

    @Override
    public int runningHere() {
        Long running = tx.execute(status -> workflows.countRunningOf(instance.instanceId(), instance.bootId()));
        return running == null ? 0 : running.intValue();
    }

    @Override
    public Set<String> peopleRunningHere() {
        Set<String> people = new LinkedHashSet<>();
        for (Object[] row : tx.execute(status -> workflows.peopleRunningOf(instance.instanceId(), instance.bootId()))) {
            Stream.of(row).filter(Objects::nonNull).map(String.class::cast).forEach(people::add);
        }
        return people;
    }

    @Override
    public Optional<CutOffTurn> cutOffTurn(String sessionId, Instant since, int inARow) {
        return tx.execute(status -> workflows.continuableOf(sessionId, utc(since), staleSeconds).stream().findFirst()
                .filter(w -> !cutOffAgain(sessionId, inARow)).map(this::cutOffTurnOf));
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private boolean cutOffAgain(String sessionId, int inARow) {
        List<QuringWorkflow> last = workflows.latestRuns(sessionId, PageRequest.of(0, inARow));
        return last.size() == inARow && last.stream().allMatch(w -> w.getInterruptedReason() != null
                && SubSessionStore.STARTED_BY_RESTART.equals(w.getStartedBy()));
    }

    private CutOffTurn cutOffTurnOf(QuringWorkflow w) {
        return new CutOffTurn(w.getSessionId(), w.getWorkflowId(), w.getUserId(), w.getTriggerId(), reports == null ? null
                : reports.findById(w.getWorkflowId()).map(QuringSessionReport::getParentSessionId).orElse(null));
    }

    @Override
    public void noteStopRequested(String sessionId) {
        tx.executeWithoutResult(status -> workflows.noteStopRequested(sessionId, STOP_REQUESTED));
    }

    @Override
    public void continuesInto(String workflowId, String next) {
        continued.put(next, workflowId);
    }

    @Override
    public Optional<LastTurn> lastTurn(String sessionId) {
        return tx.execute(status -> workflows.latestRuns(sessionId, PageRequest.of(0, 1)).stream().findFirst().map(w -> {
            String person = w.getUserId() != null ? w.getUserId()
                    : sessions.findById(sessionId).map(QuringSession::getUserId).orElse(null);
            boolean running = STATUS_RUNNING.equals(w.getWorkflowStatus()) && w.getOwnerInstance() != null
                    && workflows.orphanedOf(sessionId, staleSeconds).stream()
                    .noneMatch(o -> o.getWorkflowId().equals(w.getWorkflowId()));
            return new LastTurn(w.getWorkflowId(), person, running);
        }));
    }

    @Override
    public Optional<String> latestTurn(String sessionId) {
        return tx.execute(status -> workflows.latestRuns(sessionId, PageRequest.of(0, 1)).stream().findFirst()
                .map(QuringWorkflow::getWorkflowId));
    }

    @Override
    public List<String> turnsAfter(String sessionId, String workflowId) {
        return tx.execute(status -> workflows.runsAfter(sessionId,
                        workflows.findById(workflowId).map(QuringWorkflow::getWorkflowSeq).orElse(-1), Pageable.unpaged()).stream()
                .map(QuringWorkflow::getWorkflowId).toList());
    }

    @Override
    public Optional<Long> ownerMustSee(String sessionId) {
        return tx.execute(status -> {
            LocalDateTime said = workflows.lastSaidToOwner(sessionId);
            LocalDateTime cut = workflows.findLastRun(sessionId)
                    .filter(w -> w.getRetractedAt() == null && !STATUS_COMPLETED.equals(w.getWorkflowStatus()))
                    .map(QuringWorkflow::getWorkflowEnd).orElse(null);
            return Stream.of(Optional.ofNullable(said), Optional.ofNullable(cut)).flatMap(Optional::stream)
                    .max(Comparator.naturalOrder()).map(SessionListFeed::millis);
        });
    }

    @Override
    public void noteFailure(String workflowId, String kind) {
        tx.executeWithoutResult(status -> workflows.recordFailureCategory(workflowId, kind));
    }

    @Override
    public boolean recordAnalysisIntentOnce(String workflowId, String intent) {
        return Integer.valueOf(1).equals(tx.execute(status -> workflows.recordAnalysisIntentOnce(workflowId, intent)));
    }

    @Override
    public boolean recordStarterRatingOnce(String workflowId, String rating) {
        if (rating.getBytes(StandardCharsets.UTF_8).length > STARTER_RATING_MAX_BYTES) {
            throw new IllegalArgumentException("starter rating does not fit its column: "
                    + rating.getBytes(StandardCharsets.UTF_8).length + " bytes");
        }
        return Integer.valueOf(1).equals(tx.execute(status -> workflows.recordStarterRatingOnce(workflowId, rating)));
    }

    @Override
    public void recordAnalysisIntent(String workflowId, String intent) {
        tx.executeWithoutResult(status -> workflows.recordAnalysisIntent(workflowId, intent));
    }

    @Override
    public void recordStarterRating(String workflowId, String rating) {
        if (rating.getBytes(StandardCharsets.UTF_8).length > STARTER_RATING_MAX_BYTES) {
            throw new IllegalArgumentException("starter rating does not fit its column: "
                    + rating.getBytes(StandardCharsets.UTF_8).length + " bytes");
        }
        tx.executeWithoutResult(status -> workflows.recordStarterRating(workflowId, rating));
    }

    @Override
    public Optional<Long> universe(String sessionId) {
        return tx.execute(status -> sessions.findById(sessionId).map(QuringSession::getUniverseId));
    }

    @Override
    public boolean closedToAgents(String sessionId) {
        return sessions.existsBySessionIdAndAgentsClosedAtIsNotNull(sessionId);
    }

    @Override
    public void stampUniverse(String sessionId, Long universeId) {
        if (universeId == null) {
            return;
        }
        tx.executeWithoutResult(status -> sessions.findById(sessionId).ifPresent(session -> {
            if (session.getUniverseId() == null) {
                session.setUniverseId(universeId);
                sessions.save(session);
            }
        }));
    }

    @Override
    public Optional<String> credentialAccount(String sessionId) {
        return tx.execute(status -> sessions.findById(sessionId).map(QuringSession::getCredentialAccount));
    }

    @Override
    public void credentialAccount(String sessionId, String account) {
        tx.executeWithoutResult(status -> sessions.setCredentialAccount(sessionId, account));
    }

    @Override
    public Map<String, Long> credentialAccountCounts() {
        return tx.execute(status -> {
            Map<String, Long> counts = new HashMap<>();
            for (Object[] row : sessions.countByCredentialAccount()) {
                counts.put((String) row[0], ((Number) row[1]).longValue());
            }
            return counts;
        });
    }

    @Override
    public List<PinnedSession> sessionsOnCredentialAccount(String account) {
        return tx.execute(status -> sessions.onCredentialAccount(account).stream()
                .map(s -> new PinnedSession(s.getSessionId(), s.getOrchestratorSessionId(), turnRunning(s.getSessionId())))
                .toList());
    }

    @Override
    public boolean moveCredentialAccount(String sessionId, String from, String to) {
        return Boolean.TRUE.equals(tx.execute(status -> !turnRunning(sessionId)
                && sessions.moveCredentialAccount(sessionId, from, to) == 1));
    }

    @Override
    public void limitStopped(String sessionId, String account, Instant at) {
        tx.executeWithoutResult(status -> sessions.setLimitStop(sessionId, LocalDateTime.ofInstant(at, ZoneOffset.UTC), account));
    }

    @Override
    public boolean clearLimitStop(String sessionId) {
        return Boolean.TRUE.equals(tx.execute(status -> sessions.clearLimitStop(sessionId) == 1));
    }

    @Override
    public List<LimitStop> limitStops() {
        return tx.execute(status -> sessions.limitStopped().stream().map(s -> new LimitStop(s.getSessionId(), s.getUserId(),
                s.getLimitStoppedAt().toInstant(ZoneOffset.UTC), s.getLimitStoppedAccount())).toList());
    }

    @Override
    public int clearCredentialAccount(String account) {
        return tx.execute(status -> sessions.clearCredentialAccount(account));
    }

    private boolean turnRunning(String sessionId) {
        List<QuringWorkflow> latest = workflows.latestRuns(sessionId, PageRequest.of(0, 1));
        return !latest.isEmpty() && STATUS_RUNNING.equals(latest.get(0).getWorkflowStatus());
    }

    @Override
    public void orchestratorSessionId(String sessionId, String orchestratorSessionId) {
        tx.executeWithoutResult(status -> sessions.findById(sessionId).ifPresent(s -> {
            if (!orchestratorSessionId.equals(s.getOrchestratorSessionId())) {
                s.setOrchestratorSessionId(orchestratorSessionId);
                sessions.save(s);
            }
        }));
    }

    @Override
    public boolean moveOrchestrator(String sessionId, String adapter) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            Optional<QuringSession> found = sessions.findById(sessionId);
            if (found.isEmpty() || turnRunning(sessionId)) {
                return false;
            }
            QuringSession session = found.get();
            session.setOrchestratorAdapter(adapter);
            session.setOrchestratorSessionId(MOVED_PREFIX + UUID.randomUUID());
            session.setCredentialAccount(null);
            session.setLimitStoppedAt(null);
            session.setLimitStoppedAccount(null);
            session.setUpdatedAt(now());
            sessions.save(session);
            return true;
        }));
    }

    @Override
    public Optional<String> orchestratorOf(String sessionId) {
        return tx.execute(status -> sessions.findById(sessionId).map(QuringSession::getOrchestratorAdapter)
                .filter(adapter -> !NO_ORCHESTRATOR.equals(adapter)));
    }

    @Override
    public Chosen chosen(String sessionId) {
        return tx.execute(status -> sessions.findById(sessionId).filter(DbSessionStore::choiceApplies)
                .map(s -> new Chosen(s.getModel(), s.getEffort()))
                .orElse(Chosen.NONE));
    }

    // 모델 이름은 그것을 고른 오케스트레이터의 것이다 — 옮긴 대화에 남은 값을 새 것에 넘기지 않는다.
    private static boolean choiceApplies(QuringSession session) {
        String running = session.getOrchestratorAdapter();
        String chosenOn = session.getModelOrchestrator();
        return chosenOn == null ? !ClaudeAdapter.ID.equals(running) && !CodexAdapter.ID.equals(running)
                : chosenOn.equals(running);
    }

    @Override
    public boolean choose(String sessionId, Chosen chosen) {
        return choose(sessionId, chosen, false);
    }

    @Override
    public boolean chooseForNextTurn(String sessionId, Chosen chosen) {
        return choose(sessionId, chosen, true);
    }

    private boolean choose(String sessionId, Chosen chosen, boolean whileRunning) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            Optional<QuringSession> found = sessions.findById(sessionId);
            if (found.isEmpty()) {
                return false;
            }
            List<QuringWorkflow> latest = workflows.latestRuns(sessionId, PageRequest.of(0, 1));
            if (!whileRunning && !latest.isEmpty() && STATUS_RUNNING.equals(latest.get(0).getWorkflowStatus())) {
                return false;
            }
            QuringSession session = found.get();
            session.setModelOrchestrator(session.getOrchestratorAdapter());
            session.setModel(chosen.model());
            session.setEffort(chosen.effort());
            session.setUpdatedAt(now());
            sessions.save(session);
            return true;
        }));
    }

    private static <T> List<T> inChunks(List<String> ids, Function<List<String>, List<T>> query) {
        List<T> out = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += IN_CHUNK) {
            out.addAll(query.apply(ids.subList(from, Math.min(from + IN_CHUNK, ids.size()))));
        }
        return out;
    }

    // ===== 읽기 =====

    @Override
    public Optional<SessionInfo> find(String sessionId, String person) {
        return tx.execute(status -> sessions.findById(sessionId)
                .filter(s -> participates(s, person)).map(s -> info(s, person)));
    }

    @Override
    public Map<String, SessionInfo> findAll(Collection<String> sessionIds, String person) {
        return tx.execute(status -> {
            List<QuringSession> rows = new ArrayList<>();
            for (List<String> chunk : chunks(List.copyOf(sessionIds))) {
                Set<String> joined = members.rowsOf(person, chunk).stream()
                        .filter(m -> Member.PERSON.equals(m.getKind()) && m.getLeftAt() == null)
                        .map(QuringSessionMember::getSessionId).collect(Collectors.toSet());
                // 참가자 줄로 바로 알 수 있는 AI 대화만 여기서 정한다 — 방과 줄이 없는 옛 대화는 하나씩 본다.
                sessions.findAllById(chunk).stream()
                        .filter(s -> s.getDeletedAt() == null && s.getRoomKind() == null && joined.contains(s.getSessionId())
                                || participates(s, person))
                        .forEach(rows::add);
            }
            return infos(rows, person).stream().collect(Collectors.toMap(SessionInfo::id, i -> i));
        });
    }

    @Override
    public Optional<List<Entry.ResultTable>> tablesOf(String sessionId, String workflowId, String entryId,
                                                     String person) {
        return tx.execute(status -> {
            boolean ofSession = sessions.findById(sessionId).filter(s -> participates(s, person)).isPresent()
                    && workflows.findById(workflowId).filter(w -> sessionId.equals(w.getSessionId())).isPresent();
            if (!ofSession) {
                return Optional.<List<Entry.ResultTable>>empty();
            }
            for (QuringNode n : nodes.findByWorkflow(workflowId)) {
                if (!KIND_TOOL_CALL.equals(n.getNodeName()) || !entryId.equals(n.getSourceId())
                        || events.positionsOf(sessionId, List.of(n.getNodeId()), ORIGINS, viewerOf(person)).isEmpty()) {
                    continue;
                }
                String body = texts.readMany(QuringTexts.NODE, List.of(n.getNodeId()), QuringTexts.BODY)
                        .get(n.getNodeId());
                return Optional.ofNullable(body).map(b -> MessageJson.read(b, Entry.ToolCall.class).tables());
            }
            return Optional.<List<Entry.ResultTable>>empty();
        });
    }

    @Override
    public boolean workflowVisible(String sessionId, String workflowId, String person) {
        if (sessionId == null || workflowId == null || person == null) {
            return false;
        }
        return Boolean.TRUE.equals(tx.execute(status -> {
            if (sessions.findById(sessionId).filter(s -> participates(s, person)).isEmpty()) {
                return false;
            }
            QuringWorkflow run = workflows.findById(workflowId)
                    .filter(w -> sessionId.equals(w.getSessionId()) && TYPE_AGENT.equals(w.getWorkflowType()))
                    .orElse(null);
            // 사람의 말은 모두에게 보여도 답은 요청자만 본다 — 답이 보이는가로 가른다: 일으킨 사람, 처음부터 Session 전체의 턴,
            // 공유된 턴.
            return run != null && (person.equals(run.getUserId()) || !onlyRequester(run.getVisibility())
                    || events.countSharesOf(sessionId, workflowId) > 0);
        }));
    }

    @Override
    public Optional<TurnsUpTo> turnsUpTo(String sessionId, String workflowId, String person) {
        if (sessionId == null || workflowId == null || person == null) {
            return Optional.empty();
        }
        return tx.execute(status -> {
            if (sessions.findById(sessionId).filter(s -> participates(s, person)).isEmpty()) {
                return Optional.<TurnsUpTo>empty();
            }
            QuringWorkflow subject = workflows.findById(workflowId)
                    .filter(w -> sessionId.equals(w.getSessionId()) && TYPE_AGENT.equals(w.getWorkflowType())
                            && person.equals(w.getUserId()))
                    .orElse(null);
            if (subject == null) {
                return Optional.<TurnsUpTo>empty();
            }
            List<QuringWorkflow> turns = workflows.findBySessionId(sessionId).stream()
                    .filter(w -> TYPE_AGENT.equals(w.getWorkflowType())
                            && w.getWorkflowSeq() < subject.getWorkflowSeq()
                            && !(w.getRetractedAt() != null && w.getRetractedFrom() == null))
                    .sorted(Comparator.comparingInt(QuringWorkflow::getWorkflowSeq))
                    .collect(Collectors.toCollection(ArrayList::new));
            turns.add(subject);
            List<String> ids = turns.stream().map(QuringWorkflow::getWorkflowId).toList();
            // 답은 그 사람에게 보인 턴의 것만, 도구 호출은 그 사람이 일으킨 턴의 것만 싣는다 — 남의 턴의 도구 결과는 그 사람의 Access
            // Rule·Masking 으로 받은 행이라 이 사람의 것이 아니다.
            Set<String> answered = new HashSet<>();
            Set<String> own = new HashSet<>();
            for (QuringWorkflow w : turns) {
                if (w.getRetractedFrom() != null) {
                    continue;
                }
                if (person.equals(w.getUserId())) {
                    own.add(w.getWorkflowId());
                    answered.add(w.getWorkflowId());
                } else if (!onlyRequester(w.getVisibility()) || events.countSharesOf(sessionId, w.getWorkflowId()) > 0) {
                    answered.add(w.getWorkflowId());
                }
            }
            Map<String, List<String>> said = saidInOrder(sessionId, ids);
            Map<String, List<Entry.ToolCall>> calls = new HashMap<>();
            List<QuringNode> callRows = nodes.findOfSession(sessionId, List.of(KIND_TOOL_CALL)).stream()
                    .filter(n -> own.contains(n.getWorkflowId())).toList();
            Map<String, String> callBodies = texts.readMany(QuringTexts.NODE,
                    callRows.stream().map(QuringNode::getNodeId).toList(), QuringTexts.BODY);
            for (QuringNode n : callRows) {
                String body = callBodies.get(n.getNodeId());
                if (body != null) {
                    calls.computeIfAbsent(n.getWorkflowId(), k -> new ArrayList<>())
                            .add(MessageJson.read(body, Entry.ToolCall.class));
                }
            }
            List<RecordedTurn> recorded = new ArrayList<>();
            for (QuringWorkflow w : turns) {
                String question = null;
                String answer = null;
                for (String body : said.getOrDefault(w.getWorkflowId(), List.of())) {
                    Entry.Message message = shown(readMessage(body));
                    if (message instanceof Entry.UserMessage m && question == null
                            && (person.equals(w.getUserId()) || !isAppNotice(m.text())
                            && !answersOwnQuestion(sessionId, w.getUserId(), m.text()))) {
                        question = m.text();
                    } else if (message instanceof Entry.AgentMessage m) {
                        answer = AnswerBubbles.joined(m.text());
                    }
                }
                recorded.add(new RecordedTurn(w.getWorkflowId(), question,
                        answered.contains(w.getWorkflowId()) ? answer : null,
                        calls.getOrDefault(w.getWorkflowId(), List.of()),
                        w == subject ? modelMessagesOf(subject.getWorkflowId()) : List.of()));
            }
            RecordedTurn last = recorded.remove(recorded.size() - 1);
            return Optional.of(new TurnsUpTo(recorded, last));
        });
    }

    // 말은 Workflow 의 글로 남고 순서는 사건이 쥔다 — 공유 사건은 처음이 아니므로 자리를 정하지 않는다.
    private Map<String, List<String>> saidInOrder(String sessionId, List<String> workflowIds) {
        Map<String, Map<String, String>> bodies = texts.readFields(QuringTexts.WORKFLOW, workflowIds);
        Map<String, Set<String>> targetsOf = new LinkedHashMap<>();
        bodies.forEach((workflowId, fields) -> targetsOf.put(workflowId, fields.keySet()));
        Map<String, List<String>> out = new HashMap<>();
        Set<String> placed = new HashSet<>();
        for (QuringEvent e : eventsOf(sessionId, targetsOf)) {
            if (!e.getEventType().startsWith("message.") || QuringEvent.isShare(e.getEventType())
                    || !placed.add(e.getWorkflowId() + "\n" + e.getTargetId())) {
                continue;
            }
            String body = bodies.getOrDefault(e.getWorkflowId(), Map.of()).get(e.getTargetId());
            if (body != null) {
                out.computeIfAbsent(e.getWorkflowId(), k -> new ArrayList<>()).add(body);
            }
        }
        return out;
    }

    private List<LlmMessage> modelMessagesOf(String workflowId) {
        List<QuringNode> rows = nodes.findByWorkflow(workflowId).stream()
                .filter(n -> KIND_LLM_MESSAGE.equals(n.getNodeName())).toList();
        Map<String, String> bodies = texts.readMany(QuringTexts.NODE,
                rows.stream().map(QuringNode::getNodeId).toList(), QuringTexts.BODY);
        List<LlmMessage> out = new ArrayList<>();
        for (QuringNode row : rows) {
            String body = bodies.get(row.getNodeId());
            if (body != null) {
                out.add(MessageJson.read(body, LlmMessage.class));
            }
        }
        return out;
    }

    @Override
    public List<SessionInfo> list(String person, String search, String cursor, int limit) {
        return page(cursor, limit, (at, id, page) -> search == null ? sessions.findOfPerson(person, at, id, page)
                : sessions.findOfPersonTitled(person, QuringTexts.escapeLike(search), at, id, page), person);
    }

    @Override
    public List<SessionInfo> listWithFinished(String person, String cursor, int limit) {
        return page(cursor, limit, (at, id, page) -> sessions.findOfPersonWithFinished(person, at, id, page), person);
    }

    @FunctionalInterface
    private interface PageQuery {
        List<QuringSession> read(LocalDateTime at, String id, PageRequest page);
    }

    private List<SessionInfo> page(String cursor, int limit, PageQuery query, String person) {
        LocalDateTime at = FAR_FUTURE;
        String after = "";
        if (cursor != null && !cursor.isBlank()) {
            int colon = cursor.indexOf(':');
            try {
                at = cursorTime(cursor.substring(0, colon));
                after = cursor.substring(colon + 1);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("cursor is not one this server gave", e);
            }
        }
        LocalDateTime from = at;
        String afterId = after;
        PageRequest page = PageRequest.of(0, limit + 1);
        return tx.execute(status -> infos(query.read(from, afterId, page), person));
    }

    // 저장된 시각은 밀리초보다 잘다 — 밀리초로 자른 커서는 같은 밀리초에 움직인 다음 대화를 건너뛴다. `<밀리초>.<그 안의 나노초>`.
    static String cursorTime(LocalDateTime utc) {
        return utc.toInstant(ZoneOffset.UTC).toEpochMilli() + "." + utc.getNano() % 1_000_000;
    }

    static LocalDateTime cursorTime(String text) {
        int dot = text.indexOf('.');
        // 점이 없는 것은 옛 화면이 쥔 커서다.
        long millis = Long.parseLong(dot < 0 ? text : text.substring(0, dot));
        int nanos = dot < 0 ? 0 : Integer.parseInt(text.substring(dot + 1));
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis).plusNanos(nanos), ZoneOffset.UTC);
    }

    @Override
    public List<SessionInfo> standing(String person, Collection<String> working) {
        return tx.execute(status -> infos(sessions.findStandingOf(person, working), person));
    }

    @Override
    public List<ToCheck> toCheck(String person) {
        return toCheck(person, null);
    }

    @Override
    public List<ToCheck> toCheck(String person, String defaultChat) {
        return tx.execute(status -> {
            Map<String, QuringSession> rows = new HashMap<>();
            Map<String, ToCheck.Why> why = new HashMap<>();
            Map<String, Long> at = new HashMap<>();
            String from = null;
            for (QuringSession s : sessions.findAskingOf(person)) {
                Long since = askedAt(s.getSessionId(), person);
                if (since == null) {
                    continue;
                }
                String standsIn = s.getSessionId();
                // QuringNodeRepository.HANDED 와 같은 규칙이다.
                if (defaultChat != null && s.getRoomKind() == null && !defaultChat.equals(s.getSessionId())
                        && person.equals(latestRun(s.getSessionId()).getUserId())) {
                    standsIn = defaultChat;
                }
                if (standsIn.equals(s.getSessionId())) {
                    rows.put(standsIn, s);
                }
                why.put(standsIn, ToCheck.Why.WAITING);
                Long later = at.get(standsIn);
                if (standsIn.equals(defaultChat) && (later == null || since > later)) {
                    from = s.getSessionId();
                }
                at.merge(standsIn, since, Math::max);
            }
            if (defaultChat != null) {
                // 턴이 기다리지 않고 물은 것은 도는 턴이 없어 위에서 들지 않는다 — 세지 않으면 카드만 서고 아무도 사람을 부르지 않는다.
                for (HandedCard open : cards(nodes.findWaitingHanded(person, defaultChat).stream()
                        .filter(row -> QUESTION_OPEN.equals(((QuringNode) row[0]).getNodeStatus())).toList(), person)) {
                    why.put(defaultChat, ToCheck.Why.WAITING);
                    Long later = at.get(defaultChat);
                    if (later == null || open.at() > later) {
                        from = open.sessionId();
                    }
                    at.merge(defaultChat, open.at(), Math::max);
                }
            }
            // 기다림이 먼저고, 나머지는 나중에 온 것이 까닭이다. 순서를 정하는 때는 까닭과 상관없이 가장 나중 것이다.
            newer(events.wordsToCheck(person), ToCheck.Why.WORDS, why, at);
            newer(joinedByOthers(person), ToCheck.Why.WORDS, why, at);
            // 켠 사람에게는 에이전트와 시스템이 전할 말이 기본 채팅에 선다 — 여기에는 사람들의 말만 남는다.
            if (defaultChat == null) {
                newer(workflows.triggerWordsToCheck(person), ToCheck.Why.TRIGGER, why, at);
            }
            List<Object[]> said = workflows.roomWordsToCheck(person);
            newer(said, ToCheck.Why.WORDS, why, at);
            Set<String> unreadRooms = said.stream().map(row -> (String) row[0]).collect(Collectors.toSet());
            newer(events.roomAnswersToCheck(person), ToCheck.Why.WORDS, why, at);
            List<String> missing = at.keySet().stream().filter(id -> !rows.containsKey(id)).toList();
            inChunks(missing, sessions::findAllIn).forEach(s -> rows.put(s.getSessionId(), s));
            // 공지방의 줄은 Group 에서 빠진 뒤에도 잠시 남는다 — 없는 방이다.
            boolean closed = roomsClosed.test(person);
            rows.values().removeIf(s -> s.getRoomKind() != null && (closed || !inRoom(s, person)));
            Set<String> tagged = roomsTagging(person, unreadRooms);
            String waitsIn = from == null || from.equals(defaultChat) ? null : from;
            return infos(List.copyOf(rows.values()), person).stream()
                    .map(s -> new ToCheck(s, why.get(s.id()), at.get(s.id()), s.id().equals(defaultChat) ? waitsIn : null,
                            tagged.contains(s.id())))
                    // 읽음 표시는 밀리초이고 저장된 때는 그보다 잘다 — 같은 밀리초면 읽은 것이다. 방에서 사람이 한 말은
                    // 때가 아니라 차례로 질의가 이미 갈랐다.
                    .filter(c -> c.why() == ToCheck.Why.WAITING || unreadRooms.contains(c.session().id())
                            || c.session().readAt() == null
                            || c.at() > c.session().readAt())
                    .sorted(Comparator.comparingLong(ToCheck::at).reversed()
                            .thenComparing(c -> c.session().id()))
                    .toList();
        });
    }

    // 트리거·기본 채팅·재시작이 연 턴에 다른 사람이 보탠 말 — 에이전트나 앱이 그 사람 대신 넣은 말은 뺀다.
    private List<Object[]> joinedByOthers(String person) {
        List<Object[]> found = events.joinedToCheck(person, "%\"joined\":true%");
        if (found.isEmpty()) {
            return found;
        }
        Map<String, Map<String, String>> said = texts.readFields(QuringTexts.WORKFLOW,
                found.stream().map(row -> (String) row[2]).distinct().toList());
        return found.stream().filter(row -> {
            String body = said.getOrDefault((String) row[2], Map.of()).get((String) row[3]);
            return body != null && readMessage(body) instanceof Entry.UserMessage m && m.joined() && m.text() != null
                    && !ofAgent(m.text()) && !OpenableAddresses.isAppNotice(m.text());
        }).toList();
    }

    private Set<String> roomsTagging(String person, Set<String> unreadRooms) {
        if (unreadRooms.isEmpty()) {
            return Set.of();
        }
        Map<String, String> roomOf = new HashMap<>();
        Set<String> unread = new HashSet<>();
        workflows.unreadWordsLike(person, "%" + RoomStore.likeInJson(PersonTags.opening(person)
                .toLowerCase(Locale.ROOT)) + "%").forEach(row -> {
                    unread.add((String) row[0]);
                    roomOf.put((String) row[2], (String) row[1]);
                });
        Set<String> out = new HashSet<>();
        // 저장된 글은 에이전트의 답도 들었다 — 아직 이 사람에게 보이지 않는 답이 알리지 않게 사람의 말만 본다.
        inChunks(List.copyOf(roomOf.keySet()), ids -> {
            texts.readFields(QuringTexts.WORKFLOW, ids).forEach((workflowId, fields) -> {
                // 턴을 연 말까지 읽었으면 그 뒤에 보탠 말만 본다.
                if (fields.entrySet().stream().filter(f -> unread.contains(workflowId)
                        || unread.contains(placeOf(workflowId, f.getKey()))).map(f -> readMessage(f.getValue()))
                        .anyMatch(m -> m instanceof Entry.UserMessage said
                                && PersonTags.names(said.text(), person))) {
                    out.add(roomOf.get(workflowId));
                }
            });
            return List.of();
        });
        return out;
    }

    private QuringWorkflow latestRun(String sessionId) {
        return workflows.latestRuns(sessionId, PageRequest.of(0, 1)).stream().findFirst().orElseThrow();
    }

    @Override
    public List<HandedCard> handedCards(String person, String defaultChat) {
        return tx.execute(status -> cards(nodes.findWaitingHanded(person, defaultChat), person));
    }

    @Override
    public List<HandedCard> waitingCards(String person, String sessionId, boolean withHanded) {
        return tx.execute(status -> {
            List<Object[]> found = new ArrayList<>(nodes.findWaitingOwn(person, sessionId));
            if (withHanded) {
                found.addAll(nodes.findWaitingHanded(person, sessionId));
            }
            // DB 에 맡기지 않는다 — 글자 칸의 정렬 규칙이 DBMS 마다 다르고, 때를 초까지만 두는 DBMS 에서는 같은 때가 흔하다.
            found.sort(Comparator.comparing((Object[] row) -> ((QuringNode) row[0]).getNodeStart())
                    .thenComparing(row -> ((QuringSession) row[2]).getSessionId())
                    .thenComparing(row -> ((QuringWorkflow) row[1]).getWorkflowSeq())
                    .thenComparing(row -> ((QuringNode) row[0]).getNodeSeq()));
            return cards(found, person);
        });
    }

    @Override
    public List<HandedCard> handedCardsAnswered(String person, String defaultChat, int limit) {
        return tx.execute(status -> {
            List<HandedCard> answered = new ArrayList<>(cards(nodes.findAnsweredHanded(person, defaultChat,
                    PageRequest.of(0, limit)), person));
            Collections.reverse(answered);
            return answered;
        });
    }

    @Override
    public List<HandedCard> handedCardsEnded(String person, String defaultChat, String turn, int limit) {
        return tx.execute(status -> {
            QuringWorkflow before = workflows.latestRuns(defaultChat, PageRequest.of(0, 2)).stream()
                    .filter(w -> !w.getWorkflowId().equals(turn)).findFirst().orElse(null);
            if (before == null) {
                return List.<HandedCard>of();
            }
            List<HandedCard> ended = new ArrayList<>(cards(nodes.findEndedHanded(person, defaultChat,
                    before.getWorkflowStart(), PageRequest.of(0, limit)), person));
            Collections.reverse(ended);
            return ended;
        });
    }

    @Override
    public String readMark(String sessionId, String person) {
        return tx.execute(status -> members.findOne(sessionId, person)
                .map(m -> (m.getReadAt() == null ? "" : SessionListFeed.millis(m.getReadAt())) + "/"
                        + (m.getReadSeq() == null ? "" : m.getReadSeq())).orElse("/"));
    }

    @Override
    public boolean questionAnswered(String sessionId, String questionId) {
        List<QuringNode> asked = nodes.findQuestions(sessionId, questionId);
        return !asked.isEmpty() && asked.stream().allMatch(n -> n.getNodeEnd() != null
                && readNode(n.getNodeName(), bodyOf(n.getNodeId())) instanceof Entry.Question q && q.answer() != null);
    }

    private List<HandedCard> cards(List<Object[]> found, String person) {
        List<HandedCard> out = new ArrayList<>();
        for (Object[] row : found) {
            QuringNode n = (QuringNode) row[0];
            QuringWorkflow w = (QuringWorkflow) row[1];
            QuringSession s = (QuringSession) row[2];
            boolean open = QUESTION_OPEN.equals(n.getNodeStatus());
            // 물러난 턴의 질문은 그 대화에도 없다.
            if (participates(s, person) && (!open || laterQuestions(s.getSessionId(), person, QUESTION_OPEN).stream()
                    .anyMatch(q -> q.getNodeId().equals(n.getNodeId())))) {
                out.add(new HandedCard(s.getSessionId(), s.getTitle(), w.getWorkflowId(),
                        readNode(n.getNodeName(), bodyOf(n.getNodeId())), n.getVisibility(), w.getTriggerId() != null,
                        SessionListFeed.millis(open || n.getNodeEnd() == null ? n.getNodeStart() : n.getNodeEnd())));
            }
        }
        return out;
    }

    private static void newer(List<Object[]> found, ToCheck.Why reason, Map<String, ToCheck.Why> why,
                              Map<String, Long> at) {
        for (Object[] row : found) {
            String id = (String) row[0];
            long when = SessionListFeed.millis((LocalDateTime) row[1]);
            Long known = at.get(id);
            if (known == null || when > known) {
                at.put(id, when);
                why.merge(id, reason, (had, now) -> had == ToCheck.Why.WAITING ? had : now);
            }
        }
    }

    // 이 사람을 기다리기 시작한 때. 이 사람을 기다리지 않으면 null.
    private Long askedAt(String sessionId, String person) {
        QuringWorkflow run = workflows.latestRuns(sessionId, PageRequest.of(0, 1)).stream()
                .filter(w -> STATUS_RUNNING.equals(w.getWorkflowStatus())).findFirst().orElse(null);
        if (run == null) {
            return null;
        }
        return nodes.findByWorkflow(run.getWorkflowId()).stream().filter(DbSessionStore::waitsOnPerson).findFirst()
                .filter(n -> !onlyRequester(n.getVisibility()) || person.equals(run.getUserId()))
                .map(n -> SessionListFeed.millis(n.getNodeStart())).orElse(null);
    }

    /**
     * 그 사람이 일으켜 지금 도는 턴의 바로 앞 — {@link #attach} 의 {@code afterSeq} 로 주면 그 턴의 처음부터 받는다. 그런 턴이 없으면 빈 값.
     */
    Optional<Long> beforeRunningTurn(String sessionId, String person) {
        return tx.execute(status -> workflows.latestRuns(sessionId, PageRequest.of(0, 1)).stream()
                .filter(w -> STATUS_RUNNING.equals(w.getWorkflowStatus()) && person.equals(w.getUserId())).findFirst()
                .map(w -> events.countVisibleBefore(sessionId, w.getWorkflowId(), viewerOf(person))
                        << SessionFeed.SUB_BITS));
    }

    @Override
    public Optional<Long> markRead(String sessionId, String person, Long at) {
        long now = clock.millis();
        Marked marked = tx.execute(status -> {
            QuringSession s = sessions.findById(sessionId).filter(found -> participates(found, person)).orElse(null);
            if (s == null) {
                return null;
            }
            materialize(s);
            // 초까지만 두는 DBMS(MySQL)는 말의 때를 반올림해, 방금 온 말이 지금보다 뒤에 설 수 있다 — 거기까지는 읽을 수 있어야 한다.
            // 도는 턴의 말과 공유는 Session 의 갱신 시각을 옮기지 않으므로 따로 본다.
            LocalDateTime word = events.lastWordAt(sessionId);
            long latest = Math.max(Math.max(now, SessionListFeed.millis(s.getUpdatedAt())),
                    word == null ? now : SessionListFeed.millis(word));
            long upTo = at == null ? latest : Math.min(at, latest);
            boolean moved = members.advanceRead(sessionId, person,
                    LocalDateTime.ofInstant(Instant.ofEpochMilli(upTo), ZoneOffset.UTC)) > 0;
            return new Marked(moved, members.findOne(sessionId, person).orElse(null));
        });
        if (marked == null || marked.row() == null) {
            return Optional.empty();
        }
        if (marked.moved()) {
            listFeed.read(marked.row());
        }
        LocalDateTime stored = marked.row().getReadAt();
        return Optional.of(stored == null ? now : SessionListFeed.millis(stored));
    }

    private record Marked(boolean moved, QuringSessionMember row) {
    }

    @Override
    public Optional<Boolean> pin(String sessionId, String person, boolean pinned) {
        Marked marked = tx.execute(status -> {
            QuringSession s = sessions.findById(sessionId).filter(found -> participates(found, person)).orElse(null);
            if (s == null) {
                return null;
            }
            materialize(s);
            boolean moved = (pinned ? members.pin(sessionId, person, now()) : members.unpin(sessionId, person)) > 0;
            if (pinned) {
                // 고정은 목록에 두겠다는 말이다.
                sessions.unfinish(sessionId);
            }
            return new Marked(moved, members.findOne(sessionId, person).orElse(null));
        });
        if (marked == null || marked.row() == null) {
            return Optional.empty();
        }
        if (marked.moved()) {
            listFeed.changed(List.of(marked.row()));
        }
        return Optional.of(marked.row().getPinnedAt() != null);
    }

    @Override
    public Runnable watchList(String person, Consumer<ListSignal> sink) {
        return listFeed.attach(person, sink);
    }

    @Override
    public void markListChanged(String sessionId) {
        listChanged(List.of(sessionId), null);
    }

    /**
     * 그 Session 들의 사람 참가자(와 막 나간 {@code also})의 목록 줄에 바뀜을 적고 이 인스턴스의 목록 스트림에 알린다. 다른 인스턴스는
     * 적힌 바뀜을 읽는다. 알리지 못해도 쓰기는 끝난 것이다.
     *
     * @param also 막 나간 사람. 없으면 null
     */
    void listChanged(Collection<String> sessionIds, String also) {
        if (sessionIds.isEmpty()) {
            return;
        }
        String left = also == null ? "" : also;
        try {
            List<QuringSessionMember> rows = tx.execute(status -> {
                members.mark(sessionIds, left);
                return members.markedOf(sessionIds, left);
            });
            listFeed.changed(rows);
        } catch (RuntimeException e) {
            log.warn("[session-list] 목록 줄의 바뀜을 적지 못했다: {}", e.toString());
        }
    }

    /** 사람이 말한 Session 은 그 사람이 그때까지 읽은 것이다. 알리지 못해도 말은 남았다. */
    void spoke(String sessionId, String person) {
        try {
            markRead(sessionId, person, null);
        } catch (RuntimeException e) {
            log.warn("[session-list] 말한 사람의 읽음 표시를 올리지 못했다: {}", e.toString());
        }
    }

    // 트리거나 앱이나 에이전트가 연 턴의 첫 말과 그들이 도는 턴에 보탠 말은 그 사람이 한 말이 아니다 — 읽은 것으로 치면 아직 읽지 않은 앞의
    // 답이 묻힌다. 기본 채팅이 사람의 말을 옮긴 것이면 SubSessions.seen 이 전한 데까지만 올린다.
    void spokeInTurn(String sessionId, String workflowId, String person, Entry.UserMessage said) {
        boolean putIn = putIn(sessionId, person, said.text());
        boolean openedForThem = !said.joined() && Boolean.TRUE.equals(tx.execute(status -> workflows.findById(workflowId)
                .map(w -> w.getTriggerId() != null || w.getStartedBy() != null).orElse(false)));
        if (!putIn && !openedForThem) {
            spoke(sessionId, person);
        }
    }

    // 바깥 에이전트의 말은 적어 둔 것을 꺼내 쓴다 — 말 하나에 한 번만 부른다.
    private boolean putIn(String sessionId, String person, String text) {
        return text != null && (putInWords.take(sessionId, person, text) || ofAgent(text)
                || OpenableAddresses.isAppNotice(text));
    }

    @Override
    public List<StoredEntry> entries(String sessionId, String person, String beforeEntryId, int limit) {
        String viewer = viewerOf(person);
        return tx.execute(status -> {
            long position = Long.MAX_VALUE;
            if (beforeEntryId != null && !beforeEntryId.isBlank()) {
                // 스트림 id 는 말이면 그 사건의 키 그대로, Node 면 그 Node 의 키를 거쳐 찾는다.
                List<String> targets = new ArrayList<>(nodes.idsBySource(sessionId, beforeEntryId));
                targets.add(beforeEntryId);
                List<Long> found = events.positionsOf(sessionId, targets, ORIGINS, viewer);
                if (found.isEmpty()) {
                    throw new IllegalArgumentException("no such entry in this session");
                }
                position = found.get(0);
            }
            List<Placed> placed = new ArrayList<>();
            for (Object[] row : events.placedBefore(sessionId, ORIGINS, position, viewer, PageRequest.of(0, limit))) {
                placed.add(new Placed((String) row[0], (String) row[1], ((Number) row[2]).longValue()));
            }
            List<StoredEntry> out = new ArrayList<>();
            Map<Placed, StoredEntry> read = read(sessionId, placed);
            for (Placed p : placed) {
                StoredEntry entry = read.get(p);
                if (entry != null) {
                    out.add(entry);
                }
            }
            Collections.reverse(out);
            return out;
        });
    }

    @Override
    public List<StoredEntry> turnEntries(String sessionId, String workflowId, String person) {
        String viewer = viewerOf(person);
        return tx.execute(status -> {
            if (sessions.findById(sessionId).filter(s -> participates(s, person)).isEmpty()) {
                return List.<StoredEntry>of();
            }
            return standing(sessionId, events.placedIn(sessionId, workflowId, ORIGINS, viewer));
        });
    }

    @Override
    public List<StoredEntry> turnNow(String sessionId, String workflowId, String person) {
        String viewer = viewerOf(person);
        return tx.execute(status -> {
            if (sessions.findById(sessionId).filter(s -> participates(s, person)).isEmpty()) {
                return List.<StoredEntry>of();
            }
            List<Object[]> rows = new ArrayList<>();
            chunks(nodes.plansAndRunningCalls(workflowId)).forEach(ids ->
                    rows.addAll(events.placedAt(sessionId, workflowId, ids, ORIGINS, viewer)));
            return standing(sessionId, rows);
        });
    }

    // 놓인 차례대로, 물러난 것은 빼고.
    private List<StoredEntry> standing(String sessionId, List<Object[]> rows) {
        List<Placed> placed = new ArrayList<>();
        for (Object[] row : rows) {
            placed.add(new Placed((String) row[0], (String) row[1], ((Number) row[2]).longValue()));
        }
        Map<Placed, StoredEntry> read = read(sessionId, placed);
        List<StoredEntry> out = new ArrayList<>();
        for (Placed p : placed) {
            StoredEntry entry = read.get(p);
            if (entry != null && !entry.retracted()) {
                out.add(entry);
            }
        }
        return out;
    }

    private static String viewerOf(String person) {
        return person == null ? NO_VIEWER : person;
    }

    /** 사건 번호 자리에 놓인 말·Node — 사건이 가리키는 {@code (workflow, target)} 와 그 처음 사건의 번호. */
    private record Placed(String workflowId, String targetId, long position) {
    }

    /**
     * 놓인 말·Node 의 지금(완료됐으면 완료된) 모양. 글이 없는 것은 빠진다. 보이는 범위는 처음 사건의 범위이고, 공유된 답은
     * Session 전체다.
     */
    private Map<Placed, StoredEntry> read(String sessionId, List<Placed> placed) {
        return read(sessionId, placed, new HashMap<>());
    }

    /** @param firsts 놓인 것마다 그 처음 사건의 번호를 여기 적는다 */
    private Map<Placed, StoredEntry> read(String sessionId, List<Placed> placed, Map<Placed, Long> firsts) {
        Map<Placed, StoredEntry> out = new HashMap<>();
        if (placed.isEmpty()) {
            return out;
        }
        Map<String, Set<String>> targetsOf = new LinkedHashMap<>();
        placed.forEach(p -> targetsOf.computeIfAbsent(p.workflowId(), k -> new LinkedHashSet<>()).add(p.targetId()));
        Map<String, List<QuringEvent>> eventsOf = new HashMap<>();
        for (QuringEvent e : eventsOf(sessionId, targetsOf)) {
            // 물린 자리는 그 말을 가리킬 뿐 그 말의 사건이 아니다 — 말의 때를 바꾸지 않는다.
            if (!QuringEvent.MESSAGES_RETRACTED.equals(e.getEventType())) {
                eventsOf.computeIfAbsent(e.getWorkflowId() + "\n" + e.getTargetId(), k -> new ArrayList<>()).add(e);
            }
        }
        Map<String, QuringWorkflow> runs = workflowsOf(placed.stream().map(Placed::workflowId).toList());
        Cut cut = cutOf(sessionId);
        String owner = sessions.findById(sessionId).map(QuringSession::getUserId).orElse(null);
        List<String> nodeIds = new ArrayList<>();
        List<String> messageWorkflows = new ArrayList<>();
        for (Placed p : placed) {
            List<QuringEvent> of = eventsOf.getOrDefault(p.workflowId() + "\n" + p.targetId(), List.of());
            if (of.stream().anyMatch(e -> e.getEventType().startsWith("node."))) {
                nodeIds.add(p.targetId());
            } else {
                messageWorkflows.add(p.workflowId());
            }
        }
        Map<String, QuringNode> nodeRows = new HashMap<>();
        inChunks(nodeIds, nodes::findAllIn).forEach(n -> nodeRows.put(n.getNodeId(), n));
        Map<String, String> nodeBodies = texts.readMany(QuringTexts.NODE, nodeIds, QuringTexts.BODY);
        Map<String, Map<String, String>> said = texts.readFields(QuringTexts.WORKFLOW,
                new LinkedHashSet<>(messageWorkflows));
        for (Placed p : placed) {
            List<QuringEvent> of = eventsOf.getOrDefault(p.workflowId() + "\n" + p.targetId(), List.of());
            QuringWorkflow run = runs.get(p.workflowId());
            String status = run == null ? STATUS_RUNNING : run.getWorkflowStatus();
            String wireWorkflow = run == null || !TYPE_AGENT.equals(run.getWorkflowType()) ? null : p.workflowId();
            boolean requester = of.stream().anyMatch(e -> onlyRequester(e.getVisibility())
                    && !QuringEvent.isShare(e.getEventType()));
            boolean shared = of.stream().anyMatch(e -> QuringEvent.isShare(e.getEventType()));
            String visibility = requester && !shared ? REQUESTER : SESSION;
            long first = firstPosition(of, p.position());
            firsts.put(p, first);
            boolean retracted = cut.covers(p.workflowId(), first);
            if (nodeRows.containsKey(p.targetId())) {
                QuringNode node = nodeRows.get(p.targetId());
                String body = nodeBodies.get(node.getNodeId());
                // 물러난 Node(도구 호출·질문·파일…)는 답의 부분이라 화면에 접힐 것도 없다 — 읽기에 오지 않는다.
                if (body == null || retracted) {
                    continue;
                }
                Entry.Node read = readNode(node.getNodeName(), body);
                if (read == null) {
                    continue;
                }
                boolean completed = of.stream().anyMatch(e -> QuringEvent.NODE_COMPLETED.equals(e.getEventType()));
                out.put(p, new StoredEntry(wireWorkflow, read, completed, status,
                        Member.AGENT, agentIdOf(sessionId), visibility, false, writtenAt(of)));
            } else {
                String body = said.getOrDefault(p.workflowId(), Map.of()).get(p.targetId());
                if (body == null) {
                    continue;
                }
                Entry.Message message = shown(readMessage(body));
                boolean completed = of.stream()
                        .anyMatch(e -> QuringEvent.MESSAGE_COMPLETED.equals(e.getEventType()));
                boolean person = message instanceof Entry.UserMessage || message instanceof Entry.VoiceTalk;
                String author = message instanceof Entry.UserMessage m ? m.authorId()
                        : message instanceof Entry.VoiceTalk t ? t.authorId() : null;
                String authorId = person ? Optional.ofNullable(author).orElse(owner) : agentIdOf(sessionId);
                out.put(p, new StoredEntry(wireWorkflow, message, completed, wireWorkflow == null ? STATUS_COMPLETED
                        : status, person ? Member.PERSON : Member.AGENT, authorId, visibility, retracted,
                        writtenAt(of)));
            }
        }
        return out;
    }

    // Workflow 마다 그 키들을 가리키는 사건. 키는 자기 Workflow 안에서만 찾는다 — 키만으로 찾으면 대화 전체를 훑는다.
    private List<QuringEvent> eventsOf(String sessionId, Map<String, Set<String>> targetsOf) {
        List<QuringEvent> out = new ArrayList<>();
        List<String> together = new ArrayList<>();
        Set<String> targets = new LinkedHashSet<>();
        for (Map.Entry<String, Set<String>> of : targetsOf.entrySet()) {
            if (of.getValue().size() > IN_CHUNK) {
                // 키가 한 질의에 다 들지 않는 긴 턴은 나눠 묻지 않고 한 번에 읽는다.
                events.findOfWorkflow(sessionId, of.getKey()).stream()
                        .filter(e -> of.getValue().contains(e.getTargetId())).forEach(out::add);
                continue;
            }
            if (targets.size() + of.getValue().size() > IN_CHUNK) {
                out.addAll(events.findOfIn(sessionId, together, targets));
                together = new ArrayList<>();
                targets = new LinkedHashSet<>();
            }
            together.add(of.getKey());
            targets.addAll(of.getValue());
        }
        if (!targets.isEmpty()) {
            out.addAll(events.findOfIn(sessionId, together, targets));
        }
        return out;
    }

    // 공유 사건을 뺀 마지막 사건의 때 — 끝났으면 끝난 때다.
    private static Long writtenAt(List<QuringEvent> of) {
        return of.stream().filter(e -> !QuringEvent.isShare(e.getEventType()))
                .max(Comparator.comparingLong(QuringEvent::getEventNo))
                .map(e -> e.getCreatedAt().toInstant(ZoneOffset.UTC).toEpochMilli()).orElse(null);
    }

    // 말·Node 의 처음 사건 번호 — 공유 사건은 처음이 아니다. 다시 읽을 때 처음 사건이 읽은 범위 밖이어도 같은 값이다.
    private static long firstPosition(List<QuringEvent> of, long fallback) {
        return of.stream().filter(e -> !QuringEvent.isShare(e.getEventType())).mapToLong(QuringEvent::getEventNo)
                .min().orElse(fallback);
    }

    /**
     * 한 Session 의 물러난 자리. {@code whole} 은 통째로 물러난 Workflow, {@code from} 은 질문만 남긴 Workflow 의 접힌 자리(그 Workflow
     * 안에서 이 사건 번호부터 아래가 물러났다).
     */
    private record Cut(Set<String> whole, Map<String, Long> from) {

        static final Cut NONE = new Cut(Set.of(), Map.of());

        boolean covers(String workflowId, long position) {
            if (whole.contains(workflowId)) {
                return true;
            }
            Long at = from.get(workflowId);
            return at != null && position >= at;
        }

        boolean any() {
            return !whole.isEmpty() || !from.isEmpty();
        }
    }

    private Cut cutOf(String sessionId) {
        List<QuringWorkflow> retracted = workflows.findRetracted(sessionId);
        if (retracted.isEmpty()) {
            return Cut.NONE;
        }
        Set<String> whole = new HashSet<>();
        Map<String, Long> from = new HashMap<>();
        for (QuringWorkflow w : retracted) {
            if (w.getRetractedFrom() == null) {
                whole.add(w.getWorkflowId());
                continue;
            }
            long at = events.findOfIn(sessionId, List.of(w.getWorkflowId()), List.of(w.getRetractedFrom())).stream()
                    .filter(e -> !QuringEvent.isShare(e.getEventType()))
                    .mapToLong(QuringEvent::getEventNo).min().orElse(Long.MAX_VALUE);
            from.put(w.getWorkflowId(), at);
        }
        return new Cut(whole, from);
    }

    private Map<String, QuringWorkflow> workflowsOf(Collection<String> ids) {
        Map<String, QuringWorkflow> out = new HashMap<>();
        List<String> distinct = List.copyOf(new LinkedHashSet<>(ids));
        inChunks(distinct, workflows::findAllIn).forEach(w -> out.put(w.getWorkflowId(), w));
        return out;
    }

    @Override
    public Attachment attach(String sessionId, String person, long afterSeq, Consumer<FeedEvent> sink) {
        return attach(sessionId, person, afterSeq, 0, sink);
    }

    @Override
    public Attachment attachRecent(String sessionId, String person, int turns, Consumer<FeedEvent> sink) {
        return attach(sessionId, person, 0, turns, sink);
    }

    private Attachment attach(String sessionId, String person, long afterSeq, int turns, Consumer<FeedEvent> sink) {
        String viewer = viewerOf(person);
        SessionFeed feed = feed(sessionId);
        synchronized (feed.lock()) {
            feed.seedOnce(() -> maxEventNo(sessionId));
            // 다른 인스턴스가 쓴 사건까지 읽는다 — 이미 붙어 있는 구독자도 같은 곳까지 따라잡혀야 이 구독자와 어긋나지 않는다.
            long upTo = maxEventNo(sessionId);
            serve(sessionId, feed, upTo);
            long rankAfter = Math.max(0, afterSeq >> SessionFeed.SUB_BITS);
            Seen seen = reads.execute(status -> turns > 0 ? recentTurns(sessionId, viewer, upTo, turns)
                    : seenAfter(sessionId, viewer, rankAfter, upTo));
            List<FeedEvent> replay = reads.execute(status -> replay(sessionId, seen));
            StateView state = reads.execute(status -> stateView(sessionId));
            ViewerFeed viewerFeed = new ViewerFeed(viewer, Math.max(seen.last(), rankAfter), sink);
            long stateSeq = viewerFeed.nextLive();
            String shown = viewerFeed.stateFor(state.state(), state.owner());
            viewerFeed.noteState(shown);
            feed.subscribe(viewerFeed);
            return new Attachment(replay, shown, stateSeq, () -> feed.unsubscribe(viewerFeed),
                    seen.page() ? seen.before() << SessionFeed.SUB_BITS : 0);
        }
    }

    @Override
    public EventPage earlierEvents(String sessionId, String person, long upToSeq, int turns) {
        String viewer = viewerOf(person);
        return reads.execute(status -> {
            long asked = upToSeq >> SessionFeed.SUB_BITS;
            Long found = asked < 1 ? null : eventAt(sessionId, viewer, asked);
            long last = found != null || asked < 1 ? asked : events.countVisible(sessionId, Long.MAX_VALUE, viewer);
            if (last < 1) {
                return new EventPage(List.of(), 0);
            }
            long upTo = found != null ? found : eventAt(sessionId, viewer, last);
            List<QuringEvent> page = events.findVisibleBetween(sessionId, startOfTurns(sessionId, viewer, upTo, turns),
                    upTo, viewer);
            // 두 인스턴스가 같은 번호를 받은 자리면 순번이 어느 것을 가리키는지 번호로는 모른다 — 센다.
            boolean shared = page.size() > 1 && page.get(page.size() - 2).getEventNo() == upTo;
            Seen seen = new Seen(page, shared ? events.countVisible(sessionId, page.get(0).getEventNo(), viewer)
                    : last - page.size(), true);
            return new EventPage(replay(sessionId, seen), seen.before() << SessionFeed.SUB_BITS);
        });
    }

    /**
     * 이 사람이 이어서 본 사건들. 스트림의 번호는 사건 번호가 아니라 이 사람이 본 사건의 순번이다 — 숨긴 사건이 번호의 빈틈으로 드러나지 않게.
     *
     * @param before 이 사건들 앞에서 이 사람이 본 사건의 수
     * @param page   앞을 남긴 쪽인가. 아니면 {@code before} 까지는 읽는 쪽이 이미 가졌다
     */
    private record Seen(List<QuringEvent> events, long before, boolean page) {

        long last() {
            return before + events.size();
        }
    }

    // 이 사람이 rank 번째로 본 사건의 번호. 그만큼 보지 않았으면 null.
    private Long eventAt(String sessionId, String viewer, long rank) {
        return rank > Integer.MAX_VALUE ? null
                : events.visibleEventNos(sessionId, viewer, PageRequest.of((int) rank - 1, 1)).stream().findFirst()
                        .orElse(null);
    }

    // upTo 까지에서 마지막 턴 turns 개. 도는 턴의 처음을 빼면 화면이 쉬는 대화로 읽으므로 거기까지 내려간다.
    private Seen recentTurns(String sessionId, String viewer, long upTo, int turns) {
        Long running = events.firstOfRunning(sessionId, viewer);
        long start = startOfTurns(sessionId, viewer, upTo, turns);
        long from = running == null ? start : Math.min(start, running);
        return new Seen(events.findVisibleBetween(sessionId, from, upTo, viewer),
                events.countVisible(sessionId, from, viewer), true);
    }

    // 이 사람이 rankAfter 번째로 본 사건 뒤, upTo 까지. 본 것보다 큰 순번이면 뒤에 아무것도 없다.
    private Seen seenAfter(String sessionId, String viewer, long rankAfter, long upTo) {
        if (rankAfter == 0) {
            return new Seen(visibleAfter(sessionId, viewer, 0, upTo), 0, false);
        }
        Long after = eventAt(sessionId, viewer, rankAfter);
        if (after == null || after > upTo) {
            return new Seen(List.of(), events.countVisible(sessionId, upTo + 1, viewer), false);
        }
        boolean shared = events.findVisibleBetween(sessionId, after, after, viewer).size() > 1;
        return new Seen(visibleAfter(sessionId, viewer, after, upTo),
                shared ? events.countVisible(sessionId, after + 1, viewer) : rankAfter, false);
    }

    private List<QuringEvent> visibleAfter(String sessionId, String viewer, long after, long upTo) {
        return events.findVisibleAfter(sessionId, after, viewer).stream().filter(e -> e.getEventNo() <= upTo).toList();
    }

    /**
     * {@code upTo} 까지에서 {@code viewer} 에게 보이는 마지막 턴 {@code turns} 개의 처음 사건 번호. 뒤에서부터 필요한 만큼만 읽는다 — 대화가
     * 길어도 읽는 양이 같다.
     */
    private long startOfTurns(String sessionId, String viewer, long upTo, int turns) {
        Set<String> met = new LinkedHashSet<>();
        long reached = upTo;
        for (int size = Math.max(EVENTS_AT_ONCE, turns * 8); ; size *= 2) {
            List<Object[]> rows = events.latestVisible(sessionId, reached, viewer, PageRequest.of(0, size));
            rows.forEach(row -> met.add((String) row[1]));
            boolean all = rows.size() < size;
            if (!all) {
                reached = ((Number) rows.get(rows.size() - 1)[0]).longValue();
            }
            if (!all && met.size() < turns) {
                continue;
            }
            // 만난 턴도 처음이 아직 읽지 않은 앞에 있으면, 만나지 못한 턴이 그보다 뒤에서 시작했을 수 있다 — 읽은 데서 시작한 턴만 센다.
            long read = all ? 0 : reached;
            List<Long> starts = inChunks(List.copyOf(met), ids -> events.turnStarts(sessionId, ids, viewer)).stream()
                    .filter(start -> start > read).sorted(Comparator.reverseOrder()).limit(turns).toList();
            if (all || starts.size() == turns) {
                return starts.isEmpty() ? 1 : starts.get(starts.size() - 1);
            }
        }
    }

    // 락 안에서. 구독자 모두를 사건 기록의 upTo 번까지 따라잡게 한다 — 이미 받은 사건은 다시 내지 않는다.
    private void serve(String sessionId, SessionFeed feed, long upTo) {
        long after = feed.head();
        if (upTo <= after) {
            feed.serveTo(upTo);
            return;
        }
        List<ViewerFeed> viewers = feed.viewers();
        if (!viewers.isEmpty()) {
            Map<String, Seen> seenByPerson = new HashMap<>();
            Map<String, List<FeedEvent>> eventsByPerson = new HashMap<>();
            for (ViewerFeed viewer : viewers) {
                String person = viewer.person();
                Seen seen = seenByPerson.computeIfAbsent(person, p -> reads.execute(status ->
                        new Seen(visibleAfter(sessionId, p, after, upTo),
                                after == 0 ? 0 : events.countVisible(sessionId, after + 1, p), false)));
                viewer.serve(eventsByPerson.computeIfAbsent(person,
                        p -> reads.execute(status -> replay(sessionId, seen))), seen.last());
            }
            StateView state = reads.execute(status -> stateView(sessionId));
            for (ViewerFeed viewer : viewers) {
                viewer.serveState(state.state(), state.owner());
            }
        }
        feed.serveTo(upTo);
    }

    /** 이 인스턴스에 붙은 스트림이 있는 Session 의 id. 다른 인스턴스가 쓴 것을 따라잡을 후보다. */
    List<String> watchedSessions() {
        List<String> watched = new ArrayList<>();
        feeds.forEach((id, feed) -> {
            if (feed.hasViewers()) {
                watched.add(id);
            }
        });
        return watched;
    }

    /** Session 마다 사건 기록의 가장 큰 번호 — Session 수와 상관없이 질의 하나다. 읽을 수 없는 Session(지워졌다)은 빠진다. */
    Map<String, Long> eventHeads(Collection<String> sessionIds) {
        Map<String, Long> heads = new HashMap<>();
        if (sessionIds.isEmpty()) {
            return heads;
        }
        tx.executeWithoutResult(status -> {
            for (Object[] row : events.eventHeads(sessionIds)) {
                if (row[1] instanceof Number n) {
                    heads.put((String) row[0], n.longValue());
                }
            }
        });
        return heads;
    }

    /**
     * 다른 인스턴스가 이 Session 에 {@code head} 번까지 썼다는 신호 — 붙은 스트림이 그 사건을 기록에서 읽어 받는다.
     *
     * @return 따라잡을 것이 있었으면 true
     */
    boolean catchUp(String sessionId, long head) {
        SessionFeed feed = feeds.get(sessionId);
        if (feed == null) {
            return false;
        }
        synchronized (feed.lock()) {
            if (feed.head() < head && feed.hasViewers()) {
                serve(sessionId, feed, head);
                return true;
            }
            return false;
        }
    }

    private SessionFeed feed(String sessionId) {
        return feeds.computeIfAbsent(sessionId, id -> new SessionFeed((feed, upTo) -> serve(id, feed, upTo)));
    }

    boolean participates(QuringSession s, String person) {
        if (person == null || s.getDeletedAt() != null) {
            return false;
        }
        if (s.getRoomKind() == null) {
            return activeMembers(s).stream().anyMatch(m -> m.isPerson() && m.id().equals(person));
        }
        return !roomsClosed.test(person) && inRoom(s, person);
    }

    /** {@link #participates} 에서 방이 닫힌 사람인지를 뺀 것 — 그것을 이미 본 쪽이 줄마다 부른다. */
    boolean inRoom(QuringSession s, String person) {
        boolean active = members.findOne(s.getSessionId(), person)
                .filter(m -> Member.PERSON.equals(m.getKind()) && m.getLeftAt() == null).isPresent();
        return active && (s.getAudienceGroupId() == null || audience.test(s.getAudienceGroupId(), person));
    }

    private SessionInfo info(QuringSession s, String person) {
        return infos(List.of(s), person).get(0);
    }

    // 답·읽음·고정은 줄마다 묻지 않는다 — 상태만, 그것도 도는 실행이 있는 줄만 하나씩 읽는다.
    List<SessionInfo> infos(List<QuringSession> rows, String person) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> ids = rows.stream().map(QuringSession::getSessionId).toList();
        Map<String, Long> answered = new HashMap<>();
        Map<String, Long> said = new HashMap<>();
        Map<String, Long> fired = new HashMap<>();
        Map<String, QuringSessionMember> marks = new HashMap<>();
        Set<String> running = new HashSet<>();
        for (List<String> chunk : chunks(ids)) {
            running.addAll(workflows.runningIn(chunk));
            for (Object[] row : workflows.answeredAt(chunk, person)) {
                if (row[1] instanceof LocalDateTime at) {
                    answered.put((String) row[0], SessionListFeed.millis(at));
                }
            }
            for (Object[] row : workflows.saidAt(chunk, person)) {
                if (row[1] instanceof LocalDateTime at) {
                    said.put((String) row[0], SessionListFeed.millis(at));
                    answered.merge((String) row[0], SessionListFeed.millis(at), Math::max);
                }
            }
            for (Object[] row : workflows.triggerAnsweredAt(chunk, person)) {
                if (row[1] instanceof LocalDateTime at) {
                    fired.put((String) row[0], SessionListFeed.millis(at));
                }
            }
            // 끝난 뒤 공유한 남의 답은 공유한 때부터 새 내용이다.
            for (Object[] row : events.sharedAnswerAt(chunk, person)) {
                if (row[1] instanceof LocalDateTime at) {
                    answered.merge((String) row[0], SessionListFeed.millis(at), Math::max);
                }
            }
            members.rowsOf(person, chunk).forEach(m -> marks.put(m.getSessionId(), m));
        }
        List<SessionInfo> out = new ArrayList<>();
        for (QuringSession s : rows) {
            long updated = s.getUpdatedAt().toInstant(ZoneOffset.UTC).toEpochMilli();
            QuringSessionMember mark = marks.get(s.getSessionId());
            Long readAt = mark == null || mark.getReadAt() == null ? null : SessionListFeed.millis(mark.getReadAt());
            String state = running.contains(s.getSessionId()) ? stateOf(s.getSessionId(), person) : "idle";
            out.add(new SessionInfo(s.getSessionId(), state, updated,
                    cursorTime(s.getUpdatedAt()) + ":" + s.getSessionId(), s.getUserId(), s.getTitle(),
                    s.getSessionStart().toInstant(ZoneOffset.UTC).toEpochMilli(), answered.get(s.getSessionId()),
                    readAt, mark != null && mark.getPinnedAt() != null, mark == null ? null : mark.getGroupId(),
                    s.getRoomKind() != null, said.get(s.getSessionId()), fired.get(s.getSessionId())));
        }
        return out;
    }

    private static List<List<String>> chunks(List<String> ids) {
        List<List<String>> out = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += IN_CHUNK) {
            out.add(ids.subList(from, Math.min(from + IN_CHUNK, ids.size())));
        }
        return out;
    }

    private static boolean waitsOnPerson(QuringNode n) {
        return KIND_QUESTION.equals(n.getNodeName()) && n.getNodeEnd() == null
                || KIND_CONFIRMATION.equals(n.getNodeName()) && CONFIRMATION_WAITING.equals(n.getNodeStatus());
    }

    /** @param owner 질문·확인 대기가 요청자만 보는 Node 면 그 사람. 아니면 null */
    private record StateView(String state, String owner) {
    }

    // 도는 Workflow 가 있으면 running, 그 Workflow 가 사람의 답을 기다리는 질문이나 쓰기 확인이 있으면 asking. 도는 Workflow 가 없으면 idle.
    private StateView stateView(String sessionId) {
        List<QuringWorkflow> latest = workflows.latestRuns(sessionId, PageRequest.of(0, 1));
        if (latest.isEmpty() || !STATUS_RUNNING.equals(latest.get(0).getWorkflowStatus())) {
            return new StateView("idle", null);
        }
        QuringWorkflow run = latest.get(0);
        QuringNode asking = nodes.findByWorkflow(run.getWorkflowId()).stream()
                .filter(DbSessionStore::waitsOnPerson).findFirst()
                .orElse(null);
        if (asking == null) {
            return new StateView("running", null);
        }
        return new StateView("asking", onlyRequester(asking.getVisibility()) ? run.getUserId() : null);
    }

    // 남이 일으킨 Workflow 의 질문 대기는 이 사람에게 그냥 running 이다 — 무엇을 묻는지는 물론 묻고 있다는 것도 말하지 않는다.
    private String stateOf(String sessionId, String person) {
        StateView view = stateView(sessionId);
        return "asking".equals(view.state()) && view.owner() != null && !view.owner().equals(person) ? "running"
                : view.state();
    }

    /**
     * 그 사건들을 번호 순서대로 다시 만들어 이 사람의 순번을 단다 — 말·Node 는 지금(완료됐으면 완료된) 모양이다. 한 말·Node 의 시작·완료가 둘 다
     * 들었으면 완료 하나로 낸다. 공유한 답은 처음 사건(요청한 사람 것)과 별개로 공유 사건에서 모두에게 나타난다. 쪽이면 말·Node 는 처음 사건이
     * 있는 쪽에만 선다 — 앞쪽의 것이 뒤에 끝나도 두 쪽에 나뉘지 않는다.
     */
    private List<FeedEvent> replay(String sessionId, Seen seen) {
        Map<Long, Long> ranks = new HashMap<>();
        long rank = seen.before();
        for (QuringEvent e : seen.events()) {
            ranks.put(e.getEventNo(), ++rank);
        }
        long pageFrom = seen.page() && !seen.events().isEmpty() ? seen.events().get(0).getEventNo() : 0;
        return replay(sessionId, seen.events(), pageFrom).stream()
                .map(e -> new FeedEvent(ranks.get(e.seq() >> SessionFeed.SUB_BITS) << SessionFeed.SUB_BITS, e.event(),
                        e.state(), e.workflowStatus(), e.owner(), e.retracted(), e.at()))
                .toList();
    }

    private List<FeedEvent> replay(String sessionId, List<QuringEvent> found, long pageFrom) {
        List<FeedEvent> out = new ArrayList<>();
        if (found.isEmpty()) {
            return out;
        }
        Map<String, QuringWorkflow> runs = workflowsOf(found.stream().map(QuringEvent::getWorkflowId)
                .filter(Objects::nonNull).toList());
        Set<String> quiet = quietAmong(runs.values());
        // 말·Node 마다 처음 사건 중 낼 것 하나(완료가 있으면 완료, 없으면 시작)와 공유 사건.
        Map<String, QuringEvent> origin = new LinkedHashMap<>();
        List<QuringEvent> shares = new ArrayList<>();
        List<Placed> targets = new ArrayList<>();
        for (QuringEvent e : found) {
            String type = e.getEventType();
            QuringWorkflow run = runs.get(e.getWorkflowId());
            String owner = onlyRequester(e.getVisibility()) && run != null ? run.getUserId() : null;
            if (QuringEvent.WORKFLOW_STARTED.equals(type)) {
                out.add(new FeedEvent(e.getEventNo() << SessionFeed.SUB_BITS,
                        new OrchestratorEvent.WorkflowStarted(e.getWorkflowId()), null, null, owner));
            } else if (QuringEvent.WORKFLOW_COMPLETED.equals(type)) {
                out.add(new FeedEvent(e.getEventNo() << SessionFeed.SUB_BITS,
                        new OrchestratorEvent.WorkflowCompleted(e.getWorkflowId(),
                                workflowStatus(run == null ? null : run.getWorkflowStatus()),
                                run == null ? null : run.getInterruptedReason(), null,
                                quiet.contains(e.getWorkflowId())),
                        null, null, owner));
            } else if (QuringEvent.MESSAGES_RETRACTED.equals(type)) {
                if (run != null) {
                    out.add(new FeedEvent(e.getEventNo() << SessionFeed.SUB_BITS, retractedFrom(run, e.getTargetId()),
                            null, null, owner));
                }
            } else if (QuringEvent.isShare(type)) {
                shares.add(e);
                targets.add(new Placed(e.getWorkflowId(), e.getTargetId(), e.getEventNo()));
            } else {
                String key = e.getWorkflowId() + "\n" + e.getTargetId();
                QuringEvent kept = origin.get(key);
                if (kept == null || type.endsWith(".completed")) {
                    if (kept == null) {
                        targets.add(new Placed(e.getWorkflowId(), e.getTargetId(), e.getEventNo()));
                    }
                    origin.put(key, e);
                }
            }
        }
        Map<String, StoredEntry> content = new HashMap<>();
        Map<Placed, Long> firsts = new HashMap<>();
        read(sessionId, targets, firsts).forEach((p, stored) -> content.put(p.workflowId() + "\n" + p.targetId(), stored));
        if (pageFrom > 0) {
            firsts.forEach((p, first) -> {
                if (first < pageFrom) {
                    origin.remove(p.workflowId() + "\n" + p.targetId());
                }
            });
        }
        for (QuringEvent e : origin.values()) {
            StoredEntry stored = content.get(e.getWorkflowId() + "\n" + e.getTargetId());
            if (stored == null) {
                continue;
            }
            QuringWorkflow run = runs.get(e.getWorkflowId());
            String owner = onlyRequester(e.getVisibility()) && run != null ? run.getUserId() : null;
            OrchestratorEvent event = e.getEventType().endsWith(".completed") || pageFrom > 0 && stored.completed()
                    ? new OrchestratorEvent.EntryCompleted(stored.workflowId(), stored.entry())
                    : new OrchestratorEvent.EntryStarted(stored.workflowId(), stored.entry());
            out.add(new FeedEvent(e.getEventNo() << SessionFeed.SUB_BITS, event, null, stored.workflowStatus(),
                    owner, stored.retracted(), stored.at()));
        }
        for (QuringEvent e : shares) {
            StoredEntry stored = content.get(e.getWorkflowId() + "\n" + e.getTargetId());
            if (stored != null) {
                out.add(new FeedEvent(e.getEventNo() << SessionFeed.SUB_BITS,
                        new OrchestratorEvent.EntryCompleted(stored.workflowId(), stored.entry()), null,
                        stored.workflowStatus(), null, stored.retracted(), stored.at()));
            }
        }
        out.sort(Comparator.comparingLong(FeedEvent::seq));
        return out;
    }

    // 소식이 연 턴만 말없이 끝난다 — 그런 턴이 없는 쪽은 묻지 않는다.
    private Set<String> quietAmong(Collection<QuringWorkflow> runs) {
        List<String> told = runs.stream().filter(run -> SubSessionStore.STARTED_BY_REPORT.equals(run.getStartedBy())
                && STATUS_COMPLETED.equals(run.getWorkflowStatus())).map(QuringWorkflow::getWorkflowId).toList();
        Set<String> out = new HashSet<>();
        chunks(told).forEach(chunk -> out.addAll(nodes.quietAmong(chunk)));
        return out;
    }

    static boolean isAppNotice(String text) {
        return text != null && OpenableAddresses.isAppNotice(text);
    }

    // 비었거나 session 이면 Session 전체가 본다. 모르는 범위는 더 새 버전이 적은 것이다 — 넓게 읽지 않고 요청자에게만 보인다.
    static boolean onlyRequester(String visibility) {
        return visibility != null && !SESSION.equals(visibility);
    }

    /** 이 버전이 모르는 종류면 null — 그 Node 하나를 읽기에서 뺀다. */
    private static Entry.Node readNode(String kind, String body) {
        return switch (kind) {
            case KIND_TOOL_CALL -> MessageJson.read(body, Entry.ToolCall.class);
            case KIND_QUESTION -> MessageJson.read(body, Entry.Question.class);
            case "compaction" -> MessageJson.read(body, Entry.Compaction.class);
            case "file" -> MessageJson.read(body, Entry.File.class);
            case "task" -> MessageJson.read(body, Entry.Task.class);
            case "failure" -> MessageJson.read(body, Entry.Failure.class);
            case "plan" -> MessageJson.read(body, Entry.Plan.class);
            case "canvas" -> MessageJson.read(body, Entry.Canvas.class);
            case "canvasLook" -> MessageJson.read(body, Entry.CanvasLook.class);
            case "followUps" -> MessageJson.read(body, Entry.FollowUps.class);
            case "dataResponse" -> MessageJson.read(body, Entry.DataResponse.class);
            case KIND_CONFIRMATION -> MessageJson.read(body, Entry.Confirmation.class);
            default -> null;
        };
    }

    private static Entry.Message readMessage(String body) {
        MessageJson.SaidBody said = MessageJson.read(body, MessageJson.SaidBody.class);
        return said.toMessage();
    }

    // 표시를 쓰기 전에 걷어내지 않던 때의 답과 그 자리에 문장을 세우던 때의 답이 저장돼 있다 — 운영의 기록은 고치지 않고 읽을 때 걷어낸다.
    private static Entry.Message shown(Entry.Message message) {
        if (!(message instanceof Entry.AgentMessage m)) {
            return message;
        }
        String text = NoReplyMark.withoutStored(m.text());
        return text == null || text.equals(m.text()) ? m : new Entry.AgentMessage(m.id(), text);
    }

    // 끊긴 Workflow 의 기록은 error 로 겹쳐 쓰므로 모르는 값은 실패로 읽는다.
    private static WorkflowStatus workflowStatus(String stored) {
        for (WorkflowStatus s : WorkflowStatus.values()) {
            if (s.wireName().equals(stored)) {
                return s;
            }
        }
        return WorkflowStatus.FAILED;
    }

    long maxEventNo(String sessionId) {
        Long max = reads.execute(status -> events.maxEventNo(sessionId));
        return max == null ? 0 : max;
    }

    /** 도는 Workflow 의 주인이 아닌 쪽도 쓰는 사건 번호 — 에이전트를 부르지 않은 말·시스템의 말, 공유와 물린 자리의 가장 큰 번호. */
    long maxPostedEventNo(String sessionId) {
        Long max = tx.execute(status -> events.maxPostedEventNo(sessionId));
        return max == null ? 0 : max;
    }

    // ===== 이어받기 =====

    /**
     * 사람의 다음 말이 Session 을 이어 열 때: 도는 중인데 소유 프로세스가 죽은 Workflow 를 끊긴 것으로 기록하고, 그 Workflow 가
     * 남긴 결과 없는 도구 호출을 "결과 미상"으로 채운다. 도는 중이고 소유자가 살아 있는 Workflow 가 있으면 건드리지 않는다.
     */
    private void takeOver(String sessionId) {
        cutOff(tx.execute(status -> workflows.orphanedOf(sessionId, staleSeconds)), REASON_OWNER_LOST);
        try {
            settleCutOffWorkflow(sessionId);
        } catch (DataIntegrityViolationException | ConcurrencyFailureException raced) {
            // 다른 인스턴스가 같은 Session 을 같은 순간 이어 열어 같은 칸을 먼저 채웠다 — 아래 복원이 그 줄을 읽는다.
            log.info("session {} was settled by another instance at the same time", sessionId);
        }
    }

    // 쓰기마다 자기 트랜잭션이다 — 같은 칸의 글을 읽은 영속성 컨텍스트가 지우고 다시 쓰는 문장과 한 트랜잭션에 있으면 낡은 줄을 갱신하려
    // 든다. 중간에 멈춰도 다음 이어 열기가 이어서 채운다(채워진 호출은 이미 짝이 맞고, Node 상태 바꾸기는 상태로 걸러진다).
    private void settleCutOffWorkflow(String sessionId) {
        QuringWorkflow run = tx.execute(status -> workflows.findLastRun(sessionId)
                .filter(w -> !STATUS_RUNNING.equals(w.getWorkflowStatus())).orElse(null));
        if (run == null) {
            return;
        }
        List<String> unanswered = unansweredCalls(tx.execute(status -> restoreAll(sessionId)));
        if (unanswered.isEmpty()) {
            return;
        }
        int seq = tx.execute(status -> nodes.maxSeq(run.getWorkflowId()));
        // 끊긴 Workflow 가 쓰던 보이는 범위를 그대로 따른다 — 결과 없는 호출을 채우는 Node 가 호출보다 넓게 보이면 안 된다.
        String runVisibility = tx.execute(status -> nodes.findByWorkflow(run.getWorkflowId()).stream()
                .anyMatch(n -> onlyRequester(n.getVisibility())) ? REQUESTER : null);
        for (String callId : unanswered) {
            seq++;
            LlmMessage unknown = LlmMessage.toolResult(callId, ToolResponse.error(ToolResponse.RESULT_UNKNOWN,
                    "The turn was cut off while this tool call was running, so its result is unknown: it may or may "
                            + "not have taken effect. It was not run again. Check the current state before repeating "
                            + "a write."));
            writeNode(sessionId, run.getWorkflowId(), UUID.randomUUID().toString(), seq, "llm-" + seq,
                    KIND_LLM_MESSAGE, STATUS_COMPLETED, MessageJson.write(unknown), null, null, runVisibility);
        }
        endOpenNodes(run.getWorkflowId());
    }

    // 결과가 붙지 않은 도구 호출의 id 를 호출 순서대로.
    private static List<String> unansweredCalls(List<LlmMessage> messages) {
        Set<String> pending = new LinkedHashSet<>();
        for (LlmMessage message : messages) {
            if (message.getToolCalls() != null) {
                for (ToolCall call : message.getToolCalls()) {
                    pending.add(call.getId());
                }
            }
            if (message.getToolCallId() != null) {
                pending.remove(message.getToolCallId());
            }
        }
        return List.copyOf(pending);
    }

    // 끊긴 Workflow 의 Node 가 돌고 있다고 말하지 않게 한다 — 도구 호출은 실패(결과 미상), 확인은 답 없이 멈춤, 서브에이전트는 실패로.
    private void endOpenNodes(String workflowId) {
        LocalDateTime ended = now();
        for (QuringNode row : tx.execute(status -> nodes.findByWorkflow(workflowId))) {
            if (KIND_TOOL_CALL.equals(row.getNodeName()) && "running".equals(row.getNodeStatus())) {
                Entry.ToolCall call = MessageJson.read(bodyOf(row.getNodeId()), Entry.ToolCall.class);
                Entry.ToolCall unknown = new Entry.ToolCall(call.id(), call.name(), call.arguments(), "failed",
                        ToolResponse.error(ToolResponse.RESULT_UNKNOWN, "The turn was cut off; the result is unknown."),
                        call.startedAt(), ended.toInstant(ZoneOffset.UTC), ToolResponse.RESULT_UNKNOWN, null,
                        call.parentId()).withSql(call.sql());
                rewriteNode(row.getNodeId(), "failed", MessageJson.write(unknown));
            } else if ("confirmation".equals(row.getNodeName()) && "waiting".equals(row.getNodeStatus())) {
                Entry.Confirmation waiting = MessageJson.read(bodyOf(row.getNodeId()), Entry.Confirmation.class);
                rewriteNode(row.getNodeId(), "cancelled", MessageJson.write(waiting.withState("cancelled")));
            } else if ("task".equals(row.getNodeName()) && "run".equals(row.getNodeStatus())) {
                Entry.Task task = MessageJson.read(bodyOf(row.getNodeId()), Entry.Task.class);
                rewriteNode(row.getNodeId(), "fail", MessageJson.write(task.withState("fail")));
            }
        }
    }

    // 끊긴 Workflow 를 닫는 쓰기는 스트림에 사건을 내지 않는다 — 상태와 본문만 바꾼다.
    private void rewriteNode(String nodeId, String nodeStatus, String body) {
        tx.executeWithoutResult(status -> nodes.findById(nodeId).ifPresent(node -> {
            node.setNodeStatus(nodeStatus);
            nodes.save(node);
            texts.write(QuringTexts.NODE, nodeId, QuringTexts.BODY, body);
        }));
    }

    private String bodyOf(String nodeId) {
        return tx.execute(status -> texts.read(QuringTexts.NODE, nodeId, QuringTexts.BODY));
    }

    private String cutOffWorkflowOf(String sessionId) {
        return workflows.findLastRun(sessionId)
                .filter(w -> STATUS_INTERRUPTED.equals(w.getWorkflowStatus()) && w.getInterruptedReason() != null)
                .map(QuringWorkflow::getWorkflowId).orElse(null);
    }

    /** 도는 중인데 소유 프로세스가 죽은 Workflow 전부를 끊긴 것으로 기록한다. @return 기록한 Workflow 수 */
    int interruptOrphaned() {
        return cutOff(tx.execute(status -> workflows.orphaned(staleSeconds)), REASON_OWNER_LOST);
    }

    /** 같은 이름의 이전 boot 가 돌리던 Workflow 를 끝낸다. @return 기록한 Workflow 수 */
    int interruptEarlierBoots(AgentInstance self) {
        return cutOff(tx.execute(status -> workflows.earlierBoots(self.instanceId(), self.bootId())),
                REASON_RESTARTED);
    }

    /**
     * Workflow 마다 끊긴 것으로 바꾸고 그 끝({@code workflow.completed})을 스트림 기록에 남긴다 — 열어 둔 화면이 새로 고치기 전에도
     * 그 턴이 끊긴 것을 안다. 다른 인스턴스가 먼저 바꾼 것은 사건을 남기지 않는다(그쪽이 남겼다).
     *
     * @return 이 호출이 끊긴 것으로 바꾼 수
     */
    private int cutOff(List<QuringWorkflow> candidates, String reason) {
        Set<String> touched = new LinkedHashSet<>();
        int cut = 0;
        for (QuringWorkflow run : candidates) {
            try {
                Boolean won = tx.execute(status -> {
                    boolean stopped = workflows.findById(run.getWorkflowId())
                            .filter(w -> STOP_REQUESTED.equals(w.getInterruptedReason())).isPresent();
                    if (workflows.interruptRunning(run.getWorkflowId(), run.getOwnerInstance(), run.getOwnerBootId(),
                            now(), stopped ? null : reason) == 0) {
                        return false;
                    }
                    Long max = events.maxEventNo(run.getSessionId());
                    events.save(event(run.getSessionId(), (max == null ? 0 : max) + 1, run.getWorkflowId(),
                            QuringEvent.WORKFLOW_COMPLETED, run.getWorkflowId(), run.getVisibility()));
                    touch(run.getSessionId());
                    return true;
                });
                if (Boolean.TRUE.equals(won)) {
                    touched.add(run.getSessionId());
                    cut++;
                }
            } catch (RuntimeException e) {
                // 한 턴을 못 적어도 다른 턴을 막지 않는다 — 다음 청소가 같은 턴을 다시 집는다(상태가 아직 running 이다).
                log.warn("could not record the cut-off of workflow {}: {}", run.getWorkflowId(), e.toString());
            }
        }
        if (!touched.isEmpty()) {
            listChanged(touched, null);
        }
        return cut;
    }

    // ===== 복원 =====

    /** Node 에 남은 모델 메시지·압축을 순서대로 다시 적용한 대화 — 보이는 범위와 상관없이 전부. 끊긴 Workflow 를 닫는 데만 쓴다. */
    private List<LlmMessage> restoreAll(String sessionId) {
        return replayMessages(nodes.findOfSession(sessionId, List.of(KIND_LLM_MESSAGE, KIND_LLM_COMPACTION)),
                new TreeMap<>());
    }

    /**
     * {@code viewer} 에게 보이는 Node 만으로 다시 적용한 대화 — 에이전트가 그 사람의 Workflow 에서 받는 기록이다. 물러난 Workflow 는
     * 빠지고, 질문만 남기고 물러난 Workflow 는 물린 자리 앞의 처음 사람 메시지들만 남는다. 어느 오케스트레이터가 돌린 턴이든 들어 있다.
     */
    private List<LlmMessage> restore(String sessionId, String viewer) {
        List<QuringNode> rows = nodes.findVisibleOfSession(sessionId, List.of(KIND_LLM_MESSAGE, KIND_LLM_COMPACTION),
                viewer);
        Set<String> whole = new HashSet<>();
        Set<String> questionOnly = new HashSet<>();
        workflows.findRetracted(sessionId)
                .forEach(w -> (w.getRetractedFrom() == null ? whole : questionOnly).add(w.getWorkflowId()));
        // 모델 메시지는 물린 자리를 모른다 — 질문만 남은 Workflow 도 물린 자리를 아는 화면의 말에서 짓는다.
        List<QuringNode> kept = whole.isEmpty() && questionOnly.isEmpty() ? rows
                : rows.stream().filter(r -> !whole.contains(r.getWorkflowId())
                        && !questionOnly.contains(r.getWorkflowId())).toList();
        return replayMessages(kept, told(sessionId, viewer, whole, questionOnly));
    }

    /**
     * 자기 기록을 쥐는 오케스트레이터가 돌린 턴들을 모델의 메시지로 — 그런 턴은 {@link #KIND_LLM_MESSAGE} 를 남기지 않아 화면의 말과
     * 단계에서 짓는다. 질문만 남기고 물러난 Workflow 도 누가 돌렸든 여기서 짓는다. Workflow 의 순서 → 그 턴의 메시지. 그런 턴이 없으면
     * 비어 있다.
     */
    private NavigableMap<Integer, List<LlmMessage>> told(String sessionId, String viewer, Set<String> retracted,
                                                         Set<String> questionOnly) {
        Map<String, Integer> seqOf = new LinkedHashMap<>();
        for (QuringWorkflow w : workflows.findWithoutNodes(sessionId, TYPE_AGENT,
                List.of(KIND_LLM_MESSAGE, KIND_LLM_COMPACTION))) {
            if (!retracted.contains(w.getWorkflowId())) {
                seqOf.put(w.getWorkflowId(), w.getWorkflowSeq());
            }
        }
        workflowsOf(questionOnly).forEach((id, w) -> seqOf.put(id, w.getWorkflowSeq()));
        NavigableMap<Integer, List<LlmMessage>> out = new TreeMap<>();
        if (seqOf.isEmpty()) {
            return out;
        }
        List<Placed> placed = new ArrayList<>();
        for (Object[] row : inChunks(List.copyOf(seqOf.keySet()),
                ids -> events.placedInAny(sessionId, ids, ORIGINS, viewer))) {
            placed.add(new Placed((String) row[0], (String) row[1], ((Number) row[2]).longValue()));
        }
        Map<Placed, StoredEntry> read = read(sessionId, placed);
        Map<String, List<Entry>> entriesOf = new HashMap<>();
        for (Placed p : placed) {
            StoredEntry stored = read.get(p);
            if (stored != null && !stored.retracted()) {
                entriesOf.computeIfAbsent(p.workflowId(), k -> new ArrayList<>()).add(stored.entry());
            }
        }
        entriesOf.forEach((workflowId, entries) -> {
            List<LlmMessage> messages = EntryMessages.of(entries, questionOnly.contains(workflowId));
            if (!messages.isEmpty()) {
                out.put(seqOf.get(workflowId), messages);
            }
        });
        return out;
    }

    /**
     * @param told {@code rows} 에 없는 턴의 메시지, Workflow 의 순서로 — 제 순서의 자리에 끼운다
     */
    private List<LlmMessage> replayMessages(List<QuringNode> rows,
                                            NavigableMap<Integer, List<LlmMessage>> told) {
        Map<String, Integer> seqOf = new HashMap<>();
        if (!told.isEmpty()) {
            workflowsOf(rows.stream().map(QuringNode::getWorkflowId).distinct().toList())
                    .forEach((id, w) -> seqOf.put(id, w.getWorkflowSeq()));
        }
        int from = 0;
        Map<String, String> bodies = texts.readMany(QuringTexts.NODE,
                rows.stream().map(QuringNode::getNodeId).toList(), QuringTexts.BODY);
        List<LlmMessage> messages = new ArrayList<>();
        for (QuringNode row : rows) {
            int seq = seqOf.getOrDefault(row.getWorkflowId(), from);
            if (seq > from) {
                told.subMap(from, seq).values().forEach(messages::addAll);
                from = seq;
            }
            String body = bodies.get(row.getNodeId());
            if (body == null) {
                throw new IllegalStateException("Node 본문이 없다: " + row.getWorkflowId() + "#" + row.getNodeSeq());
            }
            if (KIND_LLM_MESSAGE.equals(row.getNodeName())) {
                messages.add(MessageJson.read(body, LlmMessage.class));
            } else {
                MessageJson.CompactionBody compaction = MessageJson.read(body, MessageJson.CompactionBody.class);
                int kept = Math.min(compaction.kept(), messages.size());
                List<LlmMessage> tail = new ArrayList<>(messages.subList(messages.size() - kept, messages.size()));
                messages.clear();
                messages.add(compaction.head());
                if (compaction.ack() != null) {
                    messages.add(compaction.ack());
                }
                messages.addAll(tail);
            }
        }
        told.tailMap(from, true).values().forEach(messages::addAll);
        return messages;
    }

    @Override
    public Optional<List<LlmMessage>> historyFor(String sessionId, String person) {
        return tx.execute(status -> {
            // 물러난 Workflow 가 있으면 열린 세션의 메모리는 화면에서 접힌 대화를 아직 쥐고 있다 — 저장소에서 다시 짓는다.
            if (nodes.countRequester(sessionId) == 0 && events.countRequesterMessages(sessionId) == 0
                    && workflows.countRetracted(sessionId) == 0) {
                return Optional.empty();
            }
            return Optional.of(pairedOnly(restore(sessionId, viewerOf(person))));
        });
    }

    @Override
    public List<LlmMessage> conversationOf(String sessionId, String person) {
        return tx.execute(status -> restore(sessionId, viewerOf(person)));
    }

    // ===== 질문 고치기 =====

    @Override
    public Retraction retract(String sessionId, String person, String entryId) {
        Retraction[] done = new Retraction[1];
        boolean told = writeNext(sessionId, null, eventNo -> {
            List<QuringEvent> said = events.findOf(sessionId, List.of(entryId)).stream()
                    .filter(e -> e.getEventType().startsWith("message.") && !QuringEvent.isShare(e.getEventType()))
                    .toList();
            if (said.isEmpty()) {
                done[0] = Retraction.refused(Retraction.Outcome.NOT_FOUND);
                return null;
            }
            QuringWorkflow base = workflows.findById(said.get(0).getWorkflowId()).orElse(null);
            if (base == null || said.stream().anyMatch(e -> onlyRequester(e.getVisibility()))
                    && !Objects.equals(person, base.getUserId())) {
                done[0] = Retraction.refused(Retraction.Outcome.NOT_FOUND);
                return null;
            }
            String body = texts.read(QuringTexts.WORKFLOW, base.getWorkflowId(), entryId);
            if (body == null) {
                done[0] = Retraction.refused(Retraction.Outcome.NOT_FOUND);
                return null;
            }
            if (!(readMessage(body) instanceof Entry.UserMessage message)) {
                done[0] = Retraction.refused(Retraction.Outcome.NOT_PERSON_MESSAGE);
                return null;
            }
            String author = message.authorId() != null ? message.authorId() : base.getUserId();
            // 턴을 연 말이거나 에이전트를 부르지 않은 말이면 그 Workflow 부터 통째로 — 보탠 말이면 그 턴은 질문을 남긴다.
            boolean opens = TYPE_POSTED.equals(base.getWorkflowType()) || !message.joined();
            List<QuringWorkflow> window = workflows.findBySessionId(sessionId).stream()
                    .filter(w -> w.getWorkflowSeq() > base.getWorkflowSeq()
                            || opens && w.getWorkflowSeq() == base.getWorkflowSeq())
                    // 보이스와 나눈 말은 고친 질문에 딸린 것이 아니다 — 물리면 에이전트가 더는 읽지 못한다.
                    .filter(w -> !isVoiceTalk(w))
                    .sorted(Comparator.comparingInt(QuringWorkflow::getWorkflowSeq)).toList();
            // 물리는 것은 자기 말과 자기 턴뿐이다 — 아래에 다른 사람의 말이나 턴이 있으면 그 사람의 대화도 함께 걷힌다.
            boolean othersBelow = !Objects.equals(person, author) || !Objects.equals(person, base.getUserId())
                    || window.stream().anyMatch(w -> w.getUserId() != null && !person.equals(w.getUserId()));
            if (othersBelow) {
                done[0] = Retraction.refused(Retraction.Outcome.OTHERS_WORDS);
                return null;
            }
            long basePosition = said.stream().mapToLong(QuringEvent::getEventNo).min().orElse(0);
            LocalDateTime now = now();
            int marked = 0;
            boolean moved = false;
            List<String> touched = new ArrayList<>();
            for (QuringWorkflow w : window) {
                touched.add(w.getWorkflowId());
                boolean changed = false;
                if (w.getRetractedAt() == null) {
                    w.setRetractedAt(now);
                    changed = true;
                }
                // 앞서 질문만 남기고 물러난 Workflow 가 이번 자리 안이면 이제 통째로 물러난다 — 처음 물러난 때는 그대로다.
                if (w.getRetractedFrom() != null) {
                    w.setRetractedFrom(null);
                    changed = true;
                }
                if (changed) {
                    workflows.save(w);
                    marked++;
                }
            }
            if (!opens) {
                touched.add(0, base.getWorkflowId());
                if (base.getRetractedAt() == null) {
                    base.setRetractedAt(now);
                    base.setRetractedFrom(entryId);
                    workflows.save(base);
                    marked++;
                } else if (base.getRetractedFrom() != null
                        && basePosition < cutOf(sessionId).from().getOrDefault(base.getWorkflowId(), Long.MAX_VALUE)) {
                    // 같은 턴 안에서 더 앞의 말을 고쳤다 — 접힌 자리만 앞으로 온다.
                    base.setRetractedFrom(entryId);
                    workflows.save(base);
                    moved = true;
                }
            }
            int messages = countMessagesFrom(sessionId, opens ? List.of() : List.of(base.getWorkflowId()),
                    window.stream().map(QuringWorkflow::getWorkflowId).toList(), basePosition);
            done[0] = new Retraction(Retraction.Outcome.RETRACTED, messages, marked, touched);
            if (marked == 0 && !moved) {
                return null;
            }
            // 사람의 말은 Session 전체에 보이므로 그 말을 가리키는 이 사건도 그렇다.
            events.save(event(sessionId, eventNo, base.getWorkflowId(), QuringEvent.MESSAGES_RETRACTED, entryId, null));
            return retractedFrom(base, entryId);
        });
        if (told) {
            announceMembersChanged(sessionId, null);
        }
        return done[0];
    }

    // 지금 물러나 있는 것으로 짓는다 — 다시 재생하면 그 뒤에 더 물러난 Workflow 도 실리지만, 그것도 접힐 것이다.
    private OrchestratorEvent retractedFrom(QuringWorkflow base, String entryId) {
        List<String> whole = workflows.findRetracted(base.getSessionId()).stream()
                .filter(w -> w.getRetractedFrom() == null && w.getWorkflowSeq() >= base.getWorkflowSeq()
                        && TYPE_AGENT.equals(w.getWorkflowType()))
                .sorted(Comparator.comparingInt(QuringWorkflow::getWorkflowSeq))
                .map(QuringWorkflow::getWorkflowId).toList();
        return new OrchestratorEvent.MessagesRetracted(base.getWorkflowId(), entryId, whole);
    }

    // 물린 자리 아래의 말 수 — 통째로 물러난 Workflow 의 말 전부와, 질문만 남긴 Workflow 에서 그 자리부터의 말.
    private int countMessagesFrom(String sessionId, List<String> partly, List<String> wholly, long from) {
        Set<String> counted = new HashSet<>();
        for (String workflowId : partly) {
            events.findOfWorkflow(sessionId, workflowId).stream()
                    .filter(e -> e.getEventType().startsWith("message.") && !QuringEvent.isShare(e.getEventType())
                            && e.getEventNo() >= from)
                    .forEach(e -> counted.add(workflowId + "\n" + e.getTargetId()));
        }
        for (String workflowId : wholly) {
            events.findOfWorkflow(sessionId, workflowId).stream()
                    .filter(e -> e.getEventType().startsWith("message.") && !QuringEvent.isShare(e.getEventType()))
                    .forEach(e -> counted.add(workflowId + "\n" + e.getTargetId()));
        }
        return counted.size();
    }

    // 보이는 범위가 호출과 결과 사이에서 갈렸어도 모델이 짝 없는 도구 호출·결과를 받지 않게 한다.
    private static List<LlmMessage> pairedOnly(List<LlmMessage> messages) {
        Set<String> answered = new LinkedHashSet<>();
        Set<String> called = new LinkedHashSet<>();
        for (LlmMessage m : messages) {
            if (m.getToolCallId() != null) {
                answered.add(m.getToolCallId());
            }
            if (m.getToolCalls() != null) {
                m.getToolCalls().forEach(c -> called.add(c.getId()));
            }
        }
        List<LlmMessage> out = new ArrayList<>();
        for (LlmMessage m : messages) {
            boolean orphanCall = m.getToolCalls() != null && m.getToolCalls().stream()
                    .anyMatch(c -> !answered.contains(c.getId()));
            boolean orphanResult = m.getToolCallId() != null && !called.contains(m.getToolCallId());
            if (!orphanCall && !orphanResult) {
                out.add(m);
            }
        }
        return out;
    }

    @Override
    public NumberedReading nextReading(String sessionId) {
        return tx.execute(status -> {
            sessions.raiseOrchestratorEpoch(sessionId);
            Long epoch = sessions.orchestratorEpoch(sessionId);
            EventPosition after = workflows.positions(sessionId, PageRequest.of(0, 1)).stream().findFirst().orElse(null);
            return epoch == null ? null : new NumberedReading(epoch, after);
        });
    }

    // ===== DbWorkflowLog 가 쓰는 쓰기 =====

    /** 이 프로세스가 돌리던 턴의 주인이 다른 프로세스가 됐다 — 그 턴의 기록은 이제 그쪽만 쓴다. */
    static final class TurnMoved extends RuntimeException {

        TurnMoved(String workflowId) {
            super("workflow " + workflowId + " belongs to another process now");
        }
    }

    /**
     * 도는 턴의 기록을 쓴다. 주인을 보는 것과 {@code write} 가 한 트랜잭션이라 그 사이에 주인이 바뀌지 않는다.
     *
     * @param reached 이 쓰기까지 하면 기록이 담는 오케스트레이터 이벤트의 자리. 번호로 읽지 않으면 null
     * @throws TurnMoved 이 프로세스가 주인이 아니다 — 아무것도 쓰지 않았다
     */
    void asOwner(String workflowId, EventPosition reached, Runnable write) {
        tx.executeWithoutResult(status -> {
            // 줄이 없거나 주인이 적히지 않은 턴은 옮겨 간 것이 아니다.
            int held = reached == null ? workflows.holdAsOwner(workflowId, instance.instanceId(), instance.bootId())
                    : workflows.holdAsOwnerAt(workflowId, instance.instanceId(), instance.bootId(), reached.life(),
                            reached.turn(), reached.seq());
            if (held == 0
                    && workflows.findById(workflowId).filter(w -> w.getOwnerInstance() != null).isPresent()) {
                throw new TurnMoved(workflowId);
            }
            write.run();
        });
    }

    /** @return 이 턴이 조용히 끝날 수 있는 첫 말({@link TurnStarter#quietFor}). 그럴 수 없으면 null */
    String startWorkflow(String sessionId, String workflowId, String initiatorId, long eventNo, String visibility) {
        Long trigger = nextTurnTrigger.remove(sessionId);
        TurnStarter starter = nextTurnStarter.remove(sessionId);
        String replyTo = initiatorId == null ? null : nextTurnReply.remove(new NextReply(sessionId, initiatorId));
        String before = continued.remove(workflowId);
        withNextSeq(() -> tx.executeWithoutResult(status -> {
            if (workflows.findById(workflowId).isPresent()) {
                return;
            }
            LocalDateTime now = now();
            workflows.save(QuringWorkflow.builder().workflowId(workflowId).sessionId(sessionId)
                    .workflowSeq(workflows.maxWorkflowSeq(sessionId) + 1).workflowType(TYPE_AGENT)
                    .workflowStatus(STATUS_RUNNING).workflowStart(now).ownerInstance(instance.instanceId())
                    .ownerBootId(instance.bootId()).userId(initiatorId).visibility(visibility)
                    .triggerId(trigger).startedBy(starter == null ? null : starter.startedBy())
                    .replyToId(replyTo).build());
            String reportTo = starter != null ? starter.reportTo() : before == null || reports == null ? null
                    : reports.findById(before).map(QuringSessionReport::getParentSessionId).orElse(null);
            // 턴의 줄과 함께 적는다 — 사이에 프로세스가 죽어 결과가 갈 곳을 잃는 턴이 없게.
            if (reportTo != null && reports != null) {
                if (starter != null && SubSessionStore.STARTED_BY_RESTART.equals(starter.startedBy())) {
                    reports.supersedeCutOff(sessionId, reportTo);
                }
                reports.save(QuringSessionReport.builder().parentSessionId(reportTo).sessionId(sessionId)
                        .workflowId(workflowId).reportStatus(QuringSessionReport.RUNNING).createdAt(now).build());
            }
            events.save(event(sessionId, eventNo, workflowId, QuringEvent.WORKFLOW_STARTED, workflowId, visibility));
            touch(sessionId);
        }));
        return starter == null ? null : starter.quietFor();
    }

    // Session 안의 순서 번호는 최대값 + 1 이다 — 다른 인스턴스가 같은 번호를 먼저 썼으면 새 최대값에서 다시 한다.
    static void withNextSeq(Runnable write) {
        for (int attempt = 1; ; attempt++) {
            try {
                write.run();
                return;
            } catch (DataIntegrityViolationException raced) {
                if (attempt >= SEQ_ATTEMPTS) {
                    throw raced;
                }
            }
        }
    }

    /**
     * 턴의 끝을 쓴다. 이미 끊긴 것으로 적힌 턴은 스스로 다 마쳤고 아직 아무도 이어 열지 않았을 때만 바꾼다 — 끝난 사실이 이긴다. 그 밖에는 끊긴
     * 대로 둔다: 늦게 깨어난 프로세스가 멈춘 턴을 오류나 까닭 없는 중지로 바꾸면 그 턴을 아무도 이어 열지 않는다.
     */
    void finishWorkflow(String workflowId, String workflowStatus, long eventNo) {
        tx.executeWithoutResult(status -> workflows.findById(workflowId).ifPresent(run -> {
            String sessionId = run.getSessionId();
            String visibility = run.getVisibility();
            boolean whole = STATUS_COMPLETED.equals(workflowStatus) && !workflows.continuedAfter(sessionId,
                    run.getWorkflowSeq(), SubSessionStore.STARTED_BY_RESTART);
            int written = whole ? workflows.end(workflowId, workflowStatus, now())
                    : workflows.endUnlessCut(workflowId, workflowStatus, now());
            if (written == 0) {
                return;
            }
            events.save(event(sessionId, eventNo, workflowId, QuringEvent.WORKFLOW_COMPLETED, workflowId, visibility));
            touch(sessionId);
        }));
    }

    // 목록은 마지막으로 움직인 순서다 — Workflow 가 시작하고 끝날 때 Session 의 바뀐 시각을 올린다.
    private void touch(String sessionId) {
        sessions.findById(sessionId).ifPresent(s -> {
            s.setUpdatedAt(now());
            // 말이나 턴이 선 대화는 끝낸 것이 아니다.
            s.setFinishedAt(null);
            sessions.save(s);
        });
    }

    @Override
    public boolean finish(String sessionId) {
        Integer finished = tx.execute(status -> sessions.finish(sessionId, now()));
        if (finished == null || finished == 0) {
            return false;
        }
        listChanged(List.of(sessionId), null);
        return true;
    }

    /**
     * 쓰기 실패를 그 Workflow 의 상태로 남긴다. 끊긴 것으로 적힌 것은 그대로 둔다 — 이어 여는 쪽도, 늦게 깨어난 이 프로세스가 멈출 턴을 찾는
     * 쪽도 그 상태로 안다.
     */
    void markWorkflow(String workflowId, String workflowStatus) {
        tx.executeWithoutResult(status -> workflows.markUnlessCut(workflowId, workflowStatus));
    }

    /**
     * 그 Workflow 의 말 하나를 쓴다 — 글은 Workflow 의 글({@code field_name} 이 말의 스트림 id)이다.
     *
     * @param startedEvent   이 쓰기가 말의 처음 시작 사건이면 그 번호, 아니면 null
     * @param completedEvent 이 쓰기가 말의 처음 완료 사건이면 그 번호, 아니면 null
     * @param visibility     사건의 보이는 범위({@link #REQUESTER}). 비면 Session 전체다
     */
    void writeMessage(String sessionId, String workflowId, Entry.Message message, Long startedEvent,
                      Long completedEvent, String visibility) {
        tx.executeWithoutResult(status -> {
            texts.write(QuringTexts.WORKFLOW, workflowId, message.id(), MessageJson.write(
                    MessageJson.SaidBody.of(message)));
            if (startedEvent != null) {
                events.save(event(sessionId, startedEvent, workflowId, QuringEvent.MESSAGE_STARTED, message.id(),
                        visibility));
            }
            if (completedEvent != null) {
                events.save(event(sessionId, completedEvent, workflowId, QuringEvent.MESSAGE_COMPLETED,
                        message.id(), visibility));
            }
            if ((startedEvent != null || completedEvent != null) && message instanceof Entry.UserMessage said
                    && said.joined()) {
                placeInRoom(sessionId, workflowId, said, visibility);
            }
        });
    }

    private void placeInRoom(String sessionId, String workflowId, Entry.UserMessage said, String visibility) {
        String place = placeOf(workflowId, said.id());
        if (sessions.findById(sessionId).filter(s -> s.getRoomKind() != null).isEmpty()
                || workflows.findById(place).isPresent()) {
            return;
        }
        LocalDateTime now = now();
        QuringWorkflow joined = QuringWorkflow.builder().workflowId(place).sessionId(sessionId)
                .workflowSeq(workflows.maxWorkflowSeq(sessionId) + 1).workflowType(TYPE_JOINED)
                .workflowStatus(STATUS_COMPLETED).workflowStart(now).userId(said.authorId()).visibility(visibility)
                .build();
        joined.setParentWorkflowId(workflowId);
        joined.setWorkflowEnd(now);
        workflows.save(joined);
        touch(sessionId);
    }

    /** 그 턴에 보탠 말의 {@link #TYPE_JOINED} 줄의 id — 말에서 정해져, 턴을 이어받은 프로세스가 다시 써도 하나다. */
    static String placeOf(String workflowId, String messageId) {
        return UUID.nameUUIDFromBytes((workflowId + "\n" + messageId).getBytes(StandardCharsets.UTF_8)).toString();
    }

    /**
     * @param startedEvent   이 쓰기가 Node 의 처음 시작 사건이면 그 번호, 아니면 null
     * @param completedEvent 이 쓰기가 Node 의 처음 완료 사건이면 그 번호, 아니면 null
     * @param visibility     Node 를 처음 쓸 때의 보이는 범위({@link #REQUESTER}). 비면 Session 전체다 — 한 번 쓴 범위는 이 길로
     *                       바꾸지 않는다
     */
    void writeNode(String sessionId, String workflowId, String nodeId, int seq, String sourceId, String nodeName,
                   String nodeStatus, String body, Long startedEvent, Long completedEvent, String visibility) {
        tx.executeWithoutResult(status -> {
            LocalDateTime now = now();
            QuringNode row = nodes.findById(nodeId).orElseGet(() -> QuringNode.builder().nodeId(nodeId)
                    .workflowId(workflowId).nodeSeq(seq).sourceId(sourceId).nodeName(nodeName)
                    .nodeStatus(nodeStatus).visibility(visibility).nodeStart(now).build());
            row.setNodeStatus(nodeStatus);
            if (completedEvent != null && row.getNodeEnd() == null) {
                row.setNodeEnd(now);
            }
            nodes.save(row);
            texts.write(QuringTexts.NODE, nodeId, QuringTexts.BODY, body);
            if (startedEvent != null) {
                events.save(event(sessionId, startedEvent, workflowId, QuringEvent.NODE_STARTED, nodeId, visibility));
            }
            if (completedEvent != null) {
                events.save(event(sessionId, completedEvent, workflowId, QuringEvent.NODE_COMPLETED, nodeId,
                        visibility));
            }
        });
    }

    /**
     * 처음 서는 카드에 번호를 정해 {@code write} 가 쓰게 한다 — 그 사람에게 서 있거나 막 끝난 카드가 쓰지 않는 가장 작은 수다. 막 끝난
     * 것까지 비켜야 방금 답한 카드를 짚은 말이 다른 카드에 닿지 않는다.
     */
    String numberCard(String person, Consumer<String> write) {
        return tx.execute(status -> {
            nodes.lockDefaultChat(person);
            Set<String> taken = new HashSet<>();
            texts.readMany(QuringTexts.NODE, nodes.findNumbered(person, now().minus(NUMBER_REST)), QuringTexts.BODY)
                    .values().forEach(body -> taken.add(MessageJson.read(body, CardNo.class).no()));
            int no = 1;
            while (taken.contains(String.valueOf(no))) {
                no++;
            }
            write.accept(String.valueOf(no));
            return String.valueOf(no);
        });
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CardNo(String no) {
    }

    /**
     * LLM 호출 하나를 그 호출의 llmCall Node 아래에 쓴다.
     *
     * @param input 모델에게 보낸 입력의 칸들({@link GenerationInputDelta}). 남기지 않는 호출이면 빈 맵
     */
    void writeGeneration(String workflowId, String nodeId, int seq, WorkflowRecorder.Generation g,
                         Map<String, String> input) {
        writeGeneration(workflowId, nodeId, seq, KIND_LLM_CALL, g, input);
    }

    /** 회차가 아닌 LLM 호출 하나를 {@code nodeName} Node 아래에 쓴다. 그사이 지워진 턴이면 쓰지 않는다 — 주인 없는 글이 남는다. */
    void writeSupportCall(String workflowId, String nodeId, int seq, String nodeName, WorkflowRecorder.Generation g,
                          Map<String, String> input) {
        tx.executeWithoutResult(status -> {
            if (workflows.findById(workflowId).isPresent()) {
                writeGeneration(workflowId, nodeId, seq, nodeName, g, input);
            }
        });
    }

    private void writeGeneration(String workflowId, String nodeId, int seq, String nodeName,
                                 WorkflowRecorder.Generation g, Map<String, String> input) {
        tx.executeWithoutResult(status -> {
            LocalDateTime now = now();
            QuringNode node = QuringNode.builder().nodeId(nodeId).workflowId(workflowId).nodeSeq(seq)
                    .sourceId(g.id()).nodeName(nodeName)
                    .nodeStatus(g.failureClass() == null ? STATUS_COMPLETED : "failed").nodeStart(now).build();
            node.setNodeEnd(now);
            nodes.save(node);
            generations.save(new QuringGeneration(g.id(), nodeId, g.model(), now, g.inputTokens(),
                    g.outputTokens(), g.totalTokens(), g.failureClass()));
            texts.write(QuringTexts.GENERATION, g.id(), QuringTexts.OUTPUT, g.output());
            // 모델에게 보낸 입력 — 실패한 호출도 무엇을 보냈는지가 남아야 한다. 칸마다 한 행이다.
            input.forEach((field, text) -> texts.write(QuringTexts.GENERATION, g.id(), field, text));
            // 회차 번호와 그 응답이 부른 도구 — 한 회차의 llmCall 과 toolCall 들이 같은 번호로 묶인다.
            texts.write(QuringTexts.NODE, nodeId, QuringTexts.BODY, roundBody(g));
        });
    }

    /** 그 호출이 모델에게 보낸 입력 — 차이로 쓴 호출도 전체로 쓴 호출과 같은 칸·같은 글이다. 입력을 남기지 않은 호출이면 빈 맵. */
    Map<String, String> generationInput(String generationId) {
        return tx.execute(status -> GenerationInputDelta.restore(generationId,
                id -> texts.readFields(QuringTexts.GENERATION, List.of(id)).getOrDefault(id, Map.of())));
    }

    private static String roundBody(WorkflowRecorder.Generation g) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("round", g.round());
        body.put("toolCalls", g.toolCalls());
        return MessageJson.write(body);
    }

    private QuringEvent event(String sessionId, long eventNo, String workflowId, String type, String targetId,
                                String visibility) {
        return QuringEvent.builder().eventId(UUID.randomUUID().toString()).sessionId(sessionId).eventNo(eventNo)
                .workflowId(workflowId).eventType(type).targetId(targetId).visibility(visibility).createdAt(now())
                .build();
    }

    /** 지금 Session 에 사람 참가자가 둘 이상인가 — 그렇다면 Workflow 가 만드는 것은 요청자만 본다. */
    boolean multiPerson(String sessionId) {
        return Boolean.TRUE.equals(tx.execute(status -> sessions.findById(sessionId)
                .map(s -> activeMembers(s).stream().filter(Member::isPerson).count() >= 2).orElse(false)));
    }

    @Override
    public Shared share(String sessionId, String workflowId, String person) {
        QuringWorkflow run = tx.execute(status -> workflows.findById(workflowId)
                .filter(w -> sessionId.equals(w.getSessionId()) && TYPE_AGENT.equals(w.getWorkflowType())
                        && person != null && person.equals(w.getUserId())).orElse(null));
        if (run == null) {
            return new Shared(Shared.Outcome.NOT_FOUND, 0);
        }
        if (STATUS_RUNNING.equals(run.getWorkflowStatus())) {
            return new Shared(Shared.Outcome.RUNNING, 0);
        }
        SessionFeed feed = feed(sessionId);
        // 번호를 받고 쓰고 내는 일은 Workflow 안의 사건과 같은 락 안이다 — 공유도 사건이라 같은 수열 위에서 순서가 갈리지 않는다.
        synchronized (feed.lock()) {
            feed.raiseTo(maxEventNo(sessionId));
            long first = feed.nextEventNo();
            List<Entry> shared = new ArrayList<>();
            tx.executeWithoutResult(status -> {
                // 요청자만 본 에이전트의 답과 결과 표를 가진 도구 호출을, 처음 사건의 순서대로 — 이미 공유한 것은 건너뛴다.
                // 표는 좌표와 머리만 나가고, 펼치는 사람의 권한으로 다시 읽힌다.
                Map<String, QuringEvent> requesterOrigin = new LinkedHashMap<>();
                Set<String> alreadyShared = new HashSet<>();
                for (QuringEvent e : events.findOfWorkflow(sessionId, workflowId)) {
                    if (QuringEvent.isShare(e.getEventType())) {
                        alreadyShared.add(e.getTargetId());
                    } else if ((e.getEventType().startsWith("message.") || e.getEventType().startsWith("node."))
                            && onlyRequester(e.getVisibility())) {
                        requesterOrigin.putIfAbsent(e.getTargetId(), e);
                    }
                }
                Map<String, String> said = texts.readFields(QuringTexts.WORKFLOW, List.of(workflowId))
                        .getOrDefault(workflowId, Map.of());
                List<String> calls = nodes.findByWorkflow(workflowId).stream()
                        .filter(n -> KIND_TOOL_CALL.equals(n.getNodeName())).map(QuringNode::getNodeId).toList();
                Map<String, String> callBodies = texts.readMany(QuringTexts.NODE, calls, QuringTexts.BODY);
                long next = first;
                for (Map.Entry<String, QuringEvent> origin : requesterOrigin.entrySet()) {
                    String target = origin.getKey();
                    if (alreadyShared.contains(target)) {
                        continue;
                    }
                    if (origin.getValue().getEventType().startsWith("node.")) {
                        String body = callBodies.get(target);
                        Entry.ToolCall call = body == null ? null : MessageJson.read(body, Entry.ToolCall.class);
                        if (call != null && !call.tables().isEmpty()) {
                            events.save(event(sessionId, next++, workflowId, QuringEvent.NODE_SHARED, target, null));
                            shared.add(call);
                        }
                        continue;
                    }
                    String body = said.get(target);
                    if (body == null) {
                        continue;
                    }
                    Entry.Message message = readMessage(body);
                    if (message instanceof Entry.AgentMessage) {
                        events.save(event(sessionId, next++, workflowId, QuringEvent.MESSAGE_SHARED, target, null));
                        shared.add(message);
                    }
                }
                // 에이전트가 다음 Workflow 에서 받는 기록에서도 도구 호출 없는 답은 Session 의 것이다.
                Map<String, String> bodies = new HashMap<>();
                List<QuringNode> llm = nodes.findByWorkflow(workflowId).stream()
                        .filter(n -> KIND_LLM_MESSAGE.equals(n.getNodeName()) && onlyRequester(n.getVisibility()))
                        .toList();
                bodies.putAll(texts.readMany(QuringTexts.NODE, llm.stream().map(QuringNode::getNodeId).toList(),
                        QuringTexts.BODY));
                for (QuringNode n : llm) {
                    String body = bodies.get(n.getNodeId());
                    if (body != null && isFinalAnswer(MessageJson.read(body, LlmMessage.class))) {
                        n.setVisibility(SESSION);
                        nodes.save(n);
                    }
                }
            });
            for (int i = 0; i < shared.size(); i++) {
                feed.publish(first + i, new OrchestratorEvent.EntryCompleted(workflowId, shared.get(i)), null);
            }
            if (!shared.isEmpty()) {
                StateView state = reads.execute(status -> stateView(sessionId));
                feed.publishState(state.state(), state.owner());
                listChanged(List.of(sessionId), null);
            }
            return new Shared(shared.isEmpty() ? Shared.Outcome.NOTHING : Shared.Outcome.SHARED, shared.size());
        }
    }

    static String questionStatus(Entry.Question asyncQuestion) {
        return asyncQuestion.answer() == null ? QUESTION_OPEN : QUESTION_ANSWERED;
    }

    @Override
    public List<OpenQuestion> openQuestions(String sessionId, String person) {
        return laterQuestions(sessionId, person, QUESTION_OPEN).stream()
                .map(n -> new OpenQuestion(n.getWorkflowId(), MessageJson.read(bodyOf(n.getNodeId()), Entry.Question.class)))
                .toList();
    }

    @Override
    public List<Entry.Question> answeredQuestions(String sessionId, String person) {
        return laterQuestions(sessionId, person, QUESTION_ANSWERED).stream()
                .map(n -> MessageJson.read(bodyOf(n.getNodeId()), Entry.Question.class)).toList();
    }

    private List<QuringNode> laterQuestions(String sessionId, String person, String nodeStatus) {
        return tx.execute(status -> {
            List<QuringNode> found = nodes.findOfSession(sessionId, List.of(KIND_QUESTION)).stream()
                    .filter(n -> nodeStatus.equals(n.getNodeStatus())).toList();
            if (found.isEmpty() || person == null) {
                return List.<QuringNode>of();
            }
            Map<String, QuringWorkflow> runs = workflowsOf(found.stream().map(QuringNode::getWorkflowId).toList());
            Cut cut = cutOf(sessionId);
            Map<String, List<QuringEvent>> eventsOf = new HashMap<>();
            inChunks(found.stream().map(QuringNode::getNodeId).toList(), ids -> events.findOf(sessionId, ids))
                    .forEach(e -> eventsOf.computeIfAbsent(e.getTargetId(), k -> new ArrayList<>()).add(e));
            return found.stream().filter(n -> person.equals(runs.get(n.getWorkflowId()).getUserId())
                    && !cut.covers(n.getWorkflowId(), firstPosition(eventsOf.getOrDefault(n.getNodeId(), List.of()), 0)))
                    .toList();
        });
    }

    @Override
    public boolean closeQuestion(String sessionId, String person, String questionId, String answer) {
        return moveQuestion(sessionId, person, questionId, QUESTION_OPEN, answer);
    }

    @Override
    public void reopenQuestion(String sessionId, String person, String questionId) {
        moveQuestion(sessionId, person, questionId, QUESTION_ANSWERED, null);
    }

    // 물은 턴이 끝난 뒤에도 쓴다 — 사건 번호는 공유(share)처럼 스트림의 락 안에서 DB 의 최대값 뒤로 받는다.
    private boolean moveQuestion(String sessionId, String person, String questionId, String from, String answer) {
        SessionFeed feed = feed(sessionId);
        synchronized (feed.lock()) {
            QuringNode node = laterQuestions(sessionId, person, from).stream()
                    .filter(n -> questionId.equals(n.getSourceId())).findFirst().orElse(null);
            if (node == null) {
                return false;
            }
            Entry.Question moved = MessageJson.read(bodyOf(node.getNodeId()), Entry.Question.class).answered(answer);
            feed.raiseTo(maxEventNo(sessionId));
            long eventNo = feed.nextEventNo();
            boolean mine = Boolean.TRUE.equals(tx.execute(status -> {
                if (nodes.moveStatus(node.getNodeId(), from, questionStatus(moved), now()) == 0) {
                    return false;
                }
                texts.write(QuringTexts.NODE, node.getNodeId(), QuringTexts.BODY, MessageJson.write(moved));
                events.save(event(sessionId, eventNo, node.getWorkflowId(), QuringEvent.NODE_COMPLETED, node.getNodeId(),
                        node.getVisibility()));
                return true;
            }));
            if (mine) {
                feed.publish(eventNo, new OrchestratorEvent.EntryCompleted(node.getWorkflowId(), moved),
                        onlyRequester(node.getVisibility()) ? person : null);
                // 기본 채팅에 선 같은 카드가 걷힌다(SBS-C7).
                listChanged(List.of(sessionId), null);
            }
            return mine;
        }
    }

    private static boolean isFinalAnswer(LlmMessage message) {
        return "assistant".equals(message.getRole())
                && (message.getToolCalls() == null || message.getToolCalls().isEmpty());
    }

    // ===== 참가자 =====

    /** 이 Session 의 에이전트 참가자 id — 1단계에서 Session 의 에이전트는 하나라 Session id 에서 정해진다. */
    static String agentIdOf(String sessionId) {
        return "agent-" + sessionId;
    }

    private static QuringSessionMember personRow(String sessionId, String personId, String displayName,
                                                   LocalDateTime now) {
        return QuringSessionMember.builder().sessionId(sessionId).memberId(personId)
                .kind(Member.PERSON).displayName(displayName).joinedAt(now).build();
    }

    private static QuringSessionMember agentRow(String sessionId, String name, LocalDateTime now) {
        return QuringSessionMember.builder().sessionId(sessionId).memberId(agentIdOf(sessionId))
                .kind(Member.AGENT).agentName(name).joinedAt(now).build();
    }

    /** 사람 참가자를 계정의 지금 이름으로 — 줄의 이름은 들어올 때의 사본이라 계정이 없어진 사람에게만 남긴다. */
    List<Member> named(List<Member> all) {
        List<String> people = all.stream().filter(Member::isPerson).map(Member::id).toList();
        if (accounts == null || people.isEmpty()) {
            return all;
        }
        Map<String, Accounts.Known> now = accounts.apply(people);
        return all.stream().map(m -> {
            if (!m.isPerson()) {
                return m;
            }
            Accounts.Known account = now.get(m.id());
            boolean unnamed = account == null || account.name() == null || account.name().isBlank();
            return new Member(m.id(), m.kind(), unnamed ? m.name() : account.name(), m.joinedAt(),
                    account == null || !account.usable());
        }).toList();
    }

    static Member view(QuringSessionMember m) {
        boolean agent = Member.AGENT.equals(m.getKind());
        return new Member(m.getMemberId(), m.getKind(), agent ? m.getAgentName() : m.getDisplayName(),
                m.getJoinedAt().toInstant(ZoneOffset.UTC).toEpochMilli());
    }

    // 참가자 줄이 하나도 없는 Session 은 만든 사람 한 사람과 기본 에이전트 하나로 읽는다.
    private List<Member> implicitMembers(QuringSession s) {
        long joined = s.getSessionStart().toInstant(ZoneOffset.UTC).toEpochMilli();
        List<Member> out = new ArrayList<>();
        if (s.getUserId() != null) {
            out.add(new Member(s.getUserId(), Member.PERSON, null, joined));
        }
        out.add(new Member(agentIdOf(s.getSessionId()), Member.AGENT, DEFAULT_AGENT_NAME, joined));
        return out;
    }

    private List<Member> activeMembers(QuringSession s) {
        List<QuringSessionMember> rows = members.findAllOf(s.getSessionId());
        if (rows.isEmpty()) {
            return implicitMembers(s);
        }
        return rows.stream().filter(m -> m.getLeftAt() == null).map(DbSessionStore::view).toList();
    }

    // 참가자 줄이 없는 Session 에 참가자를 더하거나 내보내기 전에 읽던 모양 그대로 줄로 굳힌다.
    private void materialize(QuringSession s) {
        if (!members.findAllOf(s.getSessionId()).isEmpty()) {
            return;
        }
        LocalDateTime joined = s.getSessionStart();
        if (s.getUserId() != null) {
            members.save(personRow(s.getSessionId(), s.getUserId(), null, joined));
        }
        members.save(agentRow(s.getSessionId(), DEFAULT_AGENT_NAME, joined));
    }

    @Override
    public List<Member> members(String sessionId) {
        return tx.execute(status -> sessions.findById(sessionId).map(this::activeMembers).map(this::named)
                .orElse(List.of()));
    }

    @Override
    public Map<String, String> memberNames(String sessionId) {
        return tx.execute(status -> {
            Map<String, String> names = new LinkedHashMap<>();
            for (Member shown : named(members.findAllOf(sessionId).stream().map(DbSessionStore::view).toList())) {
                if (shown.name() != null) {
                    names.put(shown.id(), shown.name());
                }
            }
            return names;
        });
    }

    @Override
    public Member addPerson(String sessionId, String personId, String displayName) {
        Member added = tx.execute(status -> {
            QuringSession s = sessions.findById(sessionId)
                    .orElseThrow(() -> new IllegalArgumentException("no such session"));
            materialize(s);
            LocalDateTime now = now();
            QuringSessionMember row = members.findOne(sessionId, personId).orElse(null);
            if (row == null) {
                row = personRow(sessionId, personId, null, now);
            } else if (row.getLeftAt() != null) {
                departed(sessionId, personId, SessionDepartures.ACTOR);
                row.setLeftAt(null);
                row.setJoinedAt(now);
            }
            if (displayName != null && !displayName.isBlank()) {
                row.setDisplayName(displayName.strip());
            }
            return named(List.of(view(members.save(row)))).get(0);
        });
        announceMembersChanged(sessionId, null);
        return added;
    }

    @Override
    public Member addAgent(String sessionId, String name) {
        Member added = tx.execute(status -> {
            QuringSession s = sessions.findById(sessionId)
                    .orElseThrow(() -> new IllegalArgumentException("no such session"));
            materialize(s);
            if (activeMembers(s).stream().anyMatch(m -> Member.AGENT.equals(m.kind()))) {
                throw new AgentLimitException("a session has at most one agent");
            }
            QuringSessionMember row = members.findOne(sessionId, agentIdOf(sessionId)).orElse(null);
            LocalDateTime now = now();
            if (row == null) {
                row = agentRow(sessionId, name, now);
            } else {
                row.setAgentName(name);
                row.setLeftAt(null);
                row.setJoinedAt(now);
            }
            return view(members.save(row));
        });
        announceMembersChanged(sessionId, null);
        return added;
    }

    @Override
    public boolean removePerson(String sessionId, String personId, String actor) {
        Boolean removed = tx.execute(status -> {
            QuringSession s = sessions.findById(sessionId).orElse(null);
            if (s == null) {
                return false;
            }
            materialize(s);
            QuringSessionMember row = members.findOne(sessionId, personId).orElse(null);
            if (row == null || !Member.PERSON.equals(row.getKind()) || row.getLeftAt() != null) {
                return false;
            }
            row.setLeftAt(now());
            members.save(row);
            departed(sessionId, personId, actor);
            // 사람이 하나도 남지 않으면 아무도 이 Session 을 열지 못한다 — 지우지는 않고 숨긴다.
            boolean anyPerson = members.findAllOf(sessionId).stream()
                    .anyMatch(m -> Member.PERSON.equals(m.getKind()) && m.getLeftAt() == null);
            if (!anyPerson) {
                s.setDeletedAt(now());
                s.setDeletedBy(personId);
                sessions.save(s);
            }
            return true;
        });
        if (Boolean.TRUE.equals(removed)) {
            // 나간 사람의 고정을 거둔다 — 다시 들어와도 고정된 채로 돌아오지 않는다.
            tx.executeWithoutResult(status -> members.unpin(sessionId, personId));
            announceMembersChanged(sessionId, personId);
        }
        return Boolean.TRUE.equals(removed);
    }

    // 참가자나 제목이 바뀌었다 — 이 인스턴스의 구독자에게 Session 이 바뀌었다고 알리고, 화면이 대화를 다시 읽게 한다.
    void announceMembersChanged(String sessionId, String left) {
        SessionFeed feed = feed(sessionId);
        synchronized (feed.lock()) {
            StateView state = reads.execute(status -> stateView(sessionId));
            feed.publishState(state.state(), state.owner());
        }
        listChanged(List.of(sessionId), left);
    }

    @Override
    public void titleIfUntitled(String sessionId, String text) {
        String title = SessionTitles.fromFirstWords(text);
        if (title.isEmpty()) {
            return;
        }
        Integer filled = tx.execute(status -> sessions.fillTitle(sessionId, title));
        if (filled != null && filled > 0) {
            turnWatches.titledProvisionally(sessionId, title);
            announceMembersChanged(sessionId, null);
        }
    }

    @Override
    public boolean replaceTitleIf(String sessionId, String expected, String title) {
        String t = SessionTitles.chosen(title);
        if (t.isEmpty()) {
            return false;
        }
        Integer updated = tx.execute(status -> sessions.replaceTitleIf(sessionId, expected, t));
        if (updated != null && updated > 0) {
            announceMembersChanged(sessionId, null);
            return true;
        }
        return false;
    }

    @Override
    public boolean rename(String sessionId, String title) {
        String t = SessionTitles.chosen(title);
        if (t.isEmpty()) {
            return false;
        }
        Boolean renamed = tx.execute(status -> sessions.findById(sessionId).map(s -> {
            s.setTitle(t);
            sessions.save(s);
            return true;
        }).orElse(false));
        if (Boolean.TRUE.equals(renamed)) {
            announceMembersChanged(sessionId, null);
        }
        return Boolean.TRUE.equals(renamed);
    }

    @Override
    public Entry.UserMessage recordPersonMessage(String sessionId, String personId, String text) {
        String entryId = "user-" + UUID.randomUUID().toString().substring(0, 8);
        Entry.UserMessage sent = spokenWords.find(sessionId, text);
        Entry.UserMessage typed = new Entry.UserMessage(entryId, text, false, personId);
        Entry.UserMessage message = sent == null ? typed : typed.withSpoken(sent.text(), sent.spoken());
        postWords(sessionId, message, isAppNotice(text) && multiPerson(sessionId) ? REQUESTER : null, workflowId -> { });
        if (!putIn(sessionId, personId, text)) {
            spoke(sessionId, personId);
        }
        return message;
    }

    /**
     * 에이전트를 부르지 않은 말 하나를 남긴다 — Node·Generation 없이 만들 때 끝난 Workflow 한 행이다.
     *
     * @param visibility {@link #REQUESTER} 면 말한 사람만 본다. null 이면 Session 전체다
     * @param also       같은 트랜잭션에서 할 일 — 그 Workflow 의 id 를 받는다. 번호가 겹치면 처음부터 다시 불린다
     * @return 그 Workflow 의 id
     */
    String postWords(String sessionId, Entry.UserMessage message, String visibility, Consumer<String> also) {
        String workflowId = UUID.randomUUID().toString();
        writeWords(sessionId, message, onlyRequester(visibility) ? message.authorId() : null, eventNo -> {
            LocalDateTime now = now();
            QuringWorkflow posted = QuringWorkflow.builder().workflowId(workflowId).sessionId(sessionId)
                    .workflowSeq(workflows.maxWorkflowSeq(sessionId) + 1).workflowType(TYPE_POSTED)
                    .workflowStatus(STATUS_COMPLETED).workflowStart(now).userId(message.authorId())
                    .visibility(visibility).build();
            posted.setWorkflowEnd(now);
            workflows.save(posted);
            texts.write(QuringTexts.WORKFLOW, workflowId, message.id(),
                    MessageJson.write(MessageJson.SaidBody.of(message)));
            events.save(event(sessionId, eventNo, workflowId, QuringEvent.MESSAGE_COMPLETED, message.id(), visibility));
            also.accept(workflowId);
            touch(sessionId);
        });
        listChanged(List.of(sessionId), null);
        return workflowId;
    }

    @Override
    public void recordTriggerMessage(String sessionId, String owner, long triggerId, Entry.SystemMessage message) {
        noteSystem(sessionId, owner, triggerId, null, null, message);
    }

    @Override
    public void recordSaid(String sessionId, String person, Entry.SystemMessage message) {
        noteSystem(sessionId, person, null, STARTED_BY_CALL, multiPerson(sessionId) ? REQUESTER : null, message);
    }

    @Override
    public List<Said> saidSince(String sessionId, String person, Instant since, int max) {
        return tx.execute(status -> {
            List<QuringWorkflow> rows = workflows.saidSince(sessionId, person,
                    LocalDateTime.ofInstant(since, ZoneOffset.UTC), PageRequest.of(0, max));
            Map<String, Map<String, String>> bodies = texts.readFields(QuringTexts.WORKFLOW,
                    rows.stream().map(QuringWorkflow::getWorkflowId).toList());
            List<Said> said = new ArrayList<>();
            for (QuringWorkflow w : rows) {
                for (String body : bodies.getOrDefault(w.getWorkflowId(), Map.of()).values()) {
                    if (readMessage(body) instanceof Entry.SystemMessage message) {
                        said.add(0, new Said(w.getWorkflowEnd().toInstant(ZoneOffset.UTC), message));
                    }
                }
            }
            return said;
        });
    }

    @Override
    public boolean openedByTrigger(String sessionId) {
        // 첫 턴의 지침은 그 턴이 적히기 전에 지어진다 — 그때 아는 것은 걸어 둔 표시뿐이다.
        boolean stamped = nextTurnTrigger.containsKey(sessionId);
        return Boolean.TRUE.equals(tx.execute(status -> stamped && workflows.maxWorkflowSeq(sessionId) == 0
                || !workflows.openedByTrigger(List.of(sessionId)).isEmpty()));
    }

    @Override
    public List<Said> saidUntold(String sessionId, String person, String turn, int max) {
        Instant since = tx.execute(status -> workflows.latestRunsOf(sessionId, person, PageRequest.of(0, 2)).stream()
                .filter(w -> !w.getWorkflowId().equals(turn)).findFirst()
                .map(w -> w.getWorkflowStart().toInstant(ZoneOffset.UTC)).orElse(Instant.EPOCH));
        return saidSince(sessionId, person, since, max);
    }

    /** @param visibility {@link #REQUESTER} 면 {@code owner} 만 본다. null 이면 Session 전체다 */
    private void noteSystem(String sessionId, String owner, Long triggerId, String startedBy, String visibility,
                            Entry.SystemMessage message) {
        writeWords(sessionId, message, onlyRequester(visibility) ? owner : null, eventNo -> {
            LocalDateTime now = now();
            String workflowId = UUID.randomUUID().toString();
            QuringWorkflow note = QuringWorkflow.builder().workflowId(workflowId).sessionId(sessionId)
                    .workflowSeq(workflows.maxWorkflowSeq(sessionId) + 1).workflowType(TYPE_NOTICE)
                    .workflowStatus(STATUS_COMPLETED).workflowStart(now).userId(owner).startedBy(startedBy)
                    .visibility(visibility).build();
            note.setTriggerId(triggerId);
            note.setWorkflowEnd(now);
            workflows.save(note);
            texts.write(QuringTexts.WORKFLOW, workflowId, message.id(),
                    MessageJson.write(MessageJson.SaidBody.of(message)));
            events.save(event(sessionId, eventNo, workflowId, QuringEvent.MESSAGE_COMPLETED, message.id(), visibility));
            touch(sessionId);
        });
        listChanged(List.of(sessionId), null);
    }

    @Override
    public Optional<String> sessionOfTrigger(String owner, long triggerId) {
        return tx.execute(status -> workflows.sessionsOfTrigger(owner, triggerId, PageRequest.of(0, 1)).stream()
                .findFirst());
    }

    /** 메시지 방의 화면만 다시 읽게 한다(MSG-I12). 푸시·토스트·안 읽음 수는 바뀌지 않는다. */
    void notifyRoomChanged(String sessionId) {
        listChanged(List.of(sessionId), null);
    }

    /**
     * 남긴 말의 글을 바꾼다 — 같은 말을 가리키는 완료 사건을 하나 더 남겨, 다른 인스턴스에 붙은 스트림도 바뀐 글을 받는다. 목록의 순서는
     * 움직이지 않는다.
     *
     * @param visibility 그 말을 남길 때의 보이는 범위 — {@link #postWords} 와 같다
     */
    void rewriteWords(String sessionId, String workflowId, Entry.UserMessage message, String visibility, Runnable also) {
        writeWords(sessionId, message, onlyRequester(visibility) ? message.authorId() : null, eventNo -> {
            texts.write(QuringTexts.WORKFLOW, workflowId, message.id(),
                    MessageJson.write(MessageJson.SaidBody.of(message)));
            events.save(event(sessionId, eventNo, workflowId, QuringEvent.MESSAGE_COMPLETED, message.id(), visibility));
            also.run();
        });
        listChanged(List.of(sessionId), null);
    }

    private static String talkEntry(String talkId) {
        return "voice-" + talkId;
    }

    private boolean isVoiceTalk(QuringWorkflow w) {
        return TYPE_NOTICE.equals(w.getWorkflowType())
                && texts.read(QuringTexts.WORKFLOW, w.getWorkflowId(), talkEntry(w.getWorkflowId())) != null;
    }

    // 사람이 친 말(POSTED)로 두지 않는다 — 그러면 끊긴 턴이 이 말 때문에 저절로 이어지지 않는다.
    @Override
    public boolean keepVoiceTalk(String sessionId, String person, String talkId, List<Entry.VoiceTalk.Line> lines) {
        Entry.VoiceTalk talk = new Entry.VoiceTalk(talkEntry(talkId), lines, person);
        boolean[] refused = new boolean[1];
        boolean[] opened = new boolean[1];
        writeNext(sessionId, null, eventNo -> {
            LocalDateTime now = now();
            QuringWorkflow row = workflows.findById(talkId).orElse(null);
            opened[0] = row == null;
            if (row == null) {
                row = QuringWorkflow.builder().workflowId(talkId).sessionId(sessionId)
                        .workflowSeq(workflows.maxWorkflowSeq(sessionId) + 1).workflowType(TYPE_NOTICE)
                        .workflowStatus(STATUS_COMPLETED).workflowStart(now).userId(person).build();
            } else {
                String body = texts.read(QuringTexts.WORKFLOW, talkId, talk.id());
                refused[0] = body == null || !sessionId.equals(row.getSessionId()) || !person.equals(row.getUserId());
                if (refused[0] || readMessage(body) instanceof Entry.VoiceTalk kept
                        && kept.lines().size() > lines.size()) {
                    return null;
                }
            }
            row.setWorkflowEnd(now);
            workflows.save(row);
            texts.write(QuringTexts.WORKFLOW, talkId, talk.id(), MessageJson.write(MessageJson.SaidBody.of(talk)));
            events.save(event(sessionId, eventNo, talkId, QuringEvent.MESSAGE_COMPLETED, talk.id(), null));
            touch(sessionId);
            return new OrchestratorEvent.EntryCompleted(null, talk);
        });
        if (opened[0]) {
            listChanged(List.of(sessionId), null);
        }
        // 읽음 표시는 두고 간다 — 다른 화면을 보며 말했을 수 있어, 올리면 그 대화의 읽지 않은 답이 묻힌다.
        return !refused[0];
    }

    @Override
    public Optional<Entry.VoiceTalk> voiceTalk(String sessionId, String person, String talkId) {
        return tx.execute(status -> workflows.findById(talkId)
                .filter(row -> sessionId.equals(row.getSessionId()) && person.equals(row.getUserId()))
                .map(row -> texts.read(QuringTexts.WORKFLOW, talkId, "voice-" + talkId))
                .map(DbSessionStore::readMessage).filter(Entry.VoiceTalk.class::isInstance).map(Entry.VoiceTalk.class::cast));
    }

    // 사건 번호를 받고 쓰고 내는 일은 Workflow 안의 사건과 같은 락 안이다 — 같은 수열 위에서 순서가 갈리지 않는다. 이 인스턴스의 feed 는
    // 다른 인스턴스가 쓴 번호를 모르므로 번호를 받을 때마다 DB 의 최대값에서 이어 세고, 그 사이 겹치면 다시 받는다.
    private void writeWords(String sessionId, Entry.Message message, LongConsumer write) {
        writeWords(sessionId, message, null, write);
    }

    /** @param viewer 이 말을 볼 수 있는 단 한 사람. Session 전체에 보이면 null */
    private void writeWords(String sessionId, Entry.Message message, String viewer, LongConsumer write) {
        writeNext(sessionId, viewer, eventNo -> {
            write.accept(eventNo);
            return new OrchestratorEvent.EntryCompleted(null, message);
        });
    }

    /**
     * @param write 받은 번호로 사건을 쓰고 낼 이벤트를 돌려준다. 쓴 사건이 없으면 null. 번호가 겹치면 처음부터 다시 불린다
     * @return 사건을 냈으면 true
     */
    private boolean writeNext(String sessionId, String viewer, LongFunction<OrchestratorEvent> write) {
        SessionFeed feed = feed(sessionId);
        synchronized (feed.lock()) {
            for (int attempt = 1; ; attempt++) {
                feed.raiseTo(maxEventNo(sessionId));
                long eventNo = feed.nextEventNo();
                OrchestratorEvent written;
                try {
                    written = tx.execute(status -> write.apply(eventNo));
                } catch (DataIntegrityViolationException | ConcurrencyFailureException raced) {
                    if (attempt >= WORDS_ATTEMPTS) {
                        throw raced;
                    }
                    continue;
                }
                if (written != null) {
                    feed.publish(eventNo, written, viewer);
                }
                return written != null;
            }
        }
    }

    /** 방의 일 한 줄을 말 사이에 남긴다. 목록의 순서는 움직이지 않는다. */
    void noteInRoom(String sessionId, String actor, String field, String body) {
        withNextSeq(() -> tx.executeWithoutResult(status -> {
            LocalDateTime now = now();
            String workflowId = UUID.randomUUID().toString();
            QuringWorkflow note = QuringWorkflow.builder().workflowId(workflowId).sessionId(sessionId)
                    .workflowSeq(workflows.maxWorkflowSeq(sessionId) + 1).workflowType(TYPE_NOTICE)
                    .workflowStatus(STATUS_COMPLETED).workflowStart(now).userId(actor).build();
            note.setWorkflowEnd(now);
            workflows.save(note);
            texts.write(QuringTexts.WORKFLOW, workflowId, field, body);
        }));
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
