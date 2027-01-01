package com.daquv.quvi.migration;

import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.expr.SlExprFingerprint;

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
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * expr identity 중복을 version 마다 한 행으로 수렴시키고 지문 컬럼을 채운다 — 그 위에 걸릴
 * {@code unique (version_id, expr_fingerprint)} 의 전제 조건이다.
 *
 * <p><b>왜 마이그레이션이 필요한가.</b> {@code (version_id, expr)} 에 제약이 없던 동안 들어온 중복은
 * version 복사가 1:1 이던 시절 모든 후속 커밋·Branch 로 이월됐다(2026-08-04 merge
 * {@code NonUniqueResultException}). 지금은 복사가 접지만 <b>한 번도 복사되지 않은 version</b>에는 그대로
 * 남아 있어, 제약을 그냥 걸면 배포가 그 자리에서 멈춘다.
 *
 * <p><b>지우는 게 아니라 합친다.</b> 중복 중 가장 작은 id 를 살리고, 사라지는 행을 가리키던
 * {@code quvi_analytic_ref} 를 생존 행으로 옮긴다. 옮긴 자리에 이미 ref 가 있으면 그 ref 의 자식
 * (measure/anchor/axis)까지 생존 ref 로 옮긴 뒤 빈 ref 를 지운다. 이 순서를 지키지 않으면 measure /
 * anchor / axis 가 예외 없이 조용히 사라진다.
 *
 * <p>지문을 {@code <sql>} 이 아니라 Java 로 계산하는 이유: SHA-256 을 벤더중립 SQL 로 쓸 수 없다
 *. 규칙은 {@link SlExprFingerprint} 하나가 소유한다.
 *
 * <p>계약 — 재실행해도 결과가 같다.
 */
@Slf4j
public class SlExprFingerprintBackfillMigration implements CustomTaskChange {

    private int mergedExpressions;
    private int mergedJoins;
    private int mergedRefs;
    private int droppedRefChildren;

    private record Row(long id, long versionId, String expr) {}

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            mergedExpressions = convergeExpressions(conn);
            mergedJoins = convergeJoins(conn);
            fingerprint(conn, "quvi_semantic_expression", "expression_id");
            fingerprint(conn, "quvi_semantic_join", "join_id");

            log.info("[SlExprFingerprint] 완료 - expressions merged={}, joins merged={}, "
                            + "analyticRefs merged={}, ref children dropped={}",
                    mergedExpressions, mergedJoins, mergedRefs, droppedRefChildren);
        } catch (Exception e) {
            throw new CustomChangeException("Failed to converge SL expr identity duplicates", e);
        }
    }

    /** (version_id, normalizeExpr(expr)) 별 행 목록. id ASC 라 첫 원소가 생존자. */
    private Map<String, List<Row>> groupByIdentity(JdbcConnection conn, String table, String idColumn)
            throws Exception {
        Map<String, List<Row>> groups = new LinkedHashMap<>();
        String sql = "SELECT " + idColumn + " AS id, version_id, expr FROM " + table
                + " ORDER BY " + idColumn;
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                String key = SemanticIdentityHelper.normalizeExpr(rs.getString("expr"));
                if (key == null) continue;   // identity 없는 행은 제약 대상이 아니다
                Row row = new Row(rs.getLong("id"), rs.getLong("version_id"), rs.getString("expr"));
                groups.computeIfAbsent(row.versionId + " " + key, k -> new ArrayList<>()).add(row);
            }
        }
        return groups;
    }

    private int convergeExpressions(JdbcConnection conn) throws Exception {
        int merged = 0;
        for (List<Row> group : groupByIdentity(conn, "quvi_semantic_expression", "expression_id").values()) {
            if (group.size() < 2) continue;
            Row survivor = group.get(0);
            for (Row dup : group.subList(1, group.size())) {
                repointExpressionRefs(conn, dup.versionId, dup.id, survivor.id);
                deleteTextStore(conn, "EXPRESSION", dup.id);
                deleteById(conn, "quvi_semantic_expression", "expression_id", dup.id);
                merged++;
            }
        }
        return merged;
    }

    private int convergeJoins(JdbcConnection conn) throws Exception {
        int merged = 0;
        // join 은 자기를 가리키는 자식이 없다 - AnalyticRef 는 ELEMENT / EXPRESSION 만 가리킨다.
        for (List<Row> group : groupByIdentity(conn, "quvi_semantic_join", "join_id").values()) {
            if (group.size() < 2) continue;
            for (Row dup : group.subList(1, group.size())) {
                deleteById(conn, "quvi_semantic_join", "join_id", dup.id);
                merged++;
            }
        }
        return merged;
    }

    /**
     * 사라질 expression 을 가리키던 ref 를 생존 expression 으로 옮긴다. 생존 쪽 ref 가 이미 있으면
     * {@code uq_qar_version_kind_ref} 에 걸리므로 자식을 먼저 옮기고 빈 ref 를 지운다.
     */
    private void repointExpressionRefs(JdbcConnection conn, long versionId, long fromExprId, long toExprId)
            throws Exception {
        List<Long> stale = refIds(conn, versionId, fromExprId);
        if (stale.isEmpty()) return;
        Long survivorRef = refIds(conn, versionId, toExprId).stream().findFirst().orElse(null);

        for (Long staleRef : stale) {
            if (survivorRef == null) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE quvi_analytic_ref SET ref_id = ? WHERE analytic_ref_id = ?")) {
                    ps.setLong(1, toExprId);
                    ps.setLong(2, staleRef);
                    ps.executeUpdate();
                }
                survivorRef = staleRef;
                continue;
            }
            moveRefChildren(conn, "quvi_analysis_context_measure", staleRef, survivorRef);
            moveRefChildren(conn, "quvi_analysis_context_anchor", staleRef, survivorRef);
            moveRefChildren(conn, "quvi_analysis_axis", staleRef, survivorRef);
            deleteById(conn, "quvi_analytic_ref", "analytic_ref_id", staleRef);
            mergedRefs++;
        }
    }

    private List<Long> refIds(JdbcConnection conn, long versionId, long exprId) throws Exception {
        List<Long> ids = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT analytic_ref_id FROM quvi_analytic_ref"
                        + " WHERE version_id = ? AND ref_kind = 'EXPRESSION' AND ref_id = ?"
                        + " ORDER BY analytic_ref_id")) {
            ps.setLong(1, versionId);
            ps.setLong(2, exprId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) ids.add(rs.getLong(1));
            }
        }
        return ids;
    }

    /**
     * 한 context 안에서 같은 ref 를 두 번 다는 것은 의미가 없다 — 옮긴 자리에 이미 있으면 옮기지 않고
     * 지운다(anchor 는 context 당 하나라 제약 위반이기도 하다).
     */
    private void moveRefChildren(JdbcConnection conn, String table, long fromRef, long toRef)
            throws Exception {
        List<Long> contexts = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT context_id FROM " + table + " WHERE ref_id = ?")) {
            ps.setLong(1, fromRef);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) contexts.add(rs.getLong(1));
            }
        }
        for (Long contextId : contexts) {
            boolean occupied;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM " + table + " WHERE context_id = ? AND ref_id = ?")) {
                ps.setLong(1, contextId);
                ps.setLong(2, toRef);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    occupied = rs.getLong(1) > 0;
                }
            }
            String sql = occupied
                    ? "DELETE FROM " + table + " WHERE context_id = ? AND ref_id = ?"
                    : "UPDATE " + table + " SET ref_id = " + toRef + " WHERE context_id = ? AND ref_id = ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setLong(1, contextId);
                ps.setLong(2, fromRef);
                ps.executeUpdate();
            }
            if (occupied) droppedRefChildren++;
        }
    }

    private void fingerprint(JdbcConnection conn, String table, String idColumn) throws Exception {
        List<Row> rows = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT " + idColumn + " AS id, version_id, expr FROM " + table)) {
            while (rs.next()) {
                rows.add(new Row(rs.getLong("id"), rs.getLong("version_id"), rs.getString("expr")));
            }
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE " + table + " SET expr_fingerprint = ? WHERE " + idColumn + " = ?")) {
            for (Row row : rows) {
                String fp = SlExprFingerprint.of(row.expr);
                if (fp == null) {
                    ps.setNull(1, Types.VARCHAR);
                } else {
                    ps.setString(1, fp);
                }
                ps.setLong(2, row.id);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private void deleteById(JdbcConnection conn, String table, String idColumn, long id) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM " + table + " WHERE " + idColumn + " = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    private void deleteTextStore(JdbcConnection conn, String entityType, long entityId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM quvi_text_store WHERE entity_type = ? AND entity_id = ?")) {
            ps.setString(1, entityType);
            ps.setString(2, String.valueOf(entityId));
            ps.executeUpdate();
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "SL expr identity duplicates converged and fingerprints backfilled";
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
