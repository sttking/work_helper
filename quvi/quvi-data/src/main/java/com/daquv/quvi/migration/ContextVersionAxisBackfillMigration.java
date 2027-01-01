package com.daquv.quvi.migration;

import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.SetupException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import liquibase.structure.core.Column;
import lombok.extern.slf4j.Slf4j;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * prompt·tool·response format·전역 custom context 를 전역 단일 행에서 <b>version 마다 한 행</b>으로 편다
 * — overlay 모델이 없어지고 이 넷이 SL 핵심과 같은 branch 모델을 쓴다.
 *
 * <p>사상은 곱이다: {@code 전역 행 × 살아 있는 LayerVersion}. main 커밋은 전부(ACTIVE·MERGED) 대상인데,
 * active main 에만 넣으면 과거 커밋의 행이 0 건이 되어 그 커밋으로 revert 하는 순간 새 main 이 prompt
 * 없이 태어나기 때문이다. 과거 커밋에 들어가는 값은 <b>이관 시점의 전역 행</b>이지 그 커밋 당시의
 * 값이 아니다 — 복원할 원본이 존재하지 않는다.
 *
 * <p>branch 는 전역 행이 아니라 <b>전역 행 + 그 branch 오버레이</b>가 정답이다. 오버레이가 작업본이라
 * 단순 복사는 작업자가 branch 에서 한 편집을 지운다.
 *
 * <p>펼친 뒤 <b>원본 전역 행을 지운다</b> — 같은 changeset 안에서 한다. 이 릴리스의 코드는 이미
 * version 축으로만 읽으므로 전역 행은 배포 순간부터 아무도 안 보는 사본이다. 절단이 같은 트랜잭션
 * 안이라 복사가 실패하면 삭제도 함께 되돌아가고, 그래서 뒤따르는 changeset 이 NOT NULL 을 걸 수 있다.
 *
 * <p><b>단 대상 version 이 하나도 없으면 지우지 않는다</b> — 그때 전역 행은 유일한 사본이다. 그 상태는
 * Universe 재-anchoring(v2.9.4·v2.9.6)을 지난 배포에서는 나올 수 없지만, 나온다면 데이터를 잃는 것보다
 * 남기는 쪽이 낫다.
 *
 * <p>계약 — 재실행해도 결과가 같다({@code version_id IS NULL} 인 원본만 읽고, 이미 채워진 (version, 이름)
 * 조합은 건너뛴다). 원본이 이미 지워진 두 번째 실행은 복사할 것도 지울 것도 없다.
 *
 * <p>⚠️ 개인 소유 custom context({@code owner_type='USER'})는 대상이 아니다. 사용자에 매달린 행이라
 * version 축에 넣으면 두 축이 서로를 부정한다 — 그쪽은 {@code version_id} 가 NULL 인 채로 산다.
 *
 * <p>id 는 컬럼 DEFAULT(시퀀스)에 맡긴다 — NEXTVAL 문법이 dialect 마다 갈린다. 채번된 id 는
 * 업무키로 되읽어 확보한다(전역 유일성 제약은 이 시점에 이미 걷혀 있고 새 제약은 아직 안 걸렸으므로,
 * (version, 업무키) 조합은 이 마이그레이션 안에서 단건이다).
 *
 * <p>⚠️ <b>행마다 SQL 을 쏘면 안 된다.</b> 바깥 루프가 도는 LayerVersion 은 universe 마다의 main 커밋
 * <i>이력 전체</i>라 수백이 되고, {@code version_id} 색인은 이 changeset <b>뒤에</b> 생긴다. 즉 여기서
 * 쏘는 모든 조회가 커져 가는 표의 full scan 이고 비용이 version 수의 제곱으로 붙는다. 그래서 복사·되읽기·
 * 오버레이 조회는 version 당 <b>한 방</b>이고 본문 복사는 batch 다.
 */
@Slf4j
public class ContextVersionAxisBackfillMigration implements CustomTaskChange {

    private static final String PROMPT = "quvi_prompt_main";
    private static final String TOOL = "quvi_tool_main";
    private static final String RF = "quvi_response_format_main";
    private static final String CONTEXT = "quvi_agent_custom_context";
    private static final String TEXT_STORE = "quvi_text_store";

    private static final String GLOBAL_ONLY = " AND s.owner_type = 'GLOBAL' AND t.owner_type = 'GLOBAL'";

    private int promptRows;
    private int toolRows;
    private int rfRows;
    private int contextRows;
    private int retired;

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            List<Long> targets = targetVersionIds(conn);
            if (targets.isEmpty()) {
                // Universe 가 아직 없는 배포 — 전역 행은 그대로 두고, 최초 Universe 생성이 심는다.
                log.info("[ContextVersionAxis] 대상 LayerVersion 이 없다 — 백필 없음");
                return;
            }

            // `schema` 는 MySQL 예약어다 — dialect 별 인용은 Liquibase 가 안다.
            String schemaCol = database.escapeObjectName("schema", Column.class);

            for (Long versionId : targets) {
                promptRows += backfillPrompts(conn, versionId);
                toolRows += backfillTools(conn, versionId);
                rfRows += backfillResponseFormats(conn, schemaCol, versionId);
                contextRows += backfillGlobalContexts(conn, versionId);
            }

            retireGlobalSources(conn);

            log.info("[ContextVersionAxis] 완료 — versions={}, prompt={}, tool={}, responseFormat={}, "
                    + "globalContext={}, 원본 절단={}건",
                    targets.size(), promptRows, toolRows, rfRows, contextRows, retired);
        } catch (Exception e) {
            throw new CustomChangeException("Failed to spread context rows onto the version axis", e);
        }
    }

    /**
     * main 커밋 전부(ACTIVE·MERGED — 되돌리기 대상이라 과거도 채워야 한다) + 살아 있는 branch.
     * CLOSED branch 는 제외한다 — 그 작업본은 이미 버려졌고 오버레이 테이블과 함께 사라진다.
     */
    private List<Long> targetVersionIds(JdbcConnection conn) throws Exception {
        List<Long> ids = new ArrayList<>();
        String sql = "SELECT version_id FROM quvi_layer_version"
                + " WHERE branch_name = 'main' OR status IN ('ACTIVE', 'PR_OPEN')"
                + " ORDER BY version_id";
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) ids.add(rs.getLong(1));
        }
        return ids;
    }

    // ===== prompt — 본문이 text_store 에 산다 =====

    private int backfillPrompts(JdbcConnection conn, long versionId) throws Exception {
        String insert = "INSERT INTO " + PROMPT
                + " (prompt_name, description, status, created_at, updated_at, version_id)"
                + " SELECT m.prompt_name, m.description, m.status, m.created_at, m.updated_at, ?"
                + " FROM " + PROMPT + " m"
                + " WHERE m.version_id IS NULL"
                + " AND NOT EXISTS (SELECT 1 FROM " + PROMPT + " t"
                + "   WHERE t.version_id = ? AND t.prompt_name = m.prompt_name"
                + "   AND t.description = m.description)";
        int copied = execute(conn, insert, versionId, versionId);

        copyAgentTypes(conn, PROMPT, "quvi_prompt_pipeline_type", "prompt_id", versionId,
                "prompt_name", "description");
        copyTexts(conn,
                copiedIds(conn, PROMPT, "", versionId, "prompt_name", "description"),
                overlayIds(conn, "quvi_prompt_branch", versionId),
                "PROMPT_BRANCH", "PROMPT_MAIN", "content");
        return copied;
    }

    // ===== tool / response format — 오버레이가 컬럼에 산다 =====

    /**
     * 오버레이 값이 NULL 이면 main 값을 쓴다(COALESCE). branch 가 명시적으로 비운 경우와 구별되지
     * 않지만, fork 가 main 값을 채워 만드는 행이라 실제로 NULL 인 오버레이는 값이 없는 것에 가깝다.
     */
    private int backfillTools(JdbcConnection conn, long versionId) throws Exception {
        String insert = "INSERT INTO " + TOOL
                + " (tool_name, description, parameters, status, created_at, updated_at, version_id)"
                + " SELECT m.tool_name, COALESCE(b.description, m.description),"
                + "        COALESCE(b.parameters, m.parameters), m.status, m.created_at, m.updated_at, ?"
                + " FROM " + TOOL + " m"
                + " LEFT JOIN quvi_tool_branch b ON b.main_id = m.id AND b.version_id = ?"
                + " WHERE m.version_id IS NULL"
                + " AND NOT EXISTS (SELECT 1 FROM " + TOOL + " t"
                + "   WHERE t.version_id = ? AND t.tool_name = m.tool_name)";
        int copied = execute(conn, insert, versionId, versionId, versionId);
        copyAgentTypes(conn, TOOL, "quvi_tool_pipeline_type", "tool_id", versionId, "tool_name");
        return copied;
    }

    private int backfillResponseFormats(JdbcConnection conn, String schemaCol, long versionId)
            throws Exception {
        String insert = "INSERT INTO " + RF
                + " (format_name, description, " + schemaCol + ", status, created_at, updated_at, version_id)"
                + " SELECT m.format_name, COALESCE(b.description, m.description),"
                + "        COALESCE(b." + schemaCol + ", m." + schemaCol + "), m.status,"
                + "        m.created_at, m.updated_at, ?"
                + " FROM " + RF + " m"
                + " LEFT JOIN quvi_response_format_branch b ON b.main_id = m.id AND b.version_id = ?"
                + " WHERE m.version_id IS NULL"
                + " AND NOT EXISTS (SELECT 1 FROM " + RF + " t"
                + "   WHERE t.version_id = ? AND t.format_name = m.format_name)";
        int copied = execute(conn, insert, versionId, versionId, versionId);
        copyAgentTypes(conn, RF, "quvi_response_format_pipeline_type", "response_format_id",
                versionId, "format_name");
        return copied;
    }

    // ===== 전역 custom context — 본문이 text_store, 상태·설명이 오버레이 컬럼 =====

    private int backfillGlobalContexts(JdbcConnection conn, long versionId) throws Exception {
        String insert = "INSERT INTO " + CONTEXT
                + " (owner_type, owner_key, kind, scope, title, description, priority, status,"
                + "  created_by, created_at, updated_at, version_id)"
                + " SELECT m.owner_type, m.owner_key, m.kind, m.scope, m.title,"
                + "        COALESCE(b.description, m.description), m.priority,"
                + "        COALESCE(b.status, m.status), m.created_by, m.created_at, m.updated_at, ?"
                + " FROM " + CONTEXT + " m"
                + " LEFT JOIN quvi_agent_custom_context_branch b"
                + "        ON b.main_id = m.id AND b.version_id = ?"
                + " WHERE m.version_id IS NULL AND m.owner_type = 'GLOBAL'"
                + " AND NOT EXISTS (SELECT 1 FROM " + CONTEXT + " t"
                + "   WHERE t.version_id = ? AND t.owner_key = m.owner_key"
                + "   AND (t.title = m.title OR (t.title IS NULL AND m.title IS NULL)))";
        int copied = execute(conn, insert, versionId, versionId, versionId);

        copyTexts(conn,
                copiedIds(conn, CONTEXT, GLOBAL_ONLY, versionId, "owner_key", "title"),
                overlayIds(conn, "quvi_agent_custom_context_branch", versionId),
                "AGENT_CUSTOM_CONTEXT_BRANCH", "AGENT_CUSTOM_CONTEXT", "body");
        return copied;
    }

    // ===== 원본 절단 =====

    /**
     * 펼치기가 끝난 전역 행과 그 부속(pipeline type 링크·text_store 본문)을 지운다.
     *
     * <p>부속을 먼저 지운다 — 행이 먼저 사라지면 부속을 찾을 키를 잃는다. 참조무결성은 app 이 단독
     * 소유하므로 저장소 연쇄 삭제에 기대지 않는다. 여기서 말하는 부속에는 <b>오버레이 행</b>도 든다:
     * 그 표는 006 이 걷지만 그건 이 changeset 뒤라, 이 시점에는 아직 main 을 FK 로 물고 있다.
     *
     * <p>개인 소유 custom context 는 대상이 아니다 — 그쪽은 {@code version_id} 가 NULL 인 것이 정상이다.
     */
    private void retireGlobalSources(JdbcConnection conn) throws Exception {
        List<Long> prompts = globalIds(conn, PROMPT, "");
        List<Long> tools = globalIds(conn, TOOL, "");
        List<Long> rfs = globalIds(conn, RF, "");
        List<Long> contexts = globalIds(conn, CONTEXT, " AND owner_type = 'GLOBAL'");

        deleteText(conn, "PROMPT_MAIN", prompts);
        deleteText(conn, "AGENT_CUSTOM_CONTEXT", contexts);
        deleteChildren(conn, "quvi_prompt_pipeline_type", "prompt_id", prompts);
        deleteChildren(conn, "quvi_tool_pipeline_type", "tool_id", tools);
        deleteChildren(conn, "quvi_response_format_pipeline_type", "response_format_id", rfs);

        // 오버레이 행도 자식이다 — main_id 로 FK 를 든다(fk_quvi_prompt_branch_main 계열). 표 자체는
        // 006 이 걷지만 그건 이 changeset 뒤라, 여기서 안 지우면 아래 main 삭제가 FK 위반으로 선다.
        // 오버레이 본문(text_store)의 키를 여기서 잃지만 006 은 entity_type 으로 지우므로 상관없다.
        deleteChildren(conn, "quvi_prompt_branch", "main_id", prompts);
        deleteChildren(conn, "quvi_tool_branch", "main_id", tools);
        deleteChildren(conn, "quvi_response_format_branch", "main_id", rfs);
        deleteChildren(conn, "quvi_agent_custom_context_branch", "main_id", contexts);

        retired += deleteRows(conn, PROMPT, prompts);
        retired += deleteRows(conn, TOOL, tools);
        retired += deleteRows(conn, RF, rfs);
        retired += deleteRows(conn, CONTEXT, contexts);
    }

    private void deleteText(JdbcConnection conn, String entityType, List<Long> ids) throws Exception {
        if (ids.isEmpty()) return;
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM " + TEXT_STORE
                + " WHERE entity_type = ? AND entity_id = ?")) {
            for (Long id : ids) {
                ps.setString(1, entityType);
                ps.setString(2, String.valueOf(id));
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private void deleteChildren(JdbcConnection conn, String table, String fk, List<Long> ids)
            throws Exception {
        if (ids.isEmpty()) return;
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM " + table + " WHERE " + fk + " = ?")) {
            for (Long id : ids) {
                ps.setLong(1, id);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private int deleteRows(JdbcConnection conn, String table, List<Long> ids) throws Exception {
        if (ids.isEmpty()) return 0;
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM " + table + " WHERE id = ?")) {
            for (Long id : ids) {
                ps.setLong(1, id);
                ps.addBatch();
            }
            int deleted = 0;
            for (int affected : ps.executeBatch()) {
                // batch 는 건수 대신 SUCCESS_NO_INFO 를 줄 수 있다 — 그때는 시도한 만큼으로 센다.
                deleted += affected < 0 ? 1 : affected;
            }
            return deleted;
        }
    }

    // ===== 공용 =====

    private List<Long> globalIds(JdbcConnection conn, String table, String extraFilter) throws Exception {
        List<Long> ids = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT id FROM " + table
                     + " WHERE version_id IS NULL" + extraFilter + " ORDER BY id")) {
            while (rs.next()) ids.add(rs.getLong(1));
        }
        return ids;
    }

    /**
     * 업무키로 짝지은 {@code 원본 id → 복사본 id}. NULL 인 키 컬럼도 같은 값으로 친다 — {@code title}
     * 처럼 nullable 인 키를 {@code =} 로만 비교하면 매번 안 맞아 재실행이 행을 다시 만든다.
     */
    private Map<Long, Long> copiedIds(JdbcConnection conn, String table, String extraFilter,
                                      long versionId, String... keyColumns) throws Exception {
        StringBuilder sql = new StringBuilder("SELECT s.id, t.id FROM ")
                .append(table).append(" s, ").append(table).append(" t")
                .append(" WHERE s.version_id IS NULL AND t.version_id = ?").append(extraFilter);
        for (String c : keyColumns) {
            sql.append(" AND (t.").append(c).append(" = s.").append(c)
                    .append(" OR (t.").append(c).append(" IS NULL AND s.").append(c).append(" IS NULL))");
        }
        Map<Long, Long> ids = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            ps.setLong(1, versionId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) ids.put(rs.getLong(1), rs.getLong(2));
            }
        }
        return ids;
    }

    /** {@code main_id → 오버레이 id}. */
    private Map<Long, Long> overlayIds(JdbcConnection conn, String branchTable, long versionId)
            throws Exception {
        Map<Long, Long> ids = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT main_id, id FROM " + branchTable + " WHERE version_id = ?")) {
            ps.setLong(1, versionId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) ids.put(rs.getLong(1), rs.getLong(2));
            }
        }
        return ids;
    }

    /**
     * 오버레이가 있으면 그 본문을, 없으면 전역 본문을 복사본 밑으로 옮긴다.
     *
     * <p>text_store 는 대리키가 없어(복합 PK) 시퀀스 없이 그대로 복사된다. 원본 id 가 문자열 컬럼이라
     * 조인 대신 batch 로 돈다 — id 를 SQL 에서 문자열로 캐스팅하는 문법이 dialect 마다 갈린다.
     */
    private void copyTexts(JdbcConnection conn, Map<Long, Long> copies, Map<Long, Long> overlays,
                           String overlayType, String mainType, String field) throws Exception {
        if (copies.isEmpty()) return;
        String sql = "INSERT INTO " + TEXT_STORE + " (entity_type, entity_id, field_name, seq, content)"
                + " SELECT ?, ?, field_name, seq, content FROM " + TEXT_STORE
                + " WHERE entity_type = ? AND entity_id = ? AND field_name = ?"
                + " AND NOT EXISTS (SELECT 1 FROM " + TEXT_STORE + " d"
                + "   WHERE d.entity_type = ? AND d.entity_id = ? AND d.field_name = ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (Map.Entry<Long, Long> copy : copies.entrySet()) {
                Long overlayId = overlays.get(copy.getKey());
                String sourceType = overlayId != null ? overlayType : mainType;
                String sourceId = String.valueOf(overlayId != null ? overlayId : copy.getKey());
                String targetId = String.valueOf(copy.getValue());
                ps.setString(1, mainType);
                ps.setString(2, targetId);
                ps.setString(3, sourceType);
                ps.setString(4, sourceId);
                ps.setString(5, field);
                ps.setString(6, mainType);
                ps.setString(7, targetId);
                ps.setString(8, field);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** 복사본의 새 id 를 하나씩 되읽지 않고 업무키로 짝지어 링크를 옮긴다. */
    private void copyAgentTypes(JdbcConnection conn, String table, String junction, String fk,
                                   long versionId, String... keyColumns) throws Exception {
        StringBuilder sql = new StringBuilder("INSERT INTO ").append(junction)
                .append(" (").append(fk).append(", pipeline_type)")
                .append(" SELECT t.id, j.pipeline_type")
                .append(" FROM ").append(table).append(" t, ").append(table).append(" s, ")
                .append(junction).append(" j")
                .append(" WHERE t.version_id = ? AND s.version_id IS NULL AND j.")
                .append(fk).append(" = s.id");
        for (String c : keyColumns) {
            sql.append(" AND t.").append(c).append(" = s.").append(c);
        }
        sql.append(" AND NOT EXISTS (SELECT 1 FROM ").append(junction)
                .append(" d WHERE d.").append(fk).append(" = t.id)");
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            ps.setLong(1, versionId);
            ps.executeUpdate();
        }
    }

    private int execute(JdbcConnection conn, String sql, long... params) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setLong(i + 1, params[i]);
            return ps.executeUpdate();
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "Context rows spread onto the version axis — prompt=" + promptRows + ", tool=" + toolRows
                + ", responseFormat=" + rfRows + ", globalContext=" + contextRows + ", retired=" + retired;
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
