package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.DataEndpointToolName;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DataEndpointToolNameRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore.Tool;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — Data Endpoint 도구의 설명이 text_store 칸에서 그 Saved SQL 행으로 같은 글 그대로 옮겨지고 칸은 남지 않으며,
 * 업그레이드 전의 도구 이름은 모두 선점된다. 같은 사람 안에서 이미 겹친 이름이 있어도 이전은 멈추지 않는다 — 먼저 만든 endpoint 가 그
 * 이름을 갖고, 뒤의 것은 {@code -2} 를 붙인 이름으로 도구로 남는다. 새 코드가 먼저 쓴 설명은 덮이지 않고, 컬럼보다 긴 설명은 잘리지
 * 않고 옛 칸에 남으며, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class DataEndpointToolMigrationTest extends BaseIntegrationTest {

    private static final String OWNER = "endpoint-tool-mig-owner";
    private static final TextStoreEntityType TYPE = TextStoreEntityType.REPORT_MCP_QUERY;

    @Autowired private DataEndpointToolMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private SavedSqlRepository savedSqlRepository;
    @Autowired private DataEndpointToolNameRepository toolNameRepository;
    @Autowired private McpDataEndpointStore store;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(DataEndpointToolMigration.MARKER_ID);
    }

    @Test
    void theDescriptionMovesToItsRowAndItsSlotIsGone() {
        Long bookmarkId = oldTool("endpoint-t1", "ep_sales", LocalDateTime.of(2026, 11, 1, 9, 0));
        textStoreService.write(TYPE, "endpoint-t1", "question", "지점별 매출");
        textStoreService.write(TYPE, "endpoint-t1", DataEndpointToolMigration.DESCRIPTION_FIELD, "지점별 월 매출");

        migrate();

        assertThat(store.load("endpoint-t1", OWNER).orElseThrow().tool())
                .isEqualTo(new Tool("ep_sales", "매출", "지점별 월 매출"));
        assertThat(textStoreService.read(TYPE, "endpoint-t1", DataEndpointToolMigration.DESCRIPTION_FIELD)).isNull();
        assertThat(textStoreService.read(TYPE, "endpoint-t1", "question")).isEqualTo("지점별 매출");
        assertThat(toolNameRepository.findByUserId(OWNER)).extracting(DataEndpointToolName::getBookmarkId)
                .containsExactly(bookmarkId);
        assertThat(startupCorrections.existsById(DataEndpointToolMigration.MARKER_ID)).isTrue();
    }

    @Test
    void namesThatAlreadyCollideAreKeptByTheEarlierEndpointAndTheLaterOneIsRenamed() {
        Long earlier = oldTool("endpoint-early", "ep_sales", LocalDateTime.of(2026, 11, 1, 9, 0));
        Long later = oldTool("endpoint-late", "ep_sales", LocalDateTime.of(2026, 11, 2, 9, 0));

        migrate();

        assertThat(store.load("endpoint-early", OWNER).orElseThrow().tool().name()).isEqualTo("ep_sales");
        assertThat(store.load("endpoint-late", OWNER).orElseThrow().tool().name()).isEqualTo("ep_sales-2");
        assertThat(toolNameRepository.findByUserId(OWNER))
                .extracting(DataEndpointToolName::getToolName, DataEndpointToolName::getBookmarkId)
                .containsExactlyInAnyOrder(tuple("ep_sales", earlier), tuple("ep_sales-2", later));
    }

    @Test
    void aDescriptionTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        oldTool("endpoint-t2", "ep_stock", LocalDateTime.of(2026, 11, 1, 9, 0));
        savedSqlRepository.setEndpointTool("endpoint-t2", "ep_stock", "재고", "새 설명");
        textStoreService.write(TYPE, "endpoint-t2", DataEndpointToolMigration.DESCRIPTION_FIELD, "옛 설명");

        migrate();
        Long late = oldTool("endpoint-t3", "ep_late", LocalDateTime.of(2026, 11, 3, 9, 0));
        textStoreService.write(TYPE, "endpoint-t3", DataEndpointToolMigration.DESCRIPTION_FIELD, "끝난 뒤의 칸");
        migrate();

        assertThat(store.load("endpoint-t2", OWNER).orElseThrow().tool().description()).isEqualTo("새 설명");
        assertThat(store.load("endpoint-t3", OWNER).orElseThrow().tool().description()).isNull();
        assertThat(textStoreService.read(TYPE, "endpoint-t3", DataEndpointToolMigration.DESCRIPTION_FIELD))
                .isEqualTo("끝난 뒤의 칸");
        assertThat(toolNameRepository.findByUserId(OWNER)).extracting(DataEndpointToolName::getBookmarkId)
                .doesNotContain(late);
    }

    @Test
    void aDescriptionLongerThanItsColumnStaysInItsOldSlotUncut() {
        oldTool("endpoint-t4", "ep_long", LocalDateTime.of(2026, 11, 1, 9, 0));
        String tooLong = "가".repeat(1400);
        textStoreService.write(TYPE, "endpoint-t4", DataEndpointToolMigration.DESCRIPTION_FIELD, tooLong);

        migrate();

        assertThat(store.load("endpoint-t4", OWNER).orElseThrow().tool().description()).isNull();
        assertThat(textStoreService.read(TYPE, "endpoint-t4", DataEndpointToolMigration.DESCRIPTION_FIELD))
                .isEqualTo(tooLong);
        assertThat(startupCorrections.existsById(DataEndpointToolMigration.MARKER_ID)).isTrue();
    }

    private void migrate() {
        migration.run(null);
        entityManager.flush();
        entityManager.clear();
    }

    // 업그레이드 전에 도구로 선 endpoint — 이름은 행에 있고 선점은 없다.
    private Long oldTool(String endpointId, String name, LocalDateTime createdAt) {
        Long bookmarkId = savedSqlRepository.saveAndFlush(SavedSql.builder().userId(OWNER).universeId(1L)
                .source(SavedSqlSource.ENDPOINT).createdAt(createdAt).build()).getBookmarkId();
        savedSqlRepository.assignEndpointId(bookmarkId, endpointId);
        savedSqlRepository.setEndpointTool(endpointId, name, "매출", null);
        return bookmarkId;
    }
}
