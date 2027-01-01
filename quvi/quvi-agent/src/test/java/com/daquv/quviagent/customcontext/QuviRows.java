package com.daquv.quviagent.customcontext;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 시험이 quvi-data 가 쓴 그대로의 사람 소유 줄을 둔다 — quvi-data 의 custom context 표의 칸 그대로, 본문은 quvi-data 의 긴 글 표에 quvi-data 의 자르기
 * (UTF-8 4000바이트, 코드포인트 경계)로. quring 의 코드를 거치지 않는다. id 는 quring 이 sequence 로 받는 번호와 겹치지 않게 큰
 * 값을 준다.
 */
public final class QuviRows {

    private QuviRows() {
    }

    public static void memory(JdbcTemplate jdbc, long id, String owner, String title, String agentTypes, String nodes,
                       boolean on, String body) {
        row(jdbc, id, owner, "MEMORY", title, null, agentTypes, nodes, on, body);
    }

    public static void skill(JdbcTemplate jdbc, long id, String owner, String title, String when, String agentTypes,
                      String nodes, boolean on, String body) {
        row(jdbc, id, owner, "SKILL", title, when, agentTypes, nodes, on, body);
    }

    public static void row(JdbcTemplate jdbc, long id, String owner, String kind, String title, String description,
                    String agentTypes, String nodes, boolean on, String body) {
        jdbc.update("INSERT INTO quvi_agent_custom_context (id, version_id, owner_type, owner_key, kind, title,"
                + " description, priority, status, created_by, created_at, updated_at, agent_types, nodes)"
                + " VALUES (?, NULL, 'USER', ?, ?, ?, ?, 0, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, ?)",
                id, owner, kind, title, description, on ? "ACTIVE" : "DEACTIVE", owner, agentTypes, nodes);
        text(jdbc, "AGENT_CUSTOM_CONTEXT", String.valueOf(id), "body", body);
    }

    /** quvi-data 가 칸으로 옮기기 전의 줄 — 실릴 자리가 긴 글 칸({@code pipelineTypes}·{@code nodes})에만 있다. */
    public static void unmovedPlacement(JdbcTemplate jdbc, long id, String agentTypes, String nodes) {
        jdbc.update("UPDATE quvi_agent_custom_context SET agent_types = NULL, nodes = NULL WHERE id = ?", id);
        text(jdbc, "AGENT_CUSTOM_CONTEXT", String.valueOf(id), "pipelineTypes", agentTypes);
        text(jdbc, "AGENT_CUSTOM_CONTEXT", String.valueOf(id), "nodes", nodes);
    }

    public static void text(JdbcTemplate jdbc, String type, String entityId, String field, String text) {
        jdbc.update("DELETE FROM quvi_text_store WHERE entity_type = ? AND entity_id = ? AND field_name = ?", type,
                entityId, field);
        List<String> pieces = pieces(text);
        for (int seq = 0; seq < pieces.size(); seq++) {
            jdbc.update("INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)"
                    + " VALUES (?, ?, ?, ?, ?)", type, entityId, field, seq, pieces.get(seq));
        }
    }

    /** quvi-data 가 읽는 그대로 — 조각을 seq 순으로 잇는다. 없으면 null. */
    public static String read(JdbcTemplate jdbc, String type, String entityId, String field) {
        List<String> pieces = jdbc.queryForList("SELECT content FROM quvi_text_store WHERE entity_type = ?"
                + " AND entity_id = ? AND field_name = ? ORDER BY seq", String.class, type, entityId, field);
        return pieces.isEmpty() ? null : String.join("", pieces);
    }

    public static String body(JdbcTemplate jdbc, long id) {
        return read(jdbc, "AGENT_CUSTOM_CONTEXT", String.valueOf(id), "body");
    }

    public static int pieceCount(JdbcTemplate jdbc, long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quvi_text_store WHERE entity_type = 'AGENT_CUSTOM_CONTEXT'"
                + " AND entity_id = ? AND field_name = 'body'", Integer.class, String.valueOf(id));
    }

    public static String status(JdbcTemplate jdbc, long id) {
        return jdbc.queryForObject("SELECT status FROM quvi_agent_custom_context WHERE id = ?", String.class, id);
    }

    // quvi-data 의 자르기 — 앞에서부터 4000바이트를 넘지 않게, 코드포인트 경계에서만.
    private static List<String> pieces(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        int off = 0;
        while (off < text.length()) {
            int end = off;
            int bytes = 0;
            while (end < text.length()) {
                int cp = text.codePointAt(end);
                int width = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
                if (bytes + width > 4000) {
                    break;
                }
                bytes += width;
                end += Character.charCount(cp);
            }
            out.add(text.substring(off, end));
            off = end;
        }
        return out;
    }
}
