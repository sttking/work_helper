package com.daquv.quviagent.store;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * quvi-data 에서 사람의 목록에 서던 대화를 quring 의 Session·Workflow·Node·사건·긴 글로 옮긴다(PID-A5) — 말풍선이 본 그대로의
 * 모양이다. 원본은 읽기만 한다.
 *
 * <p>불변식: 대화 하나는 한 트랜잭션이고, 같은 id 의 Session 이 이미 있으면 건드리지 않는다 — 몇 번을 돌려도 같은 결과이고, 이관 뒤에
 * quring 에서 이어 쓴 대화를 되덮지 않는다. Session·Workflow id 는 quvi-data 의 것 그대로다: 옛 대화 주소가 그대로 열리고, 답 속
 * 결과 표가 가리키는 quvi-data Workflow id 와 이 Workflow id 가 같다. 시각은 quvi-data 의 벽시계를 {@code sourceZone} 으로 읽어 UTC
 * 벽시계로 옮긴다.
 *
 * <p>트랩: 모델이 받는 맥락은 끝난 턴의 질문·답 글만이다 — quvi-data 가 턴마다 쌓은 도구 기록은 봉인돼 있어 옮기지 못한다. 도구 호출을
 * 짝 없이 옮기면 처음 열 때 "결과를 모른다" 줄이 덧붙으므로 글만 옮긴다. Workflow 는 늘 끝난 상태로 둔다 — 도는 채로 두면 소유자 없는
 * 줄이 쓸리지 않고 남는다.
 */
@Slf4j
@Component
class ConversationImport {

    /** @param imported 새로 옮긴 대화 · @param present 이미 있어 건드리지 않은 대화 · @param empty 말풍선이 없어 옮길 것이 없던 대화 */
    record Outcome(int imported, int present, int empty, int failed) {

        Outcome plus(Outcome other) {
            return new Outcome(imported + other.imported, present + other.present, empty + other.empty,
                    failed + other.failed);
        }
    }

    static final String ADAPTER = "nativeloop";
    // 질문을 낸 말풍선이 턴 시작보다 조금 늦게 찍혔을 수 있다 — 같은 서버의 두 기록이라 몇 초면 된다.
    private static final long SLACK_SECONDS = 5;
    private static final String TOOL_NAME = "AskData";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final QuviConversations source;
    private final QuringSessionRepository sessions;
    private final QuringWorkflowRepository workflows;
    private final QuringNodeRepository nodes;
    private final QuringSessionMemberRepository members;
    private final QuringEventRepository events;
    private final QuringTexts texts;
    private final TransactionTemplate tx;
    private final ZoneId sourceZone;
    private final int pageSize;

    ConversationImport(QuviConversations source, QuringSessionRepository sessions,
                       QuringWorkflowRepository workflows, QuringNodeRepository nodes,
                       QuringSessionMemberRepository members, QuringEventRepository events,
                       QuringTextStoreRepository textRepository, PlatformTransactionManager transactionManager,
                       @Value("${quvi.agent.conversation-import.source-zone:Asia/Seoul}") String sourceZone,
                       @Value("${quvi.agent.conversation-import.page-size:200}") int pageSize) {
        this.source = source;
        this.sessions = sessions;
        this.workflows = workflows;
        this.nodes = nodes;
        this.members = members;
        this.events = events;
        this.texts = new QuringTexts(textRepository);
        this.tx = new TransactionTemplate(transactionManager);
        this.sourceZone = ZoneId.of(sourceZone);
        this.pageSize = Math.max(1, pageSize);
    }

    /** 옮길 대화를 최근 시작한 것부터 모두 돌린다. 한 대화가 실패해도 나머지는 간다 — 실패는 세어 돌려준다. */
    Outcome run() {
        Outcome total = new Outcome(0, 0, 0, 0);
        QuviConversations.Conversation after = null;
        while (true) {
            List<QuviConversations.Conversation> page = source.page(after, pageSize);
            for (QuviConversations.Conversation conversation : page) {
                total = total.plus(importOne(conversation));
            }
            if (page.size() < pageSize) {
                return total;
            }
            after = page.get(page.size() - 1);
        }
    }

    Outcome importOne(QuviConversations.Conversation conversation) {
        try {
            Outcome done = tx.execute(status -> write(conversation));
            return done == null ? new Outcome(0, 0, 0, 1) : done;
        } catch (RuntimeException e) {
            log.warn("[conversation-import] session {} was not imported; the next start tries again: {}",
                    conversation.sessionId(), e.toString());
            return new Outcome(0, 0, 0, 1);
        }
    }

    private Outcome write(QuviConversations.Conversation conversation) {
        if (sessions.findById(conversation.sessionId()).isPresent()) {
            return new Outcome(0, 1, 0, 0);
        }
        List<Said> said = said(source.bubbles(conversation.sessionId()));
        List<Group> groups = groups(source.turns(conversation.sessionId()), said, conversation);
        if (groups.isEmpty()) {
            return new Outcome(0, 0, 1, 0);
        }
        for (Group g : groups) {
            if (g.workflowId.length() > 64 || (!g.posted && workflows.findById(g.workflowId).isPresent())) {
                throw new IllegalStateException("workflow id " + g.workflowId + " cannot be kept");
            }
        }
        Writer w = new Writer(conversation);
        groups.forEach(w::turn);
        w.session(groups);
        return new Outcome(1, 0, 0, 0);
    }

    // ===== 말풍선 읽기 =====

    /** 말풍선 하나와 그 글을 읽은 것. */
    private record Said(QuviConversations.Bubble bubble, JsonNode body, boolean user) {

        LocalDateTime at() {
            return bubble.createdAt();
        }
    }

    private static List<Said> said(List<QuviConversations.Bubble> bubbles) {
        List<Said> out = new ArrayList<>();
        for (QuviConversations.Bubble bubble : bubbles) {
            JsonNode body = parse(bubble.body());
            if (body == null) {
                continue;
            }
            boolean user = QuviConversations.Bubble.USER.equals(bubble.role());
            out.add(new Said(bubble, body, user));
        }
        return out;
    }

    private static JsonNode parse(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(text);
            return node != null && node.isObject() ? node : null;
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    // ===== 말풍선을 턴에 묶기 =====

    private static final class Group {
        final String workflowId;
        final QuviConversations.Turn turn;
        final boolean posted;
        final List<Said> users = new ArrayList<>();
        // 되묻고 답을 받아 이어 간 턴은 답 말풍선이 여럿이다.
        final List<Said> agents = new ArrayList<>();

        Group(String workflowId, QuviConversations.Turn turn, boolean posted) {
            this.workflowId = workflowId;
            this.turn = turn;
            this.posted = posted;
        }

        LocalDateTime start() {
            if (turn != null && turn.start() != null) {
                return turn.start();
            }
            return !users.isEmpty() ? users.get(0).at() : agents.get(0).at();
        }

        Said lastAnswer() {
            return agents.isEmpty() ? null : agents.get(agents.size() - 1);
        }

        /** 사람의 말과 답을 화면에 섰던 차례로. */
        List<Said> inOrder() {
            List<Said> all = new ArrayList<>(users);
            all.addAll(agents);
            all.sort(Comparator.comparing(Said::at).thenComparing(s -> s.bubble().messageId()));
            return all;
        }
    }

    /**
     * 질문 말풍선은 시각으로 턴에 묶는다 — 답 말풍선은 제 턴의 id 를 들고 있지만 사람의 말은 턴과 이어진 키가 없다. 턴이 도는 동안의
     * 말은 그 턴에 보탠 말이고, 아니면 다음 말보다 먼저 시작하는 질문 없는 턴의 질문이다. 어느 턴에도 닿지 않는 말은 에이전트를
     * 부르지 않은 말(POSTED)로 둔다.
     */
    private List<Group> groups(List<QuviConversations.Turn> turns, List<Said> said,
                               QuviConversations.Conversation conversation) {
        Map<String, Group> byTurn = new LinkedHashMap<>();
        for (QuviConversations.Turn turn : turns) {
            byTurn.put(turn.workflowId(), new Group(turn.workflowId(), turn, false));
        }
        List<Group> orphans = new ArrayList<>();
        List<Said> unlinkedAnswers = new ArrayList<>();
        for (Said s : said) {
            if (s.user()) {
                continue;
            }
            String id = text(s.body().path("meta_data").path("workflow_id"));
            if (id.isEmpty()) {
                unlinkedAnswers.add(s);
                continue;
            }
            byTurn.computeIfAbsent(id, k -> new Group(k, null, false)).agents.add(s);
        }
        List<Group> byStart = new ArrayList<>(byTurn.values());
        byStart.sort((a, b) -> compareTimes(a.turn == null ? null : a.turn.start(), b.turn == null ? null : b.turn.start()));
        List<Said> words = said.stream().filter(Said::user).toList();
        for (int i = 0; i < words.size(); i++) {
            Said s = words.get(i);
            Group current = latestStartedBy(byStart, s.at());
            if (current != null && current.turn != null && !current.users.isEmpty() && stillRunning(current, s.at())) {
                current.users.add(s);
                continue;
            }
            // quvi-data 는 질문을 턴보다 먼저 남긴다 — 턴이 서지 못한 질문이 다음 질문의 턴을 가져가면 그 뒤의 답이 모두 밀린다.
            LocalDateTime nextAsked = i + 1 < words.size() ? words.get(i + 1).at() : null;
            Group next = firstQuestionless(byStart, s.at().minusSeconds(SLACK_SECONDS), nextAsked);
            if (next != null) {
                next.users.add(s);
                continue;
            }
            Group posted = new Group("p-" + s.bubble().messageId(), null, true);
            posted.users.add(s);
            orphans.add(posted);
        }
        for (Said answer : unlinkedAnswers) {
            Group carrier = latestStartedBy(byStart, answer.at().plusSeconds(SLACK_SECONDS));
            if (carrier != null && carrier.agents.isEmpty()) {
                carrier.agents.add(answer);
            } else {
                log.warn("[conversation-import] session {}: an answer bubble names no turn and is not imported",
                        conversation.sessionId());
            }
        }
        List<Group> out = new ArrayList<>();
        for (Group g : byStart) {
            if (!g.users.isEmpty() || !g.agents.isEmpty()) {
                out.add(g);
            }
        }
        out.addAll(orphans);
        out.sort((a, b) -> a.start().compareTo(b.start()));
        return out;
    }

    private static int compareTimes(LocalDateTime a, LocalDateTime b) {
        if (a == null || b == null) {
            return a == b ? 0 : (a == null ? 1 : -1);
        }
        return a.compareTo(b);
    }

    private static Group latestStartedBy(List<Group> byStart, LocalDateTime at) {
        Group found = null;
        for (Group g : byStart) {
            if (g.turn != null && g.turn.start() != null && !g.turn.start().isAfter(at)) {
                found = g;
            }
        }
        return found;
    }

    private static boolean stillRunning(Group g, LocalDateTime at) {
        return g.turn.end() == null || !at.isAfter(g.turn.end().plusSeconds(SLACK_SECONDS));
    }

    /** @param before 이때부터 시작한 턴은 보지 않는다 — null 이면 끝까지 본다 */
    private static Group firstQuestionless(List<Group> byStart, LocalDateTime notBefore, LocalDateTime before) {
        for (Group g : byStart) {
            if (g.users.isEmpty() && g.turn != null && g.turn.start() != null && !g.turn.start().isBefore(notBefore)) {
                return before == null || g.turn.start().isBefore(before) ? g : null;
            }
        }
        return null;
    }

    // ===== 쓰기 =====

    private final class Writer {

        private final QuviConversations.Conversation conversation;
        private long eventNo;
        private int workflowSeq;

        Writer(QuviConversations.Conversation conversation) {
            this.conversation = conversation;
        }

        void turn(Group g) {
            LocalDateTime start = utc(g.start());
            LocalDateTime end = g.turn != null && g.turn.end() != null ? utc(g.turn.end())
                    : (!g.agents.isEmpty() ? utc(g.lastAnswer().at()) : start);
            String userId = g.turn != null && g.turn.userId() != null ? g.turn.userId() : conversation.userId();
            String sessionId = conversation.sessionId();
            QuringWorkflow w = QuringWorkflow.builder().workflowId(g.workflowId).sessionId(sessionId)
                    .workflowSeq(++workflowSeq).workflowType(g.posted ? DbSessionStore.TYPE_POSTED
                            : DbSessionStore.TYPE_AGENT)
                    .workflowStatus(statusOf(g)).workflowStart(start).userId(userId).build();
            w.setWorkflowEnd(end);
            if (g.turn != null) {
                w.setFailureCategory(g.turn.failureCategory());
            }
            workflows.save(w);
            if (!g.posted) {
                event(g.workflowId, QuringEvent.WORKFLOW_STARTED, g.workflowId, start);
            }
            List<Said> said = g.inOrder();
            Map<Said, String> answers = new LinkedHashMap<>();
            // 다음 답이 받는 말 — 되물음 뒤의 답이면 되물음에 답한 말이다.
            Said asked = null;
            for (Said s : said) {
                LocalDateTime at = utc(s.at());
                if (s.user()) {
                    boolean joined = s != g.users.get(0);
                    said(g.workflowId, new Entry.UserMessage(entryId(s), userText(s.body()), joined, userId,
                            attached(s.body())), at);
                    asked = asked == null ? s : asked;
                    continue;
                }
                LocalDateTime from = answers.isEmpty() ? start : asked != null ? utc(asked.at()) : at;
                String text = answer(g.workflowId, s, asked == null ? "" : userText(asked.body()), from, at);
                answers.put(s, text);
                said(g.workflowId, new Entry.AgentMessage(entryId(s), text), at);
                asked = null;
            }
            if (!g.posted) {
                event(g.workflowId, QuringEvent.WORKFLOW_COMPLETED, g.workflowId, end);
                context(g, said, answers, end);
                retraction(g, w, said);
            }
            workflows.save(w);
        }

        // 답 글을 이루는 부분 — 글은 이어 붙이고, 결과 표·파일·값 카드는 답 앞에 서는 Node 로 둔다.
        private String answer(String workflowId, Said said, String question, LocalDateTime from, LocalDateTime at) {
            long messageId = said.bubble().messageId();
            StringBuilder text = new StringBuilder();
            List<Entry.ResultTable> tables = new ArrayList<>();
            List<Entry.File> files = new ArrayList<>();
            List<Entry.DataResponse> cards = new ArrayList<>();
            for (JsonNode part : said.body().path("content")) {
                String kind = part.path("data_type").asText("");
                JsonNode content = part.path("content");
                switch (kind) {
                    case "text" -> append(text, content.asText(""));
                    case "table" -> tables.add(resultTable(content, workflowId));
                    case "data_response" -> {
                        String id = "dr-" + messageId + "-" + cards.size();
                        cards.add(new Entry.DataResponse(id, content.path("text").asText(""),
                                present(content.path("parts")), present(content.path("tables"))));
                        append(text, "[[data_response:" + id + "]]");
                    }
                    case "file" -> files.add(new Entry.File("file-" + messageId + "-" + files.size(),
                            content.path("name").asText(""), content.path("size_bytes").asLong(0)));
                    default -> {
                    }
                }
            }
            if (!tables.isEmpty()) {
                String id = "tool-" + messageId;
                node(workflowId, "toolCall", id, new Entry.ToolCall(id, TOOL_NAME, Map.of("question", question),
                        "completed", null, instant(from), instant(at), null, null, null, tables, null), "completed", at);
            }
            cards.forEach(c -> node(workflowId, "dataResponse", c.id(), c, "completed", at));
            files.forEach(f -> node(workflowId, "file", f.id(), f, "completed", at));
            return text.toString();
        }

        // 모델이 받는 맥락 — 끝났거나 되물음에서 멈춘 턴의 질문·답만, 말한 차례로. 그 밖의 턴은 질문만 남아 맥락에 오지 않는다.
        private void context(Group g, List<Said> said, Map<Said, String> answers, LocalDateTime at) {
            if (g.turn == null || g.users.isEmpty() || answers.values().stream().allMatch(String::isBlank)) {
                return;
            }
            if (!DbSessionStore.STATUS_COMPLETED.equals(statusOf(g))) {
                return;
            }
            int seq = nodes.maxSeq(g.workflowId) + 1;
            StringBuilder words = new StringBuilder();
            for (Said s : said) {
                if (s.user()) {
                    append(words, userText(s.body()));
                    continue;
                }
                String answer = answers.get(s);
                if (answer.isBlank()) {
                    continue;
                }
                if (!words.isEmpty()) {
                    internal(g.workflowId, seq++, LlmMessage.user(words.toString()), at);
                    words.setLength(0);
                }
                internal(g.workflowId, seq++, LlmMessage.assistant(answer), at);
            }
            if (!words.isEmpty()) {
                internal(g.workflowId, seq, LlmMessage.user(words.toString()), at);
            }
        }

        private void internal(String workflowId, int seq, LlmMessage message, LocalDateTime at) {
            String id = UUID.randomUUID().toString();
            QuringNode row = QuringNode.builder().nodeId(id).workflowId(workflowId).nodeSeq(seq)
                    .sourceId("llm-" + seq).nodeName(DbSessionStore.KIND_LLM_MESSAGE)
                    .nodeStatus(DbSessionStore.STATUS_COMPLETED).nodeStart(at).build();
            row.setNodeEnd(at);
            nodes.save(row);
            texts.write(QuringTexts.NODE, id, QuringTexts.BODY, MessageJson.write(message));
        }

        private void node(String workflowId, String name, String sourceId, Entry entry, String status,
                          LocalDateTime at) {
            String id = UUID.nameUUIDFromBytes(("node:" + workflowId + ":" + sourceId).getBytes(
                    StandardCharsets.UTF_8)).toString();
            QuringNode row = QuringNode.builder().nodeId(id).workflowId(workflowId)
                    .nodeSeq(nodes.maxSeq(workflowId) + 1).sourceId(sourceId).nodeName(name).nodeStatus(status)
                    .nodeStart(at).build();
            row.setNodeEnd(at);
            nodes.save(row);
            texts.write(QuringTexts.NODE, id, QuringTexts.BODY, MessageJson.write(entry));
            event(workflowId, QuringEvent.NODE_COMPLETED, id, at);
        }

        private void said(String workflowId, Entry.Message message, LocalDateTime at) {
            texts.write(QuringTexts.WORKFLOW, workflowId, message.id(),
                    MessageJson.write(MessageJson.SaidBody.of(message)));
            event(workflowId, QuringEvent.MESSAGE_COMPLETED, message.id(), at);
        }

        private void event(String workflowId, String type, String target, LocalDateTime at) {
            events.save(QuringEvent.builder().eventId(UUID.randomUUID().toString())
                    .sessionId(conversation.sessionId()).eventNo(++eventNo).workflowId(workflowId).eventType(type)
                    .targetId(target).createdAt(at).build());
        }

        // 질문 고치기로 물러난 턴 — 통째로, 아니면 고친 말부터 아래만. 고친 말 앞의 되물음은 화면에 남아 있었다.
        private void retraction(Group g, QuringWorkflow w, List<Said> said) {
            LocalDateTime at = g.turn == null ? null : g.turn.retractedAt();
            if (at == null) {
                at = g.users.stream().map(u -> u.bubble().retractedAt()).filter(Objects::nonNull)
                        .findFirst().orElse(null);
            }
            if (at == null) {
                return;
            }
            w.setRetractedAt(utc(at));
            if (g.turn != null && g.turn.keepsQuestion()) {
                List<Said> after = said.subList(1, said.size());
                w.setRetractedFrom(after.stream().filter(s -> s.bubble().retractedAt() != null).findFirst()
                        .or(() -> after.stream().filter(Said::user).findFirst())
                        .or(() -> after.stream().findFirst()).map(this::entryId).orElse(null));
            }
        }

        private String entryId(Said s) {
            return (s.user() ? "user-" : "msg-") + s.bubble().messageId();
        }

        void session(List<Group> groups) {
            LocalDateTime start = utc(conversation.start());
            LocalDateTime last = start;
            LocalDateTime lastAnswer = null;
            for (Group g : groups) {
                LocalDateTime end = utc(g.turn != null && g.turn.end() != null ? g.turn.end() : g.start());
                if (end.isAfter(last)) {
                    last = end;
                }
                if (!g.agents.isEmpty() && statusOf(g).equals(DbSessionStore.STATUS_COMPLETED)) {
                    LocalDateTime answered = utc(g.lastAnswer().at());
                    lastAnswer = lastAnswer == null || answered.isAfter(lastAnswer) ? answered : lastAnswer;
                }
            }
            String first = groups.stream().flatMap(g -> g.users.stream()).map(u -> userText(u.body()))
                    .filter(t -> !t.isBlank()).findFirst().orElse("");
            QuringSession row = QuringSession.builder().sessionId(conversation.sessionId())
                    .userId(conversation.userId()).sessionStatus(DbSessionStore.SESSION_ACTIVE)
                    .orchestratorAdapter(ADAPTER).orchestratorSessionId(UUID.nameUUIDFromBytes(
                            ("quvi:" + conversation.sessionId()).getBytes(StandardCharsets.UTF_8))
                            .toString()).now(start).build();
            row.setUpdatedAt(last);
            row.setSessionEnd(conversation.end() == null ? null : utc(conversation.end()));
            row.setTitle(SessionTitles.fromFirstWords(first));
            row.setUniverseId(conversation.universeId());
            LocalDateTime deletedAt = conversation.deletedAt() == null ? null : utc(conversation.deletedAt());
            row.setDeletedAt(deletedAt);
            row.setDeletedBy(deletedAt == null ? null : conversation.deletedBy());
            sessions.save(row);
            if (conversation.userId() != null) {
                QuringSessionMember person = QuringSessionMember.builder().sessionId(conversation.sessionId())
                        .memberId(conversation.userId()).kind(SessionStore.Member.PERSON).joinedAt(start).build();
                person.setLeftAt(deletedAt);
                members.save(person);
            }
            members.save(QuringSessionMember.builder().sessionId(conversation.sessionId())
                    .memberId(DbSessionStore.agentIdOf(conversation.sessionId())).kind(SessionStore.Member.AGENT)
                    .agentName(DbSessionStore.DEFAULT_AGENT_NAME).joinedAt(start).build());
            // 옮기기 전에 사람이 본 것이다 — 읽음이 서지 않으면 옮긴 대화마다 안 읽은 표시가 선다.
            if (conversation.userId() != null && deletedAt == null && lastAnswer != null) {
                members.advanceRead(conversation.sessionId(), conversation.userId(), lastAnswer);
            }
        }
    }

    // ===== 값 읽기 =====

    private static String statusOf(Group g) {
        if (g.posted || g.turn == null) {
            return DbSessionStore.STATUS_COMPLETED;
        }
        return switch (g.turn.status() == null ? "" : g.turn.status().toLowerCase()) {
            case "completed", "waiting" -> DbSessionStore.STATUS_COMPLETED;
            case "error" -> "failed";
            default -> DbSessionStore.STATUS_INTERRUPTED;
        };
    }

    private static Entry.ResultTable resultTable(JsonNode content, String turnWorkflowId) {
        JsonNode data = content.path("data");
        JsonNode meta = content.path("meta_data");
        List<String> columns = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<String> types = new ArrayList<>();
        for (JsonNode c : meta.path("column_metadata")) {
            columns.add(c.path("column").asText(""));
            labels.add(textOrNull(c.path("label")));
            types.add(textOrNull(c.path("type")));
        }
        String workflowId = text(meta.path("workflow_id"));
        boolean failed = "error".equals(meta.path("query_result_status").asText(""));
        String generated = textOrNull(data.path("generated_sql"));
        String sql = generated != null ? generated : textOrNull(data.path("sql_query"));
        return new Entry.ResultTable(workflowId.isEmpty() ? turnWorkflowId : workflowId,
                meta.path("index").asInt(0), columns, meta.path("total_rows").isNumber()
                        ? meta.path("total_rows").asInt() : null, meta.path("has_more").asBoolean(false), labels,
                types, false, textOrNull(meta.path("load_name")), sql, null,
                failed ? meta.path("sql_error").asText("") : null,
                mapOrNull(data.path("query_breakdown")), listOrNull(data.path("access_rules")), null);
    }

    private static JsonNode present(JsonNode node) {
        return node.isMissingNode() || node.isNull() ? null : node;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOrNull(JsonNode node) {
        return node.isObject() ? JSON.convertValue(node, Map.class) : null;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOrNull(JsonNode node) {
        return node.isArray() ? JSON.convertValue(node, List.class) : null;
    }

    private static String userText(JsonNode body) {
        StringBuilder text = new StringBuilder();
        for (JsonNode part : body.path("content")) {
            if ("text".equals(part.path("data_type").asText(""))) {
                append(text, part.path("content").asText(""));
            }
        }
        return text.toString();
    }

    private static List<Entry.Attached> attached(JsonNode body) {
        List<Entry.Attached> out = new ArrayList<>();
        for (JsonNode a : body.path("meta_data").path("attachments")) {
            String name = a.path("name").asText("");
            if (!name.isEmpty()) {
                out.add(new Entry.Attached(name, a.path("size_bytes").isNumber() ? a.path("size_bytes").asLong()
                        : null));
            }
        }
        return out;
    }

    private static void append(StringBuilder to, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (to.length() > 0) {
            to.append("\n\n");
        }
        to.append(text);
    }

    private static String text(JsonNode node) {
        return node.isTextual() ? node.asText() : "";
    }

    private static String textOrNull(JsonNode node) {
        return node.isTextual() && !node.asText().isEmpty() ? node.asText() : null;
    }

    private static Instant instant(LocalDateTime utc) {
        return utc.toInstant(ZoneOffset.UTC);
    }

    private LocalDateTime utc(LocalDateTime sourceWallClock) {
        return sourceWallClock.atZone(sourceZone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }
}
