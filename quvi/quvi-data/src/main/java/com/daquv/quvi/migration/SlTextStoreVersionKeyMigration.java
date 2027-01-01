package com.daquv.quvi.migration;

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
 * semantic column/expression 본문의 text_store 키를 {@code "{id}"} 에서 {@code "{versionId}:{id}"} 로 옮긴다.
 *
 * <p>논리 id 가 version 사이에 보존되면서 id 만으로는 행을 지목할 수 없게 됐다. 키를 그대로 두면 main 과
 * Branch 의 같은 semantic column 이 본문 한 칸을 공유해, <b>Branch 에서 고친 설명이 main 에 나타나고 Branch 를
 * 지우면 main 의 설명이 사라진다.</b>
 *
 * <p>{@code <sql>} 이 아니라 customChange 인 이유는 문자열 결합이다 — {@code ||} 는 PostgreSQL/Oracle/
 * H2 이고 MySQL 은 {@code CONCAT} 이라 벤더중립으로 쓸 수 없다.
 *
 * <p>계약 — 재실행해도 결과가 같다. 옛 키는 숫자뿐이라 한 번 옮기고 나면 매칭되는 행이 없다.
 */
@Slf4j
public class SlTextStoreVersionKeyMigration implements CustomTaskChange {

    private int moved;

    private record Key(long versionId, long logicalId) {}

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            rekey(conn, "GRAPH_ELEMENT",
                    "SELECT element_id AS id, version_id FROM quvi_semantic_element");
            rekey(conn, "EXPRESSION",
                    "SELECT expression_id AS id, version_id FROM quvi_semantic_expression");
            log.info("[SlTextStoreVersionKey] 완료 - moved={}", moved);
        } catch (Exception e) {
            throw new CustomChangeException("Failed to version-qualify SL text store keys", e);
        }
    }

    private void rekey(JdbcConnection conn, String entityType, String sourceSql) throws Exception {
        List<Key> keys = new ArrayList<>();
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sourceSql)) {
            while (rs.next()) keys.add(new Key(rs.getLong("version_id"), rs.getLong("id")));
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE quvi_text_store SET entity_id = ?"
                        + " WHERE entity_type = ? AND entity_id = ?")) {
            for (Key key : keys) {
                ps.setString(1, key.versionId + ":" + key.logicalId);
                ps.setString(2, entityType);
                ps.setString(3, String.valueOf(key.logicalId));
                ps.addBatch();
            }
            for (int affected : ps.executeBatch()) {
                if (affected > 0) moved += affected;
            }
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "SL text store keys qualified with version id";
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
