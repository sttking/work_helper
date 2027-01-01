package com.daquv.quviagent.store;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.daquv.quviagent.adapter.EventPosition;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.runtime.loop.EventSink;
import lombok.extern.slf4j.Slf4j;

/**
 * 한 Workflow 의 {@link WorkflowLog}. 말은 그 Workflow 의 글로, 단계는 Node 로 쓴다. Node 번호({@code seq})는 이 Workflow 안에서
 * 나온 순서이고, 같은 스트림 id 는 늘 같은 Node 로 다시 쓴다.
 *
 * <p>트랩: 사건은 병렬 도구 호출 스레드에서도 오므로 모든 진입점이 한 락 안에서 쓴다. 락 안에서 DB 를 부르는 것은 사건이
 * 나온 순서와 DB 에 쓴 순서를 같게 하려는 값이다.
 *
 * <p>턴의 주인이 다른 프로세스가 되면 그때부터 쓰지도 내보내지도 않는다. 실패로 적지도 않는다 — 그 턴은 새 주인에게서 잘 돌고 있다.
 */
@Slf4j
final class DbWorkflowLog implements WorkflowLog {

    /** 할 말 없이 끝난 턴에 남는 Node — 줄로 나가지 않는다. 읽지 않은 답으로 세지 않게 하고, 다시 재생할 때 턴의 끝에 그 사실을 싣는다. */
    static final String QUIET_NODE = "quiet";
    private static final String STATUS_ERROR = "error";
    private static final String FAILURE_NOTICE = "The session store could not be written; this workflow is recorded "
            + "as error.";

    private final DbSessionStore store;
    private final SessionFeed feed;
    private final String sessionId;
    private final String workflowId;
    private final String initiatorId;
    private final EventSink downstream;
    private final Map<String, NodeRef> nodeBySource = new HashMap<>();
    // 이 Workflow 의 카드들의 번호 — 오케스트레이터가 다시 내는 같은 카드에는 번호가 없다.
    private final Map<String, String> numbers = new HashMap<>();
    private final Set<String> messages = new HashSet<>();
    // 처음 시작·완료 사건을 적은 말·Node — 같은 것이 다시 시작·완료해도 사건 기록에는 처음 것만 남는다.
    private final Set<String> startRecorded = new HashSet<>();
    private final Set<String> completionRecorded = new HashSet<>();
    private final Map<String, StringBuilder> deltas = new HashMap<>();
    // 말·Node 가 처음 쓰일 때 정한 보이는 범위 — 같은 것의 시작·조각·완료 사건이 모두 같은 범위로 나간다.
    private final Map<String, String> entryVisibility = new HashMap<>();
    private int nextSeq = 1;
    // 마지막으로 기록한 LLM 호출의 입력 — 다음 호출은 이것과 다른 것만 쓴다.
    private GenerationInputDelta.Sent lastInput;
    private boolean failed;
    private boolean moved;
    // 다음 쓰기가 적을 자리와, DB 에 적힌 자리.
    private EventPosition reached;
    private EventPosition recorded;
    // 사람이 둘 이상인 Session 의 Workflow 다 — 한 번 참이면 이 Workflow 의 나머지도 요청자만 본다(중간에 사람이 늘어도 이미 쓴
    // 것은 그대로).
    private boolean scoped;
    private boolean workflowScoped;
    // 사람 없이 도는 일이 연 대화 — 목록 줄도 사람도 부르지 않는다.
    private final boolean unlisted;
    private QuietEnding quiet;

    private record NodeRef(String nodeId, int seq) {
    }

    DbWorkflowLog(DbSessionStore store, SessionFeed feed, String sessionId, String workflowId, String initiatorId,
                  EventSink downstream, boolean unlisted) {
        this.unlisted = unlisted;
        this.store = store;
        this.feed = feed;
        this.sessionId = sessionId;
        this.workflowId = workflowId;
        this.initiatorId = initiatorId;
        this.downstream = downstream;
        this.quiet = quietEnding(null);
    }

    private QuietEnding quietEnding(String opening) {
        return new QuietEnding(opening, words -> store.unanswered(sessionId, workflowId, unlisted ? null : initiatorId, words));
    }

    @Override
    public synchronized void emit(OrchestratorEvent raw) {
        emit(raw, null);
    }

    @Override
    public synchronized void emit(OrchestratorEvent raw, EventPosition position) {
        List<OrchestratorEvent> passed = quiet.pass(raw);
        boolean ends = raw instanceof OrchestratorEvent.WorkflowCompleted;
        EventPosition whole = !ends && quiet.holds() ? null : position;
        if (passed.isEmpty()) {
            reach(whole);
        }
        for (int i = 0; i < passed.size(); i++) {
            emitNow(passed.get(i), i == passed.size() - 1 ? whole : null);
        }
    }

    @Override
    public synchronized Optional<EventPosition> recorded() {
        return moved ? Optional.empty() : Optional.ofNullable(recorded);
    }

    // 쓰지 못한 것이 있는 턴은 그 앞의 자리에 머문다 — 끝이 적힐 때에만 끝의 자리로 간다.
    private void reach(EventPosition position) {
        if (position != null && !failed) {
            reached = position;
        }
    }

    private void emitNow(OrchestratorEvent raw, EventPosition position) {
        if (moved) {
            return;
        }
        OrchestratorEvent event = inTheirLanguage(apart(withAuthor(raw)));
        boolean entryLost = false;
        // DB 에 쓰고 스트림에 올리는 일은 한 덩어리다 — 스트림을 붙이는 쪽이 같은 락 안에서 기록을 읽는다.
        synchronized (feed.lock()) {
            try {
                Long eventNo = persist(event, position);
                event = numbered(event);
                feed.publish(eventNo, failed ? asFailed(event) : event, ownerOf(event));
            } catch (DbSessionStore.TurnMoved e) {
                movedOn(e);
                return;
            } catch (RuntimeException | Error e) {
                // 프로세스 한도가 차면 스레드를 만들지 못하는 것이 Error 로 온다 — 놓치면 쓰지 못한 턴이 기록된 것으로 보인다.
                storeFailed(e);
                if (moved) {
                    return;
                }
                entryLost = isEntryEvent(event);
                if (!entryLost) {
                    feed.publish(null, failed ? asFailed(event) : event, ownerOf(event));
                }
            }
        }
        if (entryLost) {
            return;
        }
        if (event instanceof OrchestratorEvent.Usage usage && usage.models() != null) {
            store.countTokens(sessionId, usage.models());
        }
        watch(event);
        signalList(event);
        downstream.emit(failed ? asFailed(event) : event);
    }

    // 목록 줄의 상태는 Workflow 의 시작·끝과 질문·쓰기 확인의 시작·끝에서 바뀐다. 기다리지 않는 질문은 줄은 그대로이고 기본 채팅의 카드가 선다. 사람의 말은 그 사람이 거기까지 읽었다는 뜻이다.
    private void signalList(OrchestratorEvent event) {
        if (unlisted) {
            return;
        }
        boolean stateMoved = event instanceof OrchestratorEvent.WorkflowStarted
                || event instanceof OrchestratorEvent.WorkflowCompleted
                || event instanceof OrchestratorEvent.EntryStarted started && waitsOnPerson(started.entry()) != null
                || event instanceof OrchestratorEvent.EntryCompleted done
                && (done.entry() instanceof Entry.Question || waitsOnPerson(done.entry()) != null);
        // 도는 턴에 보탠 말은 상태를 바꾸지 않지만 남에게는 새 말이다.
        boolean joined = event instanceof OrchestratorEvent.EntryCompleted done
                && done.entry() instanceof Entry.UserMessage said && said.joined();
        if (stateMoved || joined) {
            store.listChanged(List.of(sessionId), null);
        }
        if (initiatorId != null && event instanceof OrchestratorEvent.EntryCompleted done
                && done.entry() instanceof Entry.UserMessage said) {
            store.spokeInTurn(sessionId, workflowId, initiatorId, said);
        }
    }

    // 턴이 사람을 부른 순간을 알린다 — 듣는 쪽이 실패해도 턴은 잇는다.
    private void watch(OrchestratorEvent event) {
        if (initiatorId == null || unlisted) {
            return;
        }
        TurnWatch watch = store.turnWatch();
        try {
            if (event instanceof OrchestratorEvent.EntryStarted started && waitsOnPerson(started.entry()) != null) {
                watch.waiting(sessionId, workflowId, initiatorId, waitsOnPerson(started.entry()), started.entry().id());
            } else if (event instanceof OrchestratorEvent.WorkflowCompleted completed) {
                watch.ended(sessionId, workflowId, initiatorId, failed ? STATUS_ERROR : completed.status().wireName());
            }
        } catch (RuntimeException e) {
            log.warn("[turn-watch] 턴 {} 의 순간을 전하지 못했다: {}", workflowId, e.toString());
        }
    }

    private static String waitsOnPerson(Entry entry) {
        if (entry instanceof Entry.Question q) {
            return q.async() ? null : "question";
        }
        return entry instanceof Entry.Confirmation ? "confirmation" : null;
    }

    // 사람이 둘 이상인 Session 에서 이 Workflow 가 만드는 것은 요청자만 본다. 사람 하나뿐이거나 일으킨 사람을 모르면 Session 전체다.
    private boolean scoped() {
        if (!scoped && initiatorId != null) {
            scoped = store.multiPerson(sessionId);
        }
        return scoped;
    }

    // 이 사건을 볼 수 있는 단 한 사람 — Session 전체에 보이면 null.
    private String ownerOf(OrchestratorEvent event) {
        if (event instanceof OrchestratorEvent.WorkflowStarted || event instanceof OrchestratorEvent.WorkflowCompleted) {
            return workflowScoped ? initiatorId : null;
        }
        if (event instanceof OrchestratorEvent.UntakenChanged) {
            return initiatorId;
        }
        String entryId = event instanceof OrchestratorEvent.EntryStarted s ? s.entry().id()
                : event instanceof OrchestratorEvent.EntryCompleted c ? c.entry().id()
                : event instanceof OrchestratorEvent.MessageDelta d ? d.messageId() : null;
        if (entryId != null && entryVisibility.containsKey(entryId)) {
            return DbSessionStore.onlyRequester(entryVisibility.get(entryId)) ? initiatorId : null;
        }
        return scoped ? initiatorId : null;
    }

    // 줄과 사건에는 요청자만 볼 때만 적는다 — 비어 있으면 Session 전체다.
    private String visibilityOf(Entry entry) {
        String v = entryVisibility.computeIfAbsent(entry.id(), id -> saidByPerson(entry) || !scoped()
                ? DbSessionStore.SESSION : DbSessionStore.REQUESTER);
        return DbSessionStore.onlyRequester(v) ? v : null;
    }

    // 앱의 알림은 요청자의 말로 들어오지만 그 사람의 도구 호출이 낸 것(명령과 출력)을 담는다 — 도구 호출처럼 요청자만 본다.
    private boolean saidByPerson(Entry entry) {
        return entry instanceof Entry.UserMessage m && !onlyTheirs(m.text());
    }

    // 턴이 기다리지 않은 질문의 답도 그렇다 — 턴이 기다린 질문의 답은 질문의 카드에만 남는다.
    private boolean onlyTheirs(String said) {
        return DbSessionStore.isAppNotice(said) || store.answersOwnQuestion(sessionId, initiatorId, said);
    }

    private String internalVisibility(LlmMessage message) {
        return "user".equals(message.getRole()) && !onlyTheirs(message.getContent()) || !scoped() ? null
                : DbSessionStore.REQUESTER;
    }

    // 사람의 말에는 말한 사람을 붙인다 — Workflow 를 일으킨 사람의 말만 이 Workflow 에 합류하므로 그 사람이다.
    private OrchestratorEvent withAuthor(OrchestratorEvent event) {
        if (initiatorId == null) {
            return event;
        }
        if (event instanceof OrchestratorEvent.EntryCompleted done && done.entry() instanceof Entry.UserMessage m
                && m.authorId() == null) {
            return new OrchestratorEvent.EntryCompleted(done.workflowId(), m.withAuthor(initiatorId));
        }
        if (event instanceof OrchestratorEvent.EntryStarted started && started.entry() instanceof Entry.UserMessage m
                && m.authorId() == null) {
            return new OrchestratorEvent.EntryStarted(started.workflowId(), m.withAuthor(initiatorId));
        }
        return event;
    }

    private OrchestratorEvent inTheirLanguage(OrchestratorEvent event) {
        return event instanceof OrchestratorEvent.Notice notice && notice.sentence() != null
                ? notice.in(store.screenLanguage(initiatorId)) : event;
    }

    private OrchestratorEvent apart(OrchestratorEvent event) {
        if (event instanceof OrchestratorEvent.EntryCompleted done && done.entry() instanceof Entry.UserMessage m) {
            return new OrchestratorEvent.EntryCompleted(done.workflowId(), store.apart(sessionId, workflowId, m));
        }
        if (event instanceof OrchestratorEvent.EntryStarted begun && begun.entry() instanceof Entry.UserMessage m) {
            return new OrchestratorEvent.EntryStarted(begun.workflowId(), store.apart(sessionId, workflowId, m));
        }
        return event;
    }

    @Override
    public synchronized boolean failed() {
        return failed;
    }

    // 쓰기가 한 번이라도 실패한 Workflow 는 구독자에게도 실패로 끝난다.
    private OrchestratorEvent asFailed(OrchestratorEvent event) {
        if (event instanceof OrchestratorEvent.WorkflowCompleted completed
                && completed.status() != WorkflowStatus.FAILED) {
            return new OrchestratorEvent.WorkflowCompleted(workflowId, WorkflowStatus.FAILED, FAILURE_NOTICE);
        }
        return event;
    }

    @Override
    public synchronized void message(LlmMessage message) {
        guard(() -> writeInternal(DbSessionStore.KIND_LLM_MESSAGE, MessageJson.write(message),
                internalVisibility(message)));
    }

    @Override
    public synchronized void compaction(LlmMessage head, int keptTail) {
        compaction(head, null, keptTail);
    }

    @Override
    public synchronized void compaction(LlmMessage head, LlmMessage ack, int keptTail) {
        guard(() -> writeInternal(DbSessionStore.KIND_LLM_COMPACTION,
                MessageJson.write(new MessageJson.CompactionBody(head, keptTail, ack)),
                scoped() ? DbSessionStore.REQUESTER : null));
    }

    @Override
    public synchronized void assembly(Map<String, Object> body) {
        record(ASSEMBLY_NODE, body);
    }

    @Override
    public synchronized void turnEnd(Map<String, Object> diagnosis) {
        record(TURN_END_NODE, diagnosis);
    }

    // 조립·종료 진단은 Workflow 에 하나씩이다 — 같은 칸을 덧쓰고, 사건은 내지 않아 화면에 나가지 않는다.
    private void record(String kind, Map<String, Object> body) {
        guard(() -> {
            NodeRef ref = nodeBySource.computeIfAbsent(kind, k -> new NodeRef(UUID.randomUUID().toString(), nextSeq++));
            asOwner(() -> store.writeNode(sessionId, workflowId, ref.nodeId(), ref.seq(), kind, kind,
                    DbSessionStore.STATUS_COMPLETED, MessageJson.write(body), null, null, null));
        });
    }

    @Override
    public synchronized void generation(Generation generation) {
        guard(() -> {
            GenerationInputDelta.Encoded input = generation.input() == null ? null
                    : GenerationInputDelta.encode(generation.id(), generation.input(), lastInput);
            int seq = nextSeq++;
            asOwner(() -> store.writeGeneration(workflowId, UUID.randomUUID().toString(), seq, generation,
                    input == null ? Map.of() : input.fields()));
            // 쓴 다음에만 바꾼다 — 쓰지 못한 호출을 가리키는 차이는 되살릴 수 없다.
            if (input != null) {
                lastInput = input.sent();
            }
        });
    }

    @Override
    public void supportCall(String nodeName, Generation generation) {
        int seq;
        synchronized (this) {
            if (moved) {
                return;
            }
            seq = nextSeq++;
        }
        try {
            // 락 밖의 다른 스레드에서 쓴다 — 호출한 쪽도, 도는 턴의 사건도 이 쓰기를 기다리지 않는다.
            Thread writer = new Thread(() -> writeSupportCall(nodeName, seq, generation), "support-call-record");
            writer.setDaemon(true);
            writer.start();
        } catch (RuntimeException | Error e) {
            log.warn("the {} call of workflow {} could not be recorded: {}", nodeName, workflowId, e.toString());
        }
    }

    // 입력은 늘 전체로 쓰고 lastInput 을 건드리지 않는다 — 쓰지 못한 이 기록을 다음 회차가 가리키면 그 회차를 되살릴 수 없다.
    private void writeSupportCall(String nodeName, int seq, Generation generation) {
        try {
            Map<String, String> input = generation.input() == null ? Map.of() : generation.input().toStoredFields();
            store.asOwner(workflowId, null, () -> store.writeSupportCall(workflowId, UUID.randomUUID().toString(), seq,
                    nodeName, generation, input));
        } catch (RuntimeException e) {
            log.warn("the {} call of workflow {} could not be recorded: {}", nodeName, workflowId, e.toString());
        }
    }

    /** @return 저장한 사건의 번호. 라이브 전용 사건이면 null */
    private Long persist(OrchestratorEvent event, EventPosition position) {
        if (!(event instanceof OrchestratorEvent.WorkflowCompleted)) {
            reach(position);
        }
        if (event instanceof OrchestratorEvent.WorkflowStarted) {
            // 이 대화의 앞 턴은 다른 인스턴스가 돌렸을 수 있다 — 여기서 센 번호에서 이으면 그 턴의 사건들 사이에 선다.
            feed.raiseTo(store.maxEventNo(sessionId));
            long no = nextEventNo();
            workflowScoped = scoped();
            String quietFor = store.startWorkflow(sessionId, workflowId, initiatorId, no,
                    workflowScoped ? DbSessionStore.REQUESTER : null);
            quiet = quietEnding(quietFor);
            if (position != null) {
                asOwner(() -> { });
            }
            return no;
        } else if (event instanceof OrchestratorEvent.EntryStarted started) {
            long no = nextEventNo();
            writeEntry(started.entry(), "started", no, null);
            return no;
        } else if (event instanceof OrchestratorEvent.EntryCompleted completed) {
            long no = nextEventNo();
            deltas.remove(completed.entry().id());
            writeEntry(completed.entry(), "completed", null, no);
            return no;
        } else if (event instanceof OrchestratorEvent.MessageDelta delta) {
            persistDelta(delta);
        } else if (event instanceof OrchestratorEvent.WorkflowCompleted completed) {
            long no = nextEventNo();
            if (!failed && completed.quiet()) {
                // 끝났다고 적기 전에 쓴다 — 그 사이에 목록을 읽은 화면이 점을 세우지 않게.
                record(QUIET_NODE, Map.of());
            }
            // 앞의 쓰기가 적으면 끝을 쓰기 전에 끝까지 온 것이 된다.
            if (position != null) {
                reached = position;
            }
            asOwner(() -> store.finishWorkflow(workflowId, failed ? STATUS_ERROR : completed.status().wireName(), no));
            return no;
        }
        return null;
    }

    private long nextEventNo() {
        feed.seedOnce(() -> store.maxEventNo(sessionId));
        // 에이전트를 부르지 않은 말과 공유는 다른 인스턴스도 쓴다 — 그 번호 뒤에서 잇는다.
        feed.raiseTo(store.maxPostedEventNo(sessionId));
        return feed.nextEventNo();
    }

    // 스트리밍 중인 답의 지금까지 글을 다시 쓴다 — 중간에 죽어도 DB 에는 본 만큼 있다.
    private void persistDelta(OrchestratorEvent.MessageDelta delta) {
        if (!messages.contains(delta.messageId())) {
            return;
        }
        StringBuilder text = deltas.computeIfAbsent(delta.messageId(), k -> new StringBuilder());
        text.append(delta.delta());
        Entry.AgentMessage partial = new Entry.AgentMessage(delta.messageId(), text.toString());
        asOwner(() -> store.writeMessage(sessionId, workflowId, partial, null, null,
                entryVisibility.get(delta.messageId())));
    }

    private void writeEntry(Entry entry, String eventState, Long startedEvent, Long completedEvent) {
        String visibility = visibilityOf(entry);
        if (entry instanceof Entry.Message message) {
            messages.add(message.id());
            Long first = firstStart(message.id(), startedEvent);
            Long last = firstCompletion(message.id(), completedEvent);
            // 방에서 턴에 보탠 말은 방의 차례를 하나 받는다 — 그 번호를 다른 인스턴스가 먼저 쓸 수 있다.
            DbSessionStore.withNextSeq(() ->
                    asOwner(() -> store.writeMessage(sessionId, workflowId, message, first, last, visibility)));
            return;
        }
        if (entry instanceof Entry.Numbered card && initiatorId != null) {
            String no = numbers.get(card.id());
            if (no == null) {
                numbers.put(card.id(), store.numberCard(initiatorId, given -> writeNode(card.withNo(given), eventState,
                        startedEvent, completedEvent, visibility)));
            } else {
                writeNode(card.withNo(no), eventState, startedEvent, completedEvent, visibility);
            }
            return;
        }
        writeNode(entry, eventState, startedEvent, completedEvent, visibility);
    }

    private OrchestratorEvent numbered(OrchestratorEvent event) {
        if (event instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Numbered card
                && numbers.containsKey(card.id())) {
            return new OrchestratorEvent.EntryStarted(s.workflowId(), card.withNo(numbers.get(card.id())));
        }
        if (event instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.Numbered card
                && numbers.containsKey(card.id())) {
            return new OrchestratorEvent.EntryCompleted(c.workflowId(), card.withNo(numbers.get(card.id())));
        }
        return event;
    }

    private void writeNode(Entry entry, String eventState, Long startedEvent, Long completedEvent, String visibility) {
        NodeRef ref = nodeBySource.computeIfAbsent(entry.id(),
                id -> new NodeRef(UUID.randomUUID().toString(), nextSeq++));
        Long first = firstStart(ref.nodeId(), startedEvent);
        Long last = firstCompletion(ref.nodeId(), completedEvent);
        asOwner(() -> store.writeNode(sessionId, workflowId, ref.nodeId(), ref.seq(), entry.id(), nodeNameOf(entry),
                statusOf(entry, eventState), MessageJson.write(entry), first, last, visibility));
    }

    private Long firstStart(String key, Long eventNo) {
        return eventNo != null && startRecorded.add(key) ? eventNo : null;
    }

    private Long firstCompletion(String key, Long eventNo) {
        return eventNo != null && completionRecorded.add(key) ? eventNo : null;
    }

    private void writeInternal(String kind, String body, String visibility) {
        int seq = nextSeq++;
        asOwner(() -> store.writeNode(sessionId, workflowId, UUID.randomUUID().toString(), seq, "llm-" + seq, kind,
                DbSessionStore.STATUS_COMPLETED, body, null, null, visibility));
    }

    private void asOwner(Runnable write) {
        EventPosition at = reached;
        store.asOwner(workflowId, at, write);
        recorded = at;
    }

    private void movedOn(DbSessionStore.TurnMoved e) {
        moved = true;
        log.warn("[turn-record] {} — nothing more is written here", e.getMessage());
    }

    private void guard(Runnable write) {
        if (moved) {
            return;
        }
        try {
            write.run();
        } catch (DbSessionStore.TurnMoved e) {
            movedOn(e);
        } catch (RuntimeException e) {
            storeFailed(e);
        }
    }

    private void storeFailed(Throwable cause) {
        log.error("session store write failed — workflow {} is recorded as error", workflowId, cause);
        if (failed) {
            return;
        }
        failed = true;
        reached = recorded;
        try {
            asOwner(() -> store.markWorkflow(workflowId, STATUS_ERROR));
        } catch (DbSessionStore.TurnMoved e) {
            movedOn(e);
            return;
        } catch (RuntimeException | Error e) {
            log.error("workflow {} could not be marked as error", workflowId, e);
        }
        OrchestratorEvent.Notice notice = new OrchestratorEvent.Notice(workflowId, "error", FAILURE_NOTICE);
        synchronized (feed.lock()) {
            feed.publish(null, notice, scoped ? initiatorId : null);
        }
        downstream.emit(notice);
    }

    private static boolean isEntryEvent(OrchestratorEvent event) {
        return event instanceof OrchestratorEvent.EntryStarted || event instanceof OrchestratorEvent.EntryCompleted
                || event instanceof OrchestratorEvent.MessageDelta;
    }

    private static String nodeNameOf(Entry entry) {
        if (entry instanceof Entry.ToolCall) {
            return "toolCall";
        } else if (entry instanceof Entry.Question) {
            return "question";
        } else if (entry instanceof Entry.Compaction) {
            return "compaction";
        } else if (entry instanceof Entry.File) {
            return "file";
        } else if (entry instanceof Entry.Task) {
            return "task";
        } else if (entry instanceof Entry.Failure) {
            return "failure";
        } else if (entry instanceof Entry.Plan) {
            return "plan";
        } else if (entry instanceof Entry.Canvas) {
            return "canvas";
        } else if (entry instanceof Entry.CanvasLook) {
            return "canvasLook";
        } else if (entry instanceof Entry.FollowUps) {
            return "followUps";
        } else if (entry instanceof Entry.DataResponse) {
            return "dataResponse";
        }
        return "confirmation";
    }

    // 상태가 있는 Node 는 자기 상태를, 없는 Node 는 사건이 시작인지 완료인지를 쓴다.
    private static String statusOf(Entry entry, String eventState) {
        if (entry instanceof Entry.ToolCall call) {
            return call.state();
        } else if (entry instanceof Entry.Task task) {
            return task.state();
        } else if (entry instanceof Entry.Confirmation confirmation) {
            return confirmation.state();
        } else if (entry instanceof Entry.Question question && question.async()) {
            return DbSessionStore.questionStatus(question);
        }
        return eventState;
    }
}
