package com.daquv.quviagent.session;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import com.daquv.quviagent.adapter.BackgroundTask;
import com.daquv.quviagent.askorder.Ask;
import com.daquv.quviagent.askorder.Asks;
import com.daquv.quviagent.contract.RoomsApi;
import com.daquv.quviagent.sandbox.LeftCommand;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionStore.SessionInfo;
import com.daquv.quviagent.store.SessionStore.TurnStarter;
import com.daquv.quviagent.store.SessionWaitStore;
import com.daquv.quviagent.store.SessionWaitStore.Wait;
import com.daquv.quviagent.store.SubSessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 대화가 바깥의 일 하나를 기다린다 — 등록된 MCP Server 의 읽는 도구를 그 사람으로 되풀이해 읽다가, 정한 자리의 값이 정한 것이 되면
 * 그 대화의 다음 턴으로 한 번 전한다. 대화의 샌드박스에 띄워 둔 명령이 끝나는 것, 그 사람의 다른 대화가 할 일을 마치는 것, 정한 때가 되는
 * 것, 사람들의 방에 남의 말이 오는 것도 같은 길로 기다린다. 그 사람이 정하기를 기다리는 것은 적어 두기만 한다 — 그 사람의 말이 곧 소식이라 따로 전하지 않는다. 기한이 지나거나 {@link #GIVE_UP} 동안 읽지 못해도 한 번 전하고 끝난다.
 *
 * <p>불변식: 기다림은 DB 에 있다 — 어느 인스턴스가 죽거나 다시 떠도 남은 쪽이 잇는다. 읽는 차례와 끝은 조건을 건 문장 하나가 정해
 * 인스턴스가 여럿이어도 한 번이다. 전했다고 적는 것은 말이 들어간 뒤다: 그 사이에 죽으면 잃지 않고 한 번 더 전한다.
 */
@Slf4j
final class SessionWaits {

    static final int WAITS_FOR_MAX = 200;
    static final int ARGUMENTS_MAX = 2_000;
    static final int WANTED_MAX = 1_000;
    static final int VALUE_MAX = 200;
    static final int PATH_MAX = 200;
    static final int POLL_MAX = 1_440;
    static final int HOURS_MAX = 8_784;
    /** 서버의 재배포는 이보다 짧고, 끝난 동의나 사라진 도구는 이만큼 뒤에 사람이 안다. */
    static final Duration GIVE_UP = Duration.ofHours(1);
    /** 샌드박스가 있는 인스턴스가 읽을 차례를 이만큼 놓치면 그 인스턴스는 없는 것으로 보고 다른 쪽이 읽는다. */
    private static final Duration OWNER_GRACE = Duration.ofMinutes(5);
    private static final String COMMAND_DONE = "exited";
    private static final String UNANSWERED = Ask.State.UNANSWERED.name().toLowerCase(Locale.ROOT);
    private static final int DUE_PER_TICK = 200;
    private static final int READERS = 4;
    private static final int ITEMS_MAX = 20;
    /** 한 소식에 싣는 방의 말. 더 있으면 마지막 것 뒤부터 다시 기다려 바로 받는다. */
    private static final int ROOM_MESSAGES = 20;
    // 답은 여러 말로 나뉘어 온다 — 이만큼 조용하면 다 온 것으로 보고, 말이 끊이지 않아도 이보다 오래 모으지 않는다.
    private static final Duration ROOM_QUIET = Duration.ofSeconds(10);
    private static final Duration ROOM_GATHER = Duration.ofMinutes(1);

    /**
     * @param defaultDays        기한을 말하지 않은 기다림의 기한(일). 0 이하면 {@link #HOURS_MAX}
     * @param maxPerConversation 한 대화가 함께 기다리는 상한. 0 이하면 상한이 없다
     */
    record Limits(int defaultDays, int maxPerConversation) {
    }

    /**
     * @param wanted 이 가운데 하나가 되면 끝난다
     * @param hours  기한(시간). null 이면 배포의 것
     */
    record Read(String waitsFor, String server, String tool, Map<String, Object> arguments, String path,
               List<String> wanted, int pollMinutes, Integer hours) {
    }

    /**
     * @param kept    등록한 것. 이미 그렇게 되어 있어 등록하지 않았으면 null
     * @param already 같은 것을 이미 기다리고 있었다
     */
    record Started(Wait kept, String value, boolean already) {
    }

    /**
     * 방에 온 남의 말, 먼저 온 것부터.
     *
     * @param more 이 뒤에도 더 있다
     */
    record Came(List<RoomsApi.Message> messages, boolean more) {
    }

    /** @param came 이미 와 있어 등록하지 않았으면 그 말들, 등록했으면 null */
    record RoomStarted(Started started, Came came) {
    }

    private final SessionWaitStore waits;
    private final WaitSource source;
    private final SubSessions subSessions;
    private final SessionService sessions;
    private final SessionStore store;
    private final TriggerTurns turns;
    private final SubSessionReports.Exclusive exclusive;
    private final Asks asks;
    private final AskCards cards;
    private final RoomService rooms;
    private final BooleanSupplier serving;
    private final Limits limits;
    private final long tickMs;
    // 느린 서버의 읽기가 다음 차례까지 가면 겹쳐 읽지 않는다.
    private final Set<String> reading = ConcurrentHashMap.newKeySet();
    // 명령을 띄우고 있는 대화와 그 기다림 — 한 턴이 같은 명령을 나란히 부르면 두 번 돈다.
    private final Map<String, String> leaving = new ConcurrentHashMap<>();
    private ScheduledExecutorService worker;
    private ExecutorService readers;

    SessionWaits(SessionWaitStore waits, WaitSource source, SubSessions subSessions, SessionService sessions,
                 SessionStore store, TriggerTurns turns, SubSessionReports.Exclusive exclusive, BooleanSupplier serving,
                 Limits limits, long tickMs, Asks asks, AskCards cards, RoomService rooms) {
        this.rooms = rooms;
        this.asks = asks;
        this.cards = cards;
        this.waits = waits;
        this.source = source;
        this.subSessions = subSessions;
        this.sessions = sessions;
        this.store = store;
        this.turns = turns;
        this.exclusive = exclusive;
        this.serving = serving;
        this.limits = limits;
        this.tickMs = tickMs;
    }

    void start() {
        sessions.executor().holdWhile(id -> !waits.withCommand(List.of(id)).isEmpty());
        // 띄우고 있는 명령은 아직 프로세스가 없다 — 지금 읽으면 없어진 것으로 보인다.
        sessions.executor().whenEmptied(id -> waits.readCommandsNow(id, leaving.getOrDefault(id, "none")));
        sessions.commandsLeft(new SessionService.CommandsLeft() {
            @Override
            public Set<String> among(Collection<String> sessionIds) {
                return waits.withCommand(sessionIds);
            }

            @Override
            public List<BackgroundTask> running(String sessionId, String person) {
                return waits.open(sessionId, person).stream().filter(w -> w.command() && w.outcome() == null)
                        .map(w -> new BackgroundTask(w.id(), BackgroundTask.LEFT_COMMAND, w.waitsFor(), null, null,
                                w.createdAt().toInstant(ZoneOffset.UTC).toEpochMilli(), null, null, null, null, commandOf(w)))
                        .toList();
            }

            @Override
            public boolean end(String sessionId, String person, String id) {
                return running(sessionId, person).stream().anyMatch(t -> t.id().equals(id)) && cancel(sessionId, person, id);
            }

            @Override
            public void beforeEnding(String sessionId) {
                settle(sessionId);
            }

            @Override
            public void ended(String sessionId) {
                waits.commands(sessionId).forEach(w -> waits.dropOne(w.id()));
            }
        });
        worker = Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "session-waits"));
        readers = Executors.newFixedThreadPool(READERS, r -> daemon(r, "session-wait-read"));
        worker.scheduleWithFixedDelay(this::tick, tickMs, tickMs, TimeUnit.MILLISECONDS);
    }

    void stop() {
        if (worker != null) {
            worker.shutdownNow();
            readers.shutdownNow();
        }
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    private void tick() {
        try {
            if (serving.getAsBoolean()) {
                readDue(readers);
                endCancelled(readers);
                tellReady();
            }
        } catch (Throwable e) {
            // 던지면 다음 tick 이 다시 잡히지 않는다.
            log.warn("[wait] 기다리는 것을 살피지 못했다 — 다음에 다시 본다: {}", e.toString());
        }
    }

    // ===== 등록 =====

    /**
     * 지금 한 번 읽고 등록한다 — 등록하기 전에 생긴 일도 놓치지 않는다.
     *
     * @throws SessionService.Rejected 등록할 수 없을 때. 글은 에이전트가 읽는다
     */
    Started start(String sessionId, String person, Read ask) {
        waitable(sessionId, person);
        if (sessions.choseWithout(sessionId, WaitForTool.NAME)) {
            throw refused("this conversation was given only some tools, so it cannot read a server here; it can wait for "
                    + "session, at or personDecides");
        }
        Long universe = sessions.universe(sessionId);
        String arguments = json(ask.arguments());
        String wanted = json(ask.wanted());
        if (arguments.length() > ARGUMENTS_MAX || wanted.length() > WANTED_MAX) {
            throw refused("the arguments or the values are too long");
        }
        String value;
        try {
            source.check(person, ask.server(), ask.tool());
            value = valueAt(source.read(person, universe, ask.server(), ask.tool(), arguments), ask.path());
        } catch (WaitSource.Unread e) {
            throw refused(e.getMessage());
        }
        if (ask.wanted().contains(value)) {
            return new Started(null, value, false);
        }
        return register(sessionId, person, universe, ask, arguments, wanted, value);
    }

    /**
     * 명령을 대화의 샌드박스에 띄워 두고 끝나기를 기다린다.
     *
     * @param hours 기한(시간). null 이면 배포의 것. 기한이 지난 명령은 끝낸다
     * @throws SessionService.Rejected 띄울 수 없을 때. 글은 에이전트가 읽는다
     */
    Started startCommand(String sessionId, String person, String waitsFor, String command, Integer hours) {
        SessionInfo here = waitable(sessionId, person);
        String why = sessions.whyNoCommand(sessionId, person);
        if (why != null) {
            throw refused(why);
        }
        String arguments = json(Map.of("command", command));
        if (arguments.length() > ARGUMENTS_MAX) {
            throw refused("the command is too long; write it to a script file first and run that file");
        }
        String id = "wait-" + UUID.randomUUID();
        if (leaving.putIfAbsent(sessionId, id) != null) {
            throw refused("another command of this conversation is being started; ask again when it has");
        }
        try {
            List<Wait> open = waits.open(sessionId, person);
            Wait same = runningSame(open, arguments);
            if (same != null && sessions.executor().reaches(sessionId)) {
                // 마지막 차례 뒤에 끝났을 수 있다 — 끝난 것을 돈다고 하면 고친 뒤의 같은 명령이 돌지 않는다.
                lookAtCommand(same, false);
                open = waits.open(sessionId, person);
                same = runningSame(open, arguments);
            }
            if (same != null) {
                return new Started(same, same.lastValue(), true);
            }
            withinLimit(open);
            LocalDateTime now = waits.now();
            LocalDateTime deadline = deadline(now, hours);
            String commandId = "cmd-" + UUID.randomUUID();
            // 줄이 먼저다 — 띄운 직후 이 인스턴스가 죽어도 명령을 아는 쪽이 남는다.
            waits.add(new Wait(id, sessionId, person, sessions.universe(sessionId), waitsFor, SessionWaitStore.SANDBOX,
                    commandId, arguments, "/state", json(List.of(COMMAND_DONE)), "running", 1, next(now, 1, deadline),
                    deadline, null, null, null, now));
            try {
                sessions.executor().leave(here.ownerId(), sessionId, commandId, command);
            } catch (IOException | RuntimeException e) {
                waits.dropOne(id);
                sessions.executor().endLeft(sessionId, commandId);
                log.warn("[wait] 대화 {} 에 명령을 띄워 두지 못했다: {}", sessionId, e.toString());
                throw refused(e instanceof IOException ? e.getMessage() : "the command could not be started");
            }
            return new Started(waits.find(id).orElseThrow(), "running", false);
        } finally {
            leaving.remove(sessionId);
        }
    }

    private static Wait runningSame(List<Wait> open, String arguments) {
        return open.stream().filter(w -> w.outcome() == null && w.command() && w.arguments().equals(arguments))
                .findFirst().orElse(null);
    }

    private SessionInfo waitable(String sessionId, String person) {
        SessionInfo here = sessions.find(sessionId, person).orElseThrow(() -> refused("no such conversation"));
        if (here.room()) {
            throw refused("a room between people cannot wait; do it in a conversation with the agent");
        }
        return here;
    }

    private void withinLimit(List<Wait> open) {
        if (limits.maxPerConversation() > 0 && open.size() >= limits.maxPerConversation()) {
            throw refused("this conversation already waits for " + open.size() + " things, the most this deployment "
                    + "allows; cancel one first");
        }
    }

    // 기한이 없는 기다림은 없다 — 기다리는 대화는 대상이 끝나도 지워지지 않아, 끝나지 않으면 영영 남는다.
    private LocalDateTime deadline(LocalDateTime now, Integer hours) {
        return hours != null ? now.plusHours(hours)
                : limits.defaultDays() > 0 ? now.plusDays(limits.defaultDays()) : now.plusHours(HOURS_MAX);
    }

    // 한 턴이 같은 등록을 나란히 불러도 하나만 남는다 — 대화의 턴은 한 인스턴스에서만 돈다.
    private synchronized Started register(String sessionId, String person, Long universe, Read ask, String arguments,
                                          String wanted, String value) {
        List<Wait> open = waits.open(sessionId, person);
        Wait same = open.stream().filter(w -> w.outcome() == null && w.server().equals(ask.server())
                && w.tool().equals(ask.tool()) && w.arguments().equals(arguments) && w.valuePath().equals(ask.path())
                && w.wantedValues().equals(wanted)).findFirst().orElse(null);
        if (same != null) {
            return new Started(same, value, true);
        }
        withinLimit(open);
        LocalDateTime now = waits.now();
        LocalDateTime deadline = deadline(now, ask.hours());
        String id = "wait-" + UUID.randomUUID();
        waits.add(new Wait(id, sessionId, person, universe, ask.waitsFor(), ask.server(), ask.tool(), arguments,
                ask.path(), wanted, cut(value), ask.pollMinutes(), next(now, ask.pollMinutes(), deadline), deadline, null,
                null, null, now));
        return new Started(waits.find(id).orElseThrow(), value, false);
    }

    /**
     * 그 사람의 다른 대화가 할 일을 마치기를 기다린다 — 거기서 도는 것이 없고 그 대화가 기다리는 것도 없을 때다.
     *
     * @throws SessionService.Rejected 기다릴 수 없을 때. 글은 에이전트가 읽는다
     */
    Started startSession(String sessionId, String person, String waitsFor, String target, Integer hours) {
        waitable(sessionId, person);
        if (target.equals(sessionId)) {
            throw refused("that is this conversation");
        }
        if (sessions.find(target, person).filter(s -> !s.room()).isEmpty()) {
            throw refused("no session this person may read has sessionId '" + target + "'");
        }
        if (subSessions.isDefaultChat(target, person)) {
            throw refused("that is the person's own agent conversation, which never ends");
        }
        if (waitsOn(target, sessionId, person)) {
            throw refused("that session itself waits for this one, so neither would ever go on");
        }
        Standing now = standing(target, person);
        return now.ended() ? new Started(null, now.value(), false) : inside(sessionId, person, waitsFor,
                SessionWaitStore.SESSION, Map.of("sessionId", target), now.value(), null, hours);
    }

    /** 그 사람이 정하기를 기다린다고 적는다 — 그 사람이나 그 사람의 기본 채팅이 이 대화에 말하면 끝난다. */
    Started startPerson(String sessionId, String person, String waitsFor, Integer hours) {
        waitable(sessionId, person);
        return inside(sessionId, person, waitsFor, SessionWaitStore.PERSON, Map.of("decides", waitsFor), null, null, hours);
    }

    /** @param at UTC. 이미 지났으면 등록하지 않는다 */
    Started startTime(String sessionId, String person, String waitsFor, LocalDateTime at) {
        waitable(sessionId, person);
        LocalDateTime now = waits.now();
        if (!at.isAfter(now)) {
            return new Started(null, null, false);
        }
        if (at.isAfter(now.plusHours(HOURS_MAX))) {
            throw refused("the time is more than " + HOURS_MAX / 24 + " days away");
        }
        return inside(sessionId, person, waitsFor, SessionWaitStore.TIME, Map.of("at", at + "Z"), null, at, null);
    }

    /**
     * 사람들의 방에 그 사람이 아닌 사람의 말이 오기를 기다린다.
     *
     * @param afterMessage 이 말 뒤에 온 것만 센다. null 이면 그 사람이 거기서 마지막으로 한 말 뒤다
     * @throws SessionService.Rejected 기다릴 수 없을 때. 글은 에이전트가 읽는다
     */
    synchronized RoomStarted startRoom(String sessionId, String person, String waitsFor, String roomId,
                                       String afterMessage, Integer hours) {
        waitable(sessionId, person);
        if (sessions.choseWithout(sessionId, WaitForTool.NAME)) {
            throw refused("this conversation was given only some tools, so it cannot read a room here; it can wait for "
                    + "session, at or personDecides");
        }
        int after = rooms.placeForAgent(roomId, person, afterMessage);
        // 한 방의 같은 말을 두 기다림이 두 번 전하지 않는다.
        List<Wait> same = waits.open(sessionId, person).stream().filter(w -> SessionWaitStore.ROOM.equals(w.server())
                && w.tool().equals(roomId) && (w.outcome() == null || SessionWaitStore.MET.equals(w.outcome()))).toList();
        if (afterMessage == null && !same.isEmpty()) {
            // 앞의 것이 더 앞에서부터 센다 — 새로 걸면 앞 물음에 온 답을 놓친다.
            return new RoomStarted(new Started(same.get(0), same.get(0).lastValue(), true), null);
        }
        Came came = cameIn(roomId, person, after).orElseThrow(RoomService::notFound);
        LocalDateTime now = waits.now();
        LocalDateTime settles = settles(came);
        if (settles != null && !settles.isAfter(now)) {
            same.forEach(w -> waits.cancel(w.id(), sessionId, person));
            return new RoomStarted(new Started(null, newest(came), false), came);
        }
        String arguments = json(Map.of("roomId", roomId, "after", after));
        Wait equal = same.stream().filter(w -> w.outcome() == null && w.arguments().equals(arguments)).findFirst()
                .orElse(null);
        if (equal != null) {
            return new RoomStarted(new Started(equal, equal.lastValue(), true), null);
        }
        same.forEach(w -> waits.cancel(w.id(), sessionId, person));
        withinLimit(waits.open(sessionId, person));
        LocalDateTime deadline = deadline(now, hours);
        String id = "wait-" + UUID.randomUUID();
        waits.add(new Wait(id, sessionId, person, sessions.universe(sessionId), waitsFor, SessionWaitStore.ROOM, roomId,
                arguments, "/state", json(List.of("ended")), newest(came), 1,
                settles != null ? settles : next(now, 1, deadline), deadline, null, null, null, now));
        return new RoomStarted(new Started(waits.find(id).orElseThrow(), newest(came), false), null);
    }

    // 에이전트가 읽는 그 사람의 방이 아니면 빈 값 — 나간 것과 닫힌 것을 가르지 않는다.
    private Optional<Came> cameIn(String roomId, String person, int after) {
        return rooms.othersAfterForAgent(roomId, person, after, ROOM_MESSAGES + 1).map(all -> all.size() > ROOM_MESSAGES
                ? new Came(all.subList(0, ROOM_MESSAGES), true) : new Came(all, false));
    }

    // 다 온 것으로 볼 때. 온 것이 없으면 null.
    private static LocalDateTime settles(Came came) {
        if (came.messages().isEmpty()) {
            return null;
        }
        LocalDateTime first = utc(came.messages().get(0).at()).plus(ROOM_GATHER);
        LocalDateTime last = utc(came.messages().get(came.messages().size() - 1).at()).plus(ROOM_QUIET);
        return came.more() || first.isBefore(last) ? first : last;
    }

    private static LocalDateTime utc(long epochMs) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMs), ZoneOffset.UTC);
    }

    private static String newest(Came came) {
        return came.messages().isEmpty() ? null : came.messages().get(came.messages().size() - 1).id();
    }

    private static int afterOf(Wait wait) {
        return Integer.parseInt(field(wait, "after"));
    }

    void refuseUnlessWaitable(String sessionId, String person) {
        waitable(sessionId, person);
        withinLimit(waits.open(sessionId, person));
    }

    /** 물은 것의 답을 기다린다 — 답이 없다고 전한 뒤에도 다시 걸려, 늦은 답까지 전한다. */
    synchronized void startAsk(String sessionId, String person, String waitsFor, long askId) {
        if (waitsOnAsk(sessionId, person, askId, null)) {
            return;
        }
        inside(sessionId, person, waitsFor, SessionWaitStore.ASK, Map.of("askId", String.valueOf(askId)), null, null,
                HOURS_MAX);
    }

    // 답이 없다고 전한 뒤에 다시 건 것도 같은 물음의 기다림이다 — 둘이 서면 한 답을 두 번 전한다.
    private boolean waitsOnAsk(String sessionId, String person, long askId, String besides) {
        return waits.open(sessionId, person).stream().anyMatch(w -> SessionWaitStore.ASK.equals(w.server())
                && askOf(w) == askId && !w.id().equals(besides) && !SessionWaitStore.EXPIRED.equals(w.outcome()));
    }

    void dropAsk(String sessionId, String person, long askId) {
        waits.open(sessionId, person).stream().filter(w -> SessionWaitStore.ASK.equals(w.server()) && askOf(w) == askId)
                .forEach(w -> waits.cancel(w.id(), sessionId, person));
    }

    private static long askOf(Wait wait) {
        return Long.parseLong(field(wait, "askId"));
    }

    // 앱 안에서 아는 것이라 바깥을 읽지 않는다. @param at 정한 때. 때를 기다리는 것이 아니면 null
    private synchronized Started inside(String sessionId, String person, String waitsFor, String on,
                                        Map<String, Object> what, String value, LocalDateTime at, Integer hours) {
        List<Wait> open = waits.open(sessionId, person);
        String arguments = json(what);
        Wait same = open.stream().filter(w -> w.outcome() == null && w.server().equals(on)
                && w.arguments().equals(arguments)).findFirst().orElse(null);
        if (same != null) {
            return new Started(same, same.lastValue(), true);
        }
        withinLimit(open);
        LocalDateTime now = waits.now();
        LocalDateTime deadline = at != null ? at : deadline(now, hours);
        String id = "wait-" + UUID.randomUUID();
        waits.add(new Wait(id, sessionId, person, sessions.universe(sessionId), waitsFor, on, on.substring(1), arguments,
                "/state", json(List.of("ended")), value, 1,
                SessionWaitStore.SESSION.equals(on) || SessionWaitStore.ASK.equals(on) ? next(now, 1, deadline) : deadline,
                deadline, null, null, null, now));
        return new Started(waits.find(id).orElseThrow(), value, false);
    }

    // 서로 기다리면 둘 다 기한까지 멈춘다.
    private boolean waitsOn(String from, String target, String person) {
        Set<String> seen = new HashSet<>();
        Deque<String> next = new ArrayDeque<>(List.of(from));
        while (!next.isEmpty()) {
            String one = next.pop();
            if (!seen.add(one)) {
                continue;
            }
            for (Wait w : waits.open(one, person)) {
                if (SessionWaitStore.SESSION.equals(w.server())) {
                    String on = sessionOf(w);
                    if (on.equals(target)) {
                        return true;
                    }
                    next.push(on);
                }
            }
        }
        return false;
    }

    /** @param value 끝났으면 마지막 턴이 어떻게 끝났는지, 아니면 무엇을 하고 있는지 */
    private record Standing(boolean ended, String value) {
    }

    private Standing standing(String target, String person) {
        // 대화의 상태보다 먼저 읽는다 — 소식은 턴이 선 뒤에 전한 것이 되므로, 여기서 남은 것이 없으면 그 턴은 아래에서 보인다.
        boolean waiting = waits.anyOpen(target);
        SessionInfo there = sessions.find(target, person).orElse(null);
        if (there == null) {
            return new Standing(true, "deleted");
        }
        String state = sessions.shown(List.of(there)).get(0).state();
        if (!"idle".equals(state)) {
            return new Standing(false, state);
        }
        if (waiting) {
            return new Standing(false, "waiting");
        }
        if (turns.awaitsContinuation(target)
                || store.limitStops().stream().anyMatch(s -> s.sessionId().equals(target))) {
            return new Standing(false, "to be continued");
        }
        if (!store.openQuestions(target, person).isEmpty()) {
            return new Standing(false, "asking");
        }
        return new Standing(true, subSessions.lastStatus(target, person));
    }

    /** {@link SessionWaitStore#SESSION} 인 줄이 기다리는 대화. */
    static String sessionOf(Wait wait) {
        return field(wait, "sessionId");
    }

    List<Wait> open(String sessionId, String person) {
        return waits.open(sessionId, person);
    }

    /** {@link #open} 과 같되 명령은 지금을 보고 답한다 — 마지막 차례 뒤에 끝났거나 없어진 것을 돈다고 하지 않는다. */
    List<Wait> openNow(String sessionId, String person) {
        List<Wait> open = waits.open(sessionId, person);
        List<Wait> running = open.stream().filter(w -> w.command() && w.outcome() == null
                && !w.id().equals(leaving.get(sessionId))).toList();
        if (running.isEmpty() || !sessions.executor().reaches(sessionId)) {
            return open;
        }
        for (Wait wait : running) {
            if (!lookAtCommand(wait, false)) {
                break;
            }
        }
        return waits.open(sessionId, person);
    }

    boolean cancel(String sessionId, String person, String waitId) {
        Wait wait = waits.find(waitId).orElse(null);
        if (wait != null && waits.cancelCommand(waitId, sessionId, person)) {
            if (sessions.executor().endLeft(sessionId, wait.tool())) {
                waits.commandEnded(waitId);
            }
            return true;
        }
        return waits.cancel(waitId, sessionId, person);
    }

    private static SessionService.Rejected refused(String why) {
        return new SessionService.Rejected("request.invalid", why);
    }

    // ===== 읽기 =====

    /** 때가 된 것을 읽는다. @param on 읽기가 도는 곳 — 느린 서버가 다른 기다림을 세우지 않는다 */
    void readDue(Executor on) {
        for (Wait wait : waits.due(DUE_PER_TICK)) {
            try {
                if (wait.command() && !sessions.executor().reaches(wait.sessionId())
                        && wait.nextReadAt().plus(OWNER_GRACE).isAfter(waits.now())) {
                    continue;
                }
            } catch (RuntimeException e) {
                // 여기서 던지면 그 뒤에 선 것까지 이 차례에 읽히지 않는다.
                log.warn("[wait] {} 의 샌드박스가 어디 있는지 읽지 못했다 — 다음 차례에 다시 본다: {}", wait.id(), e.toString());
                continue;
            }
            if (!reading.add(wait.id())) {
                continue;
            }
            boolean handed = false;
            try {
                LocalDateTime now = waits.now();
                if (waits.claim(wait, next(now, wait.pollMinutes(), wait.deadlineAt()))) {
                    on.execute(() -> {
                        try {
                            look(wait);
                        } catch (RuntimeException e) {
                            log.warn("[wait] {} 를 살피지 못했다 — 다음 차례에 다시 본다: {}", wait.id(), e.toString());
                        } finally {
                            reading.remove(wait.id());
                        }
                    });
                    handed = true;
                }
            } finally {
                if (!handed) {
                    reading.remove(wait.id());
                }
            }
        }
    }

    /** 거둔 기다림의 명령 가운데 그때 끝내지 못한 것을 끝낸다 — 샌드박스가 있는 인스턴스가 한다. */
    void endCancelled(Executor on) {
        for (Wait wait : waits.toEnd(DUE_PER_TICK)) {
            try {
                LocalDateTime now = waits.now();
                if (!wait.failingSince().plus(GIVE_UP).isAfter(now)) {
                    // 그 인스턴스는 없는 것으로 본다 — 남은 샌드박스는 유휴 정지가 멈춘다.
                    log.warn("[wait] 거둔 {} 의 명령을 끝내지 못한 채 그만둔다", wait.id());
                    waits.commandEnded(wait.id());
                } else if (sessions.executor().reaches(wait.sessionId()) && waits.claimEnding(wait, now.plusMinutes(1))) {
                    on.execute(() -> {
                        try {
                            if (sessions.executor().endLeft(wait.sessionId(), wait.tool())) {
                                waits.commandEnded(wait.id());
                            }
                        } catch (RuntimeException e) {
                            log.warn("[wait] 거둔 {} 의 명령을 끝냈다고 적지 못했다 — 다음 차례에 다시 본다: {}", wait.id(), e.toString());
                        }
                    });
                }
            } catch (RuntimeException e) {
                log.warn("[wait] 거둔 {} 의 명령을 끝내지 못했다 — 다음 차례에 다시 본다: {}", wait.id(), e.toString());
            }
        }
    }

    // 기한에는 꼭 한 번 읽는다 — 마지막 차례와 기한 사이에 생긴 일을 오지 않았다고 전하지 않는다.
    private static LocalDateTime next(LocalDateTime now, int pollMinutes, LocalDateTime deadline) {
        LocalDateTime next = now.plusMinutes(pollMinutes);
        return deadline != null && deadline.isAfter(now) && deadline.isBefore(next) ? deadline : next;
    }

    private void look(Wait wait) {
        if (turns.reach(wait.sessionId(), wait.userId()) == TriggerTurns.Reach.GONE) {
            waits.open(wait.sessionId(), wait.userId()).stream().filter(Wait::command)
                    .forEach(w -> sessions.executor().endLeft(w.sessionId(), w.tool()));
            drop(wait.sessionId(), wait.userId());
            return;
        }
        boolean overdue = wait.deadlineAt() != null && !wait.deadlineAt().isAfter(waits.now());
        if (wait.command()) {
            lookAtCommand(wait, overdue);
            return;
        }
        if (SessionWaitStore.SESSION.equals(wait.server())) {
            Standing now = standing(sessionOf(wait), wait.userId());
            waits.seen(wait.id(), now.value());
            if (now.ended() || overdue) {
                waits.ready(wait.id(), now.ended() ? SessionWaitStore.MET : SessionWaitStore.EXPIRED);
            }
            return;
        }
        if (SessionWaitStore.ASK.equals(wait.server())) {
            Ask ask = asks.find(askOf(wait));
            String now = ask == null ? "deleted" : ask.state().name().toLowerCase(Locale.ROOT);
            waits.seen(wait.id(), now);
            putAwayUnanswered(ask);
            // 결정을 서버에 보내는 동안은 아직 끝이 아니다 — 끝나거나 다시 열린다.
            boolean open = ask != null && (ask.state() == Ask.State.OPEN || ask.state() == Ask.State.DECIDING);
            if (!open && !now.equals(field(wait, "told"))) {
                waits.ready(wait.id(), SessionWaitStore.MET);
            } else if (overdue) {
                waits.ready(wait.id(), SessionWaitStore.EXPIRED);
            }
            return;
        }
        if (SessionWaitStore.ROOM.equals(wait.server())) {
            lookAtRoom(wait, overdue);
            return;
        }
        if (SessionWaitStore.TIME.equals(wait.server()) || SessionWaitStore.PERSON.equals(wait.server())) {
            if (overdue) {
                waits.ready(wait.id(), SessionWaitStore.TIME.equals(wait.server()) ? SessionWaitStore.MET
                        : SessionWaitStore.EXPIRED);
            }
            return;
        }
        if (wait.server().startsWith("$")) {
            // 더 새 버전이 등록한 종류다 — MCP Server 의 이름이 아니므로 부르지 않고 그 버전에 맡긴다.
            return;
        }
        String value;
        try {
            value = valueAt(source.read(wait.userId(), wait.universeId(), wait.server(), wait.tool(), wait.arguments()),
                    wait.valuePath());
        } catch (WaitSource.Unread e) {
            unread(wait, e.getMessage(), overdue);
            return;
        }
        waits.seen(wait.id(), cut(value));
        if (wanted(wait).contains(value)) {
            waits.ready(wait.id(), SessionWaitStore.MET);
        } else if (overdue) {
            waits.ready(wait.id(), SessionWaitStore.EXPIRED);
        }
    }

    private void lookAtRoom(Wait wait, boolean overdue) {
        Came came = cameIn(wait.tool(), wait.userId(), afterOf(wait)).orElse(null);
        if (came == null) {
            waits.ready(wait.id(), SessionWaitStore.GONE);
            return;
        }
        LocalDateTime settles = settles(came);
        if (settles == null) {
            if (overdue) {
                waits.ready(wait.id(), SessionWaitStore.EXPIRED);
            }
            return;
        }
        waits.seen(wait.id(), newest(came));
        if (overdue || !settles.isAfter(waits.now())) {
            waits.ready(wait.id(), SessionWaitStore.MET);
        } else {
            waits.readAt(wait.id(), settles);
        }
    }

    // 물은 대화가 없어졌으면 답을 받을 곳이 없다 — 사람들 앞의 카드도 거둔다.
    private void drop(String sessionId, String person) {
        for (Wait wait : waits.open(sessionId, person)) {
            if (SessionWaitStore.ASK.equals(wait.server())) {
                asks.withdraw(askOf(wait), sessionId, person);
                putAwayUnanswered(asks.find(askOf(wait)));
            }
        }
        waits.drop(sessionId, person);
    }

    // 답할 것이 없어진 대화를 받는 사람의 목록에 남기지 않는다. 다시 불려도 같다 — 거둔 뒤 멈췄어도 다음 차례가 잇는다.
    private void putAwayUnanswered(Ask ask) {
        if (ask != null && (ask.state() == Ask.State.WITHDRAWN || ask.state() == Ask.State.UNSURE)) {
            cards.settled(ask, ask.answeredBy());
        }
    }

    private void unread(Wait wait, String why, boolean overdue) {
        waits.unread(wait.id(), why);
        boolean givenUp = wait.failingSince() != null && !wait.failingSince().plus(GIVE_UP).isAfter(waits.now());
        // 읽지 못한 채 기한이 왔으면 오지 않은 것이 아니라 모르는 것이다.
        if (givenUp || overdue) {
            waits.ready(wait.id(), SessionWaitStore.UNREADABLE);
        }
    }

    /** @return 샌드박스가 답했으면 true */
    private boolean lookAtCommand(Wait wait, boolean overdue) {
        LeftCommand now;
        try {
            now = left(wait);
        } catch (IOException e) {
            unread(wait, e.getMessage(), overdue);
            return false;
        }
        waits.seen(wait.id(), shownState(now));
        switch (now.state()) {
            case EXITED -> waits.ready(wait.id(), SessionWaitStore.MET);
            case GONE -> waits.ready(wait.id(), SessionWaitStore.GONE);
            case RUNNING -> {
                if (overdue) {
                    // 아무도 기다리지 않는 명령을 남기지 않는다.
                    sessions.executor().endLeft(wait.sessionId(), wait.tool());
                    waits.ready(wait.id(), SessionWaitStore.EXPIRED);
                }
            }
        }
        return true;
    }

    String commandOf(Wait wait) {
        return field(wait, "command");
    }

    private static String field(Wait wait, String name) {
        try {
            return JsonMappers.DEFAULT.readTree(wait.arguments()).path(name).asText();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("the stored arguments are not JSON", e);
        }
    }

    String outputOf(Wait wait) {
        return sessions.executor().leftOutput(wait.tool());
    }

    private LeftCommand left(Wait wait) throws IOException {
        String owner = sessions.find(wait.sessionId(), wait.userId()).map(SessionInfo::ownerId)
                .orElseThrow(() -> new IOException("the conversation is gone"));
        return sessions.executor().left(owner, wait.sessionId(), wait.tool());
    }

    private static String shownState(LeftCommand command) {
        return command.state() == LeftCommand.State.EXITED ? "exit code " + command.exitCode()
                : command.state().name().toLowerCase(Locale.ROOT);
    }

    // 샌드박스의 프로세스를 모두 끝내기 전에 본다 — 이미 끝난 명령의 소식까지 버리지 않는다.
    private void settle(String sessionId) {
        for (Wait wait : waits.commands(sessionId)) {
            lookAtCommand(wait, false);
        }
    }

    private static String valueAt(JsonNode body, String path) {
        JsonNode value = body.at(JsonPointer.compile(path));
        if (!value.isValueNode() || value.isNull()) {
            throw new WaitSource.Unread("there is no single value at " + path + " in what the tool returned");
        }
        return value.asText();
    }

    private static List<String> wanted(Wait wait) {
        try {
            return List.of(JsonMappers.DEFAULT.readValue(wait.wantedValues(), String[].class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("the stored values are not JSON", e);
        }
    }

    private static String json(Object value) {
        try {
            return JsonMappers.SORTED.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw refused("the arguments are not JSON");
        }
    }

    private static String cut(String value) {
        return value.length() <= VALUE_MAX ? value : value.substring(0, VALUE_MAX);
    }

    // ===== 전하기 =====

    void tellReady() {
        for (String sessionId : waits.sessionsToTell()) {
            // 도는 사이 자리가 옮겨졌으면 남은 것은 자리를 쥔 인스턴스가 전한다.
            if (!serving.getAsBoolean()) {
                return;
            }
            try {
                // 서브 세션의 소식과 같은 열쇠 — 한 대화에 둘이 함께 턴을 열지 않는다.
                exclusive.run("sub-session-report:" + sessionId, () -> tell(sessionId));
            } catch (RuntimeException e) {
                log.warn("[wait] 대화 {} 에 전하지 못했다 — 다음에 다시 본다: {}", sessionId, e.toString());
            }
        }
    }

    private void tell(String sessionId) {
        List<Wait> all = waits.toTell(sessionId);
        if (all.isEmpty()) {
            return;
        }
        // 여럿이 쓰는 대화에서는 한 사람의 것이 한 턴이다 — 턴은 등록한 사람으로 돈다.
        String person = all.get(0).userId();
        switch (turns.reach(sessionId, person)) {
            case GONE -> {
                drop(sessionId, person);
                return;
            }
            case RUNNING -> {
                return;
            }
            case IDLE -> {
            }
        }
        List<Wait> theirs = all.stream().filter(w -> w.userId().equals(person)).toList();
        // 보이스로 부탁한 일은 답하는 법이 다르므로 한 턴에 섞지 않는다 — 남은 것은 다음에 전한다.
        boolean byVoice = subSessions.byVoice().at(sessionId, person, theirs.get(0).createdAt());
        List<Wait> told = theirs.stream().filter(w -> subSessions.byVoice().at(sessionId, person, w.createdAt()) == byVoice)
                .limit(ITEMS_MAX).toList();
        // 맡긴 턴이 등록한 것이면 그 일의 이어짐이다 — 이 턴의 결과도 맡긴 대화로 간다.
        String reportTo = subSessions.reportTo(sessionId, person, told).orElse(null);
        if (subSessions.reportedToLimit(sessionId, person)) {
            if (reportTo != null) {
                subSessions.noticeHeld(reportTo, sessionId);
            }
            return;
        }
        // 한 번 읽은 것으로 전할 말과 더 기다릴지를 함께 정한다 — 답이 없다고 적은 뒤에 온 답을 놓치지도 두 번 전하지도 않는다.
        Map<String, Ask> asked = new HashMap<>();
        told.stream().filter(w -> SessionWaitStore.ASK.equals(w.server())).forEach(w -> asked.put(w.id(), asks.find(askOf(w))));
        SubSessionMessages messages = subSessions.messages(person);
        String news = messages.waited(told.stream().map(w -> news(w, asked.get(w.id()))).toList());
        String text = byVoice ? store.keepSpoken(sessionId, news, messages.voiceMark()) : news;
        store.stampNextStarter(sessionId, new TurnStarter(SubSessionStore.STARTED_BY_REPORT, reportTo));
        SessionService.Said said;
        try {
            said = sessions.startNext(sessionId, person, text);
        } catch (SessionService.Rejected e) {
            store.stampNextStarter(sessionId, null);
            log.info("[wait] 대화 {} 이 지금 받지 않아 남겨 둔다: {}", sessionId, e.code());
            return;
        } catch (RuntimeException e) {
            store.stampNextStarter(sessionId, null);
            throw e;
        }
        if ("joined".equals(said.mode())) {
            store.stampNextStarter(sessionId, null);
            if (reportTo != null) {
                subSessions.reportJoined(reportTo, sessionId, said.workflowId());
            }
        }
        // 전한 것으로 적기 전에 다시 건다 — 그 사이 멈추면 늦은 답이 갈 곳을 잃는다.
        told.stream().filter(w -> SessionWaitStore.ASK.equals(w.server()) && UNANSWERED.equals(cameOf(w, asked.get(w.id()))))
                .forEach(this::waitOnForALateAnswer);
        waits.told(told.stream().map(Wait::id).toList(), said.workflowId());
    }

    private void waitOnForALateAnswer(Wait w) {
        if (waitsOnAsk(w.sessionId(), w.userId(), askOf(w), w.id())) {
            return;
        }
        LocalDateTime now = waits.now();
        waits.add(new Wait("wait-" + UUID.randomUUID(), w.sessionId(), w.userId(), w.universeId(), w.waitsFor(), w.server(),
                w.tool(), json(Map.of("askId", field(w, "askId"), "told", UNANSWERED)), w.valuePath(), w.wantedValues(),
                UNANSWERED, 1, next(now, 1, null), now.plusHours(HOURS_MAX), null, null, null, now));
    }

    // 끝났으면 지금의 끝이 소식이다 — 살핀 뒤 전하기 전에 온 답도 답으로 전한다.
    private static String cameOf(Wait w, Ask ask) {
        if (ask == null) {
            return "deleted";
        }
        return ask.state().ended() ? ask.state().name().toLowerCase(Locale.ROOT)
                : SessionWaitStore.EXPIRED.equals(w.outcome()) ? w.outcome() : w.lastValue();
    }

    private SubSessionMessages.Waited news(Wait w, Ask ask) {
        if (SessionWaitStore.ASK.equals(w.server())) {
            return SubSessionMessages.Waited.asked(w.waitsFor(), cameOf(w, ask), ask == null ? null : ask.answeredBy(),
                    ask == null ? null : ask.answer());
        }
        if (SessionWaitStore.ROOM.equals(w.server())) {
            // 전하는 때의 권한으로 다시 읽는다 — 살핀 뒤 닫힌 방의 말은 싣지 않고, 그 사이 온 말은 함께 싣는다.
            Came came = SessionWaitStore.GONE.equals(w.outcome()) ? null
                    : cameIn(w.tool(), w.userId(), afterOf(w)).orElse(null);
            return SubSessionMessages.Waited.room(w.waitsFor(), w.tool(), w.outcome(), came);
        }
        if (!w.command()) {
            return new SubSessionMessages.Waited(w.waitsFor(), w.outcome(), "server".equals(w.on())
                    ? w.server() + " · " + w.tool() + " " + w.arguments() + " · " + w.valuePath()
                    : w.on() + " " + w.arguments(), w.lastValue(), w.readError());
        }
        String output = null;
        if (!SessionWaitStore.UNREADABLE.equals(w.outcome())) {
            try {
                output = left(w).tail();
            } catch (IOException | RuntimeException e) {
                // 끝난 것은 안다 — 출력을 못 읽었다고 소식을 미루지 않는다.
                log.warn("[wait] {} 의 출력을 읽지 못했다: {}", w.id(), e.toString());
            }
        }
        return new SubSessionMessages.Waited(w.waitsFor(), w.outcome(),
                commandOf(w) + "\n" + outputOf(w), w.lastValue(), w.readError(), true, output);
    }
}
