package com.daquv.quvi.migration;

import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.SetupException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import lombok.extern.slf4j.Slf4j;

import com.fasterxml.jackson.databind.JsonNode;
import com.daquv.quvi.util.JsonMappers;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 비정형 컬럼 origin 의 좌표를 semantic column id 에서 <b>물리 좌표</b>로 옮기고, 그 id 에만 살던 갱신시각 컬럼을
 * semantic column 행으로 되돌린다.
 *
 * <p><b>왜 필요한가.</b> 옛 좌표 {@code {universeId, elementId, updatedAtColumn}} 의 {@code elementId}
 * 는 {@code (elementId, versionId)} 쌍의 절반이라 version 축 위의 값이다. 지정은 Branch 에서만 할 수 있고
 * Branch 는 merge 말미에 삭제되므로, 그 좌표는 merge 한 번에 끊긴다 — 2026-09-11 q-play 에서 지정한
 * 컬럼 셋이 이 경로로 몇 시간 만에 전부 죽었다(#1392).
 *
 * <p><b>id 가 이미 끊긴 행도 되살린다.</b> semantic column 이 어느 version 에도 없으면(Branch 가 이미 지워졌다) origin
 * 의 이름 {@code <model>.<element>.md} 로 main 에서 같은 표·컬럼을 찾는다. 그래야 그 위에 쌓인 clip 과
 * note 가 새 origin 이 아니라 원래 행에 그대로 붙어 있는다.
 *
 * <p><b>되살린 행의 은퇴는 푼다 — 단 사람의 판정이 없을 때만.</b> 판정 없이 은퇴한 DB_COLUMN origin 은
 * 전부 이 결함이 만든 것이다(사람의 지정 해제는 판정을 남긴다). 판정이 있으면 그것은 결정이므로 건드리지
 * 않는다.
 *
 * <p>계약 — 재실행해도 결과가 같다. 이미 새 좌표인 행은 건너뛴다.
 */
@Slf4j
public class DbColumnOriginCoordinateMigration implements CustomTaskChange {

    private int rebound;
    private int recoveredByName;
    private int unretired;
    private int unresolved;

    private record OriginRow(long originId, Long universeId, String name, String sourceRef,
                             boolean retired, boolean hasVerdict) {}

    private record Coordinate(long universeSourceId, String tableName, String columnName,
                              Long mainElementId, Long mainVersionId) {}

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            for (OriginRow origin : loadDbColumnOrigins(conn)) {
                migrate(conn, origin);
            }
            log.info("[DbColumnOriginCoordinate] 완료 - 좌표 이관={}, 이름으로 복구={}, 은퇴 해제={}, 미해결={}",
                    rebound, recoveredByName, unretired, unresolved);
        } catch (Exception e) {
            throw new CustomChangeException("Failed to rebind DB_COLUMN origins to physical coordinates", e);
        }
    }

    private void migrate(JdbcConnection conn, OriginRow origin) throws Exception {
        JsonNode old = JsonMappers.DEFAULT.readTree(origin.sourceRef());
        if (old.hasNonNull("tableName") && old.hasNonNull("columnName")) {
            return;                                      // 이미 새 좌표
        }
        Long elementId = old.hasNonNull("elementId") ? old.get("elementId").asLong() : null;
        String updatedAtColumn = old.hasNonNull("updatedAtColumn")
                ? old.get("updatedAtColumn").asText() : null;

        Coordinate at = elementId == null ? null : byElementId(conn, origin.universeId(), elementId);
        if (at == null) {
            at = byOriginName(conn, origin.universeId(), origin.name());
            if (at != null) recoveredByName++;
        }
        if (at == null) {
            unresolved++;
            log.warn("[DbColumnOriginCoordinate] 좌표를 못 풀어 그대로 둔다 - originId={} name='{}'",
                    origin.originId(), origin.name());
            return;
        }

        // 그 시점의 좌표 모양을 글자로 쓴다 — 좌표 타입은 뒤에 사라졌고, 이 이관은 fresh 설치에서 계속 돈다.
        Map<String, Object> coordinate = new LinkedHashMap<>();
        coordinate.put("universeId", origin.universeId());
        coordinate.put("universeSourceId", at.universeSourceId());
        coordinate.put("tableName", at.tableName());
        coordinate.put("columnName", at.columnName());
        String ref = JsonMappers.DEFAULT.writeValueAsString(coordinate);
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE quvi_origin SET source_ref = ? WHERE origin_id = ?")) {
            ps.setString(1, ref);
            ps.setLong(2, origin.originId());
            ps.executeUpdate();
        }
        rebound++;

        // 갱신시각 컬럼의 새 거처는 semantic column 행이다. main 에 그 semantic column 이 있을 때만 쓴다 — Branch 행에 쓰면
        // 그 Branch 가 merge 될 때 main 의 값을 덮는다.
        if (updatedAtColumn != null && !updatedAtColumn.isBlank() && at.mainElementId() != null) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE quvi_semantic_element SET unstructured_updated_at_column = ?"
                            + " WHERE element_id = ? AND version_id = ?")) {
                ps.setString(1, updatedAtColumn);
                ps.setLong(2, at.mainElementId());
                ps.setLong(3, at.mainVersionId());
                ps.executeUpdate();
            }
        }

        // 판정 없는 은퇴는 이 결함의 흔적이다 — 좌표가 다시 성립하므로 푼다.
        if (origin.retired() && !origin.hasVerdict() && at.mainElementId() != null) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE quvi_origin SET retired_at = NULL, gone_streak = 0 WHERE origin_id = ?")) {
                ps.setLong(1, origin.originId());
                ps.executeUpdate();
            }
            unretired++;
        }
    }

    /** semantic column 이 아직 어느 version 엔가 살아 있으면 거기서 표·컬럼을 읽는다. main 행을 우선한다. */
    private Coordinate byElementId(JdbcConnection conn, Long universeId, long elementId) throws Exception {
        String sql = "SELECT e.version_id, e.column_name, m.table_name, m.universe_source_id,"
                + " v.branch_name, v.status"
                + " FROM quvi_semantic_element e"
                + " JOIN quvi_semantic_model m ON m.model_id = e.model_id AND m.version_id = e.version_id"
                + " JOIN quvi_layer_version v ON v.version_id = e.version_id"
                + " WHERE e.element_id = ? AND v.universe_id = ?";
        Coordinate any = null;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, elementId);
            ps.setLong(2, universeId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String column = rs.getString("column_name");
                    String table = rs.getString("table_name");
                    if (column == null || column.isBlank() || table == null || table.isBlank()) continue;
                    boolean isMain = "main".equals(rs.getString("branch_name"))
                            && "ACTIVE".equals(rs.getString("status"));
                    Coordinate found = new Coordinate(rs.getLong("universe_source_id"), table, column,
                            isMain ? elementId : null, isMain ? rs.getLong("version_id") : null);
                    if (isMain) return found;
                    if (any == null) any = found;
                }
            }
        }
        return any;
    }

    /**
     * 이름으로 복구 — {@code <model>.<element>.md}. semantic column 이름은 물리 컬럼에서 유도되므로 main 에서
     * 논리 이름으로 찾고, 실 좌표는 찾은 행에서 읽는다(이름을 좌표로 쓰지 않는다).
     */
    private Coordinate byOriginName(JdbcConnection conn, Long universeId, String name) throws Exception {
        if (name == null || !name.endsWith(".md")) return null;
        String base = name.substring(0, name.length() - 3);
        int dot = base.lastIndexOf('.');
        if (dot <= 0 || dot == base.length() - 1) return null;
        String modelName = base.substring(0, dot);
        String elementName = base.substring(dot + 1);

        String sql = "SELECT e.element_id, e.version_id, e.column_name, m.table_name, m.universe_source_id"
                + " FROM quvi_semantic_element e"
                + " JOIN quvi_semantic_model m ON m.model_id = e.model_id AND m.version_id = e.version_id"
                + " JOIN quvi_layer_version v ON v.version_id = e.version_id"
                + " WHERE v.universe_id = ? AND v.branch_name = 'main' AND v.status = 'ACTIVE'"
                + "   AND m.name = ? AND e.name = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, universeId);
            ps.setString(2, modelName);
            ps.setString(3, elementName);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                String column = rs.getString("column_name");
                String table = rs.getString("table_name");
                if (column == null || column.isBlank() || table == null || table.isBlank()) return null;
                return new Coordinate(rs.getLong("universe_source_id"), table, column,
                        rs.getLong("element_id"), rs.getLong("version_id"));
            }
        }
    }

    private List<OriginRow> loadDbColumnOrigins(JdbcConnection conn) throws Exception {
        List<OriginRow> rows = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT origin_id, universe_id, name, source_ref, retired_at, verdict_at"
                             + " FROM quvi_origin WHERE source_type = 'DB_COLUMN'")) {
            while (rs.next()) {
                String ref = rs.getString("source_ref");
                if (ref == null || ref.isBlank()) continue;
                long universeId = rs.getLong("universe_id");
                if (rs.wasNull()) continue;
                rows.add(new OriginRow(rs.getLong("origin_id"), universeId,
                        rs.getString("name"), ref,
                        rs.getObject("retired_at") != null,
                        rs.getObject("verdict_at") != null));
            }
        }
        return rows;
    }

    @Override
    public String getConfirmationMessage() {
        return "DB_COLUMN origins rebound to physical coordinates";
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
