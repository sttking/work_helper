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
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Query Guard Schedule 실행 row 의 {@code metrics_json} 컬럼 값을 quvi_text_store(YAJA_PIPELINE_RUN / metrics_json)로 옮긴다.
 *
 * <p>계약 — 재실행해도 결과가 같다: 옮길 때마다 그 row 의 기존 조각을 지우고 다시 쓴다. 컬럼은 같은 changeset 이 지운다.
 * 이동은 끝에서 commit 한다 — 컬럼 삭제와 한 트랜잭션이 아니다.
 */
@Slf4j
public class QueryGuardRunMetricsToTextStoreMigration implements CustomTaskChange {

    // 값이 VARCHAR(4000) 이어도 PostgreSQL 등은 글자 수 한도라 4000 byte 를 넘을 수 있다 — byte 로 자른다.
    private static final int CHUNK_BYTES = 4000;
    private static final int PAGE = 500;
    // 이 changeset 때의 종류 이름 그대로 — 다음 기동의 QueryGuardRunTextStoreKindMigration 이 새 이름으로 옮긴다.
    private static final String ENTITY_TYPE = "YAJA_PIPELINE_RUN";
    private static final String FIELD = "metrics_json";

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            int moved = 0;
            long after = Long.MIN_VALUE;
            while (true) {
                // 한 쪽씩 읽고 나서 쓴다 — 열린 ResultSet 위에 같은 커넥션으로 쓰면 드라이버에 따라 막힌다.
                Map<Long, String> page = readPage(conn, after);
                if (page.isEmpty()) break;
                for (Map.Entry<Long, String> e : page.entrySet()) {
                    writeText(conn, String.valueOf(e.getKey()), e.getValue());
                    after = e.getKey();
                }
                moved += page.size();
            }
            // 같은 changeset 의 dropColumn 이 이 트랜잭션에 이어 돌면 PostgreSQL 은 이 세션이 읽은 쿼리가 아직 그 테이블을 쥐고
            // 있다며 ALTER TABLE 을 거절한다(#5357). 이동을 먼저 확정해 열린 쿼리를 닫는다 — 삭제가 실패해도 재실행이 같은 결과를 낸다.
            // changeset XML 은 이미 배포돼 체크섬을 바꿀 수 없어 이동과 삭제를 나누는 대신 여기서 끊는다.
            database.commit();
            log.info("[QueryGuardRunMetricsToTextStore] 완료 - rows={}", moved);
        } catch (Exception e) {
            throw new CustomChangeException("Failed to move quvi_yaja_pipeline_run.metrics_json to text_store", e);
        }
    }

    private Map<Long, String> readPage(JdbcConnection conn, long after) throws Exception {
        Map<Long, String> page = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, metrics_json FROM quvi_yaja_pipeline_run"
                        + " WHERE metrics_json IS NOT NULL AND id > ? ORDER BY id")) {
            ps.setMaxRows(PAGE);
            ps.setLong(1, after);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    page.put(rs.getLong(1), rs.getString(2));
                }
            }
        }
        return page;
    }

    private void writeText(JdbcConnection conn, String entityId, String text) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM quvi_text_store WHERE entity_type = ? AND entity_id = ? AND field_name = ?")) {
            ps.setString(1, ENTITY_TYPE);
            ps.setString(2, entityId);
            ps.setString(3, FIELD);
            ps.executeUpdate();
        }
        if (text.isEmpty()) return;
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)"
                        + " VALUES (?, ?, ?, ?, ?)")) {
            int seq = 0;
            int off = 0;
            while (off < text.length()) {
                int end = Utf8Text.prefixEndWithinBytes(text, off, CHUNK_BYTES);
                ps.setString(1, ENTITY_TYPE);
                ps.setString(2, entityId);
                ps.setString(3, FIELD);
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
        return "quvi_yaja_pipeline_run.metrics_json moved to text_store";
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
