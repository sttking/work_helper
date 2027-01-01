package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcpevent.McpEventStore;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 업그레이드 전의 MCP Event 구독은 이전 뒤에도 같은 기한·마지막으로 받아 간 때·마지막 확인과 같은 설정으로
 * Universe 의 구독 목록에 선다. 그 세 값은 본문에 남지 않고, 읽지 못하는 본문은 남지 않는다. 새 코드가 먼저 쓴 구독은 행도 본문도
 * 덮이지 않고, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class McpEventSubscriptionTableMigrationTest extends BaseIntegrationTest {

    private static final long UNIVERSE = 987_660_301L;
    private static final TextStoreEntityType TYPE = TextStoreEntityType.MCP_EVENT_SUB;
    private static final Instant EXPIRES = Instant.parse("2026-12-20T01:00:00Z");
    private static final Instant SEEN = Instant.parse("2026-12-10T01:00:00Z");
    private static final Instant CHECKED = Instant.parse("2026-12-10T02:30:00Z");

    @Autowired private McpEventSubscriptionTableMigration migration;
    @Autowired private McpEventStore store;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(McpEventSubscriptionTableMigration.MARKER_ID);
    }

    @Test
    void aSubscriptionMadeBeforeTheUpgradeKeepsItsTimesAndSettings() {
        textStoreService.write(TYPE, UNIVERSE + ":sub_old", McpEventSubscriptionTableMigration.BODY_FIELD,
                "{\"id\":\"sub_old\",\"universeId\":" + UNIVERSE + ",\"conditionId\":\"c1\",\"userId\":\"kim\","
                        + "\"mode\":\"POLL\",\"expiresAt\":\"" + EXPIRES + "\",\"lastSeenAt\":\"" + SEEN + "\","
                        + "\"lastCheckAt\":\"" + CHECKED + "\",\"seenKeys\":[\"k1\"]}");

        migrate();

        assertThat(store.subscriptions(UNIVERSE)).singleElement().satisfies(s -> {
            assertThat(s.getId()).isEqualTo("sub_old");
            assertThat(s.getUserId()).isEqualTo("kim");
            assertThat(s.getMode()).isEqualTo(McpEventSubscription.Mode.POLL);
            assertThat(s.getSeenKeys()).containsExactly("k1");
            assertThat(s.getExpiresAt()).isEqualTo(EXPIRES);
            assertThat(s.getLastSeenAt()).isEqualTo(SEEN);
            assertThat(s.getLastCheckAt()).isEqualTo(CHECKED);
        });
        assertThat(store.count(UNIVERSE)).isEqualTo(1);
        assertThat(textStoreService.read(TYPE, UNIVERSE + ":sub_old", McpEventSubscriptionTableMigration.BODY_FIELD))
                .doesNotContain("expiresAt", "lastSeenAt", "lastCheckAt");
        assertThat(startupCorrections.existsById(McpEventSubscriptionTableMigration.MARKER_ID)).isTrue();
    }

    @Test
    void anUnreadableBodyIsDropped() {
        textStoreService.write(TYPE, UNIVERSE + ":sub_broken", McpEventSubscriptionTableMigration.BODY_FIELD, "{not json");

        migrate();

        assertThat(store.subscriptions(UNIVERSE)).isEmpty();
        assertThat(store.count(UNIVERSE)).isZero();
        assertThat(textStoreService.read(TYPE, UNIVERSE + ":sub_broken", McpEventSubscriptionTableMigration.BODY_FIELD))
                .isNull();
    }

    @Test
    void aSubscriptionTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        McpEventSubscription fresh = new McpEventSubscription();
        fresh.setId("sub_new");
        fresh.setUniverseId(UNIVERSE);
        fresh.setConditionId("c1");
        fresh.setUserId("lee");
        fresh.setMode(McpEventSubscription.Mode.POLL);
        fresh.setExpiresAt(EXPIRES);
        fresh.setSeenKeys(List.of("new"));
        store.put(fresh);
        String written = textStoreService.read(TYPE, UNIVERSE + ":sub_new", McpEventSubscriptionTableMigration.BODY_FIELD);

        migrate();
        textStoreService.write(TYPE, UNIVERSE + ":sub_after", McpEventSubscriptionTableMigration.BODY_FIELD,
                "{\"id\":\"sub_after\",\"universeId\":" + UNIVERSE + ",\"conditionId\":\"c1\",\"userId\":\"kim\","
                        + "\"mode\":\"POLL\",\"expiresAt\":\"" + EXPIRES + "\"}");
        migrate();

        assertThat(textStoreService.read(TYPE, UNIVERSE + ":sub_new", McpEventSubscriptionTableMigration.BODY_FIELD))
                .isEqualTo(written);
        assertThat(store.subscriptions(UNIVERSE)).singleElement().satisfies(s -> {
            assertThat(s.getId()).isEqualTo("sub_new");
            assertThat(s.getSeenKeys()).containsExactly("new");
            assertThat(s.getExpiresAt()).isEqualTo(EXPIRES);
        });
        assertThat(textStoreService.read(TYPE, UNIVERSE + ":sub_after", McpEventSubscriptionTableMigration.BODY_FIELD))
                .contains("expiresAt");
    }

    private void migrate() {
        migration.run(null);
        entityManager.flush();
        entityManager.clear();
    }
}
