package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.VersionItemLatestRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.EntryView;
import com.daquv.quvi.service.checkpoint.VersionChain;
import com.daquv.quvi.service.checkpoint.VersionItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.util.Hashes;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — Resources Version·Users Version 의 항목마다 마지막 건 표시가 text_store 칸에서 자기 표로 옮겨질 때, 업그레이드
 * 전에 가리키던 건이 그대로 그 항목의 마지막 건으로 선다(되돌릴 수 없는 "지금 모습"). 새 코드가 먼저 더 큰 건을 가리켰으면 그 행이
 * 남고, 옛 칸은 지워지며 사슬의 건은 그대로이고, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class VersionItemLatestTableMigrationTest extends BaseIntegrationTest {

    @Autowired private VersionItemLatestTableMigration migration;
    @Autowired private CheckpointVersionService versions;
    @Autowired private VersionItemLatestRepository latestRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(VersionItemLatestTableMigration.MARKER_ID);
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.DEPLOYMENT_ADMIN_ROLES);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theEntryAnItemPointedAtStaysItsLatest() {
        String key = "tool:vil-" + UUID.randomUUID();
        VersionItem item = VersionItem.of(VersionItemKind.TOOL_POLICY, key, key);
        versions.record(item, null, Map.of("roles", List.of("A")));
        versions.record(item, Map.of("roles", List.of("A")), Map.of("roles", List.of("B")));
        List<EntryView> rows = entries(key);
        String newest = rows.get(0).entry().id();
        String hash = Hashes.sha256Hex(key);
        // 업그레이드 전 모습 — 표시가 text_store 칸에만 있다.
        String moved = latestRepository.entryIdOf(VersionChain.RESOURCES.name(), hash).orElseThrow();
        deleteRow(hash);
        textStoreService.write(TextStoreEntityType.RESOURCES_VERSION, "i-" + hash, "body", moved);

        assertThat(migration.migrate()).isEqualTo(1);

        assertThat(latestRepository.entryIdOf(VersionChain.RESOURCES.name(), hash)).contains(newest);
        assertThat(entries(key)).extracting(EntryView::notRestorable).containsExactly("current", null);
        assertThat(textStoreService.exists(TextStoreEntityType.RESOURCES_VERSION, "i-" + hash, "body")).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.RESOURCES_VERSION, newest, "body")).isTrue();
        assertThat(startupCorrections.existsById(VersionItemLatestTableMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aRowTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        String key = "tool:vil-" + UUID.randomUUID();
        VersionItem item = VersionItem.of(VersionItemKind.TOOL_POLICY, key, key);
        versions.record(item, null, Map.of("roles", List.of("A")));
        String hash = Hashes.sha256Hex(key);
        String current = latestRepository.entryIdOf(VersionChain.RESOURCES.name(), hash).orElseThrow();
        textStoreService.write(TextStoreEntityType.RESOURCES_VERSION, "i-" + hash, "body", "e-00000000000000000-0");

        migration.run(null);
        textStoreService.write(TextStoreEntityType.RESOURCES_VERSION, "i-" + hash, "body", "e-99999999999999999-0");
        migration.run(null);

        assertThat(latestRepository.entryIdOf(VersionChain.RESOURCES.name(), hash)).contains(current);
        assertThat(textStoreService.exists(TextStoreEntityType.RESOURCES_VERSION, "i-" + hash, "body")).isTrue();
    }

    private List<EntryView> entries(String key) {
        return versions.list(VersionChain.RESOURCES,
                new CheckpointVersionService.Filter(null, key, null, null, null), 0, 200).items();
    }

    private void deleteRow(String hash) {
        entityManager.createQuery("DELETE FROM VersionItemLatest v WHERE v.versionChain = :c AND v.itemHash = :h")
                .setParameter("c", VersionChain.RESOURCES.name()).setParameter("h", hash).executeUpdate();
        entityManager.clear();
    }
}
