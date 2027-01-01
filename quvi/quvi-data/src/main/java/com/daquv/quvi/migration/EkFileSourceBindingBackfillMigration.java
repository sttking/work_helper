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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 파일 소스가 들고 있던 스코프 컬럼을 {@code quvi_universe_source} binding 으로 옮긴다.
 *
 * <p>계약 — 재실행해도 결과가 같다. 이미 binding 을 가진 (universe, source) 쌍은 건너뛴다.
 *
 * <p>전역(컬럼이 NULL)인 행은 옮기지 않는다 — "누구나 쓸 수 있다"는 답은 되어도 "수집한 지식이 누구
 * 것이 되나"에는 답을 못 하는 값이라 옮길 대상 Universe 가 없다. 그 소스는 binding 이 서기 전까지
 * 무인 수집에 안 걸린다.
 *
 * <p><b>함정 — 이름을 바꾸지 말 것.</b> 배포된 changeset 이 이 클래스를 FQCN 으로 지목한다
 * ({@code db/changelog/v2.9.7/001-bind-ek-file-source-to-universe.xml}). 개명하면 그 changeset 을 함께 고쳐야 하는데 배포된 changeset 은 checksum 이
 * 검증되어 고칠 수 없고, 빈 DB 의 replay 가 클래스를 못 찾아 선다. 어휘에서 은퇴한 접두({@code Ek})가
 * 여기만 남아 있는 이유다.
 */
@Slf4j
public class EkFileSourceBindingBackfillMigration implements CustomTaskChange {

    private static final String KIND_FILE = "FILE";

    private int bindingsCreated;
    private int globalUnbound;

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            Map<Long, Set<String>> takenAliases = takenAliases(conn);
            Set<String> bound = existingFileBindings(conn);
            for (Scoped source : scopedSources(conn)) {
                String key = source.universeId + ":" + source.sourceId;
                if (bound.contains(key)) continue;
                Set<String> taken = takenAliases.computeIfAbsent(source.universeId, k -> new HashSet<>());
                String alias = freeAlias(taken, UniverseNaming.alias(source.name));
                insertBinding(conn, source.universeId, source.sourceId, alias);
                taken.add(alias);
                bindingsCreated++;
            }
            globalUnbound = countGlobalUnbound(conn);

            log.info("[FileSourceBinding] 완료 — binding 생성={}, binding 없는 전역 파일 소스={}",
                    bindingsCreated, globalUnbound);
            if (globalUnbound > 0) {
                // 수집이 멈춘 파일 소스의 이유를 배포 log 에서 찾을 수 있게 남긴다.
                log.warn("[FileSourceBinding] 전역 파일 소스 {}건은 옮길 Universe 가 없어 binding 없이 남는다 —"
                        + " Universe 에 다시 묶기 전까지 무인 수집에 안 걸린다", globalUnbound);
            }
        } catch (Exception e) {
            throw new CustomChangeException("Failed to bind ek file sources to universes", e);
        }
    }

    private record Scoped(long universeId, long sourceId, String name) {
    }

    private List<Scoped> scopedSources(JdbcConnection conn) throws Exception {
        List<Scoped> out = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT id, name, universe_id FROM quvi_ek_file_source"
                             + " WHERE universe_id IS NOT NULL ORDER BY id")) {
            while (rs.next()) {
                out.add(new Scoped(rs.getLong("universe_id"), rs.getLong("id"), rs.getString("name")));
            }
        }
        return out;
    }

    private int countGlobalUnbound(JdbcConnection conn) throws Exception {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT COUNT(*) FROM quvi_ek_file_source f WHERE f.universe_id IS NULL"
                             + " AND NOT EXISTS (SELECT 1 FROM quvi_universe_source us"
                             + " WHERE us.source_kind = '" + KIND_FILE + "' AND us.source_id = f.id)")) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private Set<String> existingFileBindings(JdbcConnection conn) throws Exception {
        Set<String> out = new HashSet<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT universe_id, source_id FROM quvi_universe_source"
                             + " WHERE source_kind = '" + KIND_FILE + "'")) {
            while (rs.next()) {
                out.add(rs.getLong("universe_id") + ":" + rs.getLong("source_id"));
            }
        }
        return out;
    }

    /** alias 유일성은 종류를 가로질러 Universe 단위라 DB 소스가 쓴 이름도 함께 센다. */
    private Map<Long, Set<String>> takenAliases(JdbcConnection conn) throws Exception {
        Map<Long, Set<String>> out = new HashMap<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT universe_id, alias FROM quvi_universe_source")) {
            while (rs.next()) {
                out.computeIfAbsent(rs.getLong("universe_id"), k -> new HashSet<>())
                        .add(rs.getString("alias"));
            }
        }
        return out;
    }

    private String freeAlias(Set<String> taken, String preferred) {
        if (!taken.contains(preferred)) return preferred;
        for (int suffix = 2; ; suffix++) {
            String candidate = preferred + "_" + suffix;
            if (!taken.contains(candidate)) return candidate;
        }
    }

    private void insertBinding(JdbcConnection conn, long universeId, long sourceId, String alias)
            throws Exception {
        String insert = "INSERT INTO quvi_universe_source"
                + " (universe_id, source_kind, source_id, alias) VALUES (?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(insert)) {
            ps.setLong(1, universeId);
            ps.setString(2, KIND_FILE);
            ps.setLong(3, sourceId);
            ps.setString(4, alias);
            ps.executeUpdate();
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "File sources bound to universes via quvi_universe_source — created=" + bindingsCreated
                + ", globalUnbound=" + globalUnbound;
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
