package com.daquv.quviagent.apps;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * quvi-data 의 보고서 표를 읽어 {@code ReadMyReport} 가 주던 것과 같은 모양의 정의를 만드는 유일한 자리 — 한 번만 도는 이관
 * ({@link ReportMigration})이 쓴다(PID-A6). 읽기만 한다.
 *
 * <p>트랩: 여기 말고 quvi-data 의 보고서 표를 읽는 코드를 두지 않는다 — {@code QuringTableBoundaryTest} 가 이 파일과
 * {@link QuviDataEndpoints} 둘만 허락한다. 모양은 quvi-data 가 내보낼 때의 것이다: Saved SQL 은 {@code $BOOKMARK_n} 자리 이름으로
 * 바뀌고 dataset 의 숫자 id 도 그 이름이 되며, 시각은 quvi-data 의 벽시계 글 그대로다.
 */
@Component
public class QuviReports implements ReportConversions.Definitions {

    /** 이관할 보고서 하나 — 어느 Universe 의 것인지도 정의에 실린다. */
    public record Row(long reportId, String owner) {
    }

    private static final String PLACEHOLDER = "$BOOKMARK_";
    private static final String REPORT = "CUSTOM_REPORT";
    private static final String REPORT_DATA = "CUSTOM_REPORT_DATA";
    private static final String REPORT_VERSION = "CUSTOM_REPORT_VERSION";
    private static final String REPORT_FOLDER = "REPORT_FOLDER";
    private static final String SAVED_SQL = "SQL_BOOKMARK";
    private static final List<String> REPORT_TEXTS = List.of("userQuestion", "sqlQuery", "columnMetadata",
            "formatFieldsJson", "templateSource", "datasetsJson");

    private final JdbcTemplate jdbc;
    private final int minPollSeconds;

    QuviReports(JdbcTemplate jdbc,
                @Value("${quvi.report.auto-refresh.min-poll-interval-sec:60}") int minPollSeconds) {
        this.jdbc = jdbc;
        this.minPollSeconds = Math.max(1, minPollSeconds);
    }

    /** 모든 보고서 — 주인 순, 같은 주인 안에서는 id 순. */
    public List<Row> all() {
        return jdbc.query("SELECT report_id, user_id FROM quvi_custom_report ORDER BY user_id, report_id",
                (rs, i) -> new Row(rs.getLong(1), rs.getString(2)));
    }

    /** @return 보고서의 정의 — 보고서가 없으면 null */
    public JsonNode definition(long reportId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT user_id, universe_id, title, bookmark_id, visibility"
                + " FROM quvi_custom_report WHERE report_id = ?", reportId);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> row = rows.get(0);
        String owner = (String) row.get("USER_ID");
        long universeId = ((Number) row.get("UNIVERSE_ID")).longValue();
        Long flatBookmark = row.get("BOOKMARK_ID") == null ? null : ((Number) row.get("BOOKMARK_ID")).longValue();
        Map<String, String> texts = fieldsOf(REPORT, String.valueOf(reportId));

        JsonNode datasets = parse(texts.get("datasetsJson"));
        Set<Long> ids = new LinkedHashSet<>();
        if (flatBookmark != null) {
            ids.add(flatBookmark);
        }
        if (datasets != null && datasets.isArray()) {
            datasets.forEach(ds -> {
                if (ds.path("bookmarkId").canConvertToLong() && ds.path("bookmarkId").isNumber()) {
                    ids.add(ds.path("bookmarkId").asLong());
                }
            });
        }
        Map<Long, String> placeholders = new LinkedHashMap<>();
        ArrayNode bookmarks = JsonMappers.DEFAULT.createArrayNode();
        ObjectNode savedSqlIds = JsonMappers.DEFAULT.createObjectNode();
        for (long id : ids) {
            ObjectNode bookmark = bookmark(id, owner);
            if (bookmark == null) {
                continue;
            }
            String placeholder = PLACEHOLDER + placeholders.size();
            placeholders.put(id, placeholder);
            bookmark.put("placeholder", placeholder);
            bookmarks.add(bookmark);
            savedSqlIds.put(placeholder, id);
        }

        ObjectNode data = JsonMappers.DEFAULT.createObjectNode();
        ObjectNode bundle = data.putObject("bundle");
        ObjectNode report = bundle.putObject("report");
        report.put("title", (String) row.get("TITLE"));
        report.put("userQuestion", texts.get("userQuestion"));
        report.put("bookmarkPlaceholder", flatBookmark == null ? null : placeholders.get(flatBookmark));
        ObjectNode textFields = report.putObject("textFields");
        for (String field : List.of("sqlQuery", "columnMetadata", "formatFieldsJson", "templateSource")) {
            textFields.put(field, texts.get(field));
        }
        textFields.put("datasetsJson", rewritten(datasets, placeholders, texts.get("datasetsJson")));
        bundle.set("bookmarks", bookmarks);
        data.set("savedSqlIds", savedSqlIds);

        String visibility = (String) row.get("VISIBILITY");
        String scope = "UNIVERSE".equals(visibility) || "USERS".equals(visibility) ? visibility : null;
        data.put("shareScope", scope);
        ArrayNode users = data.putArray("shareUserIds");
        if ("USERS".equals(scope)) {
            jdbc.queryForList("SELECT user_id FROM quvi_report_share_target WHERE report_id = ?"
                    + " ORDER BY sort_order, user_id", String.class, reportId).forEach(users::add);
        }
        data.set("folder", folderOf(owner, reportId));
        data.put("dashboard", !jdbc.queryForList("SELECT report_id FROM quvi_dashboard_config WHERE user_id = ?"
                + " AND universe_id = ? AND report_id = ?", Long.class, owner, universeId, reportId).isEmpty());
        data.set("autoRefresh", autoRefresh(reportId));
        data.set("versions", versions(reportId));
        data.put("universeId", universeId);
        return data;
    }

    /** @return 그 판의 정의({@code ReadMyReport} 의 {@code version} 칸) — 판이 없거나 읽을 수 없으면 null */
    @Override
    public JsonNode version(long reportId, long versionId) {
        JsonNode entry = null;
        for (JsonNode candidate : log(reportId)) {
            if (candidate.path("id").asLong(-1) == versionId) {
                entry = candidate;
            }
        }
        if (entry == null) {
            return null;
        }
        String id = String.valueOf(reportId);
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        JsonNode bodies = entry.path("bodies");
        for (String field : List.of("templateSource", "datasetsJson", "userQuestion", "sqlQuery", "columnMetadata")) {
            String hash = bodies.path(field).asText(null);
            out.put(field, hash == null ? null : text(REPORT_VERSION, id + ":" + hash, "body"));
        }
        JsonNode files = entry.path("files");
        if (files.isObject()) {
            Map<String, String> page = new LinkedHashMap<>();
            files.fields().forEachRemaining(e -> page.put(e.getKey(), text(REPORT_VERSION, id + ":" + e.getValue().asText(), "body")));
            try {
                out.put("templateSource", JsonMappers.DEFAULT.writeValueAsString(page));
            } catch (JsonProcessingException e) {
                return null;
            }
        }
        if (entry.path("bookmarkId").isNumber()) {
            out.put("bookmarkId", entry.path("bookmarkId").asLong());
        } else {
            out.putNull("bookmarkId");
        }
        return out;
    }

    /** 소유자의 canonical 스냅샷에 그 dataset 의 행이 있나 — 있다는 사실과 열 이름만 읽고 행은 읽지 않는다. 보는 사람 칸은 보지 않는다. */
    @Override
    public ReportConversions.StoredRows storedRows(long reportId, int datasetIndex) {
        String id = String.valueOf(reportId);
        JsonNode meta = parse(text(REPORT_DATA, id, "ds:" + datasetIndex + ":meta"));
        long count = meta != null && meta.path("rowCount").isNumber() ? meta.path("rowCount").asLong() : 0;
        List<String> columns = null;
        JsonNode cols = parse(text(REPORT_DATA, id, "ds:" + datasetIndex + ":cols"));
        if (cols != null && cols.isArray() && !cols.isEmpty()) {
            columns = new ArrayList<>();
            for (JsonNode column : cols) {
                columns.add(column.path("name").asText());
            }
        }
        return new ReportConversions.StoredRows(count, columns);
    }

    private ObjectNode bookmark(long id, String owner) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT parameter_origin, format_fields_json"
                + " FROM quvi_sql_bookmark WHERE bookmark_id = ? AND user_id = ?", id, owner);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, String> texts = fieldsOf(SAVED_SQL, String.valueOf(id));
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        out.put("originalQuestion", texts.get("originalQuestion"));
        String formatFields = texts.get("formatFields");
        out.put("formatFieldsJson", formatFields != null ? formatFields : (String) rows.get(0).get("FORMAT_FIELDS_JSON"));
        out.put("sqlTemplate", texts.get("sqlTemplate"));
        out.put("originalSql", texts.get("originalSql"));
        out.put("parameterOrigin", (String) rows.get(0).get("PARAMETER_ORIGIN"));
        return out;
    }

    // 숫자 id 가 가리키던 Saved SQL 은 자리 이름으로, 읽어 오지 못한 것은 null — 내보낼 때와 같다. 행에서 온 큰 값(rawData)은 싣지 않는다.
    private static String rewritten(JsonNode datasets, Map<Long, String> placeholders, String raw) {
        if (datasets == null || !datasets.isArray()) {
            return raw;
        }
        ArrayNode out = JsonMappers.DEFAULT.createArrayNode();
        for (JsonNode ds : datasets) {
            if (!ds.isObject()) {
                out.add(ds);
                continue;
            }
            ObjectNode copy = ((ObjectNode) ds).deepCopy();
            copy.remove("rawData");
            if (copy.path("bookmarkId").isNumber()) {
                String placeholder = placeholders.get(copy.path("bookmarkId").asLong());
                if (placeholder == null) {
                    copy.putNull("bookmarkId");
                } else {
                    copy.put("bookmarkId", placeholder);
                }
            }
            out.add(copy);
        }
        return out.toString();
    }

    // 폴더는 주인의 것 — 그 사람의 폴더 안에 있으면 {id, name}, 없으면 null.
    private JsonNode folderOf(String owner, long reportId) {
        JsonNode view = parse(text(REPORT_FOLDER, owner, "body"));
        if (view == null) {
            return JsonMappers.DEFAULT.nullNode();
        }
        String folderId = view.path("assign").path(String.valueOf(reportId)).asText(null);
        if (folderId == null) {
            return JsonMappers.DEFAULT.nullNode();
        }
        for (JsonNode folder : view.path("folders")) {
            if (folderId.equals(folder.path("id").asText())) {
                ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
                out.put("id", folder.path("id").asText());
                out.put("name", folder.path("name").asText());
                return out;
            }
        }
        return JsonMappers.DEFAULT.nullNode();
    }

    private record Refresh(boolean enabled, Integer intervalSec, String cron, String probes, String suspended) {
    }

    // 꺼졌거나 스스로 멈춘 갱신은 없는 것이다. cron 이 있으면 주기는 쓰이지 않는다.
    private JsonNode autoRefresh(long reportId) {
        List<Refresh> rows = jdbc.query("SELECT enabled, interval_sec, cron, probes, suspended_reason"
                + " FROM quvi_report_auto_refresh WHERE report_id = ?", (rs, i) -> new Refresh(rs.getBoolean(1),
                rs.getObject(2) == null ? null : rs.getInt(2), rs.getString(3), rs.getString(4), rs.getString(5)),
                reportId);
        if (rows.isEmpty()) {
            return JsonMappers.DEFAULT.nullNode();
        }
        Refresh row = rows.get(0);
        if (!row.enabled() || (row.suspended() != null && !row.suspended().isBlank())) {
            return JsonMappers.DEFAULT.nullNode();
        }
        String cron = row.cron() == null || row.cron().isBlank() ? null : row.cron().strip();
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        out.put("cron", cron);
        if (cron == null) {
            out.put("intervalSec", row.intervalSec() == null ? minPollSeconds : Math.max(minPollSeconds, row.intervalSec()));
        } else {
            out.putNull("intervalSec");
        }
        ArrayNode watched = out.putArray("watched");
        JsonNode probes = parse(row.probes());
        if (probes != null && probes.isArray()) {
            probes.forEach(probe -> {
                String table = probe.path("table").asText("");
                if (!table.isBlank()) {
                    watched.add(table);
                }
            });
        }
        return out;
    }

    // 판의 머리 — 새것부터. 읽을 수 없는 기록은 판이 없는 것이다.
    private ArrayNode versions(long reportId) {
        List<JsonNode> entries = new ArrayList<>();
        log(reportId).forEach(entries::add);
        entries.sort(Comparator.comparingLong((JsonNode e) -> e.path("id").asLong()).reversed());
        ArrayNode out = JsonMappers.DEFAULT.createArrayNode();
        for (JsonNode entry : entries) {
            ObjectNode head = out.addObject();
            head.put("id", entry.path("id").asLong());
            head.put("at", atOf(entry.path("at")));
            head.put("trigger", entry.path("trigger").asText(null));
            if (entry.path("byOwner").isBoolean()) {
                head.put("byOwner", entry.path("byOwner").asBoolean());
            } else {
                head.putNull("byOwner");
            }
            head.put("title", entry.path("title").asText(null));
        }
        return out;
    }

    private JsonNode log(long reportId) {
        JsonNode log = parse(text(REPORT_VERSION, String.valueOf(reportId), "log"));
        return log != null && log.isArray() ? log : JsonMappers.DEFAULT.createArrayNode();
    }

    // 시각은 글(2026-12-19T10:00:00)이거나 [년, 월, 일, 시, 분, 초] 배열로 적혀 있을 수 있다.
    private static String atOf(JsonNode at) {
        if (at.isArray() && at.size() >= 5) {
            return String.format("%04d-%02d-%02dT%02d:%02d:%02d", at.get(0).asInt(), at.get(1).asInt(), at.get(2).asInt(),
                    at.get(3).asInt(), at.get(4).asInt(), at.size() > 5 ? at.get(5).asInt() : 0);
        }
        return at.asText(null);
    }

    private Map<String, String> fieldsOf(String entityType, String entityId) {
        Map<String, StringBuilder> joined = new LinkedHashMap<>();
        jdbc.query("SELECT field_name, content FROM quvi_text_store WHERE entity_type = ? AND entity_id = ?"
                + " ORDER BY field_name, seq", rs -> {
                    joined.computeIfAbsent(rs.getString(1), k -> new StringBuilder())
                            .append(rs.getString(2) == null ? "" : rs.getString(2));
                }, entityType, entityId);
        Map<String, String> out = new LinkedHashMap<>();
        joined.forEach((field, text) -> out.put(field, text.toString()));
        return out;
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

    private static JsonNode parse(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return JsonMappers.DEFAULT.readTree(text);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
