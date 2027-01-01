package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore.Endpoint;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — Data Endpoint 의 짧은 값이 text_store 칸에서 그 endpoint 의 Saved SQL 행으로 옮겨질 때, 업그레이드 전에 만든
 * endpoint 는 같은 id·소유자·질문·시각·도구·쓰기 승인으로 이어져 목록과 개수에 서고, SQL 을 제 칸에 들던 endpoint 는 그 SQL
 * 을 든 저장 SQL 행이 되며(파라미터 없이), 부를 수 없던 칸과 보정 전에 지운 계정의 칸은 endpoint 가 되지 않고 지워지며, 소유자
 * 색인 칸은 남지 않는다.
 *
 * Rule: DL-A2
 */
class DataEndpointColumnsMigrationTest extends BaseIntegrationTest {

    private static final String OWNER = "endpoint-mig-owner";
    private static final long OWNER_UNIVERSE = 3L;
    private static final TextStoreEntityType TYPE = TextStoreEntityType.REPORT_MCP_QUERY;
    private static final Instant CREATED = Instant.parse("2026-11-02T01:15:30.123Z");
    private static final Instant UPDATED = Instant.parse("2026-11-20T08:00:00.456Z");

    @Autowired private DataEndpointColumnsMigration migration;
    @Autowired private DataEndpointToolMigration toolMigration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private SavedSqlRepository savedSqlRepository;
    @Autowired private SavedSqlBindingService savedSqlBindingService;
    @Autowired private McpDataEndpointStore store;
    @Autowired private UserRepository userRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(DataEndpointColumnsMigration.MARKER_ID);
        startupCorrections.deleteById(DataEndpointToolMigration.MARKER_ID);
        User owner = User.builder().userId(OWNER).userPwd("pw").userNm(OWNER).build();
        owner.assignUniverse(OWNER_UNIVERSE);
        userRepository.saveAndFlush(owner);
    }

    @Test
    void anEndpointMadeBeforeTheUpgradeContinuesAsItsSavedSqlRow() {
        Long bookmarkId = savedSqlRepository.saveAndFlush(SavedSql.builder().userId(OWNER).universeId(OWNER_UNIVERSE)
                .source(SavedSqlSource.ENDPOINT).build()).getBookmarkId();
        old("endpoint-aaa", "bookmarkId", String.valueOf(bookmarkId));
        old("endpoint-aaa", "updatedAt", String.valueOf(UPDATED.toEpochMilli()));
        old("endpoint-aaa", "toolName", "ep_sales");
        old("endpoint-aaa", "toolTitle", "매출");
        old("endpoint-aaa", "toolDescription", "지점별 월 매출");
        old("endpoint-aaa", "writeState", "ACTIVE");
        old("endpoint-aaa", "writeStateSince", String.valueOf(UPDATED.toEpochMilli()));
        old("endpoint-aaa", "approvedBy", OWNER);
        old("endpoint-aaa", "approvedAt", String.valueOf(UPDATED.toEpochMilli()));
        textStoreService.write(TYPE, DataEndpointColumnsMigration.INDEX_PREFIX + OWNER,
                DataEndpointColumnsMigration.INDEX_FIELD, "endpoint-aaa");

        migrate();

        Endpoint endpoint = store.load("endpoint-aaa", OWNER).orElseThrow();
        assertThat(endpoint.bookmarkId()).isEqualTo(bookmarkId);
        assertThat(endpoint.question()).isEqualTo("q endpoint-aaa");
        assertThat(endpoint.updatedAt()).isEqualTo(UPDATED);
        assertThat(endpoint.tool()).isEqualTo(new McpDataEndpointStore.Tool("ep_sales", "매출", "지점별 월 매출"));
        assertThat(endpoint.write().pending()).isFalse();
        assertThat(endpoint.write().approvedBy()).isEqualTo(OWNER);
        assertThat(endpoint.write().since()).isEqualTo(UPDATED);
        assertThat(store.list(OWNER)).extracting(Endpoint::endpointId).containsExactly("endpoint-aaa");
        assertThat(store.count(OWNER)).isEqualTo(1);
        assertThat(textStoreService.read(TYPE, DataEndpointColumnsMigration.INDEX_PREFIX + OWNER,
                DataEndpointColumnsMigration.INDEX_FIELD)).isNull();
        assertThat(startupCorrections.existsById(DataEndpointColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void anEndpointThatKeptItsSqlInItsSlotBecomesASavedSqlRowHoldingIt() {
        old("query-old", "sql", "select name, amount from old_t");
        old("query-old", "createdAt", String.valueOf(CREATED.toEpochMilli()));

        migrate();

        Endpoint endpoint = store.load("query-old", OWNER).orElseThrow();
        assertThat(endpoint.createdAt()).isEqualTo(CREATED);
        SavedSqlBindingService.EndpointSql sql = savedSqlBindingService.endpointSql(endpoint.bookmarkId(), OWNER)
                .orElseThrow();
        assertThat(sql.sqlTemplate()).isEqualTo("select name, amount from old_t");
        assertThat(sql.formatFieldsJson()).as("파라미터를 받지 않는다").isNull();
        assertThat(sql.universeId()).as("소스가 없으면 소유자가 선 Universe").isEqualTo(OWNER_UNIVERSE);
        assertThat(endpoint.question()).isEqualTo("q query-old");
    }

    @Test
    void cellsNoOneCouldCallAreDropped_andAFinishedRunReadsNothing() {
        textStoreService.write(TYPE, "endpoint-nobody", "question", "q");
        textStoreService.write(TYPE, "endpoint-nobody", DataEndpointColumnsMigration.OWNER_FIELD, " ");
        old("endpoint-lost", "bookmarkId", "987654");
        old("query-empty", "universeSourceId", "7");

        migrate();
        old("endpoint-late", "sql", "select 1");
        migrate();

        assertThat(textStoreService.read(TYPE, "endpoint-nobody", "question")).isNull();
        assertThat(textStoreService.read(TYPE, "endpoint-lost", "question")).isNull();
        assertThat(textStoreService.read(TYPE, "query-empty", "question")).isNull();
        assertThat(store.list(OWNER)).isEmpty();
        assertThat(savedSqlRepository.findByEndpointId("endpoint-late")).isEmpty();
    }

    @Test
    void cellsOfAnAccountDeletedBeforeTheRunAreDroppedNotRevived() {
        String gone = "endpoint-mig-gone";
        userRepository.saveAndFlush(User.tombstone(gone, LocalDateTime.now()));
        textStoreService.write(TYPE, "query-gone", DataEndpointColumnsMigration.OWNER_FIELD, gone);
        textStoreService.write(TYPE, "query-gone", "question", "q");
        textStoreService.write(TYPE, "query-gone", "sql", "select 1");
        Long binding = universeSourceRepository.save(UniverseSource.builder().universeId(OWNER_UNIVERSE)
                .sourceKind(UniverseSourceKind.DB).sourceId(880401L).build()).getUniverseSourceId();
        textStoreService.write(TYPE, "query-gone", "universeSourceId", String.valueOf(binding));
        textStoreService.write(TYPE, DataEndpointColumnsMigration.INDEX_PREFIX + gone,
                DataEndpointColumnsMigration.INDEX_FIELD, "query-gone");

        migrate();

        assertThat(savedSqlRepository.findByEndpointId("query-gone")).isEmpty();
        assertThat(textStoreService.read(TYPE, "query-gone", "question")).isNull();
        assertThat(textStoreService.read(TYPE, DataEndpointColumnsMigration.INDEX_PREFIX + gone,
                DataEndpointColumnsMigration.INDEX_FIELD)).isNull();
    }

    // 기동처럼 도구 값을 옮기는 보정이 뒤이어 돈다 — 도구 설명은 그것이 옮긴다.
    private void migrate() {
        migration.run(null);
        toolMigration.run(null);
        entityManager.flush();
        entityManager.clear();
    }

    private void old(String endpointId, String field, String value) {
        textStoreService.write(TYPE, endpointId, DataEndpointColumnsMigration.OWNER_FIELD, OWNER);
        textStoreService.write(TYPE, endpointId, "question", "q " + endpointId);
        textStoreService.write(TYPE, endpointId, field, value);
    }
}
