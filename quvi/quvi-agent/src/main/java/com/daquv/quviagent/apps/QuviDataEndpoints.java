package com.daquv.quviagent.apps;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.apps.ReportConversions.Refused;
import com.daquv.quviagent.store.TextPieces;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.support.QuviDataWallClock;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 보고서의 dataset 을 주인의 Data Endpoint 로 쓰는 유일한 자리 — 한 번만 도는 이관({@link ReportMigration})이 쓴다(PID-A6). quvi-data 가
 * Data Endpoint 를 만들 때 쓰는 행과 글을 그대로 쓴다: 그 dataset 의 Saved SQL 행의 문장·파라미터 선언·실행 소스를 새 endpoint 행으로
 * 옮기고(quvi-data 가 {@code savedSqlId} 로 만들 때와 같다) 질문을 적는다. 실행 소스가 빈 Saved SQL 은
 * 그 Universe 의 DB Source 가 하나뿐일 때만 그것으로 채운다. 보고서가 그 dataset 의 행을 저장해 뒀으면 그 보고서를 가리키는 표시도 적는다.
 * SQL 은 돌리지 않는다.
 *
 * <p>계약: 한 endpoint 는 한 트랜잭션이다. 읽기가 아닌 문장이나 실행 소스를 알 수 없는 dataset 은 쓰지 않고 {@link Refused} 로 거절한다 —
 * 그것은 돌려 보거나 quvi-data 의 판정이 있어야 알 수 있는 것이라 짐작하지 않는다.
 */
@Slf4j
@Component
class QuviDataEndpoints implements ReportConversions.Endpoints {

    private static final String SAVED_SQL = "SQL_BOOKMARK";
    private static final String ENDPOINT_QUESTION = "REPORT_MCP_QUERY";
    // 주인이 마지막으로 남긴 결과의 칸 — quvi-data 가 부를 때마다 이 칸을 읽고 쓴다. 여기에는 결과가 아니라 보고서를 가리키는 표시만 적는다.
    private static final String KEPT_RESULT = "snapshot";
    private static final String KEPT_MARK = "seedFrom";
    private static final int TITLE_BYTES = 255;
    // 문장 밖의 이 낱말은 데이터를 바꾼다 — quvi-data 는 이런 endpoint 를 만든 사람이 승인해야 부르게 한다.
    private static final Pattern WRITES = Pattern.compile("(?i)\\b(insert|update|delete|merge|drop|alter|create|truncate"
            + "|grant|revoke|call|exec|execute|upsert|into)\\b"
            // 바로 괄호가 오는 replace 는 문자열 함수나 열 목록이다. 쓰는 REPLACE 는 그 자리에 표 이름이 온다.
            + "|\\breplace\\b(?!\\s*\\()");
    private static final Pattern LITERAL = Pattern.compile("'(?:[^']|'')*'");
    private static final Pattern COMMENT = Pattern.compile("--[^\\n]*|/\\*.*?\\*/", Pattern.DOTALL);

    private final JdbcTemplate jdbc;
    private final QuviSavedSqlRowRepository rows;
    private final TransactionTemplate tx;

    QuviDataEndpoints(JdbcTemplate jdbc, QuviSavedSqlRowRepository rows, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.rows = rows;
        this.tx = new TransactionTemplate(transactionManager);
    }

    private record Prepared(Number universeId, Number source, String statement, String formatFields, String question) {
    }

    @Override
    public void check(String owner, ReportBundles.Dataset dataset) {
        prepare(owner, dataset);
    }

    // 쓰기 전에 거절할 것을 모두 본다 — 드라이런이 같은 판정을 한다.
    private Prepared prepare(String owner, ReportBundles.Dataset dataset) {
        Long savedSqlId = dataset.savedSqlId();
        if (savedSqlId == null) {
            throw new Refused("it has no Saved SQL, so the DB Source its statement runs on cannot be told without "
                    + "running it");
        }
        List<Map<String, Object>> saved = jdbc.queryForList("SELECT universe_id, universe_source_id,"
                + " format_fields_json FROM quvi_sql_bookmark WHERE bookmark_id = ? AND user_id = ?"
                + " AND (source IS NULL OR source = 'REPORT')",
                savedSqlId, owner);
        if (saved.isEmpty()) {
            throw new Refused("its Saved SQL " + savedSqlId + " is not a Saved SQL of the owner's reports");
        }
        Number universeId = (Number) saved.get(0).get("UNIVERSE_ID");
        Number source = (Number) saved.get(0).get("UNIVERSE_SOURCE_ID");
        if (source == null) {
            source = onlySourceOf(universeId);
        }
        String id = String.valueOf(savedSqlId);
        String statement = text(SAVED_SQL, id, "sqlTemplate");
        if (statement == null || statement.isBlank()) {
            statement = text(SAVED_SQL, id, "originalSql");
        }
        if (statement == null || statement.isBlank()) {
            throw new Refused("its Saved SQL holds no statement");
        }
        if (!readsOnly(statement)) {
            throw new Refused("its statement may change data, and a dataset only reads — it is not made a Data Endpoint");
        }
        String formatFields = text(SAVED_SQL, id, "formatFields");
        if (formatFields == null) {
            // 긴 글 표에 선언 칸이 생기기 전 행은 옛 컬럼에만 선언이 있다 — quvi-data 도 칸이 없을 때만 이 컬럼을 읽는다.
            formatFields = (String) saved.get(0).get("FORMAT_FIELDS_JSON");
        }
        return new Prepared(universeId, source, statement, declaredOnly(formatFields),
                dataset.question() == null ? "" : dataset.question());
    }

    // 하나뿐이면 짐작이 아니라 유도다. 여럿 중에 고르면 틀린 소스가 행에 남아 빈 결과나 다른 결과로만 드러난다.
    private Number onlySourceOf(Number universeId) {
        // 이 표에는 걷힌 파일 소스의 행(FILE)이 남아 있을 수 있다 — quvi-data 의 유도처럼 DB 만 센다.
        List<Long> sources = jdbc.queryForList("SELECT universe_source_id FROM quvi_universe_source"
                + " WHERE universe_id = ? AND source_kind = 'DB'", Long.class, universeId);
        if (sources.size() != 1) {
            throw new Refused("its Saved SQL names no DB Source and its Universe has " + sources.size()
                    + ", so nothing tells which one it runs on without running it");
        }
        return sources.get(0);
    }

    @Override
    public String create(String owner, ReportBundles.Dataset dataset) {
        Prepared one = prepare(owner, dataset);
        String endpointId = "endpoint-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        tx.executeWithoutResult(status -> {
            QuviSavedSqlRow row = rows.saveAndFlush(new QuviSavedSqlRow(owner, one.universeId().longValue(),
                    one.source().longValue(), LocalDateTime.now(ZoneOffset.UTC), truncate(one.question(), TITLE_BYTES),
                    endpointId));
            String rowId = String.valueOf(row.getBookmarkId());
            write(SAVED_SQL, rowId, "sqlTemplate", one.statement());
            write(SAVED_SQL, rowId, "formatFields", one.formatFields());
            write(ENDPOINT_QUESTION, endpointId, "question", one.question());
        });
        return endpointId;
    }

    // 남긴 결과 칸에 보고서를 가리키는 표시만 적는다 — quvi-data 가 소유자의 첫 읽기에서 그 보고서의 저장된 행을 자기 Masking 과 읽는 길로
    // 읽어 결과로 바꾼다. 여기서 행을 옮기지 않는 까닭: 결과는 그 정의의 지문과 가려진 모양으로 남아야 읽히는데 둘 다 quvi-data 의 것이다.
    @Override
    public boolean carryStoredRows(String endpointId, long reportId, int datasetIndex, ReportConversions.StoredRows rows) {
        ObjectNode mark = JsonMappers.DEFAULT.createObjectNode();
        ObjectNode from = mark.putObject(KEPT_MARK);
        from.put("reportId", reportId);
        from.put("dataset", datasetIndex);
        if (rows.columns() != null) {
            ArrayNode names = from.putArray("columns");
            rows.columns().forEach(names::add);
        }
        try {
            tx.executeWithoutResult(status -> write(ENDPOINT_QUESTION, endpointId, KEPT_RESULT, mark.toString()));
            return true;
        } catch (RuntimeException e) {
            log.warn("Data Endpoint {}: the mark of its report's stored rows could not be written: {}", endpointId,
                    e.toString());
            return false;
        }
    }

    @Override
    public void share(String endpointId, String visibility, List<String> users) {
        List<Long> found = jdbc.queryForList("SELECT bookmark_id FROM quvi_sql_bookmark WHERE endpoint_id = ?",
                Long.class, endpointId);
        if (found.isEmpty()) {
            throw new Refused("it is not there");
        }
        Timestamp now = new QuviDataWallClock().convertToDatabaseColumn(LocalDateTime.now(ZoneOffset.UTC));
        tx.executeWithoutResult(status -> {
            jdbc.update("UPDATE quvi_sql_bookmark SET endpoint_visibility = ?, endpoint_shared_at = ? WHERE endpoint_id = ?",
                    visibility, now, endpointId);
            jdbc.update("DELETE FROM quvi_data_endpoint_share_target WHERE bookmark_id = ?", found.get(0));
            if ("USERS".equals(visibility)) {
                for (String user : users) {
                    jdbc.update("INSERT INTO quvi_data_endpoint_share_target (bookmark_id, user_id, shared_at)"
                            + " VALUES (?, ?, ?)", found.get(0), user, now);
                }
            }
        });
    }

    @Override
    public List<String> delete(Collection<String> endpointIds) {
        List<String> left = new ArrayList<>();
        for (String endpointId : endpointIds) {
            try {
                tx.executeWithoutResult(status -> {
                    for (Long id : jdbc.queryForList("SELECT bookmark_id FROM quvi_sql_bookmark WHERE endpoint_id = ?",
                            Long.class, endpointId)) {
                        jdbc.update("DELETE FROM quvi_text_store WHERE entity_type = ? AND entity_id = ?", SAVED_SQL,
                                String.valueOf(id));
                        jdbc.update("DELETE FROM quvi_data_endpoint_share_target WHERE bookmark_id = ?", id);
                        jdbc.update("DELETE FROM quvi_sql_bookmark WHERE bookmark_id = ?", id);
                    }
                    jdbc.update("DELETE FROM quvi_text_store WHERE entity_type = ? AND entity_id = ?", ENDPOINT_QUESTION,
                            endpointId);
                });
            } catch (RuntimeException e) {
                log.warn("Data Endpoint {} it made could not be deleted: {}", endpointId, e.toString());
                left.add(endpointId);
            }
        }
        return left;
    }

    /** 읽기만 하는 문장인가 — SELECT 나 WITH 로 시작하고, 문장 밖에 데이터를 바꾸는 낱말이 없다. 아니면 읽는다고 짐작하지 않는다. */
    static boolean readsOnly(String sql) {
        String bare = LITERAL.matcher(COMMENT.matcher(sql).replaceAll(" ")).replaceAll("''").strip();
        while (bare.startsWith("(")) {
            bare = bare.substring(1).stripLeading();
        }
        String lower = bare.toLowerCase();
        if (!(lower.startsWith("select") || lower.startsWith("with"))) {
            return false;
        }
        String body = bare.endsWith(";") ? bare.substring(0, bare.length() - 1) : bare;
        return !body.contains(";") && !WRITES.matcher(body).find();
    }

    // 서버가 매번 계산하는 날짜식 자리는 선언이 아니다 — Data Endpoint 의 선언에는 들지 않는다(quvi-data 가 endpoint 로 옮길 때와 같다).
    static String declaredOnly(String formatFields) {
        if (formatFields == null || formatFields.isBlank()) {
            return "[]";
        }
        try {
            JsonNode stored = JsonMappers.DEFAULT.readTree(formatFields);
            if (stored.isObject() && stored.path("fields").isArray()) {
                stored = stored.get("fields");
            }
            if (!stored.isArray()) {
                return formatFields;
            }
            ArrayNode kept = JsonMappers.DEFAULT.createArrayNode();
            stored.forEach(field -> {
                if (!"SERVER_RELATIVE".equals(field.path("type").asText())) {
                    kept.add(field);
                }
            });
            return kept.toString();
        } catch (JsonProcessingException e) {
            return formatFields;
        }
    }

    private static String truncate(String text, int maxBytes) {
        if (text.getBytes(StandardCharsets.UTF_8).length <= maxBytes) {
            return text;
        }
        StringBuilder out = new StringBuilder();
        int bytes = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int width = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + width > maxBytes) {
                break;
            }
            out.appendCodePoint(cp);
            bytes += width;
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    private String text(String entityType, String entityId, String field) {
        List<String> pieces = jdbc.queryForList("SELECT content FROM quvi_text_store WHERE entity_type = ? AND"
                + " entity_id = ? AND field_name = ? ORDER BY seq", String.class, entityType, entityId, field);
        if (pieces.isEmpty()) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        pieces.forEach(piece -> out.append(piece == null ? "" : piece));
        return out.toString();
    }

    // quvi-data 의 긴 글 표와 같은 모양 — UTF-8 4000 바이트 이하의 조각이 seq 0 부터, 그 칸의 옛 조각은 모두 지우고 새로 넣는다.
    private void write(String entityType, String entityId, String field, String text) {
        jdbc.update("DELETE FROM quvi_text_store WHERE entity_type = ? AND entity_id = ? AND field_name = ?", entityType,
                entityId, field);
        List<String> pieces = TextPieces.split(text);
        for (int seq = 0; seq < pieces.size(); seq++) {
            jdbc.update("INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content) VALUES (?, ?, ?, ?, ?)",
                    entityType, entityId, field, seq, pieces.get(seq));
        }
    }
}
