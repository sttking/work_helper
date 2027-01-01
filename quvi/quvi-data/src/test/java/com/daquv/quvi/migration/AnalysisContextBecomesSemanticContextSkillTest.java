package com.daquv.quvi.migration;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.fixture.LiquibaseApply;
import com.daquv.quvi.service.agentcustomcontext.CustomContextNodes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextAgentTypes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.lockservice.LockServiceFactory;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Analytic Layer 를 걷어도 Analysis Context 에 담긴 분석 의도는 같은 version 의 Semantic Context 로
 * 남는다. Analysis Context 하나는 같은 version 의 켜진 Universe 소유 Skill 하나가 되고, 그 Skill 은 실행이 읽는 배선으로
 * NL2SQL 의 SQL_AGENT 에 실린다. 적용 조건은 설명 전부(500자 안이면)이거나 첫 문장이고, 그때 잘린 설명은 본문 맨 앞에
 * 온다. 본문은 묶는 기준·재는 값·우선순위 순 축을 그 version 의 지금 이름의 인용으로 적고, 풀리지 않는 참조는 글자와
 * {@code (삭제됨)} 으로 남긴다. 이름이 이미 있으면 꼬리표가 붙는다. 그 뒤 Analytic Layer 표는 사라진다.
 *
 * <p>master 전체가 아니라 이 version 파일만 적용한다 — 걷히기 전의 형상은 손으로 세운다.
 */
class AnalysisContextBecomesSemanticContextSkillTest {

    private static final String CHANGELOG = "db/changelog/v2.17.0/db.changelog-v2.17.0.xml";
    private static final TypeReference<Map<String, List<String>>> SCOPE = new TypeReference<>() {};

    @Test
    @DisplayName("Analysis Context 하나가 같은 version 의 켜진 Skill 하나가 되어 SQL_AGENT 에 실리고, 표는 사라진다")
    void eachAnalysisContextBecomesOneLoadedSkillInItsVersion() throws Exception {
        try (Connection conn = DriverManager.getConnection(
                "jdbc:h2:mem:analytic_layer_to_semantic_context;DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "")) {
            createShape(conn);
            exec(conn, "INSERT INTO quvi_layer_version VALUES (1000, 1, 'main'), (1001, 1, 'feature')");
            for (long v : new long[]{1000, 1001}) {
                exec(conn, "INSERT INTO quvi_semantic_model VALUES (5, " + v + ", '주문', 't_orders'),"
                        + " (6, " + v + ", NULL, 't_region')");
                exec(conn, "INSERT INTO quvi_semantic_element VALUES (50, " + v + ", 5, '고객번호', 'cust_no'),"
                        + " (51, " + v + ", 5, '주문일', 'ord_dt'), (60, " + v + ", 6, '', 'region_cd')");
                exec(conn, "INSERT INTO quvi_semantic_expression VALUES (70, " + v + ", '총매출')");
                exec(conn, "INSERT INTO quvi_analytic_ref VALUES (1, " + v + ", 'ELEMENT', 50), (2, " + v
                        + ", 'EXPRESSION', 70), (3, " + v + ", 'ELEMENT', 51), (4, " + v + ", 'ELEMENT', 60),"
                        + " (5, " + v + ", 'ELEMENT', 99)");
            }
            String longDescription = "고객별 매출의 월 변동을 본다. " + "x".repeat(600);
            exec(conn, "INSERT INTO quvi_analysis_context VALUES (10, 1000, '매출 분석', '" + longDescription + "'),"
                    + " (11, 1000, '짧은 분석', '지역별 매출을 비교할 때'), (10, 1001, '매출 분석', '짧은 설명')");
            exec(conn, "INSERT INTO quvi_analysis_context_anchor VALUES (1, 1000, 10, 1), (1, 1001, 10, 1)");
            exec(conn, "INSERT INTO quvi_analysis_context_measure VALUES (1, 1000, 10, 2, 0), (2, 1000, 10, 5, 1),"
                    + " (1, 1001, 10, 2, 0)");
            exec(conn, "INSERT INTO quvi_analysis_axis VALUES (1, 1000, 10, 4, '지역 코드별로 먼저 본다', 1, 'N'),"
                    + " (2, 1000, 10, 3, NULL, 0, 'Y')");
            // 이미 같은 이름의 Universe 항목이 있는 version — 옮긴 Skill 은 꼬리표를 단다.
            exec(conn, "INSERT INTO quvi_agent_custom_context (version_id, owner_type, owner_key, kind, title,"
                    + " description, priority, status, created_by, created_at) VALUES (1001, 'UNIVERSE', '*',"
                    + " 'MEMORY', '매출 분석', NULL, 0, 'ACTIVE', 'op', CURRENT_TIMESTAMP)");

            apply(conn);

            assertThat(rows(conn, "SELECT version_id || ':' || title || ':' || kind || ':' || status || ':' || created_by"
                    + " FROM quvi_agent_custom_context WHERE created_by = '"
                    + AnalyticLayerToSemanticContextMigration.CREATED_BY + "' ORDER BY version_id, title"))
                    .containsExactly(
                            "1000:매출 분석:SKILL:ACTIVE:" + AnalyticLayerToSemanticContextMigration.CREATED_BY,
                            "1000:짧은 분석:SKILL:ACTIVE:" + AnalyticLayerToSemanticContextMigration.CREATED_BY,
                            "1001:매출 분석 (Analytic Layer):SKILL:ACTIVE:"
                                    + AnalyticLayerToSemanticContextMigration.CREATED_BY);

            assertThat(row(conn, "SELECT description FROM quvi_agent_custom_context"
                    + " WHERE version_id = 1000 AND title = '짧은 분석'"))
                    .as("500자 안의 설명은 그대로 적용 조건이 된다")
                    .isEqualTo("지역별 매출을 비교할 때");
            assertThat(row(conn, "SELECT description FROM quvi_agent_custom_context"
                    + " WHERE version_id = 1000 AND title = '매출 분석'"))
                    .as("넘치면 첫 문장만")
                    .isEqualTo("고객별 매출의 월 변동을 본다.");

            String body = body(conn, 1000, "매출 분석");
            assertThat(body).as("잘린 설명은 본문 맨 앞에 전부 온다").startsWith(longDescription);
            assertThat(body).contains("## 묶는 기준\n- [[주문.고객번호]]")
                    .contains("## 재는 값\n- [[총매출]]\n- Semantic Column #99 (삭제됨)")
                    .contains("## 쪼개 보는 축 (우선순위 순)\n1. [[주문.주문일]] (시간 축)\n2. [[t_region.region_cd]]\n"
                            + "   전략: 지역 코드별로 먼저 본다")
                    .doesNotContain("Anchor").doesNotContain("Measure").doesNotContain("Axis");
            assertThat(body(conn, 1001, "매출 분석 (Analytic Layer)"))
                    .isEqualTo("## 묶는 기준\n- [[주문.고객번호]]\n\n## 재는 값\n- [[총매출]]");

            for (long v : new long[]{1000, 1001}) {
                Map<String, List<String>> types = scope(conn, v, "customContexts");
                Map<String, List<String>> nodes = scope(conn, v, "customContextNodes");
                for (String title : rows(conn, "SELECT title FROM quvi_agent_custom_context WHERE version_id = " + v
                        + " AND created_by = '" + AnalyticLayerToSemanticContextMigration.CREATED_BY + "'")) {
                    CustomContextScope loaded = new CustomContextScope(
                            CustomContextAgentTypes.parse(String.join(",", types.get(title))),
                            CustomContextNodes.parse(String.join(",", nodes.get(title))));
                    AgentCustomContext item = AgentCustomContext.builder()
                            .ownerType(AgentCustomContextOwnerType.UNIVERSE).title(title).build();
                    assertThat(SemanticContexts.isItem(item, loaded))
                            .as("실행이 읽는 배선 그대로 SQL_AGENT 에 실려야 Semantic Context 다: %s", title).isTrue();
                }
            }

            for (String table : List.of("QUVI_ANALYSIS_CONTEXT", "QUVI_ANALYSIS_CONTEXT_ANCHOR",
                    "QUVI_ANALYSIS_CONTEXT_MEASURE", "QUVI_ANALYSIS_AXIS", "QUVI_ANALYTIC_REF")) {
                assertThat(rows(conn, "SELECT table_name FROM information_schema.tables WHERE table_name = '"
                        + table + "'")).as(table).isEmpty();
            }
        }
    }

    @Test
    @DisplayName("적용 조건 — 첫 문장은 소수점이 아니라 공백이 뒤따르는 끝 표지에서 끊고, 그래도 넘치면 500자에서 자른다")
    void whenIsTheFirstSentenceCutAt500() {
        AnalyticLayerToSemanticContextMigration.Names none =
                new AnalyticLayerToSemanticContextMigration.Names(Map.of(), Map.of(), Map.of());
        String decimal = "성장률 3.5% 이상인 지역을 본다. " + "y".repeat(600);
        assertThat(AnalyticLayerToSemanticContextMigration.compose(source(decimal), none).when())
                .isEqualTo("성장률 3.5% 이상인 지역을 본다.");
        String oneSentence = "z".repeat(700);
        assertThat(AnalyticLayerToSemanticContextMigration.compose(source(oneSentence), none).when())
                .hasSize(500);
    }

    private static AnalyticLayerToSemanticContextMigration.Source source(String description) {
        return new AnalyticLayerToSemanticContextMigration.Source(1L, 1L, "분석", description, null, List.of(), List.of());
    }

    // ===== helpers =====

    private static void apply(Connection conn) throws Exception {
        Database database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(conn));
        LiquibaseApply.serialized(() -> {
            LockServiceFactory.getInstance().getLockService(database).forceReleaseLock();
            new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database).update("");
        });
    }

    /** 이 version 이 읽고 쓰는 옛 형상만 세운다. */
    private static void createShape(Connection conn) throws Exception {
        exec(conn, "CREATE SEQUENCE seq_quvi_agent_context START WITH 1000 INCREMENT BY 50");
        for (String seq : List.of("seq_quvi_analysis_context", "seq_quvi_analysis_ctx_anchor",
                "seq_quvi_analysis_context_measure", "seq_quvi_analysis_axis", "seq_quvi_analytic_ref")) {
            exec(conn, "CREATE SEQUENCE " + seq);
        }
        exec(conn, "CREATE TABLE quvi_layer_version (version_id BIGINT, universe_id BIGINT, branch_name VARCHAR(200))");
        exec(conn, "CREATE TABLE quvi_semantic_model (model_id BIGINT, version_id BIGINT, name VARCHAR(255),"
                + " table_name VARCHAR(255))");
        exec(conn, "CREATE TABLE quvi_semantic_element (element_id BIGINT, version_id BIGINT, model_id BIGINT,"
                + " name VARCHAR(255), column_name VARCHAR(4000))");
        exec(conn, "CREATE TABLE quvi_semantic_expression (expression_id BIGINT, version_id BIGINT, name VARCHAR(255))");
        exec(conn, "CREATE TABLE quvi_analytic_ref (analytic_ref_id BIGINT, version_id BIGINT, ref_kind VARCHAR(20),"
                + " ref_id BIGINT)");
        exec(conn, "CREATE TABLE quvi_analysis_context (context_id BIGINT, version_id BIGINT, name VARCHAR(200),"
                + " description VARCHAR(4000))");
        exec(conn, "CREATE TABLE quvi_analysis_context_anchor (context_anchor_id BIGINT, version_id BIGINT,"
                + " context_id BIGINT, ref_id BIGINT)");
        exec(conn, "CREATE TABLE quvi_analysis_context_measure (context_measure_id BIGINT, version_id BIGINT,"
                + " context_id BIGINT, ref_id BIGINT, sort_order INT)");
        exec(conn, "CREATE TABLE quvi_analysis_axis (axis_id BIGINT, version_id BIGINT, context_id BIGINT,"
                + " ref_id BIGINT, strategy VARCHAR(4000), priority INT, time_axis VARCHAR(1))");
        exec(conn, "CREATE TABLE quvi_agent_custom_context ("
                + "id BIGINT DEFAULT NEXT VALUE FOR seq_quvi_agent_context PRIMARY KEY, version_id BIGINT,"
                + " owner_type VARCHAR(20) NOT NULL, owner_key VARCHAR(100) NOT NULL, kind VARCHAR(20) NOT NULL,"
                + " title VARCHAR(200) NOT NULL, description VARCHAR(500), priority INT NOT NULL,"
                + " status VARCHAR(20) NOT NULL, created_by VARCHAR(100), created_at TIMESTAMP NOT NULL,"
                + " updated_at TIMESTAMP)");
        exec(conn, "CREATE TABLE quvi_text_store (entity_type VARCHAR(30), entity_id VARCHAR(255),"
                + " field_name VARCHAR(30), seq INT, content VARCHAR(4000))");
    }

    private static String body(Connection conn, long versionId, String title) throws Exception {
        String id = row(conn, "SELECT id FROM quvi_agent_custom_context WHERE version_id = " + versionId
                + " AND title = '" + title + "'");
        return String.join("", rows(conn, "SELECT content FROM quvi_text_store WHERE entity_type = 'AGENT_CUSTOM_CONTEXT'"
                + " AND entity_id = '" + id + "' AND field_name = 'body' ORDER BY seq"));
    }

    private static Map<String, List<String>> scope(Connection conn, long versionId, String field) throws Exception {
        String json = String.join("", rows(conn, "SELECT content FROM quvi_text_store"
                + " WHERE entity_type = 'CONTEXT_SCOPE_VERSION' AND entity_id = '" + versionId + "'"
                + " AND field_name = '" + field + "' ORDER BY seq"));
        return JsonMappers.DEFAULT.readValue(json, SCOPE);
    }

    private static void exec(Connection conn, String sql) throws Exception {
        try (Statement s = conn.createStatement()) {
            s.execute(sql);
        }
    }

    private static String row(Connection conn, String sql) throws Exception {
        List<String> out = rows(conn, sql);
        assertThat(out).as(sql).hasSize(1);
        return out.get(0);
    }

    private static List<String> rows(Connection conn, String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                out.add(String.valueOf(rs.getObject(1)));
            }
        }
        return out;
    }
}
