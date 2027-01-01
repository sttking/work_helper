package com.daquv.quviagent.store;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.ObjLongConsumer;
import java.util.function.LongSupplier;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;

/**
 * 한 대화의 이 인스턴스 안 라이브 스트림 — 사건 기록에 쓴 이벤트를 구독자에게 낸다. 다른 인스턴스가 쓴 이벤트는 여기 직접 오지 않고
 * 사건 기록에서 읽어 따라잡는다(생성자의 {@code catchUp}).
 *
 * <p>불변식: {@link #lock()} 은 "DB 에 쓰고 낸다"와 "DB 를 읽고 구독한다"를 서로 배제한다 — 읽은 로그에 있는 이벤트는 구독 뒤에
 * 다시 오지 않고 구독 뒤의 이벤트는 읽은 로그에 없다. 번호는 한 대화 안에서만 늘고, 구독자는 락 안에서 불리므로 막지 않는다.
 * 락 안에서 모든 구독자는 {@link #head()} 까지의 저장 이벤트를 받은 상태다.
 */
final class SessionFeed {

    /** 번호 아래 칸 — 저장된 이벤트 둘 사이에 낼 수 있는 라이브 전용 이벤트의 수는 2^20 - 1 이다. */
    static final int SUB_BITS = 20;
    static final long SUB_MASK = (1L << SUB_BITS) - 1;

    private final Object lock = new Object();
    private final List<Consumer<FeedEvent>> subscribers = new CopyOnWriteArrayList<>();
    private boolean seeded;
    private final ObjLongConsumer<SessionFeed> catchUp;
    // 이 인스턴스의 도는 턴이 사람을 기다리는 카드들 — 기다리던 질문이 열린 채 풀린 것과 처음부터 기다리지 않은 질문을 가른다.
    private final Set<String> waiting = new HashSet<>();
    private long lastEventNo;
    private long head;
    private long sub;

    SessionFeed() {
        this(null);
    }

    /** @param catchUp 락 안에서 구독자를 사건 기록의 {@code upTo} 번 이벤트까지 따라잡게 한다. 끝나면 {@link #serveTo} 를 부른다 */
    SessionFeed(ObjLongConsumer<SessionFeed> catchUp) {
        this.catchUp = catchUp;
    }

    Object lock() {
        return lock;
    }

    /** 락 안에서. 저장된 이벤트 번호의 최대에서 이어 센다 — 처음 한 번만 읽는다. */
    void seedOnce(LongSupplier maxEventNo) {
        if (!seeded) {
            lastEventNo = Math.max(lastEventNo, maxEventNo.getAsLong());
            seeded = true;
        }
    }

    /**
     * 락 안에서. 다른 인스턴스가 쓴 이벤트까지 센다 — 번호를 받기 전에 DB 의 최대값을 다시 읽어 넘긴다. 번호는 줄지 않는다.
     */
    void raiseTo(long maxEventNo) {
        lastEventNo = Math.max(lastEventNo, maxEventNo);
        seeded = true;
    }

    /** 락 안에서. 구독자가 받은 저장 이벤트의 가장 큰 번호 — 라이브로 받았든 로그에서 따라잡았든 같다. */
    long head() {
        return head;
    }

    /** 락 안에서. 구독자에게 {@code eventNo} 까지 냈다고 적는다. 번호는 줄지 않는다. */
    void serveTo(long eventNo) {
        head = Math.max(head, eventNo);
        lastEventNo = Math.max(lastEventNo, head);
        seeded = true;
    }

    /** 락 안에서. 구독 중인 사람별 스트림. */
    List<ViewerFeed> viewers() {
        List<ViewerFeed> viewers = new ArrayList<>();
        for (Consumer<FeedEvent> s : subscribers) {
            if (s instanceof ViewerFeed viewer) {
                viewers.add(viewer);
            }
        }
        return viewers;
    }

    boolean hasViewers() {
        for (Consumer<FeedEvent> s : subscribers) {
            if (s instanceof ViewerFeed) {
                return true;
            }
        }
        return false;
    }

    /** 락 안에서. 다음 저장 이벤트의 번호. */
    long nextEventNo() {
        return lastEventNo + 1;
    }

    /**
     * 락 안에서. 저장한 이벤트({@code eventNo} 가 있음)나 라이브 전용 이벤트를 구독자에게 낸다.
     *
     * @param owner 이 이벤트를 볼 수 있는 단 한 사람. 대화 전체에 보이면 null
     */
    void publish(Long eventNo, OrchestratorEvent event, String owner) {
        if (eventNo != null) {
            if (catchUp != null && eventNo > head + 1 && hasViewers()) {
                // 다른 인스턴스가 쓴 이벤트가 이 번호 앞에 끼어 있다 — 먼저 로그에서 따라잡아야 사람별 순번이 맞다.
                catchUp.accept(this, eventNo - 1);
            }
            head = Math.max(head, eventNo);
            lastEventNo = eventNo;
            sub = 0;
            deliver(live(eventNo << SUB_BITS, event, owner));
        } else {
            long seq = nextLive(0);
            if (seq < 0) {
                return;
            }
            deliver(live(seq, event, owner));
        }
        String state = stateAfter(event);
        if (state != null) {
            long seq = nextLive(0);
            if (seq >= 0) {
                deliver(new FeedEvent(seq, null, state, null, owner));
            }
        }
    }

    /** 때는 여기서 한 번만 찍는다 — 내보낼 때 찍으면 같은 말이 구독자마다 다른 때를 갖는다. */
    private static FeedEvent live(long seq, OrchestratorEvent event, String owner) {
        return new FeedEvent(seq, event, null, null, owner, false, System.currentTimeMillis());
    }

    /**
     * 락 안에서. 대화 상태 알림 하나를 구독자에게 낸다 — 대화의 참가자가 바뀌었거나 공유가 일어났을 때 화면이 다시 읽게 한다.
     *
     * @param owner 상태가 {@code asking} 일 때 그 질문을 볼 수 있는 단 한 사람. 아니면 null
     */
    void publishState(String state, String owner) {
        long seq = nextLive(0);
        if (seq >= 0) {
            deliver(new FeedEvent(seq, null, state, null, owner));
        }
    }

    /**
     * 락 안에서. 라이브 전용 이벤트의 다음 번호 — {@code after} 보다 크다. 저장 이벤트 사이의 칸이 다 찼으면 -1 이고 그
     * 이벤트는 나가지 않는다(완료된 모양이 곧 온다).
     */
    long nextLive(long after) {
        if (after >> SUB_BITS == lastEventNo && sub < (after & SUB_MASK)) {
            sub = after & SUB_MASK;
        }
        if (sub >= SUB_MASK) {
            return -1;
        }
        sub++;
        return (lastEventNo << SUB_BITS) | sub;
    }

    void subscribe(Consumer<FeedEvent> subscriber) {
        subscribers.add(subscriber);
    }

    void unsubscribe(Consumer<FeedEvent> subscriber) {
        subscribers.remove(subscriber);
    }

    private void deliver(FeedEvent event) {
        for (Consumer<FeedEvent> subscriber : subscribers) {
            try {
                subscriber.accept(event);
            } catch (RuntimeException e) {
                // 한 구독자의 실패가 말·Node 를 쓰는 턴이나 다른 구독자를 막지 않는다 — 그 구독자는 스스로 닫는다.
                subscribers.remove(subscriber);
            }
        }
    }

    private String stateAfter(OrchestratorEvent event) {
        if (event instanceof OrchestratorEvent.WorkflowStarted) {
            waiting.clear();
            return "running";
        } else if (event instanceof OrchestratorEvent.EntryStarted started && waitsOnPerson(started.entry())) {
            waiting.add(started.entry().id());
            return "asking";
        } else if (event instanceof OrchestratorEvent.EntryCompleted done
                && (waiting.remove(done.entry().id()) || waitsOnPerson(done.entry()))) {
            return waiting.isEmpty() ? "running" : null;
        } else if (event instanceof OrchestratorEvent.WorkflowCompleted) {
            waiting.clear();
            return "idle";
        }
        return null;
    }

    private static boolean waitsOnPerson(Entry entry) {
        return entry instanceof Entry.Question q && !q.async() || entry instanceof Entry.Confirmation;
    }
}
