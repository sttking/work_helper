package com.daquv.quviagent.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * quvi-data 의 대화 기록을 읽는 유일한 자리 — 한 번만 도는 이관({@link ConversationImport})이 쓴다(PID-A5). 읽기만 한다.
 *
 * <p>트랩: 여기 말고 quvi-data 의 대화 표를 읽는 코드를 두지 않는다 — {@code QuringTableBoundaryTest} 가 이 파일 하나만 허락한다.
 * 시각은 quvi-data 가 쓴 벽시계 그대로({@link LocalDateTime})이고 어느 시간대인지는 부르는 쪽이 안다.
 */
@Component
class QuviConversations {

    /** @param deletedAt 사람이 지운(숨긴) 대화면 그 때, 아니면 null */
    record Conversation(String sessionId, String userId, Long universeId, LocalDateTime start, LocalDateTime end,
                        LocalDateTime deletedAt, String deletedBy) {
    }

    /** 대화 안의 한 턴(quvi-data 의 Workflow). 상태는 quvi-data 의 값 그대로. */
    record Turn(String workflowId, String userId, LocalDateTime start, LocalDateTime end, String status,
                LocalDateTime retractedAt, boolean keepsQuestion, String failureCategory) {
    }

    /** 화면에 보인 말풍선 하나. {@code body} 는 화면이 조립한 JSON 글 그대로이고 말풍선 글이 없으면 null. */
    record Bubble(long messageId, String role, LocalDateTime createdAt, LocalDateTime retractedAt, String body) {

        static final String USER = "USER";
        static final String AGENT = "AGENT";
    }

    private static final String SESSIONS = "SELECT session_id, user_id, universe_id, session_start, session_end,"
            + " session_status, deleted_at, deleted_by FROM quvi_session"
            + " WHERE channel IS NULL AND conversation_trigger_id IS NULL AND session_id NOT LIKE 'trigger-%'"
            + " AND session_id NOT LIKE 'evalrun-%' AND session_id NOT LIKE 'agttest-%'";
    private static final String NEWEST_FIRST = " ORDER BY session_start DESC, session_id DESC";
    private static final String TURNS = "SELECT workflow_id, user_id, workflow_start, workflow_end, workflow_status,"
            + " retracted_at, retracted_keeps_question, failure_category FROM quvi_workflow WHERE session_id = ?"
            + " ORDER BY workflow_start, workflow_id";
    private static final String BUBBLES = "SELECT message_id, role, created_at, retracted_at FROM quvi_chat_message"
            + " WHERE session_id = ? ORDER BY created_at, message_id";
    private static final String BODIES = "SELECT entity_id, seq, content FROM quvi_chat_text_store"
            + " WHERE entity_type = 'MESSAGE' AND field_name = 'message' AND entity_id IN (%s)";
    private static final int IN_CHUNK = 200;

    private final JdbcTemplate jdbc;

    QuviConversations(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 사람의 목록에 서던 대화를 최근 시작한 것부터 {@code limit} 개 — {@code after} 뒤의 것. 처음이면 null.
     * Conversation Trigger·MCP·평가가 연 대화는 빼고 읽는다.
     */
    List<Conversation> page(Conversation after, int limit) {
        String sql = SESSIONS + (after == null ? "" : " AND (session_start < ? OR (session_start = ? AND session_id < ?))")
                + NEWEST_FIRST;
        return jdbc.query(sql, ps -> {
            ps.setMaxRows(limit);
            if (after != null) {
                ps.setObject(1, after.start());
                ps.setObject(2, after.start());
                ps.setString(3, after.sessionId());
            }
        }, (rs, i) -> new Conversation(rs.getString(1), rs.getString(2), longOrNull(rs, 3),
                rs.getObject(4, LocalDateTime.class), rs.getObject(5, LocalDateTime.class),
                "deleted".equals(rs.getString(6)) ? deletedAt(rs) : null, rs.getString(8)));
    }

    private static LocalDateTime deletedAt(ResultSet rs) throws SQLException {
        LocalDateTime at = rs.getObject(7, LocalDateTime.class);
        return at != null ? at : rs.getObject(4, LocalDateTime.class);
    }

    List<Turn> turns(String sessionId) {
        return jdbc.query(TURNS, (rs, i) -> new Turn(rs.getString(1), rs.getString(2),
                rs.getObject(3, LocalDateTime.class), rs.getObject(4, LocalDateTime.class), rs.getString(5),
                rs.getObject(6, LocalDateTime.class), truthy(rs.getObject(7)), rs.getString(8)), sessionId);
    }

    /** 말풍선을 보인 순서대로 — 글이 이어진 조각을 합쳐 싣는다. */
    List<Bubble> bubbles(String sessionId) {
        List<Object[]> heads = jdbc.query(BUBBLES, (rs, i) -> new Object[] {rs.getLong(1), rs.getString(2),
                rs.getObject(3, LocalDateTime.class), rs.getObject(4, LocalDateTime.class)}, sessionId);
        Map<String, String> bodies = bodies(heads.stream().map(h -> String.valueOf(h[0])).toList());
        List<Bubble> out = new ArrayList<>(heads.size());
        for (Object[] h : heads) {
            out.add(new Bubble((Long) h[0], (String) h[1], (LocalDateTime) h[2], (LocalDateTime) h[3],
                    bodies.get(String.valueOf(h[0]))));
        }
        return out;
    }

    private Map<String, String> bodies(Collection<String> messageIds) {
        Map<String, TreeMap<Integer, String>> pieces = new LinkedHashMap<>();
        List<String> ids = new ArrayList<>(messageIds);
        for (int from = 0; from < ids.size(); from += IN_CHUNK) {
            List<String> chunk = ids.subList(from, Math.min(from + IN_CHUNK, ids.size()));
            String marks = String.join(",", Collections.nCopies(chunk.size(), "?"));
            jdbc.query(String.format(BODIES, marks), rs -> {
                pieces.computeIfAbsent(rs.getString(1), k -> new TreeMap<>()).put(rs.getInt(2), rs.getString(3));
            }, chunk.toArray());
        }
        Map<String, String> out = new LinkedHashMap<>();
        pieces.forEach((id, bySeq) -> out.put(id, String.join("", bySeq.values())));
        return out;
    }

    private static Long longOrNull(ResultSet rs, int column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    // quvi-data 의 표시 칸은 DBMS 마다 BOOLEAN 이거나 0/1 수다.
    private static boolean truthy(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            return n.intValue() != 0;
        }
        return value != null && ("1".equals(value.toString()) || "true".equalsIgnoreCase(value.toString()));
    }
}
