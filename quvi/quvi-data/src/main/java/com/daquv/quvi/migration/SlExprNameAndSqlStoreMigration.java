package com.daquv.quvi.migration;

import com.daquv.quvi.util.Utf8Text;

import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.SetupException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import lombok.extern.slf4j.Slf4j;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Expression·Join 의 expr 을 text_store 로 옮기고, 설명을 expr 맨 앞 주석으로 합치고, 행마다 임시 name 을 붙인다.
 *
 * <p>합친 본문은 {@code /* 설명 *}{@code /} 한 덩어리와 줄바꿈 뒤 원래 expr 이다. 설명 안의 주석 끝 표지는
 * 글자 사이를 띄워 주석이 일찍 닫히지 않게 한다. name 은 {@code expression_{id}}·{@code join_{id}} —
 * 논리 id 가 version 안에서 유일해서 (version_id, name) 도 유일하다.
 *
 * <p>계약 — 재실행해도 결과가 같다: 이미 name 이 있는 행은 건드리지 않는다.
 */
@Slf4j
public class SlExprNameAndSqlStoreMigration implements CustomTaskChange {

    private static final int CHUNK_BYTES = 4000;

    private record Row(long id, long versionId, String expr, String description) {}

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            int expressions = migrate(conn, "quvi_semantic_expression", "expression_id",
                    "EXPRESSION", "expression_", false);
            int joins = migrate(conn, "quvi_semantic_join", "join_id", "JOIN", "join_", true);
            log.info("[SlExprNameAndSqlStore] 완료 - expressions={}, joins={}", expressions, joins);
        } catch (Exception e) {
            throw new CustomChangeException("Failed to move expr to text_store and name rows", e);
        }
    }

    private int migrate(JdbcConnection conn, String table, String idColumn, String entityType,
                        String namePrefix, boolean descriptionIsColumn) throws Exception {
        List<Row> rows = new ArrayList<>();
        String select = "SELECT " + idColumn + " AS id, version_id, expr"
                + (descriptionIsColumn ? ", description" : "")
                + " FROM " + table + " WHERE name IS NULL ORDER BY " + idColumn;
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(select)) {
            while (rs.next()) {
                rows.add(new Row(rs.getLong("id"), rs.getLong("version_id"), rs.getString("expr"),
                        descriptionIsColumn ? rs.getString("description") : null));
            }
        }
        for (Row row : rows) {
            String key = row.versionId + ":" + row.id;
            String description = descriptionIsColumn ? row.description : readText(conn, entityType, key, "description");
            writeText(conn, entityType, key, "expr", compose(description, row.expr));
            if (!descriptionIsColumn) {
                deleteText(conn, entityType, key, "description");
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE " + table + " SET name = ? WHERE " + idColumn + " = ? AND version_id = ?")) {
                ps.setString(1, namePrefix + row.id);
                ps.setLong(2, row.id);
                ps.setLong(3, row.versionId);
                ps.executeUpdate();
            }
        }
        return rows.size();
    }

    static String compose(String description, String expr) {
        String body = expr == null ? "" : expr;
        if (description == null || description.isBlank()) return body;
        String safe = description.strip().replace("*/", "* /");
        return "/* " + safe + " */\n" + body;
    }

    private String readText(JdbcConnection conn, String entityType, String entityId, String field) throws Exception {
        StringBuilder sb = null;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT content FROM quvi_text_store WHERE entity_type = ? AND entity_id = ? AND field_name = ?"
                        + " ORDER BY seq")) {
            ps.setString(1, entityType);
            ps.setString(2, entityId);
            ps.setString(3, field);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (sb == null) sb = new StringBuilder();
                    sb.append(rs.getString(1));
                }
            }
        }
        return sb == null ? null : sb.toString();
    }

    private void deleteText(JdbcConnection conn, String entityType, String entityId, String field) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM quvi_text_store WHERE entity_type = ? AND entity_id = ? AND field_name = ?")) {
            ps.setString(1, entityType);
            ps.setString(2, entityId);
            ps.setString(3, field);
            ps.executeUpdate();
        }
    }

    private void writeText(JdbcConnection conn, String entityType, String entityId, String field, String text)
            throws Exception {
        deleteText(conn, entityType, entityId, field);
        if (text == null || text.isEmpty()) return;
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)"
                        + " VALUES (?, ?, ?, ?, ?)")) {
            int seq = 0;
            int off = 0;
            while (off < text.length()) {
                int end = Utf8Text.prefixEndWithinBytes(text, off, CHUNK_BYTES);
                ps.setString(1, entityType);
                ps.setString(2, entityId);
                ps.setString(3, field);
                ps.setInt(4, seq++);
                ps.setString(5, text.substring(off, end));
                ps.addBatch();
                off = end;
            }
            ps.executeBatch();
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "Expression/Join expr moved to text_store and rows named";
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
