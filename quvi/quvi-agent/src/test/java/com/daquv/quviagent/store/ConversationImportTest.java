package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.store.SessionStore.Opened;
import com.daquv.quviagent.store.SessionStore.SessionInfo;
import com.daquv.quviagent.store.SessionStore.StoredEntry;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — the earlier conversations quvi-data kept for a person are in that person's list after the one-time
 * import: same ids, owner, first-question title, order of time and bubbles as they were, each answer with its result
 * tables as coordinates (the rows are read again when opened), attachments as chips; nobody else's list shows them.
 * A follow-up on an imported conversation carries the earlier questions and answers to the model. The import changes
 * nothing it read, leaves a conversation that is already there alone, and runs again to the same result.
 *
 * Rule: PID-A5
 */
@SpringBootTest
class ConversationImportTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ADA = "ada";
    private static final String BOB = "bob";

    @Autowired
    private ConversationImport conversationImport;
    @Autowired
    private ConversationFirstStart firstStart;
    @Autowired
    private JdbcTemplate jdbc;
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

    private long nextMessage;

    @BeforeEach
    void quviConversations() {
        for (String table : List.of("quring_event", "quring_text_store", "quring_node",
                "quring_generation", "quring_workflow", "quring_session_member",
                "quring_session", "quvi_chat_text_store", "quvi_chat_message", "quvi_workflow",
                "quvi_session")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = ?", ConversationFirstStart.MARK);
        nextMessage = 100;
    }

    private DbSessionStore store() {
        return new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts, transactionManager,
                Clock.systemUTC(), new AgentInstance("a", "boot-a"));
    }

    @Test
    void anOwnersConversationsStandInTheirListInTheirOrderAndNobodyElsesDoesNot() {
        conversation("s-old", ADA, "2026-01-05 09:00:00", null);
        turn("s-old", "w-old", ADA, "2026-01-05 09:00:01", "2026-01-05 09:00:30", "completed", "첫 대화의 질문입니다",
                "첫 답", "2026-01-05 09:00:00", "2026-01-05 09:00:31");
        conversation("s-new", ADA, "2026-02-10 14:30:00", null);
        turn("s-new", "w-new", ADA, "2026-02-10 14:30:01", "2026-02-10 14:30:20", "completed", "나중 대화", "나중 답",
                "2026-02-10 14:30:00", "2026-02-10 14:30:21");
        conversation("s-bob", BOB, "2026-01-20 10:00:00", null);
        turn("s-bob", "w-bob", BOB, "2026-01-20 10:00:01", "2026-01-20 10:00:10", "completed", "밥의 질문", "밥의 답",
                "2026-01-20 10:00:00", "2026-01-20 10:00:11");

        ConversationImport.Outcome outcome = conversationImport.run();

        assertThat(outcome.imported()).isEqualTo(3);
        List<SessionInfo> ada = store().list(ADA, null, null, 50);
        assertThat(ada).extracting(SessionInfo::id).containsExactly("s-new", "s-old");
        assertThat(ada).extracting(SessionInfo::title).containsExactly("나중 대화", "첫 대화의 질문입니다");
        assertThat(ada).extracting(SessionInfo::ownerId).containsOnly(ADA);
        assertThat(store().list(BOB, null, null, 50)).extracting(SessionInfo::id).containsExactly("s-bob");
        assertThat(store().list("cy", null, null, 50)).isEmpty();
        // quvi-data 는 서울 벽시계로 썼다 — quring 은 UTC 벽시계로 둔다.
        assertThat(sessions.findById("s-old").orElseThrow().getSessionStart()).isEqualTo(
                LocalDateTime.of(2026, 1, 5, 0, 0, 0));
        assertThat(ada.get(1).startedAt()).isEqualTo(LocalDateTime.of(2026, 1, 5, 0, 0).toInstant(ZoneOffset.UTC)
                .toEpochMilli());
        assertThat(ada).as("imported conversations are already read").noneMatch(SessionInfo::unread);
    }

    @Test
    void aTurnOpensWithItsQuestionAttachmentsResultTablesAndAnswerInOrder() {
        conversation("s1", ADA, "2026-03-01 09:00:00", 7L);
        long question = bubble("s1", "USER", "2026-03-01 09:00:00", user("매출을 보여줘", List.of(
                Map.of("name", "기준표.xlsx", "size_bytes", 2048))));
        bubble("s1", "AGENT", "2026-03-01 09:00:20", agent("w1", "completed", List.of(
                Map.of("data_type", "text", "content", "지난달 매출입니다."),
                table("w1", 0, "SELECT SUM(a) FROM t", "SELECT SUM(a) FROM t WHERE x = 1", 12, "sales"),
                Map.of("data_type", "text", "content", "끝."))));
        workflow("w1", "s1", ADA, "2026-03-01 09:00:01", "2026-03-01 09:00:19", "completed", null, null);

        conversationImport.run();

        List<StoredEntry> entries = store().entries("s1", ADA, null, 50);
        assertThat(entries).extracting(e -> e.entry().getClass().getSimpleName())
                .containsExactly("UserMessage", "ToolCall", "AgentMessage");
        Entry.UserMessage asked = (Entry.UserMessage) entries.get(0).entry();
        assertThat(asked.text()).isEqualTo("매출을 보여줘");
        assertThat(asked.authorId()).isEqualTo(ADA);
        assertThat(asked.attachments()).extracting(Entry.Attached::name).containsExactly("기준표.xlsx");
        assertThat(asked.id()).isEqualTo("user-" + question);
        Entry.ToolCall call = (Entry.ToolCall) entries.get(1).entry();
        assertThat(call.tables()).hasSize(1);
        Entry.ResultTable shown = call.tables().get(0);
        assertThat(shown.workflowId()).as("quvi-data's workflow id, where the rows are read again").isEqualTo("w1");
        assertThat(shown.index()).isZero();
        assertThat(shown.columns()).containsExactly("amount");
        assertThat(shown.labels()).containsExactly("금액");
        assertThat(shown.rowCount()).isEqualTo(12);
        assertThat(shown.sql()).as("the data agent's own statement").isEqualTo("SELECT SUM(a) FROM t WHERE x = 1");
        assertThat(((Entry.AgentMessage) entries.get(2).entry()).text()).isEqualTo("지난달 매출입니다.\n\n끝.");
        assertThat(sessions.findById("s1").orElseThrow().getUniverseId()).isEqualTo(7L);
    }

    @Test
    void aFollowUpOnAnImportedConversationCarriesTheEarlierAnswersAndLeavesOutTheTurnsThatHadNone() {
        conversation("s1", ADA, "2026-03-01 09:00:00", null);
        turn("s1", "w1", ADA, "2026-03-01 09:00:01", "2026-03-01 09:00:20", "completed", "1분기 매출은?", "10억입니다.",
                "2026-03-01 09:00:00", "2026-03-01 09:00:21");
        turn("s1", "w2", ADA, "2026-03-01 09:05:01", "2026-03-01 09:05:09", "error", "다시 계산해줘", "오류가 났습니다.",
                "2026-03-01 09:05:00", "2026-03-01 09:05:10");
        turn("s1", "w3", ADA, "2026-03-01 09:10:01", "2026-03-01 09:10:30", "completed", "지워질 질문", "지워질 답",
                "2026-03-01 09:10:00", "2026-03-01 09:10:31");
        jdbc.update("UPDATE quvi_workflow SET retracted_at = ? WHERE workflow_id = 'w3'", ts("2026-03-01 09:11:00"));

        conversationImport.run();

        Opened opened = store().open("s1", null, ConversationImport.ADAPTER, ADA);
        assertThat(opened.messages()).extracting(LlmMessage::getRole, LlmMessage::getContent).containsExactly(
                tuple("user", "1분기 매출은?"),
                tuple("assistant", "10억입니다."));
        assertThat(workflows.findById("w2").orElseThrow().getWorkflowStatus()).isEqualTo("failed");
        assertThat(workflows.findById("w3").orElseThrow().getRetractedAt()).isNotNull();
        assertThat(store().entries("s1", ADA, null, 50)).filteredOn(StoredEntry::retracted)
                .extracting(e -> e.entry().id()).hasSize(2);
    }

    @Test
    void wordsAddedToARunningTurnJoinItAndAQuestionWithoutAnAnswerStaysAsAskedInItsOwnTurn() {
        conversation("s1", ADA, "2026-03-01 09:00:00", null);
        bubble("s1", "USER", "2026-03-01 09:00:00", user("처음 질문", List.of()));
        bubble("s1", "USER", "2026-03-01 09:00:05", user("덧붙임", List.of()));
        bubble("s1", "AGENT", "2026-03-01 09:00:30", agent("w1", "completed", List.of(
                Map.of("data_type", "text", "content", "답"))));
        workflow("w1", "s1", ADA, "2026-03-01 09:00:01", "2026-03-01 09:00:29", "completed", null, null);
        bubble("s1", "USER", "2026-03-01 09:05:00", user("멈춘 질문", List.of()));
        workflow("w2", "s1", ADA, "2026-03-01 09:05:01", "2026-03-01 09:05:03", "canceled", null, null);

        conversationImport.run();

        List<Entry> shown = store().entries("s1", ADA, null, 50).stream().map(StoredEntry::entry).toList();
        assertThat(shown).extracting(e -> e instanceof Entry.UserMessage u ? u.text() : "answer")
                .containsExactly("처음 질문", "덧붙임", "answer", "멈춘 질문");
        assertThat(((Entry.UserMessage) shown.get(1)).joined()).isTrue();
        assertThat(workflows.findBySessionId("s1")).extracting(QuringWorkflow::getWorkflowId,
                QuringWorkflow::getWorkflowSeq).containsExactlyInAnyOrder(
                tuple("w1", 1), tuple("w2", 2));
        assertThat(workflows.findById("w2").orElseThrow().getWorkflowStatus()).isEqualTo("interrupted");
    }

    @Test
    void aQuestionWhoseTurnNeverBeganStaysWithoutAnAnswerAndTheLaterAnswersKeepTheirOwnQuestions() {
        conversation("s1", ADA, "2026-03-01 09:00:00", null);
        bubble("s1", "USER", "2026-03-01 09:00:00", user("시작되지 못한 질문", List.of()));
        turn("s1", "w1", ADA, "2026-03-01 09:05:01", "2026-03-01 09:05:20", "completed", "둘째 질문", "둘째 답",
                "2026-03-01 09:05:00", "2026-03-01 09:05:21");
        turn("s1", "w2", ADA, "2026-03-01 09:10:01", "2026-03-01 09:10:20", "completed", "셋째 질문", "셋째 답",
                "2026-03-01 09:10:00", "2026-03-01 09:10:21");

        conversationImport.run();

        assertThat(store().entries("s1", ADA, null, 50)).extracting(e -> e.entry() instanceof Entry.UserMessage u
                        ? u.text() : ((Entry.AgentMessage) e.entry()).text())
                .containsExactly("시작되지 못한 질문", "둘째 질문", "둘째 답", "셋째 질문", "셋째 답");
        assertThat(store().open("s1", null, ConversationImport.ADAPTER, ADA).messages())
                .extracting(LlmMessage::getRole, LlmMessage::getContent).containsExactly(
                tuple("user", "둘째 질문"), tuple("assistant", "둘째 답"),
                tuple("user", "셋째 질문"), tuple("assistant", "셋째 답"));
    }

    @Test
    void aTurnThatAskedBackKeepsTheQuestionItAskedWithItsCardsAndTablesAndTheAnswerAfterTheReply() {
        askedBack();

        conversationImport.run();

        List<Entry> shown = store().entries("s1", ADA, null, 50).stream().map(StoredEntry::entry).toList();
        assertThat(shown).extracting(e -> e.getClass().getSimpleName()).containsExactly("UserMessage", "ToolCall",
                "DataResponse", "AgentMessage", "UserMessage", "ToolCall", "AgentMessage");
        Entry.ToolCall before = (Entry.ToolCall) shown.get(1);
        Entry.ToolCall after = (Entry.ToolCall) shown.get(5);
        assertThat(before.tables()).extracting(Entry.ResultTable::index).containsExactly(0);
        assertThat(after.tables()).extracting(Entry.ResultTable::index).containsExactly(1);
        assertThat(after.id()).isNotEqualTo(before.id());
        String card = ((Entry.DataResponse) shown.get(2)).id();
        assertThat(((Entry.AgentMessage) shown.get(3)).text()).isEqualTo(
                "[[data_response:" + card + "]]\n\n어느 지역인가요?");
        assertThat(((Entry.UserMessage) shown.get(4)).text()).isEqualTo("서울");
        assertThat(((Entry.AgentMessage) shown.get(6)).text()).isEqualTo("서울 매출입니다.");
        assertThat(workflows.findBySessionId("s1")).extracting(QuringWorkflow::getWorkflowId).containsExactly("w1");
        assertThat(store().open("s1", null, ConversationImport.ADAPTER, ADA).messages())
                .extracting(LlmMessage::getRole, LlmMessage::getContent).containsExactly(
                tuple("user", "매출은?"),
                tuple("assistant", "[[data_response:" + card + "]]\n\n어느 지역인가요?"),
                tuple("user", "서울"), tuple("assistant", "서울 매출입니다."));
    }

    @Test
    void whenTheReplyToWhatATurnAskedBackWasEditedOnlyTheReplyAndWhatFollowedAreTakenBack() {
        long reply = askedBack();
        jdbc.update("UPDATE quvi_workflow SET retracted_at = ?, retracted_keeps_question = TRUE"
                + " WHERE workflow_id = 'w1'", ts("2026-03-01 09:05:00"));
        jdbc.update("UPDATE quvi_chat_message SET retracted_at = ? WHERE message_id >= ?",
                ts("2026-03-01 09:05:00"), reply);

        conversationImport.run();

        assertThat(store().entries("s1", ADA, null, 50)).filteredOn(e -> !e.retracted())
                .extracting(e -> e.entry().getClass().getSimpleName())
                .containsExactly("UserMessage", "ToolCall", "DataResponse", "AgentMessage");
    }

    @Test
    void whatQuviKeptApartStaysOutAndWhatWasDeletedStaysHidden() {
        conversation("mcp-1", ADA, "2026-03-01 09:00:00", null);
        jdbc.update("UPDATE quvi_session SET channel = 'mcp' WHERE session_id = 'mcp-1'");
        turn("mcp-1", "wm", ADA, "2026-03-01 09:00:01", "2026-03-01 09:00:02", "completed", "q", "a",
                "2026-03-01 09:00:00", "2026-03-01 09:00:02");
        conversation("trigger-abc-1", ADA, "2026-03-01 09:00:00", null);
        conversation("s-del", ADA, "2026-03-02 09:00:00", null);
        turn("s-del", "wd", ADA, "2026-03-02 09:00:01", "2026-03-02 09:00:02", "completed", "지운 대화", "a",
                "2026-03-02 09:00:00", "2026-03-02 09:00:02");
        jdbc.update("UPDATE quvi_session SET session_status = 'deleted', deleted_at = ?, deleted_by = ? WHERE"
                + " session_id = 's-del'", ts("2026-03-03 09:00:00"), ADA);

        ConversationImport.Outcome outcome = conversationImport.run();

        assertThat(outcome.imported()).isEqualTo(1);
        assertThat(sessions.findById("mcp-1")).isEmpty();
        assertThat(sessions.findById("trigger-abc-1")).isEmpty();
        assertThat(store().list(ADA, null, null, 50)).isEmpty();
        assertThat(sessions.findById("s-del").orElseThrow().getDeletedAt()).isEqualTo(
                LocalDateTime.of(2026, 3, 3, 0, 0));
    }

    @Test
    void runningTwiceChangesNothingChangesNoSourceRowAndNeverOverwritesWhatWasContinuedSince() {
        conversation("s1", ADA, "2026-03-01 09:00:00", null);
        turn("s1", "w1", ADA, "2026-03-01 09:00:01", "2026-03-01 09:00:20", "completed", "질문", "답",
                "2026-03-01 09:00:00", "2026-03-01 09:00:21");
        int bubbles = jdbc.queryForObject("SELECT COUNT(*) FROM quvi_chat_message", Integer.class);

        assertThat(conversationImport.run().imported()).isEqualTo(1);
        jdbc.update("UPDATE quring_session SET title = '바꾼 제목' WHERE session_id = 's1'");
        ConversationImport.Outcome again = conversationImport.run();

        assertThat(again).isEqualTo(new ConversationImport.Outcome(0, 1, 0, 0));
        assertThat(sessions.findById("s1").orElseThrow().getTitle()).isEqualTo("바꾼 제목");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_chat_message", Integer.class)).isEqualTo(bubbles);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_session", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_workflow", Integer.class)).isEqualTo(1);
    }

    @Test
    void theFirstStartMarksTheDeploymentOnceEverythingIsInAndDoesNotRunAgain() {
        conversation("s1", ADA, "2026-03-01 09:00:00", null);
        turn("s1", "w1", ADA, "2026-03-01 09:00:01", "2026-03-01 09:00:20", "completed", "질문", "답",
                "2026-03-01 09:00:00", "2026-03-01 09:00:21");

        assertThat(firstStart.importOnce().imported()).isEqualTo(1);
        conversation("s2", ADA, "2026-03-02 09:00:00", null);
        turn("s2", "w2", ADA, "2026-03-02 09:00:01", "2026-03-02 09:00:20", "completed", "나중 질문", "나중 답",
                "2026-03-02 09:00:00", "2026-03-02 09:00:21");

        assertThat(firstStart.importOnce()).isEqualTo(new ConversationImport.Outcome(0, 0, 0, 0));
        assertThat(sessions.findById("s2")).as("a conversation quvi-data keeps after the start is not carried").isEmpty();
    }

    // ===== 원본 흉내 =====

    private void conversation(String id, String user, String start, Long universe) {
        jdbc.update("INSERT INTO quvi_session (session_id, user_id, universe_id, session_start, session_status)"
                + " VALUES (?, ?, ?, ?, 'active')", id, user, universe, ts(start));
    }

    private void workflow(String id, String session, String user, String start, String end, String status,
                          String retractedAt, Boolean keepsQuestion) {
        jdbc.update("INSERT INTO quvi_workflow (workflow_id, session_id, user_id, workflow_start, workflow_end,"
                        + " workflow_status, retracted_at, retracted_keeps_question) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id, session, user, ts(start), ts(end), status, retractedAt == null ? null : ts(retractedAt),
                keepsQuestion);
    }

    private void turn(String session, String workflowId, String user, String start, String end, String status,
                      String question, String answer, String askedAt, String answeredAt) {
        workflow(workflowId, session, user, start, end, status, null, null);
        bubble(session, "USER", askedAt, user(question, List.of()));
        bubble(session, "AGENT", answeredAt, agent(workflowId, "error".equals(status) ? "error" : "completed",
                List.of(Map.of("data_type", "text", "content", answer))));
    }

    /** @return 되물음에 답한 말의 번호 */
    private long askedBack() {
        conversation("s1", ADA, "2026-03-01 09:00:00", null);
        workflow("w1", "s1", ADA, "2026-03-01 09:00:01", "2026-03-01 09:02:20", "completed", null, null);
        bubble("s1", "USER", "2026-03-01 09:00:00", user("매출은?", List.of()));
        bubble("s1", "AGENT", "2026-03-01 09:00:10", agent("w1", "waiting", List.of(
                Map.of("data_type", "data_response", "content", Map.of("text", "전체 10억")),
                Map.of("data_type", "text", "content", "어느 지역인가요?"),
                table("w1", 0, "SELECT 1", "SELECT 1", 3, "regions"))));
        long reply = bubble("s1", "USER", "2026-03-01 09:02:00", user("서울", List.of()));
        bubble("s1", "AGENT", "2026-03-01 09:02:21", agent("w1", "completed", List.of(
                Map.of("data_type", "text", "content", "서울 매출입니다."),
                table("w1", 1, "SELECT 2", "SELECT 2", 1, "seoul"))));
        return reply;
    }

    private long bubble(String session, String role, String at, Map<String, Object> body) {
        long id = nextMessage++;
        jdbc.update("INSERT INTO quvi_chat_message (message_id, session_id, role, created_at) VALUES (?, ?, ?, ?)",
                id, session, role, ts(at));
        String json = write(body);
        // 4000 바이트 조각 — 한 조각이면 충분한 길이지만 quvi-data 가 쓰는 칸 그대로 둔다.
        jdbc.update("INSERT INTO quvi_chat_text_store (entity_type, entity_id, field_name, seq, content)"
                + " VALUES ('MESSAGE', ?, 'message', 0, ?)", String.valueOf(id), json);
        return id;
    }

    private static Map<String, Object> user(String text, List<Map<String, Object>> attachments) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("created_at", "2026-01-01T00:00:00Z");
        if (!attachments.isEmpty()) {
            meta.put("attachments", attachments);
        }
        return Map.of("type", "user", "content", List.of(Map.of("data_type", "text", "content", text)),
                "meta_data", meta);
    }

    private static Map<String, Object> agent(String workflowId, String status, List<Map<String, Object>> parts) {
        return Map.of("type", "agent", "agent_id", "data_agent", "content", new ArrayList<>(parts), "meta_data",
                Map.of("workflow_id", workflowId, "workflow_status", status));
    }

    private static Map<String, Object> table(String workflowId, int index, String sql, String generated, int rows,
                                             String loadName) {
        return Map.of("data_type", "table", "content", Map.of(
                "data", Map.of("sql_query", sql, "generated_sql", generated),
                "meta_data", Map.of("column_metadata", List.of(Map.of("column", "amount", "label", "금액", "type",
                        "integer")), "workflow_id", workflowId, "index", index, "total_rows", rows, "has_more", false,
                        "load_name", loadName, "query_result_status", "success")));
    }

    private static String write(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Timestamp ts(String wallClock) {
        return Timestamp.valueOf(wallClock);
    }
}
