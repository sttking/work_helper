package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
import com.daquv.quvi.chat.service.ChatMessageService;
import com.daquv.quvi.chat.service.ChatTextStoreService;
import com.daquv.quvi.entity.PrSelectedEntry;
import com.daquv.quvi.entity.StartupCorrection;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — Model·Element 를 Table·Column 으로 바꾼 뒤에도 그 전에 저장된 것이 같은 뜻으로 읽힌다. 열린 PR 이
 * 고정해 둔 선택은 새 entryKey 로 매칭되고(지문까지 다시 세어), NL2SQL checkpoint·분석 근거의 옛 키는 새 키로 옮겨진다.
 * 옮긴 뒤 코드는 새 값만 알기 때문에, 옮기지 못하면 그 PR 의 선택은 미발견으로, 대기 turn 은 선택 없는 재개로 떨어진다.
 * 화면 발화 본문은 그 모양이 화면의 것이라 옮기지 않고 받은 그대로 둔다 — 옛 키는 화면이 읽는다.
 *
 * <p>Rule: DL-A2
 */
class SemanticTableStoredKeyMigrationTest extends BaseIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired private SemanticTableStoredKeyMigration migration;
    @Autowired private PrSelectedEntryRepository prSelectedEntryRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private StoredValueCipher storedValueCipher;
    @Autowired private ChatTextStoreService chatTextStoreService;
    @PersistenceContext private EntityManager entityManager;

    @BeforeEach
    void forgetEarlierRuns() {
        startupCorrections.deleteById(SemanticTableStoredKeyMigration.MARKER_ID);
        startupCorrections.deleteById(SemanticTableStoredKeyMigration.BODIES_MARKER_ID);
    }

    @Test
    void aScreenMessageSavedWithTheOldKeysIsLeftAsGiven() {
        String messageId = "990001";
        chatTextStoreService.write(ChatTextStoreEntityType.MESSAGE, messageId, ChatMessageService.FIELD,
                "{\"type\":\"agent\",\"content\":[{\"data\":{\"sql_query\":\"SELECT 1\","
                        + "\"evidence\":{\"models\":[{\"name\":\"Orders\",\"used\":true}],\"models_omitted\":1,"
                        + "\"expressions\":[]},"
                        + "\"access_rules\":[{\"model\":\"Orders\",\"type\":\"where\",\"description\":\"own rows\"}]}}]}");
        String body = chatTextStoreService.read(ChatTextStoreEntityType.MESSAGE, messageId, ChatMessageService.FIELD);

        migration.run(null);

        assertThat(chatTextStoreService.read(ChatTextStoreEntityType.MESSAGE, messageId, ChatMessageService.FIELD))
                .isEqualTo(body);
    }

    @Test
    void anOpenPrSelectionMadeWithTheOldPrefixesStillMatchesTheNewEntryKeys() {
        String table = "model:3:Orders";
        String column = "element:3:Orders.amount";
        prSelectedEntryRepository.save(PrSelectedEntry.builder()
                .versionId(9001L).entryKey(table).entryKeyHash(PrSelectionMatcher.tokenOf(table)).build());
        prSelectedEntryRepository.save(PrSelectedEntry.builder()
                .versionId(9001L).entryKey(column).entryKeyHash(PrSelectionMatcher.tokenOf(column)).build());

        migration.run(null);
        entityManager.clear();

        List<PrSelectedEntry> stored = prSelectedEntryRepository.findAll().stream()
                .filter(e -> e.getVersionId() == 9001L).toList();
        PrSelectionMatcher matcher = PrSelectionMatcher.ofStored(stored);
        assertThat(matcher.contains("table:3:Orders")).isTrue();
        assertThat(matcher.contains("column:3:Orders.amount")).isTrue();
        assertThat(stored).extracting(PrSelectedEntry::getEntryKey)
                .containsExactlyInAnyOrder("table:3:Orders", "column:3:Orders.amount");
    }

    @Test
    void checkpointAndEvidenceKeysMoveOnce_andTheSecondRunReadsNothing() throws Exception {
        String nodeId = "node-semantic-table-keys";
        String workflowId = "wf-semantic-table-keys";
        textStoreService.write(TextStoreEntityType.NODE, nodeId, "nodeStateJson",
                "{\"selectedModels\":[\"Orders\"],\"candidateModels\":[\"Orders\",\"Items\"],"
                        + "\"sqlQuery\":[{\"referencedModels\":[\"Orders\"],"
                        + "\"accessRules\":[{\"model\":\"Orders\",\"type\":\"where\"}],"
                        + "\"evidence\":{\"models\":[{\"name\":\"Orders\"}],\"models_omitted\":2,\"expressions\":[]}}],"
                        + "\"retrieval\":{\"calls\":[{\"domain\":\"model\"},{\"domain\":\"expression\"}]}}");
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId, "analysisEvidence",
                "{\"items\":[{\"evidence\":{\"models\":[{\"name\":\"Orders\"}],\"joins\":[]}}]}");

        migration.run(null);

        JsonNode node = JSON.readTree(checkpoint(nodeId));
        assertThat(node.has("selectedModels")).isFalse();
        assertThat(node.path("selectedTables").get(0).asText()).isEqualTo("Orders");
        assertThat(node.path("candidateTables")).hasSize(2);
        JsonNode query = node.path("sqlQuery").get(0);
        assertThat(query.path("referencedTables").get(0).asText()).isEqualTo("Orders");
        assertThat(query.path("accessRules").get(0).path("table").asText()).isEqualTo("Orders");
        assertThat(query.path("evidence").path("tables")).hasSize(1);
        assertThat(query.path("evidence").path("tables_omitted").asInt()).isEqualTo(2);
        assertThat(node.path("retrieval").path("calls").get(0).path("domain").asText()).isEqualTo("table");
        assertThat(node.path("retrieval").path("calls").get(1).path("domain").asText()).isEqualTo("expression");

        JsonNode evidence = JSON.readTree(
                textStoreService.read(TextStoreEntityType.WORKFLOW, workflowId, "analysisEvidence"));
        assertThat(evidence.path("items").get(0).path("evidence").path("tables")).hasSize(1);

        assertThat(startupCorrections.existsById(SemanticTableStoredKeyMigration.MARKER_ID)).isTrue();
        assertThat(startupCorrections.existsById(SemanticTableStoredKeyMigration.BODIES_MARKER_ID)).isTrue();
        String oldShape = "{\"selectedModels\":[\"Late\"]}";
        textStoreService.write(TextStoreEntityType.NODE, nodeId, "nodeStateJson", oldShape);
        migration.run(null);
        assertThat(checkpoint(nodeId)).isEqualTo(oldShape);
    }

    // 2026-12: 빈 문자열에서 훑기 시작한 첫 판이 Oracle 에서 본문을 하나도 읽지 않은 채 MARKER_ID 를 세웠다 (#9270).
    @Test
    void aDeploymentMarkedBeforeTheBodiesHadTheirOwnMarkerStillMovesItsBodies() throws Exception {
        String nodeId = "node-semantic-table-keys-marked";
        textStoreService.write(TextStoreEntityType.NODE, nodeId, "nodeStateJson",
                storedValueCipher.seal("{\"selectedModels\":[\"Orders\"]}"));
        startupCorrections.save(StartupCorrection.builder()
                .correctionName(SemanticTableStoredKeyMigration.MARKER_ID).doneAt(LocalDateTime.now()).build());

        migration.run(null);

        assertThat(JSON.readTree(checkpoint(nodeId)).path("selectedTables").get(0).asText()).isEqualTo("Orders");
        assertThat(startupCorrections.existsById(SemanticTableStoredKeyMigration.BODIES_MARKER_ID)).isTrue();
    }

    private String checkpoint(String nodeId) {
        return storedValueCipher.open(textStoreService.read(TextStoreEntityType.NODE, nodeId, "nodeStateJson"));
    }
}
