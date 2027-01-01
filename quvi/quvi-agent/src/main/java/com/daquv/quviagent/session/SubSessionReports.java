package com.daquv.quviagent.session;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.runtime.loop.TurnFailures;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionStore.SessionInfo;
import com.daquv.quviagent.store.SessionStore.StoredEntry;
import com.daquv.quviagent.store.SessionStore.TurnStarter;
import com.daquv.quviagent.store.SessionWaitStore;
import com.daquv.quviagent.store.SessionWaitStore.Wait;
import com.daquv.quviagent.store.SubSessionStore;
import com.daquv.quviagent.store.SubSessionStore.Report;
import com.daquv.quviagent.store.SubSessionStore.Turn;
import com.daquv.quviagent.store.TurnWatch;
import com.daquv.quviagent.workspace.BroughtResults;
import com.daquv.quviagent.workspace.FileBody;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.Workspace;

import lombok.extern.slf4j.Slf4j;

/**
 * 기본 채팅이 시킨 턴의 결과와 질문을 기본 채팅의 다음 턴으로 전한다. 기본 채팅이 일하는 중이면 줄에 두고, 그 사이 온 것은 한 턴에
 * 묶는다. 사람의 말 없이 이어진 턴이 한도에 닿으면 줄에 두었다가 사람이 말한 턴에 함께 전한다.
 *
 * <p>불변식: 줄은 DB 에 있다 — 전하는 인스턴스가 죽어도 다른 인스턴스나 다음 기동이 잇는다. 전했다고 적는 것은 말이 들어간 뒤다:
 * 그 사이에 죽으면 잃지 않고 한 번 더 전한다.
 */
@Slf4j
final class SubSessionReports implements TurnWatch, SessionStore.Unanswered {

    static final int ITEMS_MAX = 20;
    /** 멈춰 있다는 소식은 한 줄이라 한 턴에 더 싣는다 — 쌓인 것이 여러 턴을 열지 않는다. */
    static final int STILL_MAX = 100;
    private static final Duration LOOK_FOR_STILL = Duration.ofMinutes(10);
    private static final int ANSWER_CHARS = 6_000;
    private static final int JOINED_CHARS = 1_000;
    private static final String OUTPUTS = SessionWorkspaceService.OUTPUT_DIR + "/";

    /** 다시 묻기를 이만큼 거절당하면 그만둔다 — 소식의 제목은 이미 서 있다. */
    private static final int AGAIN_TRIES = 20;

    private record Again(String defaultChat, String person, String text, boolean byVoice, int tries) {
    }

    /** 여러 인스턴스 가운데 하나만 한다. @return 다른 쪽이 쥐고 있어 하지 않았으면 false */
    @FunctionalInterface
    interface Exclusive {
        boolean run(String key, Runnable work);
    }

    private final SubSessions subSessions;
    private final SessionService sessions;
    private final SessionStore store;
    private final SubSessionStore links;
    private final SessionWorkspaceService files;
    private final BroughtResults results;
    private final AskedByVoice voice;
    private final Exclusive exclusive;
    private final BooleanSupplier serving;
    private final long pollMs;
    private final long gatherMs;
    private final int idleTellHours;
    // worker 의 스레드만 만진다.
    private Instant lookedForStill = Instant.EPOCH;
    private final Queue<Again> toAskAgain = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean wakeSet = new AtomicBoolean();
    private ScheduledExecutorService worker;
    private volatile Predicate<String> toBeContinued = sessionId -> false;

    /**
     * @param pollMs   다른 인스턴스에서 끝난 것과 놓친 것을 다시 보는 간격
     * @param gatherMs 끝난 신호 뒤에 기다리는 틈 — 비슷한 때 끝난 것이 한 턴에 묶인다
     * @param idleTellHours 결과를 전한 뒤 아무것도 기다리지 않고 이만큼 멈춰 있는 세션을 한 번 알린다. 0 이하면 알리지 않는다
     */
    SubSessionReports(SubSessions subSessions, SessionService sessions, SessionStore store, SubSessionStore links,
                      SessionWorkspaceService files, Exclusive exclusive, BooleanSupplier serving, long pollMs, long gatherMs,
                      int idleTellHours) {
        this.subSessions = subSessions;
        this.sessions = sessions;
        this.store = store;
        this.links = links;
        this.files = files;
        this.results = new BroughtResults(files);
        this.voice = subSessions.byVoice();
        this.exclusive = exclusive;
        this.serving = serving;
        this.pollMs = pollMs;
        this.gatherMs = gatherMs;
        this.idleTellHours = idleTellHours;
    }

    /** 끊긴 턴을 앱이 곧 이어 갈 대화인가 — 그 턴의 결과는 이어 선 턴이 끝날 때 전한다. */
    void toBeContinued(Predicate<String> toBeContinued) {
        this.toBeContinued = toBeContinued;
    }

    void start() {
        worker = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "sub-session-reports");
            t.setDaemon(true);
            return t;
        });
        worker.scheduleWithFixedDelay(this::runQuietly, pollMs, pollMs, TimeUnit.MILLISECONDS);
    }

    void stop() {
        if (worker != null) {
            worker.shutdownNow();
        }
    }

    // ===== 턴에서 온 신호 — 턴의 스레드라 DB 의 줄만 세우고 일은 worker 에 넘긴다 =====

    @Override
    public void waiting(String sessionId, String workflowId, String person, String entryKind, String entryId) {
        if ("question".equals(entryKind) && links.reportQuestion(workflowId, entryId)) {
            wake();
        }
    }

    @Override
    public void ended(String sessionId, String workflowId, String person, String status) {
        // 기본 채팅의 턴이 끝난 것도 신호다 — 그 사이 줄에 선 것을 이제 전할 수 있다.
        wake();
        if (worker != null && !toAskAgain.isEmpty()) {
            try {
                worker.execute(this::askAgain);
            } catch (RejectedExecutionException e) {
                log.debug("[sub-session] 내려가는 중이라 다시 묻지 않는다");
            }
        }
    }

    // ===== 전할 것이 있는데 할 말이 없다고만 답한 턴 =====

    /** 기본 채팅이면 한 번만 다시 묻는다 — 다시 물은 말이 이미 든 턴에는 그 말이 실은 사실이 선다. */
    @Override
    public String instead(String sessionId, String workflowId, String person, List<String> words) {
        String facts = SubSessionMessages.insteadIn(words);
        if (facts != null) {
            return facts;
        }
        SubSessionMessages messages = subSessions.messages(person);
        if (!subSessions.isDefaultChat(sessionId, person)) {
            return messages.unanswered();
        }
        String text = messages.askAgain(words, words.stream().anyMatch(w -> SubSessionMessages.originOf(w) == null));
        if (!serving.getAsBoolean()) {
            return SubSessionMessages.insteadIn(List.of(text));
        }
        toAskAgain.add(new Again(sessionId, person, text,
                voice.at(sessionId, person, LocalDateTime.now(ZoneOffset.UTC)), 0));
        return null;
    }

    void askAgain() {
        for (int left = toAskAgain.size(); left > 0; left--) {
            Again again = toAskAgain.poll();
            if (again == null) {
                return;
            }
            try {
                askAgain(again);
            } catch (RuntimeException e) {
                if (again.tries() + 1 < AGAIN_TRIES) {
                    toAskAgain.add(new Again(again.defaultChat(), again.person(), again.text(), again.byVoice(), again.tries() + 1));
                } else {
                    log.warn("[sub-session] 기본 채팅 {} 에 다시 묻지 못했다: {}", again.defaultChat(), e.toString());
                }
            }
        }
    }

    // 그 사이 턴이 돌면 그 턴에 합류한다 — 먼저 온 말에 이어 답하게 한다.
    private void askAgain(Again again) {
        String chat = again.defaultChat();
        String text = !again.byVoice() ? again.text()
                : store.keepSpoken(chat, again.text(), subSessions.messages(again.person()).voiceMark());
        store.stampNextStarter(chat, new TurnStarter(SubSessionStore.STARTED_BY_REPORT, null));
        boolean started = false;
        try {
            started = !"joined".equals(sessions.sayAsAgent(chat, again.person(), text, null).mode());
        } finally {
            if (!started) {
                store.stampNextStarter(chat, null);
            }
        }
    }

    private void wake() {
        if (worker == null || !wakeSet.compareAndSet(false, true)) {
            return;
        }
        try {
            worker.schedule(() -> {
                wakeSet.set(false);
                runQuietly();
            }, gatherMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            log.debug("[sub-session] 내려가는 중이라 다음 기동이 전한다");
        }
    }

    private void runQuietly() {
        try {
            if (serving.getAsBoolean()) {
                if (lookedForStill.plus(LOOK_FOR_STILL).isBefore(Instant.now())) {
                    lookedForStill = Instant.now();
                    noticeStill();
                }
                askAgain();
                deliverWaiting();
            }
        } catch (RuntimeException e) {
            log.warn("[sub-session] 기본 채팅에 전하지 못했다 — 다음에 다시 본다: {}", e.toString());
        }
    }

    // ===== 멈춰 있는 세션 =====

    /** 결과를 전한 지 오래인데 끝내지도 이어 가지도 않고 아무것도 기다리지 않는 세션을 줄에 세운다 — 마지막 턴 하나에 한 번이다. */
    void noticeStill() {
        if (idleTellHours <= 0) {
            return;
        }
        Map<String, List<Report>> byChat = links.idleSince(LocalDateTime.now(ZoneOffset.UTC).minusHours(idleTellHours))
                .stream().collect(Collectors.groupingBy(Report::parentSessionId, LinkedHashMap::new, Collectors.toList()));
        byChat.forEach((chat, results) -> {
            try {
                String person = links.ownerOfDefaultChat(chat).orElse(null);
                if (person == null || !subSessions.isDefaultChat(chat, person)) {
                    return;
                }
                Set<String> cards = subSessions.cardsIn(chat, person).keySet();
                for (Report result : results) {
                    // 사람이 고정한 세션은 두기로 한 것이다.
                    if (standsStill(chat, person, result.sessionId(), cards) && sessions.find(result.sessionId(), person)
                            .filter(s -> !s.pinned()).isPresent()) {
                        links.noticeIdle(result);
                    }
                }
            } catch (RuntimeException e) {
                log.warn("[sub-session] 기본 채팅 {} 의 멈춰 있는 세션을 살피지 못했다: {}", chat, e.toString());
            }
        });
    }

    private boolean standsStill(String defaultChat, String person, String sessionId, Set<String> cards) {
        boolean waiting = cards.contains(sessionId) || !subSessions.waitsIn(List.of(sessionId), person).isEmpty();
        SessionInfo there = sessions.find(sessionId, person).orElse(null);
        return there != null && !toBeContinued.test(sessionId) && subSessions.standsStill(defaultChat,
                sessions.shown(List.of(there)).get(0), links.link(sessionId).orElse(null), waiting);
    }

    // ===== 전하기 =====

    /** 전할 것이 있는 기본 채팅마다 한 번 살핀다. */
    void deliverWaiting() {
        for (String defaultChat : links.parentsWaiting()) {
            // 도는 사이 자리가 옮겨졌으면 남은 것은 자리를 쥔 인스턴스가 전한다.
            if (!serving.getAsBoolean()) {
                return;
            }
            try {
                exclusive.run("sub-session-report:" + defaultChat, () -> deliver(defaultChat));
            } catch (RuntimeException e) {
                log.warn("[sub-session] 기본 채팅 {} 에 전하지 못했다 — 다음에 다시 본다: {}", defaultChat, e.toString());
            }
        }
    }

    private void deliver(String defaultChat) {
        String person = links.ownerOfDefaultChat(defaultChat).orElse(null);
        // 켜고 끄는 설정을 읽지 못하면 여기서 던져 줄에 그대로 둔다 — 끈 것으로 보면 전할 것을 영영 버린다.
        if (person == null || !subSessions.choseOn(person) || !subSessions.usable(defaultChat, person)) {
            // 끈 기본 채팅은 보통 대화다 — 결과는 서브 세션에 그대로 있다.
            links.dropped(links.waitingFor(defaultChat).stream().map(Report::id).toList());
            return;
        }
        SessionInfo here = sessions.find(defaultChat, person).orElseThrow();
        if (!"idle".equals(here.state()) || toBeContinued.test(defaultChat)
                || subSessions.reportedToLimit(defaultChat, person)) {
            return;
        }
        // 답하는 법이 다르므로 한 턴에 섞지 않는다 — 남은 쪽은 이 턴이 끝나면 전한다.
        Map<Boolean, List<Report>> byVoice = links.waitingFor(defaultChat).stream().collect(Collectors.groupingBy(
                r -> voice.handed(r, person), LinkedHashMap::new, Collectors.toList()));
        for (Map.Entry<Boolean, List<Report>> some : byVoice.entrySet()) {
            Gathered gathered = gather(defaultChat, person, some.getValue());
            if (!gathered.items().isEmpty()) {
                openWith(defaultChat, person, gathered, some.getKey());
                return;
            }
        }
    }

    private void openWith(String defaultChat, String person, Gathered gathered, boolean byVoice) {
        SubSessionMessages messages = subSessions.messages(person);
        String report = messages.report(gathered.items());
        String news = byVoice ? store.keepSpoken(defaultChat, report, messages.voiceMark()) : report;
        store.stampNextStarter(defaultChat, new TurnStarter(SubSessionStore.STARTED_BY_REPORT, null,
                gathered.mayGoUnsaid() ? news : null));
        SessionService.Said said;
        try {
            said = sessions.startNext(defaultChat, person, news, gathered.files());
        } catch (SessionService.Rejected e) {
            store.stampNextStarter(defaultChat, null);
            log.info("[sub-session] 기본 채팅 {} 이 지금 받지 않아 줄에 둔다: {}", defaultChat, e.code());
            return;
        } catch (RuntimeException e) {
            store.stampNextStarter(defaultChat, null);
            throw e;
        }
        if ("joined".equals(said.mode())) {
            store.stampNextStarter(defaultChat, null);
        }
        links.delivered(gathered.reportIds(), said.workflowId());
    }

    /** 사람이 기본 채팅에 말했다 — 줄에 남은 것을 그 말의 턴에 함께 전한다. 던지지 않는다. */
    void personSpoke(String sessionId, String person) {
        try {
            if (!subSessions.isDefaultChat(sessionId, person) || links.waitingFor(sessionId).isEmpty()
                    || !sessions.turnRunning(sessionId)) {
                return;
            }
            exclusive.run("sub-session-report:" + sessionId, () -> {
                // 사람의 말에 답하는 턴이다 — 보이스로 했는지는 그 말의 표시가 정하고, 소식에는 붙이지 않는다.
                Gathered gathered = gather(sessionId, person, links.waitingFor(sessionId));
                if (gathered.items().isEmpty()) {
                    return;
                }
                // 그 사이 턴이 끝났으면 이 말이 새 턴을 연다 — 그 턴은 소식이 연 것이다.
                store.stampNextStarter(sessionId, new TurnStarter(SubSessionStore.STARTED_BY_REPORT, null));
                SessionService.Said said;
                try {
                    said = sessions.sayAsAgent(sessionId, person, subSessions.messages(person).report(gathered.items()),
                            gathered.files());
                } catch (RuntimeException e) {
                    store.stampNextStarter(sessionId, null);
                    throw e;
                }
                if ("joined".equals(said.mode())) {
                    store.stampNextStarter(sessionId, null);
                }
                links.delivered(gathered.reportIds(), said.workflowId());
            });
        } catch (RuntimeException e) {
            log.warn("[sub-session] 사람의 말과 함께 전하지 못했다 — 줄에 남는다: {}", e.toString());
        }
    }

    // 실패·중지와 결과 파일, 아직 전하지 않은 사람이 정할 일, 알려 달라고 한 일의 소식은 사람이 모르고 지나가면 안 된다. 질문은 카드가 말한다.
    private static boolean mayGoUnsaid(SubSessionMessages.Item item, Set<String> cards) {
        return (item.question() != null ? cards.contains(item.sessionId()) : WorkflowStatus.COMPLETED.wireName().equals(item.status())
                || SubSessionMessages.STILL.equals(item.status()) || SubSessionMessages.HELD.equals(item.status()))
                && (item.standing() == null || !item.standing().asksPerson())
                && item.files().isEmpty() && item.notMoved().isEmpty() && item.tell() == null;
    }

    private record Gathered(List<SubSessionMessages.Item> items, List<String> reportIds, List<String> files,
                            boolean mayGoUnsaid) {
    }

    private Gathered gather(String defaultChat, String person, List<Report> waiting) {
        List<SubSessionMessages.Item> items = new ArrayList<>();
        List<String> reportIds = new ArrayList<>();
        List<String> gone = new ArrayList<>();
        Set<String> brought = new LinkedHashSet<>();
        Set<String> cards = null;
        int still = 0;
        boolean mayGoUnsaid = true;
        for (Report report : waiting) {
            if (report.idle() ? still == STILL_MAX : items.size() - still == ITEMS_MAX) {
                continue;
            }
            // 더 새 버전이 세운 줄이다 — 전할 것이 없다고 걷지 않고 그 버전에 남긴다.
            if (report.unread()) {
                continue;
            }
            if (report.questionId() == null && awaitsContinuation(report)) {
                continue;
            }
            SessionInfo there = sessions.find(report.sessionId(), person).orElse(null);
            SubSessionMessages.Item item = null;
            if (there != null) {
                cards = cards == null ? subSessions.cardsIn(defaultChat, person).keySet() : cards;
                // 줄에 서 있는 사이 이어졌거나 끝난 것은 전할 것이 없다.
                item = report.idle() ? standsStill(defaultChat, person, there.id(), cards)
                                ? notice(there, SubSessionMessages.STILL) : null
                        : report.held() ? subSessions.held(there.id(), person)
                                ? notice(there, SubSessionMessages.HELD) : null
                        : report.questionId() != null && !report.ownAnswer() ? question(defaultChat, person, there, report)
                        // 그 사이 사람이 거기서 보았다.
                        : report.ownAnswer() && !there.unread() ? null
                        : result(defaultChat, person, there, report, brought, cards);
            }
            if (item == null) {
                gone.add(report.id());
            } else {
                still += report.idle() ? 1 : 0;
                items.add(item);
                // 사람이 그 세션에서 물은 것의 답이라, 전하지 않으면 아무도 보지 못한 채 치워진다.
                mayGoUnsaid &= !report.ownAnswer() && mayGoUnsaid(item, cards);
                reportIds.add(report.id());
            }
        }
        if (!gone.isEmpty()) {
            links.dropped(gone);
        }
        return new Gathered(items, reportIds, List.copyOf(brought), mayGoUnsaid);
    }

    // 끊긴 턴 앞의 턴이 다 끝낸 결과는 기다리지 않는다.
    private boolean awaitsContinuation(Report report) {
        return toBeContinued.test(report.sessionId())
                && store.latestTurn(report.sessionId()).filter(report.workflowId()::equals).isPresent();
    }

    private static SubSessionMessages.Item notice(SessionInfo there, String status) {
        return new SubSessionMessages.Item(there.id(), titleOf(there), status, null, null, false, List.of(), List.of(),
                List.of());
    }

    // 무엇을 기다리는지, 또는 아무것도 기다리지 않는지. 아직 무엇이 돌거나 카드가 서 있으면 말하지 않는다(null).
    private SubSessionMessages.Standing standing(String defaultChat, String person, String sessionId, Set<String> cards) {
        List<Wait> waits = subSessions.waitsIn(List.of(sessionId), person).getOrDefault(sessionId, List.of());
        if (!waits.isEmpty()) {
            SubSessionMessages messages = subSessions.messages(person);
            return new SubSessionMessages.Standing(waits.stream().map(messages::waitLine).toList(),
                    waits.stream().anyMatch(w -> SessionWaitStore.PERSON.equals(w.server())
                            && !links.toldAfter(sessionId, defaultChat, w.createdAt())));
        }
        return standsStill(defaultChat, person, sessionId, cards) ? new SubSessionMessages.Standing(List.of(), false) : null;
    }

    // 그 사이 사람이 답했으면 전할 것이 없다.
    private SubSessionMessages.Item question(String defaultChat, String person, SessionInfo there, Report report) {
        return subSessions.waitingQuestion(defaultChat, person, there.id())
                .filter(q -> q.id().equals(report.questionId()))
                .map(q -> new SubSessionMessages.Item(there.id(), titleOf(there), null,
                        new SubSessionMessages.Asked(q.id(), q.prompt()), null, false, List.of(), List.of(), List.of(),
                        subSessions.tell(there.id())))
                .orElse(null);
    }

    private SubSessionMessages.Item result(String defaultChat, String person, SessionInfo there, Report report,
                                           Set<String> brought, Set<String> cards) {
        Turn turn = links.turn(report.workflowId()).orElse(null);
        if (turn == null) {
            return null;
        }
        List<StoredEntry> entries = store.turnEntries(there.id(), turn.workflowId(), person);
        String answer = TurnTexts.answer(entries);
        Entry.UserMessage asked = report.ownAnswer() && turn.startedBy() == null ? TurnTexts.question(entries) : null;
        List<String> joined = Stream.concat(Stream.ofNullable(asked), TurnTexts.joined(entries).stream())
                .map(Entry.UserMessage::whole)
                .filter(t -> !SubSessionMessages.fromDefaultChat(t)).map(t -> TurnTexts.clip(t, JOINED_CHARS)).toList();
        List<String> placed = new ArrayList<>();
        List<String> notMoved = new ArrayList<>();
        bringFiles(defaultChat, person, there, turn, entries, placed, notMoved);
        brought.addAll(placed);
        return new SubSessionMessages.Item(there.id(), titleOf(there), turn.status(), null,
                TurnTexts.clip(answer, ANSWER_CHARS), answer != null && answer.length() > ANSWER_CHARS, joined, placed,
                notMoved, subSessions.tell(there.id()), standing(defaultChat, person, there.id(), cards));
    }

    private static String titleOf(SessionInfo there) {
        return there.title() == null ? there.id() : TurnTexts.line(there.title(), SubSessions.TITLE_MAX);
    }

    // ===== 결과 파일 =====

    private void bringFiles(String defaultChat, String person, SessionInfo there, Turn turn, List<StoredEntry> entries,
                            List<String> placed, List<String> notMoved) {
        if (!sessions.hasWorkspace() || !person.equals(there.ownerId())) {
            return;
        }
        notMoved.addAll(TurnFailures.leftInSandbox(entries.stream().map(StoredEntry::entry).toList()));
        List<SessionWorkspaceService.Entry> made;
        try {
            made = files.list(person, there.id()).stream().filter(f -> Workspace.isResult(f.name())
                    && madeIn(turn, entries, f)).toList();
        } catch (IOException | UncheckedIOException e) {
            // 훑는 도중에 막히면 UncheckedIOException 이 온다.
            log.warn("[sub-session] {} 의 결과 파일을 읽지 못했다: {}", there.id(), e.toString());
            List<String> recorded = entries.stream().map(StoredEntry::entry).filter(Entry.File.class::isInstance)
                    .map(f -> ((Entry.File) f).name()).filter(Workspace::isResult).toList();
            // 기록도 없으면 파일이 있었는지 알 수 없다 — 없다고 하지 않고 결과 폴더를 댄다.
            (recorded.isEmpty() ? List.of(OUTPUTS) : recorded).stream().filter(name -> !notMoved.contains(name))
                    .distinct().toList().forEach(notMoved::add);
            return;
        }
        for (SessionWorkspaceService.Entry file : made) {
            try {
                Path source = files.resolve(person, there.id(), file.name()).orElseThrow(
                        () -> new IOException("the file is gone"));
                placed.add(results.bring(person, defaultChat, there.id(), folderOf(titleOf(there)),
                        file.name().substring(OUTPUTS.length()), FileBody.of(source)));
            } catch (IOException | IllegalArgumentException e) {
                log.warn("[sub-session] 결과 파일을 기본 채팅에 옮기지 못했다: {}", files.failureReason(e));
                notMoved.add(file.name());
            }
        }
    }

    // 기록에 없는 파일은 고친 때로 안다 — Claude·Codex 의 턴이 결과 파일을 기록에 남기기 전의 턴과, 목록을 읽지 못한 턴이 그렇다.
    private static boolean madeIn(Turn turn, List<StoredEntry> entries, SessionWorkspaceService.Entry file) {
        boolean recorded = entries.stream().map(StoredEntry::entry).anyMatch(e -> e instanceof Entry.File made
                && made.name().equals(file.name()));
        if (recorded) {
            return true;
        }
        Instant from = turn.startedAt().toInstant(ZoneOffset.UTC);
        Instant to = turn.endedAt() == null ? null : turn.endedAt().toInstant(ZoneOffset.UTC).plusSeconds(1);
        return !file.modifiedAt().isBefore(from) && (to == null || !file.modifiedAt().isAfter(to));
    }

    private static String folderOf(String title) {
        return title.replace('/', '_').replace('\\', '_').replace("..", "_");
    }
}
