package com.daquv.quvi.migration;

import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.SetupException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * origin 하나를 그대로 clip 하나로 심고, digest↔origin units 를 digest↔clip 로 옮긴다.
 *
 * <p>계약 — 재실행해도 결과가 같다. 이미 clip 를 가진 origin, 이미 옮겨진 units 는 건너뛴다.
 *
 * <p>id 는 컬럼 DEFAULT(시퀀스)에 맡기고 넣은 뒤 다시 읽는다 — {@code NEXTVAL} 문법이 dialect 마다
 * 갈려서 JDBC 로 직접 부를 수 없다.
 *
 * <p><b>함정 — 이름을 바꾸지 말 것.</b> 배포된 changeset 이 이 클래스를 FQCN 으로 지목한다
 * ({@code db/changelog/v2.8.0/007-migrate-membership-to-knowledge-unit.xml}). 개명하면 그 changeset 을 함께 고쳐야 하는데 배포된 changeset 은 checksum 이
 * 검증되어 고칠 수 없고, 빈 DB 의 replay 가 클래스를 못 찾아 선다. 어휘에서 은퇴한 접두({@code Ek})가
 * 여기만 남아 있는 이유다.
 */
public class EkKnowledgeUnitBackfillMigration implements CustomTaskChange {

    private static final String CREATED_BY = "migration";

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            seedUnits(conn);
            Map<Long, Long> clipByOrigin = clipByOrigin(conn);
            moveUnits(conn, clipByOrigin);
        } catch (Exception e) {
            throw new CustomChangeException("Failed to move EK units onto knowledge units", e);
        }
    }

    /** clip 가 없는 origin 마다 body 없는 clip 한 줄 — 이름은 origin 이름을 그대로 쓴다. */
    private void seedUnits(JdbcConnection conn) throws Exception {
        Set<Long> covered = new HashSet<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT origin_id FROM quvi_ek_knowledge_unit")) {
            while (rs.next()) covered.add(rs.getLong("origin_id"));
        }

        String insert = "INSERT INTO quvi_ek_knowledge_unit "
                + "(db_connection_id, origin_id, name, created_at, created_by) VALUES (?, ?, ?, ?, ?)";
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT origin_id, db_connection_id, name FROM quvi_ek_origin");
             PreparedStatement ps = conn.prepareStatement(insert)) {
            int batched = 0;
            while (rs.next()) {
                long originId = rs.getLong("origin_id");
                if (covered.contains(originId)) continue;
                ps.setLong(1, rs.getLong("db_connection_id"));
                ps.setLong(2, originId);
                ps.setString(3, rs.getString("name"));
                ps.setTimestamp(4, now);
                ps.setString(5, CREATED_BY);
                ps.addBatch();
                if (++batched % 500 == 0) ps.executeBatch();
            }
            if (batched % 500 != 0) ps.executeBatch();
        }
    }

    /**
     * origin → 그 origin 을 통째로 담은 clip. origin 당 clip 가 여럿이면(재실행 뒤 사람이 이미 쪼갠 경우)
     * 가장 먼저 심긴 것이 body 없는 clip 다.
     */
    private Map<Long, Long> clipByOrigin(JdbcConnection conn) throws Exception {
        Map<Long, Long> map = new HashMap<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT knowledge_unit_id, origin_id FROM quvi_ek_knowledge_unit "
                             + "ORDER BY knowledge_unit_id")) {
            while (rs.next()) {
                map.putIfAbsent(rs.getLong("origin_id"), rs.getLong("knowledge_unit_id"));
            }
        }
        return map;
    }

    /** units 한 줄마다 한 줄 — collation_checksum 은 그대로 옮긴다(정비가 조용히 이어지도록). */
    private void moveUnits(JdbcConnection conn, Map<Long, Long> clipByOrigin) throws Exception {
        Set<String> existing = new HashSet<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT digest_id, knowledge_unit_id FROM quvi_ek_digest_knowledge_unit")) {
            while (rs.next()) {
                existing.add(rs.getLong("digest_id") + ":" + rs.getLong("knowledge_unit_id"));
            }
        }

        String insert = "INSERT INTO quvi_ek_digest_knowledge_unit "
                + "(digest_id, knowledge_unit_id, collation_checksum) VALUES (?, ?, ?)";
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT digest_id, origin_id, collation_checksum FROM quvi_ek_digest_origin");
             PreparedStatement ps = conn.prepareStatement(insert)) {
            int batched = 0;
            while (rs.next()) {
                Long clipId = clipByOrigin.get(rs.getLong("origin_id"));
                if (clipId == null) continue;   // origin 이 이미 없는 고아 units — 옮길 자리가 없다
                long digestId = rs.getLong("digest_id");
                if (!existing.add(digestId + ":" + clipId)) continue;
                ps.setLong(1, digestId);
                ps.setLong(2, clipId);
                ps.setString(3, rs.getString("collation_checksum"));
                ps.addBatch();
                if (++batched % 500 == 0) ps.executeBatch();
            }
            if (batched % 500 != 0) ps.executeBatch();
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "EK units moved onto knowledge units (one unit per origin)";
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
