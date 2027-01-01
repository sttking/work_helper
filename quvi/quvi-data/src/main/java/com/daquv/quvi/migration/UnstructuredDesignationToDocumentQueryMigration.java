package com.daquv.quvi.migration;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.DialectSyntax;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.databind.JsonNode;

import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.SetupException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import lombok.extern.slf4j.Slf4j;

/**
 * 비정형 지정을 Document Query 로 옮긴다 — 지정 하나가 그 컬럼을 행 키로 읽던 문장 하나가 된다.
 *
 * <p><b>기존 원천은 제자리에서 좌표만 옮긴다.</b> id·이름·checksum·clip 연결이 그대로여야 그 위의 note 가
 * 근거를 잃지 않는다. 옮긴 문장은 옛 열거와 <b>같은 문서 집합</b>을 내야 한다 — 그래서 옛 열거의
 * {@code IS NOT NULL} 을 문장에 남긴다.
 *
 * <p>읽기 실패로 은퇴했던 원천({@code UNREADABLE})은 되살린다 — 읽기 실패는 더 이상 은퇴 사유가 아니다.
 *
 * <p>main 에 지정이 없는 컬럼의 원천(Branch 에만 있었거나 이미 거둔 것)은 은퇴한 채로 두고, 가리킬 문장이
 * 없다는 사실을 좌표에 남긴다.
 *
 * <p>계약 — 재실행해도 결과가 같다. 이미 옮긴 원천은 건너뛰고, 같은 이름의 문장이 있으면 그것을 쓴다.
 *
 * <p>⚠️ semantic column 종류 enum 이나 Semantic Layer 엔티티에 기대지 말 것 — 이 클래스는 그 값들이 사라진 뒤에도
 * fresh 설치에서 돈다.
 */
@Slf4j
public class UnstructuredDesignationToDocumentQueryMigration implements CustomTaskChange {

    private static final String OLD_SOURCE_TYPE = "DB_COLUMN";
    private static final String NEW_SOURCE_TYPE = "DOCUMENT_QUERY";
    private static final String TEXT_ENTITY_TYPE = "DOCUMENT_QUERY";
    private static final int TEXT_CHUNK_BYTES = 4000;
    // 행 키·갱신 시각 컬럼은 운영자가 손으로 적은 값이다. quoteIdentifier 는 안의 인용부호를 escape 하지 않고
    // Sybase ASE 는 아예 감싸지 않으므로, 인용부호·공백·;·괄호·. 가 든 값은 식별자를 벗어나 고객 DB 에서 돈다.
    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("^[\\p{L}\\p{N}_$#@-]+$");

    private int queries;
    private int rebound;
    private int revived;
    private int orphaned;

    private record Designation(Long universeId, Long universeSourceId, String schema, String table,
                               String column, String rowKeyColumns, String updatedAtColumn,
                               String operatorUserId, String modelDescription) {

        String key() {
            return universeId + "/" + universeSourceId + "/" + table.toLowerCase(Locale.ROOT) + "/" + column.toLowerCase(Locale.ROOT);
        }
    }

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            Map<String, Long> queryIdByColumn = new HashMap<>();
            for (Designation designation : mainDesignations(conn)) {
                Long queryId = documentQueryFor(conn, designation);
                if (queryId != null) {
                    queryIdByColumn.put(designation.key(), queryId);
                }
            }
            rebindOrigins(conn, queryIdByColumn);
            try (PreparedStatement ps = conn.prepareStatement(
                    // element_type 은 이 changeset(v2.12.5) 시점의 컬럼명이다 — v2.13.0 이 visibility 로
                    // 바꾸지만 fresh DB 는 이 순서대로 지나가므로 여기서는 옛 이름이어야 한다.
                    "UPDATE quvi_semantic_element SET element_type = 'EXCLUDED' WHERE element_type = 'UNSTRUCTURED'")) {
                ps.executeUpdate();
            }
            log.info("[UnstructuredDesignationToDocumentQuery] 완료 - 문장={}, 좌표 이관={}, 은퇴 해제={}, 가리킬 문장 없음={}",
                    queries, rebound, revived, orphaned);
        } catch (Exception e) {
            throw new CustomChangeException("Failed to move unstructured designations to document queries", e);
        }
    }

    /** 활성 main 의 비정형 semantic column 중 그 표에 행 키가 있는 것. */
    private List<Designation> mainDesignations(JdbcConnection conn) throws Exception {
        String sql = "SELECT v.universe_id, m.universe_source_id, m.schema_name, m.table_name, m.description,"
                + " m.unstructured_row_key_columns, m.unstructured_updated_at_column,"
                + " e.column_name, e.unstructured_operator_user_id"
                + " FROM quvi_semantic_element e"
                + " JOIN quvi_semantic_model m ON m.model_id = e.model_id AND m.version_id = e.version_id"
                + " JOIN quvi_layer_version v ON v.version_id = e.version_id"
                + " WHERE e.element_type = 'UNSTRUCTURED' AND v.branch_name = 'main' AND v.status = 'ACTIVE'";
        List<Designation> designations = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String column = rs.getString("column_name");
                String table = rs.getString("table_name");
                String rowKey = rs.getString("unstructured_row_key_columns");
                if (blank(column) || blank(table) || blank(rowKey)) {
                    // 아래 UPDATE 가 이 지정도 EXCLUDED 로 바꾸므로, 사라진 이유를 여기서 남긴다.
                    log.warn("[UnstructuredDesignationToDocumentQuery] 행 키 없는 지정은 옮기지 않는다 - {}.{}",
                            table, column);
                    continue;
                }
                designations.add(new Designation(rs.getLong("universe_id"), rs.getLong("universe_source_id"),
                        rs.getString("schema_name"), table, column, rowKey,
                        rs.getString("unstructured_updated_at_column"),
                        rs.getString("unstructured_operator_user_id"), rs.getString("description")));
            }
        }
        return designations;
    }

    private Long documentQueryFor(JdbcConnection conn, Designation d) throws Exception {
        String name = truncate(d.table() + "." + d.column(), 200);
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id FROM quvi_document_query WHERE universe_id = ? AND name = ?")) {
            ps.setLong(1, d.universeId());
            ps.setString(2, name);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getLong(1);
                }
            }
        }
        DbSource dialect = connectionOf(conn, d.universeSourceId());
        if (dialect == null) {
            log.warn("[UnstructuredDesignationToDocumentQuery] 소스 연결을 못 풀어 옮기지 않는다 - {}.{}",
                    d.table(), d.column());
            return null;
        }
        List<String> keys = new ArrayList<>();
        for (String part : d.rowKeyColumns().split(",")) {
            if (!part.isBlank()) {
                keys.add(part.trim());
            }
        }
        boolean hasUpdatedAt = !blank(d.updatedAtColumn());
        List<String> written = new ArrayList<>(keys);
        if (hasUpdatedAt) {
            written.add(d.updatedAtColumn().trim());
        }
        for (String identifier : written) {
            if (!SAFE_IDENTIFIER.matcher(identifier).matches()) {
                log.warn("[UnstructuredDesignationToDocumentQuery] 쓸 수 없는 컬럼 이름이라 옮기지 않는다 - {}.{}: {}",
                        d.table(), d.column(), identifier);
                return null;
            }
        }
        StringBuilder select = new StringBuilder("SELECT ");
        List<String> aliases = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) {
            String alias = keys.size() == 1 ? "doc_key" : "doc_key_" + (i + 1);
            aliases.add(alias);
            select.append(DialectSyntax.quoteIdentifier(dialect, keys.get(i))).append(" AS ").append(alias).append(", ");
        }
        String prose = DialectSyntax.quoteIdentifier(dialect, d.column());
        select.append(prose).append(" AS body");
        if (hasUpdatedAt) {
            select.append(", ").append(DialectSyntax.quoteIdentifier(dialect, d.updatedAtColumn().trim()))
                    .append(" AS updated_at");
        }
        select.append(" FROM ").append(DialectSyntax.qualify(dialect, d.schema(), d.table()))
                .append(" WHERE ").append(prose).append(" IS NOT NULL");

        long id = nextId(conn);
        Timestamp now = new Timestamp(System.currentTimeMillis());
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO quvi_document_query (id, universe_id, universe_source_id, name, description,"
                        + " operator_user_id, key_columns, has_updated_at, has_doc_seq, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)")) {
            ps.setLong(1, id);
            ps.setLong(2, d.universeId());
            ps.setLong(3, d.universeSourceId());
            ps.setString(4, name);
            ps.setString(5, truncate(blank(d.modelDescription())
                    ? d.table() + " 의 " + d.column() + " 산문 — 비정형 지정에서 옮김"
                    : d.modelDescription(), 4000));
            ps.setString(6, blank(d.operatorUserId()) ? null : d.operatorUserId().trim());
            ps.setString(7, String.join(",", aliases));
            ps.setInt(8, hasUpdatedAt ? 1 : 0);
            ps.setTimestamp(9, now);
            ps.setTimestamp(10, now);
            ps.executeUpdate();
        }
        writeText(conn, String.valueOf(id), select.toString());
        queries++;
        return id;
    }

    /** 옛 행 좌표 {@code {universeId, universeSourceId, tableName, columnName, rowKey:[{column,value}]}} → 문서 좌표. */
    private void rebindOrigins(JdbcConnection conn, Map<String, Long> queryIdByColumn) throws Exception {
        List<Object[]> origins = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT origin_id, source_ref, retired_at, retired_reason FROM quvi_origin WHERE source_type = ?")) {
            ps.setString(1, OLD_SOURCE_TYPE);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    origins.add(new Object[]{rs.getLong(1), rs.getString(2), rs.getObject(3) != null, rs.getString(4)});
                }
            }
        }
        for (Object[] row : origins) {
            long originId = (Long) row[0];
            String ref = (String) row[1];
            boolean retired = (Boolean) row[2];
            String reason = (String) row[3];

            JsonNode old = blank(ref) ? null : JsonMappers.DEFAULT.readTree(ref);
            Long universeId = old != null && old.hasNonNull("universeId") ? old.get("universeId").asLong() : null;
            List<Object> values = new ArrayList<>();
            String columnKey = null;
            if (old != null && old.hasNonNull("tableName") && old.hasNonNull("columnName")
                    && old.hasNonNull("universeSourceId")) {
                columnKey = universeId + "/" + old.get("universeSourceId").asLong() + "/"
                        + old.get("tableName").asText().toLowerCase(Locale.ROOT) + "/" + old.get("columnName").asText().toLowerCase(Locale.ROOT);
                if (old.has("rowKey") && old.get("rowKey").isArray()) {
                    for (JsonNode part : old.get("rowKey")) {
                        JsonNode value = part.get("value");
                        if (value == null || value.isNull()) {
                            continue;
                        }
                        values.add(value.isNumber() ? value.decimalValue() : value.asText());
                    }
                }
            }
            Long queryId = columnKey == null ? null : queryIdByColumn.get(columnKey);

            Map<String, Object> next = new HashMap<>();
            next.put("universeId", universeId);
            next.put("documentQueryId", queryId);
            next.put("key", values);
            String newRef = JsonMappers.DEFAULT.writeValueAsString(next);

            boolean usable = queryId != null && !values.isEmpty();
            String retiredSql;
            if (!usable) {
                // 가리킬 문장이 없다 — 은퇴로 남긴다(이미 은퇴였으면 사유를 보존한다).
                retiredSql = retired && !"UNREADABLE".equals(reason)
                        ? "" : ", retired_at = COALESCE(retired_at, CURRENT_TIMESTAMP), retired_reason = 'UNDESIGNATED'";
                orphaned++;
            } else if (retired && "UNREADABLE".equals(reason)) {
                retiredSql = ", retired_at = NULL, retired_reason = NULL, gone_streak = 0";
                revived++;
            } else {
                retiredSql = "";
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE quvi_origin SET source_type = ?, source_ref = ?" + retiredSql + " WHERE origin_id = ?")) {
                ps.setString(1, NEW_SOURCE_TYPE);
                ps.setString(2, newRef);
                ps.setLong(3, originId);
                ps.executeUpdate();
            }
            if (usable) {
                rebound++;
            }
        }
    }

    /** 연결의 방언 조각만 — 식별자 인용과 표 한정이 그것에 달려 있다. */
    private static DbSource connectionOf(JdbcConnection conn, Long universeSourceId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT c.db_type, c.connection_type, c.database_name FROM quvi_universe_source s"
                        + " JOIN quvi_db_connections c ON c.id = s.source_id"
                        + " WHERE s.universe_source_id = ? AND s.source_kind = 'DB'")) {
            ps.setLong(1, universeSourceId);
            try (ResultSet rs = ps.executeQuery()) {
                String dbType = rs.next() ? rs.getString(1) : null;
                if (blank(dbType)) {
                    return null;
                }
                String connectionType = rs.getString(2);
                DbType type;
                ConnectionType connection;
                try {
                    type = DbType.valueOf(dbType);
                    connection = blank(connectionType) ? null : ConnectionType.valueOf(connectionType);
                } catch (IllegalArgumentException e) {
                    // 이 빌드의 enum 에 없는 값 — 연결 하나 때문에 업그레이드 전체가 멈추지 않게 못 푼 소스로 둔다.
                    log.warn("[UnstructuredDesignationToDocumentQuery] 모르는 연결 종류 - db_type={}, connection_type={}",
                            dbType, connectionType);
                    return null;
                }
                return DbSource.builder()
                        .dbType(type)
                        .connectionType(connection)
                        .databaseName(rs.getString(3))
                        .build();
            }
        }
    }

    /** 방금 만든 표라 이 이관 말고 쓰는 주체가 없다. 시퀀스는 기동 시 max(id) 로 맞춰진다. */
    private static long nextId(JdbcConnection conn) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("SELECT MAX(id) FROM quvi_document_query");
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getLong(1) + 1 : 1;
        }
    }

    private static void writeText(JdbcConnection conn, String entityId, String text) throws Exception {
        List<String> chunks = Utf8Text.splitWithinBytes(text, TEXT_CHUNK_BYTES);
        for (int seq = 0; seq < chunks.size(); seq++) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content) VALUES (?, ?, ?, ?, ?)")) {
                ps.setString(1, TEXT_ENTITY_TYPE);
                ps.setString(2, entityId);
                ps.setString(3, "sql");
                ps.setInt(4, seq);
                ps.setString(5, chunks.get(seq));
                ps.executeUpdate();
            }
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    @Override
    public String getConfirmationMessage() {
        return "Designations moved to Document Queries";
    }

    @Override
    public void setUp() throws SetupException {
    }

    @Override
    public void setFileOpener(ResourceAccessor resourceAccessor) {
    }

    @Override
    public ValidationErrors validate(Database database) {
        return new ValidationErrors();
    }
}
