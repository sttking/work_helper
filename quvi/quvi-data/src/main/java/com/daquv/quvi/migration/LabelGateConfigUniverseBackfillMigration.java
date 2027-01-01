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
 * 라벨 게이트 θ/k override 를 배포 싱글턴에서 Universe 마다 한 행으로 편다.
 *
 * <p>고치는 비대칭: 권고를 계산하는 쪽은 이미 운영자의 Universe 로 gold 를 걸렀는데, 적용하는 쪽이
 * 행 하나를 덮어 한 Universe 의 gold 가 전 배포의 라벨 게이트를 움직였다.
 *
 * <p>사상은 <b>복제</b>다. 지금 그 값이 모든 Universe 에 걸려 있었으므로 값을 보존하는 유일한 사상이
 * 복제이고, 하나만 남기면 나머지 Universe 의 게이트가 말없이 코드 기본값으로 되돌아간다 — 그건 운영자가
 * 내린 적 없는 결정이다.
 *
 * <p>계약 — 재실행해도 결과가 같다({@code universe_id IS NULL} 인 행만 읽고, 이미 그 Universe 의 행이
 * 있으면 만들지 않는다). override 행이 없는 배포(= config 기본값으로 살던 배포)는 손대지 않는다.
 *
 * <p>id 를 {@code MAX+n} 으로 채번하는 이유: 이 표의 PK 는 컬럼 DEFAULT 가 없어(Hibernate 가 nextval 을
 * 부른다) INSERT 가 값을 줘야 한다. 뒤처진 시퀀스는 {@code SequenceSyncRunner} 가 기동 때 MAX 기준으로
 * 보정한다.
 */
@Slf4j
public class LabelGateConfigUniverseBackfillMigration implements CustomTaskChange {

    private static final String TABLE = "quvi_label_gate_config";

    private int assigned;
    private int replicated;

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            List<Long> orphans = orphanConfigIds(conn);
            if (orphans.isEmpty()) {
                log.info("[LabelGateConfigUniverse] 축 없는 override 행이 없다 — 백필 없음");
                return;
            }
            List<Long> universes = universeIds(conn);
            if (universes.isEmpty()) {
                // 절단(universe_id NOT NULL) 전에 사람이 정해야 한다 — 지울지, Universe 를 만들지.
                log.warn("[LabelGateConfigUniverse] Universe 가 없다 — override {}건이 축 없이 남는다",
                        orphans.size());
                return;
            }
            if (orphans.size() > 1) {
                log.warn("[LabelGateConfigUniverse] 싱글턴이어야 할 override 가 {}건이다 — 가장 작은 "
                        + "config_id 를 정본으로 쓰고 나머지는 축 없이 둔다", orphans.size());
            }

            long template = orphans.get(0);
            assign(conn, template, universes.get(0));
            assigned++;

            long nextId = maxConfigId(conn);
            for (int i = 1; i < universes.size(); i++) {
                long universeId = universes.get(i);
                if (hasRow(conn, universeId)) continue;
                replicate(conn, template, universeId, ++nextId);
                replicated++;
            }

            log.info("[LabelGateConfigUniverse] 완료 — assigned={}, replicated={}, universes={}",
                    assigned, replicated, universes.size());
        } catch (Exception e) {
            throw new CustomChangeException("Failed to move label gate override onto the universe axis", e);
        }
    }

    private List<Long> orphanConfigIds(JdbcConnection conn) throws Exception {
        return longs(conn, "SELECT config_id FROM " + TABLE
                + " WHERE universe_id IS NULL ORDER BY config_id");
    }

    private List<Long> universeIds(JdbcConnection conn) throws Exception {
        return longs(conn, "SELECT universe_id FROM quvi_universe ORDER BY universe_id");
    }

    private List<Long> longs(JdbcConnection conn, String sql) throws Exception {
        List<Long> out = new ArrayList<>();
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) out.add(rs.getLong(1));
        }
        return out;
    }

    private long maxConfigId(JdbcConnection conn) throws Exception {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COALESCE(MAX(config_id), 0) FROM " + TABLE)) {
            return rs.next() ? rs.getLong(1) : 0L;
        }
    }

    private boolean hasRow(JdbcConnection conn, long universeId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT config_id FROM " + TABLE + " WHERE universe_id = ?")) {
            ps.setLong(1, universeId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private void assign(JdbcConnection conn, long configId, long universeId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE " + TABLE + " SET universe_id = ? WHERE config_id = ?")) {
            ps.setLong(1, universeId);
            ps.setLong(2, configId);
            ps.executeUpdate();
        }
    }

    private void replicate(JdbcConnection conn, long templateId, long universeId, long newId)
            throws Exception {
        String sql = "INSERT INTO " + TABLE
                + " (config_id, threshold, consensus_k, updated_by, created_at, updated_at, universe_id)"
                + " SELECT ?, threshold, consensus_k, updated_by, created_at, updated_at, ?"
                + " FROM " + TABLE + " WHERE config_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, newId);
            ps.setLong(2, universeId);
            ps.setLong(3, templateId);
            ps.executeUpdate();
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "Label gate override moved onto the universe axis — assigned=" + assigned
                + ", replicated=" + replicated;
    }

    @Override
    public void setUp() throws SetupException {
        // no-op
    }

    @Override
    public void setFileOpener(ResourceAccessor resourceAccessor) {
        // no-op
    }

    @Override
    public ValidationErrors validate(Database database) {
        return new ValidationErrors();
    }
}
