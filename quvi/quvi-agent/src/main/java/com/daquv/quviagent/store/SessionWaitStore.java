package com.daquv.quviagent.store;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 대화가 바깥에서 기다리는 것의 기록.
 *
 * <p>계약: 상태를 옮기는 문장은 모두 지금의 상태를 조건으로 건다 — 여러 인스턴스가 같은 줄을 다뤄도 한쪽만 옮기고, 한 기다림의 끝은
 * 하나다. 자격은 재지 않는다.
 */
public final class SessionWaitStore {

    public static final String MET = "met";
    public static final String EXPIRED = "expired";
    public static final String UNREADABLE = "unreadable";

    /** 샌드박스에 띄워 둔 명령이 끝나지 못하고 없어졌다. */
    public static final String GONE = "gone";

    /**
     * 샌드박스에 띄워 둔 명령을 기다리는 줄의 {@link Wait#server} — 등록된 MCP Server 의 이름이 될 수 없는 글이다. 그 줄의
     * {@link Wait#tool} 은 명령의 id 이고 {@link Wait#arguments} 는 {@code {"command": ...}} 다.
     */
    public static final String SANDBOX = "$sandbox";

    /** 그 사람의 다른 대화가 할 일을 마치기를 기다리는 줄의 {@link Wait#server}. {@link Wait#arguments} 는 {@code {"sessionId": ...}} 다. */
    public static final String SESSION = "$session";

    /** 그 사람이 정하기를 기다리는 줄의 {@link Wait#server} — 읽을 곳이 없고, 그 사람의 말이 그 대화에 오면 끝난다. */
    public static final String PERSON = "$person";

    /** 정한 때를 기다리는 줄의 {@link Wait#server}. {@link Wait#deadlineAt} 이 그때다. */
    public static final String TIME = "$time";

    /** Ask Order 로 물은 것의 답을 기다리는 줄의 {@link Wait#server}. {@link Wait#arguments} 는 {@code {"askId": ..., "told": ...}} 다. */
    public static final String ASK = "$ask";

    /**
     * 사람들의 방에 남의 말이 오기를 기다리는 줄의 {@link Wait#server}. {@link Wait#tool} 은 방의 id 이고 {@link Wait#arguments} 는
     * {@code {"roomId": ..., "after": ...}} — {@code after} 뒤에 선 말만 센다.
     */
    public static final String ROOM = "$room";

    static final int ERROR_MAX = 1000;
    // Oracle 은 IN 하나에 1000 까지다.
    private static final int IN_CHUNK = 500;

    /**
     * @param waitsFor     무엇을 기다리는지 한 줄 — 등록한 에이전트의 말
     * @param arguments    도구의 인자, JSON 객체의 글
     * @param wantedValues 문자열의 JSON 배열
     * @param lastValue    마지막으로 읽은 값. 아직 읽지 못했으면 null
     * @param deadlineAt   기한이 없으면 null — 새로 등록하는 것에는 늘 있다
     * @param failingSince 마지막 읽기가 됐으면 null
     * @param outcome      {@link #MET}·{@link #EXPIRED}·{@link #UNREADABLE}·{@link #GONE}. 아직 기다리면 null
     * @param createdAt    등록한 때
     */
    public record Wait(String id, String sessionId, String userId, Long universeId, String waitsFor, String server,
                       String tool, String arguments, String valuePath, String wantedValues, String lastValue,
                       int pollMinutes, LocalDateTime nextReadAt, LocalDateTime deadlineAt, LocalDateTime failingSince,
                       String readError, String outcome, LocalDateTime createdAt) {

        /** 샌드박스의 명령을 기다리는가 — 아니면 MCP Server 의 값이다. */
        public boolean command() {
            return SANDBOX.equals(server);
        }

        /** 무엇에서 오기를 기다리는가 — 에이전트가 읽는 이름이다. */
        public String on() {
            return switch (server) {
                case SANDBOX -> "command";
                case SESSION -> "session";
                case PERSON -> "person";
                case TIME -> "time";
                case ASK -> "ask";
                case ROOM -> "room";
                default -> "server";
            };
        }
    }

    private final QuringSessionWaitRepository waits;
    private final TransactionTemplate tx;
    private final Clock clock;

    SessionWaitStore(QuringSessionWaitRepository waits, PlatformTransactionManager transactionManager, Clock clock) {
        this.waits = waits;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public void add(Wait wait) {
        tx.executeWithoutResult(status -> waits.save(QuringSessionWait.builder().waitId(wait.id())
                .sessionId(wait.sessionId()).userId(wait.userId()).universeId(wait.universeId())
                .waitsFor(wait.waitsFor()).sourceServer(wait.server()).callTool(wait.tool())
                .callArguments(wait.arguments()).valuePath(wait.valuePath()).wantedValues(wait.wantedValues())
                .lastReadValue(wait.lastValue()).pollMinutes(wait.pollMinutes()).nextReadAt(wait.nextReadAt())
                .deadlineAt(wait.deadlineAt()).waitStatus(QuringSessionWait.WAITING).createdAt(wait.createdAt()).build()));
    }

    public Optional<Wait> find(String waitId) {
        return tx.execute(status -> waits.findById(waitId).map(SessionWaitStore::of));
    }

    /** 읽을 때가 된 것, 오래 밀린 것부터. */
    public List<Wait> due(int limit) {
        return tx.execute(status -> waits.due(now(), PageRequest.of(0, limit)).stream().map(SessionWaitStore::of)
                .toList());
    }

    /** @return 이 호출이 그 읽기를 가져갔으면 true */
    public boolean claim(Wait wait, LocalDateTime next) {
        return Integer.valueOf(1).equals(tx.execute(status -> waits.claim(wait.id(), wait.nextReadAt(),
                next.truncatedTo(ChronoUnit.MILLIS))));
    }

    public void seen(String waitId, String value) {
        tx.executeWithoutResult(status -> waits.seen(waitId, value));
    }

    public void unread(String waitId, String error) {
        tx.executeWithoutResult(status -> waits.unread(waitId, error == null ? "" : error.length() <= ERROR_MAX ? error
                : error.substring(0, ERROR_MAX), now()));
    }

    /** 기다림이 끝났다 — 이미 끝났거나 거둔 것이면 아무것도 하지 않는다. */
    public void ready(String waitId, String outcome) {
        tx.executeWithoutResult(status -> waits.ready(waitId, outcome, now()));
    }

    public List<String> sessionsToTell() {
        return tx.execute(status -> waits.sessionsToTell());
    }

    /** 그 대화에 전할 것, 먼저 끝난 것부터. */
    public List<Wait> toTell(String sessionId) {
        return tx.execute(status -> waits.toTell(sessionId).stream().map(SessionWaitStore::of).toList());
    }

    /** 그 사람이 그 대화에서 등록해 아직 전해지지 않은 것. */
    public List<Wait> open(String sessionId, String userId) {
        return tx.execute(status -> waits.open(sessionId, userId).stream().map(SessionWaitStore::of).toList());
    }

    /** {@code sessionIds} 에서 그 사람이 등록해 아직 전해지지 않은 것, 대화마다. 없는 대화는 키가 없다. */
    public Map<String, List<Wait>> openIn(Collection<String> sessionIds, String userId) {
        List<String> ids = new ArrayList<>(sessionIds);
        Map<String, List<Wait>> out = new HashMap<>();
        tx.executeWithoutResult(status -> {
            for (int from = 0; from < ids.size(); from += IN_CHUNK) {
                waits.openIn(ids.subList(from, Math.min(from + IN_CHUNK, ids.size())), userId)
                        .forEach(w -> out.computeIfAbsent(w.getSessionId(), k -> new ArrayList<>()).add(of(w)));
            }
        });
        return out;
    }

    /** 그 사람의 말이 그 대화에 왔다 — 그 사람이 정하기를 기다리던 것이 모두 끝난다. 말이 이미 갔으니 따로 전하지 않는다. */
    public void heard(String sessionId, String userId) {
        tx.executeWithoutResult(status -> waits.heard(sessionId, userId, PERSON, now()));
    }

    /** 그 대화가 누구의 것으로든 아직 기다리거나, 끝났는데 아직 전해지지 않은 것이 있는가. */
    public boolean anyOpen(String sessionId) {
        return Boolean.TRUE.equals(tx.execute(status -> waits.countOpen(sessionId) > 0));
    }

    /** {@code sessionIds} 가운데 샌드박스에 띄워 둔 명령이 아직 끝나지 않은 대화. */
    public Set<String> withCommand(Collection<String> sessionIds) {
        List<String> ids = new ArrayList<>(sessionIds);
        Set<String> out = new HashSet<>();
        for (int from = 0; from < ids.size(); from += IN_CHUNK) {
            List<String> chunk = ids.subList(from, Math.min(from + IN_CHUNK, ids.size()));
            out.addAll(tx.execute(status -> waits.waitingOn(SANDBOX, chunk)));
        }
        return out;
    }

    /** 그 대화가 누구의 것으로든 아직 끝을 모르는 명령. */
    public List<Wait> commands(String sessionId) {
        return tx.execute(status -> waits.waiting(sessionId, SANDBOX).stream().map(SessionWaitStore::of).toList());
    }

    /** 그 대화의 명령을 다음 차례를 기다리지 않고 읽게 한다. @param except 이 기다림은 그대로 둔다 */
    public void readCommandsNow(String sessionId, String except) {
        tx.executeWithoutResult(status -> waits.readNow(sessionId, SANDBOX, except, now()));
    }

    /** 그 방에 말이 왔다 — 그 방을 기다리는 것을 다음 차례를 기다리지 않고 읽게 한다. */
    public void readRoomNow(String roomId) {
        tx.executeWithoutResult(status -> waits.readAllNow(ROOM, roomId, now()));
    }

    /** 다음에 읽을 때를 바꾼다. */
    public void readAt(String waitId, LocalDateTime at) {
        tx.executeWithoutResult(status -> waits.readAt(waitId, at.truncatedTo(ChronoUnit.MILLIS)));
    }

    /** 하나를 전하지 않고 거둔다. 이미 끝난 것이면 아무것도 하지 않는다. */
    public void dropOne(String waitId) {
        tx.executeWithoutResult(status -> waits.dropOne(waitId));
    }

    public void told(Collection<String> waitIds, String workflowId) {
        tx.executeWithoutResult(status -> waits.told(waitIds, workflowId, now()));
    }

    /** 전할 대화가 없어졌다 — 그 사람이 거기서 기다리던 것을 모두 거둔다. */
    public void drop(String sessionId, String userId) {
        tx.executeWithoutResult(status -> waits.drop(sessionId, userId));
    }

    /** @return 거뒀으면 true. 그런 기다림이 없거나 이미 전했으면 false */
    public boolean cancel(String waitId, String sessionId, String userId) {
        return Integer.valueOf(1).equals(tx.execute(status -> waits.cancel(waitId, sessionId, userId)));
    }

    /**
     * 아직 도는 명령의 기다림을 거둔다 — {@link #commandEnded} 까지 {@link #toEnd} 가 그 줄을 준다.
     *
     * @return 거뒀으면 true. 명령을 기다리는 줄이 아니거나 이미 끝났으면 false
     */
    public boolean cancelCommand(String waitId, String sessionId, String userId) {
        return Integer.valueOf(1).equals(tx.execute(status -> waits.cancelCommand(waitId, sessionId, userId, SANDBOX, now())));
    }

    /** 기다림은 거뒀는데 명령을 아직 끝내지 못한 것. {@link Wait#failingSince} 가 거둔 때다. */
    public List<Wait> toEnd(int limit) {
        return tx.execute(status -> waits.toEnd(now(), PageRequest.of(0, limit)).stream().map(SessionWaitStore::of)
                .toList());
    }

    /** @return 이 호출이 그 명령을 끝낼 차례를 가져갔으면 true */
    public boolean claimEnding(Wait wait, LocalDateTime next) {
        return Integer.valueOf(1).equals(tx.execute(status -> waits.claimEnding(wait.id(), wait.nextReadAt(),
                next.truncatedTo(ChronoUnit.MILLIS))));
    }

    public void commandEnded(String waitId) {
        tx.executeWithoutResult(status -> waits.commandEnded(waitId));
    }

    // 저장된 시각을 조건으로 되묻는다(claim) — DB 마다 다른 아래 자리를 처음부터 두지 않는다.
    public LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }

    private static Wait of(QuringSessionWait w) {
        return new Wait(w.getWaitId(), w.getSessionId(), w.getUserId(), w.getUniverseId(), w.getWaitsFor(),
                w.getSourceServer(), w.getCallTool(), w.getCallArguments(), w.getValuePath(), w.getWantedValues(),
                w.getLastReadValue(), w.getPollMinutes(), w.getNextReadAt(), w.getDeadlineAt(), w.getFailingSince(),
                w.getReadError(), w.getOutcome(), w.getCreatedAt());
    }
}
