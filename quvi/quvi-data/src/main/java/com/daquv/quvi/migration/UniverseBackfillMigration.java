package com.daquv.quvi.migration;

import com.daquv.quvi.util.UniverseNaming;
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
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 기존 DbSource 하나를 소스 하나짜리 Universe 하나로 감싼다 — 마이그레이션 직후 version anchor 가
 * 오늘과 같은 좌표에 앉아 동작이 동일하다.
 *
 * <p>계약 — 재실행해도 결과가 같다. 이미 binding 을 가진 DbSource 는 건너뛴다.
 *
 * <p>id 는 컬럼 DEFAULT(시퀀스)에 맡기고 generated key 로 되받는다 — {@code NEXTVAL} 문법이 dialect
 * 마다 갈려서 JDBC 로 직접 부를 수 없다. Universe 에는 되읽을 자연키가 없어(name 이 유일하지
 * 않다) EkKnowledgeUnit 백필처럼 넣고 다시 조회하는 수는 쓸 수 없다.
 */
@Slf4j
public class UniverseBackfillMigration implements CustomTaskChange {

    private static final String KIND_DB = "DB";

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        Long current = null;
        try {
            int created = 0;
            for (Source source : unboundConnections(conn)) {
                current = source.connectionId;
                long universeId = insertUniverse(conn, source.name);
                insertBinding(conn, universeId, source.connectionId, UniverseNaming.alias(source.name));
                log.info("[UniverseBackfill] connectionId={} -> universeId={} ({})",
                        source.connectionId, universeId, source.name);
                created++;
            }
            log.info("[UniverseBackfill] 완료 - Universe {}건 생성", created);
        } catch (Exception e) {
            String at = current == null ? "" : " (connectionId=" + current + ")";
            throw new CustomChangeException("Failed to wrap db connections in universes" + at, e);
        }
    }

    private record Source(long connectionId, String name) {
    }

    private List<Source> unboundConnections(JdbcConnection conn) throws Exception {
        Set<Long> bound = new HashSet<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT source_id FROM quvi_universe_source WHERE source_kind = '" + KIND_DB + "'")) {
            while (rs.next()) bound.add(rs.getLong("source_id"));
        }

        List<Source> sources = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT id, database_name, schema_name FROM quvi_db_connections ORDER BY id")) {
            while (rs.next()) {
                long id = rs.getLong("id");
                if (bound.contains(id)) continue;
                sources.add(new Source(id, UniverseNaming.universeName(
                        rs.getString("database_name"), rs.getString("schema_name"), id)));
            }
        }
        return sources;
    }

    private long insertUniverse(JdbcConnection conn, String name) throws Exception {
        String insert = "INSERT INTO quvi_universe (name, created_at) VALUES (?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(insert, new String[]{"universe_id"})) {
            ps.setString(1, name);
            ps.setTimestamp(2, Timestamp.valueOf(LocalDateTime.now()));
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) throw new IllegalStateException("no generated universe_id for " + name);
                return keys.getLong(1);
            }
        }
    }

    private void insertBinding(JdbcConnection conn, long universeId, long connectionId, String alias)
            throws Exception {
        String insert = "INSERT INTO quvi_universe_source "
                + "(universe_id, source_kind, source_id, alias) VALUES (?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(insert)) {
            ps.setLong(1, universeId);
            ps.setString(2, KIND_DB);
            ps.setLong(3, connectionId);
            ps.setString(4, alias);
            ps.executeUpdate();
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "Each db connection wrapped in a single-source universe";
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
