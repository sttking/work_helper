package com.daquv.quviagent.session;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.contract.Events;
import com.daquv.quviagent.contract.SessionApi;
import com.daquv.quviagent.session.SessionService.WaitingWords;
import com.daquv.quviagent.store.FeedEvent;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionStore.Attachment;
import com.daquv.quviagent.store.SessionStore.SessionInfo;
import com.daquv.quviagent.stream.Feed;
import com.daquv.quviagent.stream.FeedSink;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/** The conversation stream and the list stream of one person, for whatever carries them (SSE or a socket). */
@Slf4j
@Component
public class SessionFeeds {

    private static final long PING_EVERY_MS = 15_000L;
    private static final int STREAM_QUEUE = 2048;
    private static final int LIST_STREAM_QUEUE = 256;
    private static final int MAX_TURNS = 200;
    // A conversation is to show its latest words within a second of being opened; the server alone past that is too slow.
    private static final long SLOW_OPEN_MS = 1_000L;
    private static final String LIST_CHANGED = "session.changed";
    private static final String LIST_READ = "session.read";

    private final SessionService service;
    private final SessionStore store;
    private final SqlFloor sqlFloor;

    SessionFeeds(SessionService service, SessionStore store, SqlFloor sqlFloor) {
        this.service = service;
        this.store = store;
        this.sqlFloor = sqlFloor;
    }

    /**
     * @param after the last {@code seq} the reader was given; 0 reads from the start
     * @return empty when the person is not a participant — the same answer as for a conversation that is not there
     */
    public Optional<Feed> conversation(String person, String sessionId, long after) {
        return conversation(person, sessionId, after, 0);
    }

    /**
     * @param turns read from the start, replay only the last {@code turns} turns and say so first ({@code history.earlier});
     *              0 replays everything
     */
    public Optional<Feed> conversation(String person, String sessionId, long after, int turns) {
        int recent = after > 0 ? 0 : Math.min(Math.max(0, turns), MAX_TURNS);
        return service.find(sessionId, person).map(info -> sink -> pump(info, person, after, recent, sink));
    }

    /**
     * The last {@code turns} turns up to the event {@code upTo}, as the stream would have sent them.
     *
     * @return empty when the person is not a participant
     */
    public Optional<SessionApi.EventPage> earlier(String person, String sessionId, long upTo, int turns) {
        return service.find(sessionId, person).map(info -> {
            long asked = System.nanoTime();
            SessionStore.EventPage page = store.earlierEvents(sessionId, person, upTo,
                    Math.min(Math.max(1, turns), MAX_TURNS));
            Authors authors = authorsOf(info);
            boolean showsSql = sqlFloor.admits(person, sessionId);
            List<JsonNode> events = page.events().stream().map(e -> Wire.event(e, authors, showsSql))
                    .filter(Objects::nonNull).toList();
            long tookMs = millisSince(asked);
            if (tookMs >= SLOW_OPEN_MS) {
                log.warn("SLOW SESSION PAGE session={} events={} took={}ms", sessionId, events.size(), tookMs);
            }
            return new SessionApi.EventPage(events, page.earlier() == 0 ? null : page.earlier());
        });
    }

    private static long millisSince(long nanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - nanos);
    }

    public Feed list(String person) {
        return sink -> pumpList(person, sink);
    }

    /** 놓친 이벤트를 다시 내고 새 이벤트로 이어 간다 — 이 인스턴스가 쓴 것은 라이브로, 다른 인스턴스가 쓴 것은 사건 기록에서 읽어 온다. 연결이 끊기면 구독을 놓고 끝난다. */
    private void pump(SessionInfo info, String person, long after, int turns, FeedSink sink) {
        String sessionId = info.id();
        Authors[] authors = {authorsOf(info)};
        boolean[] showsSql = {sqlFloor.admits(person, sessionId)};
        LinkedBlockingQueue<FeedEvent> queue = new LinkedBlockingQueue<>(STREAM_QUEUE);
        boolean[] overflowed = {false};
        Consumer<FeedEvent> live = e -> {
            if (!queue.offer(e)) {
                overflowed[0] = true;
            }
        };
        long opened = System.nanoTime();
        Attachment attachment;
        try {
            attachment = turns > 0 ? store.attachRecent(sessionId, person, turns, live)
                    : store.attach(sessionId, person, after, live);
        } catch (RuntimeException e) {
            log.warn("session stream could not attach: {}", e.toString());
            sink.fail(e);
            return;
        }
        long readMs = millisSince(opened);
        long sent = after;
        try {
            if (attachment.earlier() > 0) {
                sent = attachment.earlier();
                sink.send(Long.toString(sent), null, Wire.node(new Events.HistoryEarlier(sent, "history.earlier")).toString());
            }
            for (FeedEvent e : attachment.replay()) {
                sent = Math.max(sent, send(sink, e, authors[0], showsSql[0]));
            }
            sent = Math.max(sent, send(sink, shown(info, new FeedEvent(attachment.stateSeq(), null, attachment.state())),
                    authors[0], showsSql[0]));
            long openedMs = millisSince(opened);
            if (openedMs >= SLOW_OPEN_MS) {
                log.warn("SLOW SESSION OPEN session={} after={} turns={} events={} read={}ms sent={}ms", sessionId, after, turns,
                        attachment.replay().size(), readMs, openedMs - readMs);
            }
            // 처음 여는 화면은 기다리는 말이 없다고 여긴다. 이어 붙는 화면은 끊기기 전의 목록을 쥐고 있어 비었어도 알린다.
            WaitingWords waiting = tellWaiting(sink, sessionId, person, after > 0 ? null : WaitingWords.NONE, sent);
            while (!overflowed[0]) {
                FeedEvent e = queue.poll(PING_EVERY_MS, TimeUnit.MILLISECONDS);
                // 방은 참가자 줄이 그대로여도 그 사람의 Group 이 바뀌면 닫힌다 — 상태 알림 없이 닫히므로 내보내기 전에 다시 본다.
                if (info.room() && (e == null || e.state() == null && !(e.event() instanceof OrchestratorEvent.MessageDelta))
                        && store.find(sessionId, person).isEmpty()) {
                    break;
                }
                if (e == null) {
                    sink.send(null, "ping", Wire.node(new Events.Ping(sent, "ping")).toString());
                } else {
                    if (e.state() != null) {
                        // 대화 상태가 바뀔 때마다 참가자(이름)와 SQL 하한선도 다시 읽는다 — 참가자가 바뀌면 이 알림이 나간다.
                        authors[0] = authorsOf(info);
                        showsSql[0] = sqlFloor.admits(person, sessionId);
                    }
                    sent = Math.max(sent, send(sink, shown(info, e), authors[0], showsSql[0]));
                    if (movesWaiting(e.event())) {
                        waiting = tellWaiting(sink, sessionId, person, waiting, sent);
                    }
                    // 나간 사람에게는 나갔다는 알림까지만 가고 스트림이 끝난다 — 더는 이 대화의 것을 받지 않는다.
                    if (e.state() != null && store.find(sessionId, person).isEmpty()) {
                        break;
                    }
                }
            }
            // 구독자가 따라오지 못했거나 이 사람이 나갔다 — 따라오지 못했다면 닫으면 화면이 마지막 번호로 다시 붙어 놓친 것을 로그에서 받고,
            // 나갔다면 다시 붙어도 없는 대화로 답한다.
            sink.complete();
        } catch (IOException | IllegalStateException e) {
            sink.complete();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            sink.complete();
        } finally {
            attachment.detach().run();
        }
    }

    private static boolean movesWaiting(OrchestratorEvent event) {
        return event instanceof OrchestratorEvent.UntakenChanged || event instanceof OrchestratorEvent.WorkflowStarted
                || event instanceof OrchestratorEvent.WorkflowCompleted
                || event instanceof OrchestratorEvent.EntryStarted begun && begun.entry() instanceof Entry.UserMessage
                || event instanceof OrchestratorEvent.EntryCompleted done && done.entry() instanceof Entry.UserMessage;
    }

    // 사건에 실린 때의 목록이 아니라 지금 것을 읽는다 — 보태는 스레드와 받아 가는 스레드의 사건이 뒤바뀌어 와도 마지막 것이 맞다.
    private WaitingWords tellWaiting(FeedSink sink, String sessionId, String person, WaitingWords told, long sent)
            throws IOException {
        WaitingWords now = service.waitingWords(sessionId, person);
        if (!now.equals(told)) {
            sink.send(null, null, Wire.node(new Events.WordsWaiting(sent, "words.waiting", now.texts(),
                    now.withdrawable() ? Boolean.TRUE : null, now.spoken().isEmpty() ? null : now.spoken(),
                    now.attachments().isEmpty() ? null : now.attachments())).toString());
        }
        return now;
    }

    // 턴이 끝났다는 알림이 뒤에 남은 백그라운드 작업을 지우지 않게 한다.
    private FeedEvent shown(SessionInfo info, FeedEvent e) {
        if (!"idle".equals(e.state())) {
            return e;
        }
        String state = service.shown(List.of(info.withState("idle"))).get(0).state();
        return new FeedEvent(e.seq(), e.event(), state, e.workflowStatus(), e.owner());
    }

    private void pumpList(String person, FeedSink sink) {
        LinkedBlockingQueue<SessionStore.ListSignal> queue = new LinkedBlockingQueue<>(LIST_STREAM_QUEUE);
        boolean[] overflowed = {false};
        Runnable detach;
        try {
            detach = store.watchList(person, signal -> {
                if (!queue.offer(signal)) {
                    overflowed[0] = true;
                }
            });
        } catch (RuntimeException e) {
            log.warn("session list stream could not attach: {}", e.toString());
            sink.fail(e);
            return;
        }
        try {
            while (!overflowed[0]) {
                SessionStore.ListSignal signal = queue.poll(PING_EVERY_MS, TimeUnit.MILLISECONDS);
                if (signal == null) {
                    sink.send(null, "ping", Wire.node(new Events.Ping(0L, "ping")).toString());
                } else {
                    Events.SessionListEvent event = signal.readAt() == null
                            ? new Events.SessionListEvent(LIST_CHANGED, signal.sessionId(), null)
                            : new Events.SessionListEvent(LIST_READ, signal.sessionId(), signal.readAt());
                    sink.send(null, null, Wire.node(event).toString());
                }
            }
            // 따라오지 못했다 — 닫으면 화면이 다시 붙으며 목록을 다시 읽는다.
            sink.complete();
        } catch (IOException | IllegalStateException e) {
            sink.complete();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            sink.complete();
        } finally {
            detach.run();
        }
    }

    /** @return 낸 번호. 계약에 옮길 것이 없는 이벤트는 내지 않고 0 */
    private long send(FeedSink sink, FeedEvent e, Authors authors, boolean showsSql) throws IOException {
        JsonNode wire = Wire.event(e, authors, showsSql);
        if (wire == null) {
            return 0;
        }
        sink.send(Long.toString(e.seq()), null, wire.toString());
        return e.seq();
    }

    private Authors authorsOf(SessionInfo info) {
        return Authors.of(info, store.members(info.id()), store.memberNames(info.id()));
    }
}
