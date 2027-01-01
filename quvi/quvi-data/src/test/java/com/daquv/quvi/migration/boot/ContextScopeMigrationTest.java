package com.daquv.quvi.migration.boot;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.agent.WiringVersioning;
import com.daquv.quvi.service.sl.SlVersionService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Purpose: incident — prompt·response format 의 agentTypes 가 version 행의 조인 테이블에서 Universe 단위 저장소를 거쳐
 * version 마다의 저장소로 옮겨 가는 부팅 이행. 이미 배포된 Universe 의 태그가 그대로 넘어와야 하고, <b>태그가 없던(universal) 행도 이름이
 * 적혀야</b> 뒤따르는 seed 가 릴리스 기본값으로 덮지 않는다. 두 번 돌아도 첫 결과를 지키지 않으면
 * 운영자가 고친 값이 재기동마다 되돌아간다.
 */
class ContextScopeMigrationTest extends BaseUniverseIntegrationTest {

    @Autowired private ContextScopeMigration migration;
    @Autowired private WiringVersioning wiringVersioning;
    @Autowired private ContextScopeService contextScopeService;
    @Autowired private SeedLoader seedLoader;
    @Autowired private SlVersionService versionService;
    @Autowired private PromptMainRepository promptMainRepository;
    @Autowired private DataSource dataSource;

    @PersistenceContext private EntityManager entityManager;

    private Long universeId;
    private Long mainVersionId;

    /**
     * 옛 조인 테이블은 엔티티에서 걷혀 create-drop 이 만들지 않는다 — 테스트 트랜잭션 밖의 연결로 만든다.
     * 트랜잭션 안에서 DDL 을 치면 H2 가 그 시점까지의 테스트 데이터를 함께 커밋해 다른 클래스로 샌다.
     */
    @BeforeEach
    void legacyTablesAndAMainVersion() throws Exception {
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS quvi_prompt_pipeline_type "
                    + "(prompt_id BIGINT NOT NULL, pipeline_type VARCHAR(32))");
        }
        universeId = universeIdFor(1);
        mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
    }

    @Test
    @DisplayName("옛 행의 태그는 그대로, 태그 없던 행은 빈 set 으로 — 그래서 seed 가 덮지 않는다")
    void migrate_carriesLegacyTags_andRecordsUntaggedNames() {
        PromptMain a = promptMainRepository.save(prompt("sql_agent", "a"));
        promptMainRepository.save(prompt("sql_agent", "b"));
        promptMainRepository.save(prompt("respondent", "default"));
        legacyTag("quvi_prompt_pipeline_type", "prompt_id", a.getId(), "NL2SQL");
        legacyTag("quvi_prompt_pipeline_type", "prompt_id", a.getId(), "BOT");

        migrate();

        Map<String, Set<AgentType>> prompts = contextScopeService.scopes(ContextScopeKind.PROMPT, mainVersionId);
        assertThat(prompts.get("sql_agent"))
                .as("이름이 키다 — description 변형은 합집합으로 접힌다")
                .containsExactlyInAnyOrder(AgentType.NL2SQL, AgentType.BOT);
        assertThat(prompts).containsKey("respondent");
        assertThat(prompts.get("respondent")).isEmpty();

        seedLoader.seedScopes(mainVersionId);
        assertThat(contextScopeService.scopeOf(ContextScopeKind.PROMPT, mainVersionId, "sql_agent"))
                .as("seed 는 이름이 있으면(값이 릴리스와 달라도) 손대지 않는다")
                .containsExactlyInAnyOrder(AgentType.NL2SQL, AgentType.BOT);
    }

    @Test
    @DisplayName("두 번째 실행은 첫 결과를 지킨다 — 그 사이 운영자가 고친 값이 되돌아가지 않는다")
    void migrate_isIdempotent() {
        PromptMain tagged = promptMainRepository.save(prompt("sql_agent", "a"));
        legacyTag("quvi_prompt_pipeline_type", "prompt_id", tagged.getId(), "NL2SQL");
        migrate();
        contextScopeService.set(ContextScopeKind.PROMPT, mainVersionId, "sql_agent",
                Set.of(AgentType.NL2SQL, AgentType.BOT));

        migrate();

        assertThat(contextScopeService.scopeOf(ContextScopeKind.PROMPT, mainVersionId, "sql_agent"))
                .containsExactlyInAnyOrder(AgentType.NL2SQL, AgentType.BOT);
    }

    /**
     * 2026-10-02: 새 Universe 의 첫 시드가 행을 먼저 넣고 이행을 불러, 이행이 그 행 전부를 "옛 구조에서
     * 태그 없음" 으로 적었다 — seed 가 전부 건너뛰어 새 Universe 가 universal 로 태어났다.
     */
    @Test
    @DisplayName("새 Universe 의 첫 시드는 manifest 의 pipelineTypes 로 시작한다")
    void firstSeedOfANewUniverse_startsFromTheManifestTags() {
        seedLoader.seedInto(mainVersionId);

        assertThat(contextScopeService.scopeOf(ContextScopeKind.PROMPT, mainVersionId, "sql_agent"))
                .containsExactly(AgentType.NL2SQL);
        assertThat(contextScopeService.scopeOf(ContextScopeKind.PROMPT, mainVersionId, "quvi_bot"))
                .containsExactly(AgentType.BOT);
    }

    @Test
    @DisplayName("옆 schema 에 옛 조인 테이블이 남아 있어도 이 schema 에 없으면 이름만 옮긴다 — 기동이 멈추지 않는다")
    void aLegacyTableInAnotherSchemaIsNotThisSchemasLegacyTable() throws Exception {
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("CREATE SCHEMA IF NOT EXISTS sibling_install");
            st.execute("CREATE TABLE IF NOT EXISTS sibling_install.quvi_response_format_pipeline_type "
                    + "(response_format_id BIGINT NOT NULL, pipeline_type VARCHAR(32))");
        }
        try {
            promptMainRepository.save(prompt("sql_agent", "a"));

            migrate();

            assertThat(contextScopeService.scopes(ContextScopeKind.PROMPT, mainVersionId)).containsKey("sql_agent");
        } finally {
            try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
                st.execute("DROP TABLE IF EXISTS sibling_install.quvi_response_format_pipeline_type");
                st.execute("DROP SCHEMA IF EXISTS sibling_install");
            }
        }
    }

    /** 2026-11-03 코드 리뷰(#2758): 기동 러너가 한 Universe 의 이행 예외를 그대로 던져 기동 전체가 멈출 수 있었다. */
    @Test
    @DisplayName("한 Universe 의 이행이 실패해도 기동 러너는 예외를 밖으로 내지 않는다")
    void aFailingUniverseDoesNotStopTheStartupRunner() throws Exception {
        // 열 이름이 틀린 옛 조인 테이블 — RESPONSE_FORMAT 을 읽는 조인이 실패한다
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS quvi_response_format_pipeline_type "
                    + "(wrong_id BIGINT NOT NULL, pipeline_type VARCHAR(32))");
        }
        try {
            promptMainRepository.save(prompt("sql_agent", "a"));

            assertThatCode(() -> migration.run(null)).doesNotThrowAnyException();
        } finally {
            try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
                st.execute("DROP TABLE IF EXISTS quvi_response_format_pipeline_type");
            }
        }
    }

    /** 옛 조인 테이블 → Universe 단위 → version — 기동이 부르는 순서 그대로. */
    private void migrate() {
        migration.migrate(universeId);
        wiringVersioning.migrateLegacyScopes(universeId);
    }

    private void legacyTag(String table, String column, Long id, String type) {
        entityManager.createNativeQuery("INSERT INTO " + table + " (" + column + ", pipeline_type) VALUES (?1, ?2)")
                .setParameter(1, id).setParameter(2, type).executeUpdate();
    }

    private PromptMain prompt(String name, String description) {
        return PromptMain.builder().versionId(mainVersionId).promptName(name)
                .description(description).status(PromptStatus.ACTIVE).build();
    }
}
