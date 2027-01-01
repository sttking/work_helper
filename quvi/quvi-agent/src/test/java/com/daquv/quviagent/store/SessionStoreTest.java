package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.TransactionStatus;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.runtime.loop.WorkflowRecorder;

/**
 * boundary — 대화·턴·항목·LLM 호출·긴 글이 한 DB 에 있고, 한 인스턴스가 쓴 것을 다른 인스턴스가 같은 순서로 읽는다.
 * 대화 목록의 검색어는 어느 DBMS 에서도 글자 그대로 찾는다 — {@code %}·{@code _} 가 아무 글자로 읽혀 그 글자가 없는 대화까지 나오던
 * 것을 2026-12-30 에 확인했다(#11785).
 */
@SpringBootTest
class SessionStoreTest {

    private static final String ADAPTER = "nativeloop";

    @Autowired
    private QuringSessionRepository sessions;
    @Autowired
    private QuringWorkflowRepository workflows;
    @Autowired
    private QuringNodeRepository nodes;
    @Autowired
    private QuringSessionMemberRepository members;
    @Autowired
    private QuringEventRepository events;
    @Autowired
    private QuringGenerationRepository generations;
    @Autowired
    private QuringTextStoreRepository texts;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;

    private DbSessionStore instance(String name, PlatformTransactionManager tm) {
        return new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts, tm,
                Clock.systemUTC(),
                new AgentInstance(name, "boot-" + name));
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static LlmMessage assistantWithThinking(String text, ToolCall call) {
        LlmMessage m = LlmMessage.assistantWithThinking(List.of(call), text, "reasoning", "sig==");
        m.setRedactedThinking(List.of("cipher"));
        m.setReasoningField("reasoning_content");
        m.setReasoningDetails(List.of(Map.of("type", "reasoning.text", "text", "t")));
        return m;
    }

    @Test
    void anotherInstanceReadsWhatOneInstanceWroteInTheSameOrderAndRestoresTheSameMessages() {
        DbSessionStore a = instance("a", transactionManager);
        DbSessionStore b = instance("b", transactionManager);
        String session = "conv-" + id();
        String workflow = "turn-" + id();
        List<OrchestratorEvent> seen = new CopyOnWriteArrayList<>();
        a.open(session, null, ADAPTER, "owner-1");
        WorkflowLog log = a.beginWorkflow(session, workflow, seen::add);

        ToolCall call = ToolCall.builder().id("call-1").name("lookup").arguments(Map.of("q", "x")).build();
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        LlmMessage user = LlmMessage.user("hello");
        log.message(user);
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("user-1", "hello", false)));
        LlmMessage assistant = assistantWithThinking("let me look", call);
        log.generation(new WorkflowRecorder.Generation("gen-" + id(), "m", 5, 6, 11, "let me look", null));
        log.message(assistant);
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-1", "let me look")));
        LlmMessage result = LlmMessage.toolResult("call-1", "R".repeat(20_000));
        log.message(result);
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));

        // 모델이 받는 메시지와 LLM 호출은 Node 로, 사람의 말과 에이전트의 답은 그 Workflow 의 글로 남는다.
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT node_seq, node_name FROM quring_node WHERE workflow_id = ? ORDER BY node_seq", workflow);
        assertThat(rows).extracting(r -> r.get("node_name")).containsExactly("llmMessage", "llmCall", "llmMessage",
                "llmMessage");
        assertThat(rows).extracting(r -> ((Number) r.get("node_seq")).intValue()).containsExactly(1, 2, 3, 4);
        assertThat(jdbc.queryForList("SELECT field_name FROM quring_text_store WHERE entity_type = 'workflow'"
                + " AND entity_id = ? AND seq = 0 ORDER BY field_name", String.class, workflow))
                .containsExactly("msg-1", "user-1");

        List<LlmMessage> restored = b.open(session, null, ADAPTER, "owner-1").messages();
        assertThat(restored).containsExactly(user, assistant, result);
        assertThat(restored.get(1).getThinkingSignature()).isEqualTo("sig==");
        assertThat(restored.get(2).getContent()).hasSize(20_000);
        assertThat(jdbc.queryForObject("SELECT owner_instance FROM quring_workflow WHERE workflow_id = ?",
                String.class, workflow)).isEqualTo("a");
        assertThat(jdbc.queryForObject("SELECT workflow_status FROM quring_workflow WHERE workflow_id = ?",
                String.class, workflow)).isEqualTo("completed");
    }

    @Test
    void theFilesSentWithAMessageAreKeptWithItAndReadBack() {
        DbSessionStore a = instance("a", transactionManager);
        String session = "conv-" + id();
        String workflow = "turn-" + id();
        a.open(session, null, ADAPTER, "owner-1");
        WorkflowLog log = a.beginWorkflow(session, workflow, e -> { });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("user-1", "summarize", false, null,
                List.of(new Entry.Attached("sales.csv", 10240L)))));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));

        Entry.UserMessage read = a.entries(session, "owner-1", null, 10).stream().map(SessionStore.StoredEntry::entry)
                .filter(Entry.UserMessage.class::isInstance).map(Entry.UserMessage.class::cast).findFirst().orElseThrow();
        assertThat(read.attachments()).containsExactly(new Entry.Attached("sales.csv", 10240L));
    }

    @Test
    void aCompactionEntryRestoresAsTheHeadPlusTheTailItKept() {
        DbSessionStore store = instance("a", transactionManager);
        String session = "conv-" + id();
        String workflow = "turn-" + id();
        store.open(session, null, ADAPTER, null);
        WorkflowLog log = store.beginWorkflow(session, workflow, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        List<LlmMessage> all = new ArrayList<>(List.of(LlmMessage.user("one"), LlmMessage.assistant("two"),
                LlmMessage.user("three"), LlmMessage.assistant("four")));
        all.forEach(log::message);
        LlmMessage head = LlmMessage.user("[summary]");
        log.compaction(head, 2);
        LlmMessage later = LlmMessage.user("five");
        log.message(later);

        assertThat(store.open(session, null, ADAPTER, null).messages())
                .containsExactly(head, all.get(2), all.get(3), later);
    }

    @Test
    void longTextIsSplitIntoPiecesOfAtMost4000BytesWithoutCuttingACharacter() {
        DbSessionStore store = instance("a", transactionManager);
        String session = "conv-" + id();
        String workflow = "turn-" + id();
        store.open(session, null, ADAPTER, null);
        WorkflowLog log = store.beginWorkflow(session, workflow, e -> {
        });
        String korean = "가나다라마바사".repeat(3_000);
        LlmMessage big = LlmMessage.user(korean);
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.message(big);

        // 바이트 길이는 읽은 글에서 잰다 — 길이 함수의 이름은 DBMS 마다 다르다.
        List<String> pieces = jdbc.queryForList("SELECT t.content FROM quring_text_store t JOIN quring_node n"
                + " ON t.entity_id = n.node_id WHERE t.entity_type = 'node' AND n.workflow_id = ?", String.class, workflow);
        assertThat(pieces).isNotEmpty();
        assertThat(pieces).allSatisfy(piece -> assertThat(piece.getBytes(StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(TextPieces.MAX_BYTES));
        assertThat(store.open(session, null, ADAPTER, null).messages()).containsExactly(big);
    }

    @Test
    void writingTheSameEntryAgainUpdatesTheSameRow() {
        DbSessionStore store = instance("a", transactionManager);
        String session = "conv-" + id();
        String workflow = "turn-" + id();
        store.open(session, null, ADAPTER, null);
        WorkflowLog log = store.beginWorkflow(session, workflow, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryStarted(workflow, new Entry.AgentMessage("msg-1", "")));
        log.emit(new OrchestratorEvent.MessageDelta(workflow, "msg-1", "he"));
        log.emit(new OrchestratorEvent.MessageDelta(workflow, "msg-1", "llo"));
        assertThat(eventTypes(workflow)).containsExactly("workflow.started", "message.started");
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-1", "hello")));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-1", "hello")));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'workflow'"
                + " AND entity_id = ? AND seq = 0", Integer.class, workflow)).isEqualTo(1);
        assertThat(eventTypes(workflow)).containsExactly("workflow.started", "message.started", "message.completed");
        assertThat(jdbc.queryForObject("SELECT content FROM quring_text_store WHERE entity_type = 'workflow'"
                + " AND entity_id = ? AND field_name = 'msg-1'", String.class, workflow)).contains("hello");
    }

    @Test
    void anEntryWhoseWriteFailedIsNotEmittedAndTheWorkflowIsRecordedAsError() {
        FlakyTransactionManager flaky = new FlakyTransactionManager(transactionManager);
        DbSessionStore store = instance("a", flaky);
        String session = "conv-" + id();
        String workflow = "turn-" + id();
        store.open(session, null, ADAPTER, null);
        List<OrchestratorEvent> seen = new CopyOnWriteArrayList<>();
        WorkflowLog log = store.beginWorkflow(session, workflow, seen::add);
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));

        flaky.failNext(1);
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-1", "lost")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));

        assertThat(seen).noneMatch(e -> e instanceof OrchestratorEvent.EntryCompleted);
        assertThat(seen.stream().filter(e -> e instanceof OrchestratorEvent.Notice n && n.level().equals("error")))
                .hasSize(1);
        assertThat(seen.get(seen.size() - 1)).isInstanceOfSatisfying(OrchestratorEvent.WorkflowCompleted.class,
                c -> assertThat(c.status()).isEqualTo(WorkflowStatus.FAILED));
        assertThat(jdbc.queryForObject("SELECT workflow_status FROM quring_workflow WHERE workflow_id = ?",
                String.class, workflow)).isEqualTo("error");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'workflow'"
                + " AND entity_id = ?", Integer.class, workflow)).isZero();
    }

    @Test
    void aSessionOpenedByAnotherAdapterIsNotReopened() {
        DbSessionStore store = instance("a", transactionManager);
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, null);

        assertThatThrownBy(() -> store.open(session, null, "other", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void reopeningWithTheSameSessionNameKeepsItAndANewSessionGetsTheGivenName() {
        DbSessionStore store = instance("a", transactionManager);
        String sessionName = "sessionName-" + id();
        String session = "conv-" + id();

        assertThat(store.open(session, sessionName, ADAPTER, null).orchestratorSessionId()).isEqualTo(sessionName);
        assertThat(store.open(session, sessionName, ADAPTER, null).orchestratorSessionId()).isEqualTo(sessionName);
        assertThat(store.open(session, null, ADAPTER, null).orchestratorSessionId()).isEqualTo(sessionName);
    }

    @Test
    void theListSearchFindsWildcardCharactersAsTheyAreTyped() {
        DbSessionStore store = instance("a", transactionManager);
        String person = "person:" + id();
        String underscore = titled(store, person, "Sales a_B report");
        String percent = titled(store, person, "Rate 50%! of plan");
        String plain = titled(store, person, "Sales aXb report 50 of plan");
        String asked = titled(store, person, "Untitled work");
        jdbc.update("UPDATE quring_session SET task = 'Read order_items first' WHERE session_id = ?", asked);
        jdbc.update("UPDATE quring_session SET task = 'Read orderXitems first' WHERE session_id = ?", plain);

        assertThat(found(store, person, "A_b")).containsExactly(underscore);
        assertThat(found(store, person, "50%")).containsExactly(percent);
        assertThat(found(store, person, "%!")).containsExactly(percent);
        assertThat(found(store, person, "%")).containsExactly(percent);
        assertThat(found(store, person, "ORDER_items")).as("the task is searched the same way").containsExactly(asked);
        assertThat(found(store, person, "sales")).as("part of a title, letter case ignored")
                .containsExactlyInAnyOrder(underscore, plain);
    }

    private static String titled(DbSessionStore store, String person, String title) {
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, person);
        assertThat(store.rename(session, title)).isTrue();
        return session;
    }

    private static List<String> found(DbSessionStore store, String person, String search) {
        return store.list(person, search, null, 10).stream().map(SessionStore.SessionInfo::id).toList();
    }

    /** 다음 {@code n} 번의 트랜잭션 시작을 실패시킨다. */
    private static final class FlakyTransactionManager implements PlatformTransactionManager {
        private final PlatformTransactionManager delegate;
        private final AtomicInteger failures = new AtomicInteger();

        FlakyTransactionManager(PlatformTransactionManager delegate) {
            this.delegate = delegate;
        }

        void failNext(int n) {
            failures.set(n);
        }

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) throws TransactionException {
            if (failures.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                throw new CannotCreateTransactionException("db down");
            }
            return delegate.getTransaction(definition);
        }

        @Override
        public void commit(TransactionStatus status) throws TransactionException {
            delegate.commit(status);
        }

        @Override
        public void rollback(TransactionStatus status) throws TransactionException {
            delegate.rollback(status);
        }
    }

    private List<String> eventTypes(String workflow) {
        return jdbc.queryForList("SELECT event_type FROM quring_event WHERE workflow_id = ? ORDER BY event_no",
                String.class, workflow);
    }
}
