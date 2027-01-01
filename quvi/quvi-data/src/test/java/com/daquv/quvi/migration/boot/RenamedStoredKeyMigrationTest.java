package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agent.NodeOverride;
import com.daquv.quvi.service.agent.NodeOverrideJson;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService.ItemIndexEntry;

/**
 * Purpose: invariant — 이름을 바꾼 키로 저장된 기록은 기동 보정이 한 번 새 이름으로 옮기고, 그 뒤 코드는 새 이름만 읽는다.
 * 옮기지 못하면 Document Index 조회가 데이터 SQL 로, node 의 같은 호출 반복 상한이 기본값으로, Linear Probe 를 적용한 사람·
 * 때가 빈 것으로 읽힌다.
 *
 * <p>Rule: DL-A2
 */
class RenamedStoredKeyMigrationTest extends BaseIntegrationTest {

    @Autowired private RenamedStoredKeyMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private Nl2sqlResultStorageService nl2sqlResultStorageService;
    @Autowired private NodeConfigRepository nodeConfigRepository;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @PersistenceContext private EntityManager entityManager;

    @BeforeEach
    void forgetEarlierRuns() {
        startupCorrections.deleteById(RenamedStoredKeyMigration.MARKER_ID);
    }

    @Test
    void aDocumentIndexItemSavedUnderTheOldKeyIsStillNotADataStatement() {
        String finalized = "wf-renamed-keys-finalized";
        String unfinalized = "wf-renamed-keys-unfinalized";
        textStoreService.write(TextStoreEntityType.NL2SQL_RESULT, finalized, "exec:index",
                "[{\"i\":0,\"ok\":true,\"noteCatalog\":false,\"dependent\":false,\"universeSourceId\":3},"
                        + "{\"i\":1,\"ok\":true,\"noteCatalog\":true,\"dependent\":false}]");
        textStoreService.write(TextStoreEntityType.NL2SQL_RESULT, finalized, "exec:1:meta",
                "{\"noteCatalog\":true,\"dependent\":false,\"attachment\":false}");
        // turn 이 확정되기 전에 멈춘 결과 — 색인 없이 항목 meta 만 있다.
        textStoreService.write(TextStoreEntityType.NL2SQL_RESULT, unfinalized, "exec:0:meta",
                "{\"noteCatalog\":true,\"dependent\":false,\"attachment\":false}");

        migration.run(null);

        ItemIndexEntry document = nl2sqlResultStorageService.readItemIndexEntry(finalized, 1).orElseThrow();
        assertThat(document.documentIndex()).isTrue();
        assertThat(document.successfulDataSql()).isFalse();
        assertThat(document.rereadable()).isFalse();
        assertThat(nl2sqlResultStorageService.readItemIndexEntry(finalized, 0).orElseThrow().successfulDataSql())
                .isTrue();
        assertThat(nl2sqlResultStorageService.readItemMeta(finalized, 1).documentIndex()).isTrue();
        assertThat(nl2sqlResultStorageService.readItemMeta(unfinalized, 0).documentIndex()).isTrue();
        assertThat(textStoreService.read(TextStoreEntityType.NL2SQL_RESULT, finalized, "exec:index"))
                .doesNotContain("noteCatalog");
        assertThat(startupCorrections.existsById(RenamedStoredKeyMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aNodeOverrideSavedUnderTheOldKeyKeepsItsRepeatedCallLimit() {
        NodeConfig saved = nodeConfigRepository.saveAndFlush(NodeConfig.builder().universeId(99_101L).versionId(99_102L)
                .nodeType(NodeType.SQL_AGENT).nodeOverride("{\"maxIterations\":10,\"maxSqlErrorRetries\":5}").build());
        NodeConfig both = nodeConfigRepository.saveAndFlush(NodeConfig.builder().universeId(99_101L).versionId(99_103L)
                .nodeType(NodeType.SQL_AGENT)
                .nodeOverride("{\"maxSqlErrorRetries\":5,\"maxRepeatedFailures\":4}").build());

        migration.run(null);
        entityManager.clear();

        NodeConfig moved = nodeConfigRepository.findById(saved.getId()).orElseThrow();
        assertThat(moved.getNodeOverride()).doesNotContain("maxSqlErrorRetries");
        NodeOverride override = NodeOverrideJson.parse(moved);
        assertThat(override.getMaxRepeatedFailures()).isEqualTo(5);
        assertThat(override.getMaxIterations()).isEqualTo(10);
        NodeOverride kept = NodeOverrideJson.parse(nodeConfigRepository.findById(both.getId()).orElseThrow());
        assertThat(kept.getMaxRepeatedFailures()).as("새 이름이 이미 있으면 그 값이 남는다").isEqualTo(4);
    }

    @Test
    void anAppliedLinearProbeSavedUnderTheOldKeysIsStoredUnderTheNewKeys() {
        textStoreService.write(TextStoreEntityType.GUARDRAIL, "judge-head:model-renamed-keys", "body",
                "{\"model\":\"model-renamed-keys\",\"labels\":[\"pii\"],\"dim\":1,\"a\":[0.5],\"b\":[0.1],"
                        + "\"mean\":[0.0],\"scale\":[1.0],\"importedBy\":\"user1\","
                        + "\"importedAt\":\"2026-12-09T23:40:00\",\"runId\":7}");

        migration.run(null);

        String body = textStoreService.read(TextStoreEntityType.GUARDRAIL, "judge-head:model-renamed-keys", "body");
        assertThat(body).contains("\"appliedBy\":\"user1\"").contains("\"appliedAt\":\"2026-12-09T23:40").contains("\"runId\":7")
                .doesNotContain("importedBy").doesNotContain("importedAt");
    }
}
