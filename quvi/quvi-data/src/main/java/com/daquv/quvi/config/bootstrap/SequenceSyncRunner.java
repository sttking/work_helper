package com.daquv.quvi.config.bootstrap;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 앱 시작 시 시퀀스가 데이터보다 뒤처져 있으면 MAX(PK) + INCREMENT_BY 로 보정.
 * 데이터 이관 후 ID 충돌(ORA-00001 / duplicate key)이 발생하는 것을 방지.
 *
 * <p>함정: 판정을 "여유(current - maxId)가 increment 미만인가"로 쓰면 안 된다. 건강한 DB 에서도
 * 여유는 대개 increment 미만이고(= 실행 중인 인스턴스가 블록의 남은 몫을 들고 있는 정상 상태),
 * 그러면 RESTART 가 사실상 매 기동마다 돌아 그 인스턴스가 이미 받아 든 미발급 구간을 다시
 * 발급한다 — 같은 DB 에 인스턴스가 둘 이상이면 두 쪽이 같은 id 를 낸다.
 * 판정은 하나뿐이다: <b>다음에 발급될 id 의 하한이 MAX(PK) 보다 큰가</b> — {@code lowestFutureId*()}.
 *
 * <p>보정값이 max+1 이 아니라 max+increment 인 것도 같은 이유다. Hibernate 6 PooledOptimizer 는
 * nextval 이 준 값 hi 를 블록 <i>상한</i>으로 삼아 [hi - increment + 1, hi] 를 메모리에서 발급하므로,
 * max+1 로 RESTART 하면 발급 풀이 기존 row 영역을 덮는다.
 */
@Slf4j
@Component
@Order(0)
public class SequenceSyncRunner implements ApplicationRunner {

    private final DataSource dataSource;

    @Value("${quvi.sequence-sync.enabled:true}")
    private boolean enabled;

    public SequenceSyncRunner(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    record SeqInfo(String tableName, String pkColumn, String sequenceName) {}

    /**
     * 항상 존재해야 하는 코어 시퀀스 — 없으면 schema drift 이므로 fail-fast 유지. 엔티티가 id 를 받는 시퀀스는 모두 여기 있어야 한다
     * ({@code SequenceSyncCoversEveryEntitySequenceTest} 가 대조한다) — 빠진 테이블은 이관 뒤 첫 insert 가 중복 키로 실패한다.
     *
     * <p>계약: 여기 적은 테이블은 changelog 가 실제로 만드는(그리고 뒤에서 안 지우는) 테이블이어야
     * 한다. 표를 걷는 changeset 을 쓸 때 이 목록에서 함께 빼지 않으면 기동이 막힌다.
     */
    static final List<SeqInfo> CORE_SEQUENCES = List.of(
            new SeqInfo("quvi_column_label", "id", "seq_quvi_column_label"),
            new SeqInfo("quvi_db_connections", "id", "seq_quvi_db_connections"),
            new SeqInfo("quvi_prompt_main", "id", "seq_quvi_prompt_main"),
            new SeqInfo("quvi_response_format_main", "id", "seq_quvi_response_format_main"),
            new SeqInfo("quvi_tool_main", "id", "seq_quvi_tool_main"),
            new SeqInfo("quvi_api_key", "id", "seq_quvi_api_key"),
            new SeqInfo("quvi_eval_case", "id", "seq_quvi_test_sql"),
            new SeqInfo("quvi_code_mapping", "id", "seq_quvi_code_mapping"),
            new SeqInfo("quvi_code_value", "id", "seq_quvi_code_value"),
            new SeqInfo("quvi_code_collection", "id", "seq_quvi_code_collection"),
            new SeqInfo("quvi_code_auto_value", "id", "seq_quvi_code_auto_value"),
            new SeqInfo("quvi_decoding_rule", "id", "seq_quvi_decoding_rule"),
            new SeqInfo("quvi_decoding_rule_param", "id", "seq_quvi_decoding_rule_param"),
            new SeqInfo("quvi_decision_example", "id", "seq_quvi_decision_example"),
            new SeqInfo("quvi_linear_probe_example", "id", "seq_quvi_linear_probe_example"),
            new SeqInfo("quvi_linear_probe_run", "id", "seq_quvi_linear_probe_run"),
            new SeqInfo("quvi_query_guard_rule", "query_guard_rule_id", "seq_quvi_query_guard_rule"),
            new SeqInfo("quvi_decision_example_version", "id", "seq_quvi_decision_example_version"),
            new SeqInfo("quvi_decision_training_run", "id", "seq_quvi_decision_training_run"),
            new SeqInfo("quvi_decision_head", "id", "seq_quvi_decision_head"),
            new SeqInfo("quvi_decision_head_param", "id", "seq_quvi_decision_head_param"),
            new SeqInfo("quvi_column_profile", "id", "seq_quvi_column_profile"),
            new SeqInfo("quvi_column_profile_value", "id", "seq_quvi_column_profile_value"),
            new SeqInfo("quvi_document_query", "id", "seq_quvi_document_query"),
            new SeqInfo("quvi_sql_bookmark", "bookmark_id", "seq_quvi_sql_bookmark"),
            new SeqInfo("quvi_agent_custom_context", "id", "seq_quvi_agent_context"),
            new SeqInfo("quvi_anomaly_alert", "anomaly_alert_id", "seq_quvi_anomaly_alert"),
            new SeqInfo("quvi_audit_log", "audit_log_id", "seq_quvi_audit_log"),
            new SeqInfo("quvi_inquiry_purpose_choice", "id", "seq_quvi_inquiry_purpose_choice"),
            new SeqInfo("quvi_inquiry_purpose_inquiry", "id", "seq_quvi_inquiry_purpose_inquiry"),
            new SeqInfo("quvi_chat_message", "message_id", "seq_quvi_chat_message"),
            new SeqInfo("quvi_chat_user_setting", "setting_id", "seq_quvi_chat_user_setting"),
            new SeqInfo("quvi_chat_voc", "voc_id", "seq_quvi_chat_voc"),
            new SeqInfo("quvi_column_label_candidate", "id", "seq_quvi_col_label_candidate"),
            new SeqInfo("quvi_column_label_evidence", "id", "seq_quvi_col_label_evidence"),
            new SeqInfo("quvi_column_label_history", "column_label_history_id", "seq_quvi_column_label_history"),
            new SeqInfo("quvi_custom_report", "report_id", "seq_quvi_custom_report"),
            new SeqInfo("quvi_dashboard_config", "config_id", "seq_quvi_dashboard_config"),
            new SeqInfo("quvi_document", "document_id", "seq_quvi_origin"),
            new SeqInfo("quvi_written_document_entry", "id", "seq_quvi_document_entry"),
            new SeqInfo("quvi_feedback_event", "event_id", "seq_quvi_feedback_event"),
            new SeqInfo("quvi_guardrail_event", "guardrail_event_id", "seq_quvi_guardrail_event"),
            new SeqInfo("quvi_issue", "issue_id", "seq_quvi_issue"),
            new SeqInfo("quvi_issue_event", "issue_event_id", "seq_quvi_issue_event"),
            new SeqInfo("quvi_issue_link", "issue_link_id", "seq_quvi_issue_link"),
            new SeqInfo("quvi_layer_version", "version_id", "seq_quvi_layer_version"),
            new SeqInfo("quvi_mcp_server", "id", "seq_quvi_mcp_server"),
            new SeqInfo("quvi_node_config", "id", "seq_quvi_node_config"),
            new SeqInfo("quvi_pr_selected_entry", "entry_id", "seq_quvi_pr_selected_entry"),
            new SeqInfo("quvi_retrieval_config", "config_id", "seq_quvi_retrieval_config"),
            new SeqInfo("quvi_role_idp_mapping", "role_idp_mapping_id", "seq_quvi_role_idp_mapping"),
            new SeqInfo("quvi_semantic_column", "column_id", "seq_quvi_semantic_element"),
            new SeqInfo("quvi_semantic_expression", "expression_id", "seq_quvi_semantic_expression"),
            new SeqInfo("quvi_semantic_join", "join_id", "seq_quvi_semantic_join"),
            new SeqInfo("quvi_semantic_table", "table_id", "seq_quvi_semantic_model"),
            new SeqInfo("quvi_semantic_rls", "rls_id", "seq_quvi_semantic_rls"),
            new SeqInfo("quvi_signup_code", "signup_code_id", "seq_quvi_signup_code"),
            new SeqInfo("quvi_sl_table_owner", "sl_table_owner_id", "seq_quvi_sl_model_owner"),
            new SeqInfo("quvi_sl_pr_review", "sl_pr_review_id", "seq_quvi_sl_pr_review"),
            new SeqInfo("quvi_starter_question", "starter_question_id", "seq_quvi_starter_question"),
            new SeqInfo("quvi_eval_run", "id", "seq_quvi_test_run"),
            new SeqInfo("quvi_eval_run_result", "id", "seq_quvi_test_run_result"),
            new SeqInfo("quvi_universe", "universe_id", "seq_quvi_universe"),
            new SeqInfo("quvi_universe_source", "universe_source_id", "seq_quvi_universe_source"),
            new SeqInfo("quvi_user_role", "user_role_id", "seq_quvi_user_role"),
            // Query Guard — quvi.query-guard.enabled 와 무관하게 schema 에 있다. ⛔ template/sql_pool/
            // execution_result/learning_candidate/test_query/gate_log/model_artifact* 를 여기 넣지 말 것 —
            // 테이블이 없어 조회가 실패하고 fail-fast 로 기동이 막힌다.
            new SeqInfo("quvi_query_guard_run", "id", "seq_quvi_yaja_pipeline_run"),
            new SeqInfo("quvi_yaja_sql", "id", "seq_quvi_yaja_sql"),
            new SeqInfo("quvi_yaja_verdict", "id", "seq_quvi_yaja_verdict"),
            new SeqInfo("quvi_yaja_execution", "id", "seq_quvi_yaja_execution"),
            new SeqInfo("quvi_yaja_state_change", "id", "seq_quvi_yaja_state_change"),
            new SeqInfo("quvi_custom_role", "custom_role_id", "seq_quvi_custom_role"),
            new SeqInfo("quvi_custom_role_member", "custom_role_member_id", "seq_quvi_custom_role_member"),
            new SeqInfo("quvi_approval_rule", "approval_rule_id", "seq_quvi_approval_rule"),
            new SeqInfo("quvi_approval_request", "approval_request_id", "seq_quvi_approval_request"),
            new SeqInfo("quvi_pipeline", "pipeline_id", "seq_quvi_pipeline"),
            new SeqInfo("quvi_pipeline_run", "pipeline_run_id", "seq_quvi_pipeline_run"),
            new SeqInfo("quvi_pipeline_object", "pipeline_object_id", "seq_quvi_pipeline_object"),
            new SeqInfo("quvi_pipeline_run_stream", "pipeline_run_stream_id", "seq_quvi_pipeline_run_stream"),
            new SeqInfo("quvi_pipeline_quarantine", "pipeline_quarantine_id", "seq_quvi_pipeline_quarantine"),
            new SeqInfo("quvi_pipeline_cursor", "pipeline_cursor_id", "seq_quvi_pipeline_cursor")
    );

    private enum DbType { ORACLE, POSTGRESQL, MYSQL, MSSQL, UNKNOWN }

    private DbType detectDbType(Connection conn) throws Exception {
        String dbProduct = conn.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
        if (dbProduct.contains("oracle")) return DbType.ORACLE;
        if (dbProduct.contains("postgre")) return DbType.POSTGRESQL;
        if (dbProduct.contains("mysql") || dbProduct.contains("mariadb")) return DbType.MYSQL;
        if (dbProduct.contains("microsoft") || dbProduct.contains("sql server")) return DbType.MSSQL;
        return DbType.UNKNOWN;
    }

    /**
     * 모든 시퀀스를 시도해 실패 목록을 모은 뒤 한 건이라도 실패하면 fail-fast.
     * legitimate skip(빈 테이블, 이미 충분)은 syncSequence() 내부에서 early return으로 처리되므로,
     * 여기 catch에 도달하는 것은 항상 non-routine 실패(스키마 drift, 권한 누락, 코드 버그)다.
     * silent skip하면 ORA-00001이 며칠 뒤 산발적으로 표면화돼 디버깅이 어렵다.
     */
    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!enabled) {
            log.info("[SequenceSync] disabled by quvi.sequence-sync.enabled=false");
            return;
        }
        try (Connection conn = dataSource.getConnection()) {
            DbType dbType = detectDbType(conn);
            if (dbType == DbType.UNKNOWN) {
                String dbProduct = conn.getMetaData().getDatabaseProductName();
                log.warn("[SequenceSync] 미지원 DB ({}) — 시퀀스 동기화 skip", dbProduct);
                return;
            }

            List<String> failures = new ArrayList<>();
            for (SeqInfo seq : CORE_SEQUENCES) {
                try {
                    syncSequence(conn, seq, dbType);
                } catch (Exception e) {
                    log.error("[SequenceSync] {} 보정 실패", seq.sequenceName(), e);
                    failures.add(seq.sequenceName() + " — " + e.getMessage());
                }
            }
            if (!failures.isEmpty()) {
                throw new IllegalStateException(
                        "Sequence sync failed for " + failures.size() + " sequence(s) "
                                + "(PK collision risk if data was migrated): " + failures);
            }
            log.debug("[SequenceSync] sequence sync 완료 ({}개 대상, DB={})", CORE_SEQUENCES.size(), dbType);
        }
    }

    private void syncSequence(Connection conn, SeqInfo seq, DbType dbType) throws Exception {
        long maxId = getMaxId(conn, seq.tableName(), seq.pkColumn());
        if (maxId <= 0) {
            log.debug("[SequenceSync] {} 테이블이 비어 있음 — skip", seq.tableName());
            return;
        }

        switch (dbType) {
            case ORACLE -> syncOracleSequence(conn, seq.sequenceName(), maxId);
            case POSTGRESQL -> syncPostgresSequence(conn, seq.sequenceName(), maxId);
            case MYSQL -> syncMysqlAutoIncrement(conn, seq.tableName(), maxId);
            case MSSQL -> syncMssqlSequence(conn, seq.sequenceName(), maxId);
            default -> {}
        }
    }

    private long getMaxId(Connection conn, String table, String pkColumn) throws Exception {
        String sql = "SELECT COALESCE(MAX(" + pkColumn + "), 0) FROM " + table;
        try (Statement stmt = conn.createStatement(); ResultSet rs = stmt.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    // ── PostgreSQL ──

    private void syncPostgresSequence(Connection conn, String seqName, long maxId) throws Exception {
        long incrementBy = getIncrementByPostgres(conn, seqName);
        PgSeqState state = getStatePostgres(conn, seqName);
        long lowestFutureId = lowestFutureIdPostgres(state.lastValue(), state.isCalled(), incrementBy);
        if (maxId < lowestFutureId) {
            log.debug("[SequenceSync] {} 정상 (maxId={}, 다음 발급 하한={}, last_value={}, is_called={}, increment={})",
                    seqName, maxId, lowestFutureId, state.lastValue(), state.isCalled(), incrementBy);
            return;
        }
        long desired = maxId + incrementBy;
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("ALTER SEQUENCE " + seqName + " RESTART WITH " + desired);
        }
        log.warn("[SequenceSync] {} 이 데이터보다 뒤처짐 — RESTART WITH {} "
                        + "(maxId={}, last_value={}, is_called={}, increment={})",
                seqName, desired, maxId, state.lastValue(), state.isCalled(), incrementBy);
    }

    record PgSeqState(long lastValue, boolean isCalled) {}

    /**
     * 다음에 발급될 id 중 가장 작은 값.
     *
     * <p>계약: {@code lastValue}/{@code isCalled} 는 PostgreSQL 시퀀스 행의 동명 컬럼 그대로.
     * is_called=false(= RESTART 직후) 면 다음 nextval 이 lastValue 를 그대로 돌려주므로 하한이
     * 한 블록 더 내려간다.
     */
    static long lowestFutureIdPostgres(long lastValue, boolean isCalled, long incrementBy) {
        long nextValue = isCalled ? lastValue + incrementBy : lastValue;
        return nextValue - incrementBy + 1;
    }

    private PgSeqState getStatePostgres(Connection conn, String seqName) throws Exception {
        // pg_sequences 에는 is_called 이 없어 시퀀스 릴레이션을 직접 읽는다.
        String sql = "SELECT last_value, is_called FROM " + seqName;
        try (Statement stmt = conn.createStatement(); ResultSet rs = stmt.executeQuery(sql)) {
            return rs.next() ? new PgSeqState(rs.getLong(1), rs.getBoolean(2)) : new PgSeqState(0, true);
        }
    }

    private long getIncrementByPostgres(Connection conn, String seqName) throws Exception {
        String sql = "SELECT increment_by FROM pg_sequences WHERE sequencename = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, seqName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 1L;
            }
        }
    }

    // ── Oracle 12c 호환: increment-by-gap 패턴 ──

    private void syncOracleSequence(Connection conn, String seqName, long maxId) throws Exception {
        String upperSeq = seqName.toUpperCase(Locale.ROOT);
        OracleSeqState state = getStateOracle(conn, upperSeq);
        long originalIncrement = state.incrementBy();
        long lowestFutureId = lowestFutureIdOracle(state.lastNumber(), state.cacheSize(), originalIncrement);
        if (maxId < lowestFutureId) {
            log.debug("[SequenceSync] {} 정상 (maxId={}, 다음 발급 하한={}, last_number={}, cache={}, increment={})",
                    upperSeq, maxId, lowestFutureId, state.lastNumber(), state.cacheSize(), originalIncrement);
            return;
        }

        long desired = maxId + originalIncrement;

        // NEXTVAL 은 여기서만 태운다 — 정상 기동에서도 호출하면 매 기동 블록을 하나씩 버린다.
        long curr;
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT " + upperSeq + ".NEXTVAL FROM DUAL")) {
            rs.next();
            curr = rs.getLong(1);
        }

        if (curr >= desired) {
            log.debug("[SequenceSync] {} 이미 충분 (current={}, desired={}, increment={})",
                    upperSeq, curr, desired, originalIncrement);
            return;
        }
        log.warn("[SequenceSync] {} 이 데이터보다 뒤처짐 — 보정 (maxId={}, current={}, desired={}, increment={})",
                upperSeq, maxId, curr, desired, originalIncrement);

        long gap = desired - curr - 1;
        if (gap > 0) {
            stepOracleSequenceByGap(conn, upperSeq, gap, originalIncrement);
        }
        log.debug("[SequenceSync] {} → 보정 완료 (was {}, desired {}, increment={})",
                upperSeq, curr, desired, originalIncrement);
    }

    /**
     * 계약: 첫 ALTER 가 성공했으면 NEXTVAL 이 실패해도 INCREMENT 를 {@code originalIncrement} 로 되돌린다.
     * Oracle DDL 은 자동 커밋이라, 되돌리지 않으면 시퀀스가 INCREMENT BY gap 으로 남아 이후 모든
     * 인스턴스의 NEXTVAL 이 gap 씩 뛴다.
     */
    static void stepOracleSequenceByGap(Connection conn, String upperSeq, long gap, long originalIncrement)
            throws Exception {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("ALTER SEQUENCE " + upperSeq + " INCREMENT BY " + gap);
        }
        Exception failure = null;
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT " + upperSeq + ".NEXTVAL FROM DUAL")) {
            rs.next();
        } catch (Exception e) {
            failure = e;
            throw e;
        } finally {
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("ALTER SEQUENCE " + upperSeq + " INCREMENT BY " + originalIncrement);
            } catch (Exception restoreFailure) {
                log.error("[SequenceSync] {} INCREMENT 복귀 실패 — INCREMENT BY {} 로 남아 있다. "
                                + "수동 복구: ALTER SEQUENCE {} INCREMENT BY {}",
                        upperSeq, gap, upperSeq, originalIncrement, restoreFailure);
                if (failure == null) {
                    throw restoreFailure;
                }
                failure.addSuppressed(restoreFailure);
            }
        }
    }

    record OracleSeqState(long incrementBy, long lastNumber, long cacheSize) {}

    /**
     * 다음에 발급될 id 중 가장 작은 값(하한).
     *
     * <p>계약: {@code lastNumber}/{@code cacheSize} 는 {@code USER_SEQUENCES} 의 동명 컬럼 그대로.
     * LAST_NUMBER 는 "디스크에 쓴 마지막 값" = 캐시에 올린 값 중 최대라서 실제 다음 발급값보다
     * 클 수 있다. 캐시가 n 개면 다음 nextval 은 {@code lastNumber - (n-1)*increment} 까지
     * 내려갈 수 있으므로 그 최악을 하한으로 잡는다(NOCACHE=0 이면 lastNumber 자신).
     */
    static long lowestFutureIdOracle(long lastNumber, long cacheSize, long incrementBy) {
        long nextValueFloor = lastNumber - Math.max(cacheSize - 1, 0) * incrementBy;
        return nextValueFloor - incrementBy + 1;
    }

    private OracleSeqState getStateOracle(Connection conn, String upperSeqName) throws Exception {
        String sql = "SELECT INCREMENT_BY, LAST_NUMBER, CACHE_SIZE FROM USER_SEQUENCES WHERE SEQUENCE_NAME = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, upperSeqName);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalStateException("Oracle sequence not found: " + upperSeqName);
                }
                return new OracleSeqState(rs.getLong(1), rs.getLong(2), rs.getLong(3));
            }
        }
    }

    // ── MySQL / MariaDB: AUTO_INCREMENT ──

    private void syncMysqlAutoIncrement(Connection conn, String tableName, long maxId) throws Exception {
        long desired = maxId + 1;
        long current = getCurrentAutoIncrement(conn, tableName);
        if (current >= desired) {
            log.debug("[SequenceSync] {} AUTO_INCREMENT 이미 충분 (current={}, desired={})",
                    tableName, current, desired);
            return;
        }
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("ALTER TABLE " + tableName + " AUTO_INCREMENT = " + desired);
        }
        log.warn("[SequenceSync] {} AUTO_INCREMENT 가 데이터보다 뒤처짐 — AUTO_INCREMENT = {} (maxId={}, current={})",
                tableName, desired, maxId, current);
    }

    private long getCurrentAutoIncrement(Connection conn, String tableName) throws Exception {
        String sql = "SELECT AUTO_INCREMENT FROM information_schema.TABLES"
                + " WHERE TABLE_NAME = '" + tableName + "' AND TABLE_SCHEMA = DATABASE()";
        try (Statement stmt = conn.createStatement(); ResultSet rs = stmt.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    // ── MSSQL ──

    /**
     * 함정: {@code sys.sequences.current_value} 는 "마지막으로 발급한 값"인데 RESTART 직후에는
     * "아직 발급 안 한 시작값"이라 둘을 구분할 플래그가 없다(PostgreSQL 의 is_called 에 해당하는
     * 것이 없다). 전자로 읽는다 — 후자로 읽으면 정상 상태에서도 보정이 돌아 실행 중인 인스턴스가
     * 들고 있는 블록을 다시 발급한다(이 클래스 doc 의 사고).
     */
    private void syncMssqlSequence(Connection conn, String seqName, long maxId) throws Exception {
        long incrementBy = getIncrementByMssql(conn, seqName);
        long current = getCurrentValueMssql(conn, seqName);
        if (maxId <= current) {
            log.debug("[SequenceSync] {} 정상 (maxId={}, current={}, increment={})",
                    seqName, maxId, current, incrementBy);
            return;
        }
        long desired = maxId + incrementBy;
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("ALTER SEQUENCE " + seqName + " RESTART WITH " + desired);
        }
        log.warn("[SequenceSync] {} 이 데이터보다 뒤처짐 — RESTART WITH {} (maxId={}, current={}, increment={})",
                seqName, desired, maxId, current, incrementBy);
    }

    private long getCurrentValueMssql(Connection conn, String seqName) throws Exception {
        String sql = "SELECT current_value FROM sys.sequences WHERE name = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, seqName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        }
    }

    private long getIncrementByMssql(Connection conn, String seqName) throws Exception {
        String sql = "SELECT increment FROM sys.sequences WHERE name = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, seqName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 1L;
            }
        }
    }
}
