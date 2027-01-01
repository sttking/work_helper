package com.daquv.quvi.migration.boot;

import java.util.List;
import java.util.Set;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.PrSelectedEntry;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextNodes;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;
import com.daquv.quvi.service.sl.SlVersionService;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — renaming the TABLE_SELECTOR node to SCHEMA_LINKING moves the stored old names once at startup: the
 * node's Agent setting is found under the new name with its prompt, the prompt keeps the operator's classification, and
 * a second run finds nothing to move. The old name held inside stored text (custom context's nodes in a version's
 * wiring, on a personal item and in a personal commit snapshot) and an open PR's pinned node selection move too, so code
 * reading stored values knows only the new name; only a file exported by an earlier release still reads the old one.
 */
class SchemaLinkingNodeRenameMigrationTest extends BaseUniverseIntegrationTest {

    @Autowired private SchemaLinkingNodeRenameMigration migration;
    @Autowired private NodeConfigRepository nodeConfigs;
    @Autowired private PromptMainRepository prompts;
    @Autowired private ContextScopeService scopes;
    @Autowired private SlVersionService versionService;
    @Autowired private TextStoreService textStore;
    @Autowired private PrSelectedEntryRepository selections;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    void theOldNodeNameMovesToTheNewOneOnce() {
        Long universe = universeIdFor(1);
        LayerVersion main = versionService.createVersionForUniverse(universe, "init");
        Long version = main.getVersionId();
        nodeConfigs.saveAndFlush(NodeConfig.builder().universeId(universe).versionId(version)
                .nodeType(NodeType.SCHEMA_LINKING).contextName("table_selector").build());
        prompts.saveAndFlush(PromptMain.builder().versionId(version).promptName("table_selector")
                .description("operator - mine").build());
        scopes.setNames(ContextScopeKind.PROMPT, version, "table_selector", Set.of("NL2SQL"));
        entityManager.createNativeQuery("UPDATE quvi_node_config SET node_type = 'TABLE_SELECTOR' WHERE version_id = :v")
                .setParameter("v", version).executeUpdate();
        entityManager.clear();
        assertThat(nodeConfigs.findByVersionIdAndNodeType(version, NodeType.SCHEMA_LINKING))
                .as("the column still holds the old name").isEmpty();

        assertThat(migration.migrate()).isPositive();
        entityManager.clear();

        NodeConfig node = nodeConfigs.findByVersionIdAndNodeType(version, NodeType.SCHEMA_LINKING).orElseThrow();
        assertThat(node.getContextName()).isEqualTo("schema_linking");
        assertThat(prompts.findByVersionIdAndPromptNameAndDescription(version, "schema_linking", "operator - mine"))
                .isPresent();
        assertThat(scopes.names(ContextScopeKind.PROMPT, version)).containsKey("schema_linking")
                .doesNotContainKey("table_selector");
        assertThat(scopes.names(ContextScopeKind.PROMPT, version).get("schema_linking")).containsExactly("NL2SQL");
        assertThat(migration.migrate()).as("nothing left to move").isZero();
    }

    @Test
    void theOldNameInsideStoredTextMovesToo() {
        Long version = versionService.createVersionForUniverse(universeIdFor(1), "init").getVersionId();
        scopes.setNames(ContextScopeKind.CUSTOM_CONTEXT_NODES, version, "rule1", Set.of("TABLE_SELECTOR", "SQL_AGENT"));
        textStore.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, "9001", CustomContextNodes.FIELD, "TABLE_SELECTOR,SQL_AGENT");
        textStore.write(TextStoreEntityType.CUSTOM_CONTEXT_COMMIT, "user1", "log", "[]");
        textStore.write(TextStoreEntityType.CUSTOM_CONTEXT_COMMIT, "user1", "snap:1",
                "[{\"title\":\"rule1\",\"body\":\"b\",\"nodes\":\"TABLE_SELECTOR\"}]");
        String oldKey = "pipeline:node:TABLE_SELECTOR";
        selections.saveAndFlush(PrSelectedEntry.builder().versionId(version).entryKey(oldKey)
                .entryKeyHash(PrSelectionMatcher.tokenOf(oldKey)).build());

        assertThat(migration.migrate()).isPositive();
        entityManager.clear();

        assertThat(scopes.names(ContextScopeKind.CUSTOM_CONTEXT_NODES, version).get("rule1"))
                .containsExactlyInAnyOrder("SCHEMA_LINKING", "SQL_AGENT");
        assertThat(textStore.read(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, "9001", CustomContextNodes.FIELD))
                .isEqualTo("SCHEMA_LINKING,SQL_AGENT");
        assertThat(textStore.read(TextStoreEntityType.CUSTOM_CONTEXT_COMMIT, "user1", "snap:1"))
                .contains("\"nodes\":\"SCHEMA_LINKING\"").contains("\"body\":\"b\"");
        String newKey = "pipeline:node:SCHEMA_LINKING";
        assertThat(PrSelectionMatcher.ofStored(selections.findByVersionId(version)).contains(newKey))
                .as("the pinned selection still matches the node's diff entry").isTrue();
        assertThat(migration.migrate()).as("nothing left to move").isZero();
    }

    @Test
    void onlyAnExportedFileReadsTheOldName() {
        assertThat(NodeType.byStoredName("TABLE_SELECTOR")).isNull();
        assertThat(CustomContextNodes.parse("TABLE_SELECTOR")).isEmpty();
        assertThat(NodeType.byExportedName("TABLE_SELECTOR")).isEqualTo(NodeType.SCHEMA_LINKING);
        assertThat(CustomContextNodes.parseExported("TABLE_SELECTOR,SQL_AGENT"))
                .containsExactly(NodeType.SCHEMA_LINKING, NodeType.SQL_AGENT);
        assertThat(NodeType.byStoredName("SCHEMA_LINKING")).isEqualTo(NodeType.SCHEMA_LINKING);
        assertThat(List.of(NodeType.values())).extracting(Enum::name).doesNotContain("TABLE_SELECTOR");
    }
}
