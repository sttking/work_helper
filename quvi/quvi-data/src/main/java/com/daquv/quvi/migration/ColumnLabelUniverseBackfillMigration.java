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
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 라벨의 범위 축을 domain 문자열에서 Universe 로 옮긴다 — 사람 축(어느 회사 사람인가)으로 답하던
 * 데이터 질문(어느 Universe 의 컬럼인가)을 데이터 축으로 되돌린다.
 *
 * <p>사상: {@code domain_name → 그 domain 사용자들의 quvi_setting.universe_id}. 사용자당 Setting 이
 * 하나라 사용자 단위 사상은 정확하지만, <b>domain 단위에서는 1:N 도 N:1 도 될 수 있다</b> — 그래서
 * 셋을 다 처리한다: 1이면 채우고, N이면 Universe 마다 복제하고, 0이면 손대지 않는다.
 *
 * <p>계약 — 재실행해도 결과가 같다({@code universe_id IS NULL} 인 행만 건드린다).
 *
 * <p>⚠️ 축이 바뀌면 파티션 경계가 움직인다. 서로 다른 domain 이 같은 Universe 로 모이면 같은
 * {@code (column_name, universe_id)} 에 ACTIVE 가 여럿 남는다. <b>여기서 하나로 줄이지 않는다</b> —
 * 읽기 경로가 {@code ColumnLabel.PRECEDENCE} 로 고른다. 마이그레이션이 고르면 사람이 못 본 채로
 * 라벨이 사라지고, 그건 되돌릴 수 없다.
 *
 * <p>후보(candidate)는 다르다 — 라벨이 아니라 게이트 장부라서, 같은 (컬럼·Universe·라벨)에 둘로 갈리면
 * consensus 가 반씩 쪼개져 승격이 늦어진다. 그래서 증거를 한 후보로 합치고 빈 껍데기만 지운다.
 *
 * <p>세는 것을 로그로 남기는 이유: "한 domain 이 Universe 여럿에 걸리는 배포가 있나"는 코드가 못 푸는
 * 질문이라 배포에서 실물로 답해야 한다. 복제·미해소 건수가 그 답이다.
 */
@Slf4j
public class ColumnLabelUniverseBackfillMigration implements CustomTaskChange {

    private static final String LABEL = "quvi_column_label";
    private static final String CANDIDATE = "quvi_column_label_candidate";

    private int filled;
    private int duplicated;
    private int unresolved;
    private int candidatesMerged;

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            Map<String, Set<Long>> byDomain = universesByDomain(conn);
            Long soleUniverse = soleUniverse(conn);

            fillLabels(conn, byDomain, soleUniverse);
            fillCandidates(conn, byDomain, soleUniverse);
            mergeCandidateDuplicates(conn);

            log.info("[ColumnLabelUniverse] 완료 — filled={}, duplicated={}, unresolved={}, "
                    + "candidatesMerged={}", filled, duplicated, unresolved, candidatesMerged);
            if (unresolved > 0) {
                // 이 행들은 절단(domain_name drop) 때 축 없이 남는다 = 전역 라벨로 승격된다.
                // 그 전에 지울지 살릴지는 사람이 정한다.
                log.warn("[ColumnLabelUniverse] Universe 를 못 찾은 라벨 {}건 — 그 domain 에 universe 를"
                        + " 든 사용자가 없다. 절단 전에 처리 필요", unresolved);
            }
        } catch (Exception e) {
            throw new CustomChangeException("Failed to move column labels onto the universe axis", e);
        }
    }

    /** domain → 그 domain 사용자들이 실제로 쓰는 Universe 집합. */
    private Map<String, Set<Long>> universesByDomain(JdbcConnection conn) throws Exception {
        Map<String, Set<Long>> map = new LinkedHashMap<>();
        String sql = "SELECT u.domain_name AS d, s.universe_id AS u "
                + "FROM quvi_user u JOIN quvi_setting s ON s.user_id = u.user_id "
                + "WHERE u.domain_name IS NOT NULL AND s.universe_id IS NOT NULL";
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                map.computeIfAbsent(rs.getString("d"), k -> new TreeSet<>()).add(rs.getLong("u"));
            }
        }
        return map;
    }

    /**
     * 배포 전체에 Universe 가 하나뿐이면 그것이 답이다 — 사용자별 Setting 이 없는 common 모드
     * (전원이 Setting 하나를 공유)에서 domain 조인이 아무것도 못 찾는 경우를 여기서 받는다.
     */
    private Long soleUniverse(JdbcConnection conn) throws Exception {
        List<Long> all = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT DISTINCT universe_id FROM quvi_setting WHERE universe_id IS NOT NULL")) {
            while (rs.next()) all.add(rs.getLong(1));
        }
        return all.size() == 1 ? all.get(0) : null;
    }

    private List<Long> targets(String domain, Map<String, Set<Long>> byDomain, Long soleUniverse) {
        Set<Long> mapped = byDomain.get(domain);
        if (mapped != null && !mapped.isEmpty()) {
            return new ArrayList<>(mapped);
        }
        return soleUniverse == null ? List.of() : List.of(soleUniverse);
    }

    private void fillLabels(JdbcConnection conn, Map<String, Set<Long>> byDomain, Long soleUniverse)
            throws Exception {
        for (Row row : pending(conn, LABEL)) {
            List<Long> targets = targets(row.domain, byDomain, soleUniverse);
            if (targets.isEmpty()) {
                unresolved++;
                continue;
            }
            assign(conn, LABEL, row.id, targets.get(0));
            filled++;
            for (Long extra : targets.subList(1, targets.size())) {
                copyLabel(conn, row.id, extra);
                duplicated++;
            }
        }
    }

    /**
     * 후보는 복제하지 않는다 — 이 표의 id 는 컬럼 DEFAULT 가 아니라 앱 시퀀스라 JDBC 에서
     * 벤더중립으로 채번할 수 없다. 라벨은 복제되므로 <b>사용자가 보는 값은 안 바뀌고</b>,
     * 못 따라간 Universe 는 게이트가 관측을 다시 쌓는다 — 원래 재적립 구조다.
     */
    private void fillCandidates(JdbcConnection conn, Map<String, Set<Long>> byDomain, Long soleUniverse)
            throws Exception {
        for (Row row : pending(conn, CANDIDATE)) {
            List<Long> targets = targets(row.domain, byDomain, soleUniverse);
            if (targets.isEmpty()) continue;
            assign(conn, CANDIDATE, row.id, targets.get(0));
            if (targets.size() > 1) {
                log.info("[ColumnLabelUniverse] 후보 {} 는 Universe {} 로만 간다 (게이트 적립은 "
                        + "나머지 Universe 에서 다시 쌓인다)", row.id, targets.get(0));
            }
        }
    }

    private record Row(long id, String domain) {}

    private List<Row> pending(JdbcConnection conn, String table) throws Exception {
        List<Row> rows = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, domain_name FROM " + table
                     + " WHERE universe_id IS NULL AND domain_name IS NOT NULL ORDER BY id")) {
            while (rs.next()) rows.add(new Row(rs.getLong("id"), rs.getString("domain_name")));
        }
        return rows;
    }

    private void assign(JdbcConnection conn, String table, long id, long universeId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE " + table + " SET universe_id = ? WHERE id = ?")) {
            ps.setLong(1, universeId);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    // id 는 컬럼 DEFAULT(시퀀스)에 맡긴다 — NEXTVAL 문법이 dialect 마다 갈린다.
    private void copyLabel(JdbcConnection conn, long sourceId, long universeId) throws Exception {
        String sql = "INSERT INTO " + LABEL + " (column_name, label, display_type, domain_name,"
                + " universe_id, status, created_at, updated_at, reviewed_by, reviewed_at)"
                + " SELECT column_name, label, display_type, domain_name, ?, status, created_at,"
                + " updated_at, reviewed_by, reviewed_at FROM " + LABEL + " WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, universeId);
            ps.setLong(2, sourceId);
            ps.executeUpdate();
        }
    }

    private record Candidate(long id, Timestamp updatedAt) {}

    /** 최근 갱신 → 큰 id. 가장 큰 것이 증거를 받는다. */
    private static int compare(Candidate a, Candidate b) {
        if (a.updatedAt != null && b.updatedAt != null) {
            int byTime = a.updatedAt.compareTo(b.updatedAt);
            if (byTime != 0) return byTime;
        } else if (a.updatedAt != b.updatedAt) {
            return a.updatedAt == null ? -1 : 1;
        }
        return Long.compare(a.id, b.id);
    }

    /**
     * 같은 (컬럼·Universe·라벨)로 갈린 후보들의 증거를 하나로 합친다 — 안 합치면 consensus 가 쪼개져
     * 같은 관측량으로도 승격이 안 된다. 지우는 건 증거를 다 넘긴 빈 후보 행뿐이다.
     */
    private void mergeCandidateDuplicates(JdbcConnection conn) throws Exception {
        String groups = "SELECT column_name, universe_id, label_hash FROM " + CANDIDATE
                + " WHERE universe_id IS NOT NULL"
                + " GROUP BY column_name, universe_id, label_hash HAVING COUNT(*) > 1";
        List<Object[]> collided = new ArrayList<>();
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(groups)) {
            while (rs.next()) {
                collided.add(new Object[]{rs.getString(1), rs.getLong(2), rs.getString(3)});
            }
        }

        for (Object[] group : collided) {
            List<Candidate> rows = new ArrayList<>();
            String sql = "SELECT id, updated_at FROM " + CANDIDATE
                    + " WHERE column_name = ? AND universe_id = ? AND label_hash = ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, (String) group[0]);
                ps.setLong(2, (Long) group[1]);
                ps.setString(3, (String) group[2]);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        rows.add(new Candidate(rs.getLong("id"), rs.getTimestamp("updated_at")));
                    }
                }
            }
            Candidate winner = rows.stream().max(ColumnLabelUniverseBackfillMigration::compare).orElseThrow();
            for (Candidate loser : rows) {
                if (loser.id == winner.id) continue;
                repointEvidence(conn, loser.id, winner.id);
                delete(conn, CANDIDATE, loser.id);
                candidatesMerged++;
            }
        }
    }

    private void repointEvidence(JdbcConnection conn, long from, long to) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE quvi_column_label_evidence SET candidate_id = ? WHERE candidate_id = ?")) {
            ps.setLong(1, to);
            ps.setLong(2, from);
            ps.executeUpdate();
        }
    }

    private void delete(JdbcConnection conn, String table, long id) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM " + table + " WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "Column labels moved onto the universe axis";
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
