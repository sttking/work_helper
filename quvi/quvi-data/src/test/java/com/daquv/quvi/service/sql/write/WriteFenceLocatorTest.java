package com.daquv.quvi.service.sql.write;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.AccessRuleEnforcement;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — a write is fenced off a table that has an Access Rule, Masking or an Encryption / Decryption Key
 * Name on a semantic table mapped to it in any Universe binding its DB Source, while that rule stands in a live version;
 * a rule left only in a closed version fences nothing. A name written without a schema matches the table in any schema.
 * A mandatory row rule that is the same in every live version does not fence; it comes back for the write to be held to,
 * under every name the write spells its table with.
 * When the tables a write touches could not all be read, any fenced table of its DB Source fences it.
 *
 * Rule: SX-C6
 */
class WriteFenceLocatorTest extends BaseIntegrationTest {

    private static final long SOURCE = 9101L;

    @Autowired private WriteFenceLocator locator;
    @Autowired private LayerVersionRepository versions;
    @Autowired private UniverseSourceRepository bindings;
    @Autowired private SemanticTableRepository tables;
    @Autowired private SemanticColumnRepository columns;
    @Autowired private SemanticAccessRuleRepository rules;

    @Test
    void aRuleInAnotherUniverseFencesTheTableItIsMappedTo() {
        Long otherUniverseMain = version(9202L, LayerVersionStatus.ACTIVE);
        SemanticTable orders = table(otherUniverseMain, bind(9202L), "sales", "orders");
        rules.saveAndFlush(SemanticAccessRule.builder().tableId(orders.getTableId()).versionId(otherUniverseMain)
                .ruleType(AccessRuleType.WHERE).enforcement(AccessRuleEnforcement.MANDATORY)
                .expression("region = {{region}}").build());

        assertThat(locator.locate(SOURCE, Set.of("sales.orders"), true).rowRuled()).containsExactly("sales.orders");
        assertThat(locator.locate(SOURCE, Set.of("orders"), true).rowRuled()).containsExactly("orders");
        assertThat(locator.locate(SOURCE, Set.of("archive.orders"), true).rowRuled()).isEmpty();
        assertThat(locator.locate(SOURCE, Set.of("customers"), true).fenced()).isFalse();
    }

    @Test
    void aDenyOrAConditionalColumnRuleFencesNothingAndComesBackToBeJudged() {
        Long main = version(9206L, LayerVersionStatus.ACTIVE);
        Long universeSource = bind(9206L);
        SemanticTable payroll = table(main, universeSource, null, "payroll");
        column(main, payroll, MaskLevel.NONE, null);
        rules.saveAndFlush(SemanticAccessRule.builder().tableId(payroll.getTableId()).versionId(main)
                .ruleType(AccessRuleType.DENY).enforcement(AccessRuleEnforcement.MANDATORY)
                .expression("{{groups}} IN ('hr')").build());
        rules.saveAndFlush(SemanticAccessRule.builder().tableId(payroll.getTableId()).versionId(main)
                .ruleType(AccessRuleType.COLUMN).enforcement(AccessRuleEnforcement.MANDATORY)
                .expression("c").condition("{{groups}} IN ('hr')").build());

        WriteFenceLocator.Fence fence = locator.locate(SOURCE, Set.of("payroll"), true);

        assertThat(fence.fenced()).isFalse();
        assertThat(fence.rules()).extracting(WriteFenceLocator.Rule::type)
                .containsExactlyInAnyOrder(AccessRuleType.DENY, AccessRuleType.COLUMN);
        assertThat(fence.rules()).filteredOn(r -> r.type() == AccessRuleType.COLUMN).singleElement()
                .satisfies(r -> assertThat(r.hidden()).containsKey("c"));
    }

    @Test
    void aRuleThatCannotBeJudgedOnAWriteStillFencesBesideOnesThatCan() {
        Long main = version(9207L, LayerVersionStatus.ACTIVE);
        Long universeSource = bind(9207L);
        SemanticTable ledger = table(main, universeSource, null, "ledger");
        SemanticTable visibleList = table(main, universeSource, null, "visible_list");
        column(main, ledger, MaskLevel.NONE, null);
        rules.saveAndFlush(SemanticAccessRule.builder().tableId(ledger.getTableId()).versionId(main)
                .ruleType(AccessRuleType.DENY).enforcement(AccessRuleEnforcement.MANDATORY)
                .expression("{{groups}} IN ('hr')").build());
        rules.saveAndFlush(SemanticAccessRule.builder().tableId(ledger.getTableId()).versionId(main)
                .ruleType(AccessRuleType.WHERE).enforcement(AccessRuleEnforcement.MANDATORY)
                .expression("owner = {{user}}").build());
        rules.saveAndFlush(SemanticAccessRule.builder().tableId(visibleList.getTableId()).versionId(main)
                .ruleType(AccessRuleType.COLUMN).enforcement(AccessRuleEnforcement.MANDATORY)
                .expression("{{cols}}").build());

        WriteFenceLocator.Fence held = locator.locate(SOURCE, Set.of("ledger"), true);
        assertThat(held.names()).isEmpty();
        assertThat(held.rowRuled()).containsExactly("ledger");
        assertThat(held.rules()).extracting(WriteFenceLocator.Rule::type).containsExactly(AccessRuleType.DENY);
        assertThat(locator.locate(SOURCE, Set.of("visible_list"), true).names()).containsExactly("visible_list");
    }

    @Test
    void everyWayAWriteSpellsARowRuledTableComesBack() {
        Long main = version(9211L, LayerVersionStatus.ACTIVE);
        SemanticTable claims = table(main, bind(9211L), null, "claims");
        rules.saveAndFlush(SemanticAccessRule.builder().tableId(claims.getTableId()).versionId(main)
                .ruleType(AccessRuleType.WHERE).enforcement(AccessRuleEnforcement.MANDATORY)
                .expression("email = {{email}}").build());

        WriteFenceLocator.Fence fence = locator.locate(SOURCE, List.of("public.claims", "claims", "notes"), true);

        assertThat(fence.fenced()).isFalse();
        assertThat(fence.rowRuled()).containsExactly("public.claims", "claims");
    }

    @Test
    void aRowRuleThatDiffersBetweenLiveVersionsOrMayBeSkippedFences() {
        Long main = version(9209L, LayerVersionStatus.ACTIVE);
        Long branch = version(9210L, LayerVersionStatus.PR_OPEN);
        SemanticTable here = table(main, bind(9209L), null, "claims");
        SemanticTable there = table(branch, bind(9210L), null, "claims");
        SemanticTable loose = table(main, here.getUniverseSourceId(), null, "loose");
        for (SemanticTable table : List.of(here, there, loose)) {
            rules.saveAndFlush(SemanticAccessRule.builder().tableId(table.getTableId()).versionId(table.getVersionId())
                    .ruleType(AccessRuleType.WHERE)
                    .enforcement(table == loose ? AccessRuleEnforcement.BEST_EFFORT : AccessRuleEnforcement.MANDATORY)
                    .expression(table == there ? "email = {{email}} OR TRUE" : "email = {{email}}").build());
        }

        assertThat(locator.locate(SOURCE, Set.of("claims"), true).names()).containsExactly("claims");
        assertThat(locator.locate(SOURCE, Set.of("claims"), true).rowRuled()).isEmpty();
        assertThat(locator.locate(SOURCE, Set.of("loose"), true).names()).containsExactly("loose");
    }

    @Test
    void aDenyRuleFencesWhenTheTablesAWriteTouchesCouldNotAllBeRead() {
        Long main = version(9208L, LayerVersionStatus.ACTIVE);
        SemanticTable payroll = table(main, bind(9208L), null, "payroll");
        rules.saveAndFlush(SemanticAccessRule.builder().tableId(payroll.getTableId()).versionId(main)
                .ruleType(AccessRuleType.DENY).enforcement(AccessRuleEnforcement.MANDATORY)
                .expression("{{groups}} IN ('hr')").build());

        assertThat(locator.locate(SOURCE, Set.of("anything"), false).fenced()).isTrue();
    }

    @Test
    void maskingOrAKeyNameOnAColumnFencesItsTable() {
        Long main = version(9203L, LayerVersionStatus.ACTIVE);
        Long universeSource = bind(9203L);
        SemanticTable customers = table(main, universeSource, null, "customers");
        SemanticTable cards = table(main, universeSource, null, "cards");
        column(main, customers, MaskLevel.HIDE_FROM_USERS, null);
        column(main, cards, MaskLevel.NONE, "card-key");

        assertThat(locator.locate(SOURCE, List.of("customers", "cards"), true).names())
                .containsExactlyInAnyOrder("customers", "cards");
    }

    @Test
    void aRuleLeftOnlyInAClosedVersionFencesNothing() {
        Long merged = version(9204L, LayerVersionStatus.MERGED);
        SemanticTable orders = table(merged, bind(9204L), null, "ledger");
        column(merged, orders, MaskLevel.HIDE_FROM_EVERYONE, null);

        assertThat(locator.locate(SOURCE, Set.of("ledger"), true).fenced()).isFalse();
    }

    @Test
    void unreadTablesAreFencedWhenAnyTableOfTheSourceIs() {
        Long main = version(9205L, LayerVersionStatus.PR_OPEN);
        SemanticTable payroll = table(main, bind(9205L), null, "payroll");
        column(main, payroll, MaskLevel.HIDE_ON_SCREENS, null);

        assertThat(locator.locate(SOURCE, Set.of("anything"), false).fenced()).isTrue();
        assertThat(locator.locate(SOURCE + 1, Set.of("anything"), false).fenced()).isFalse();
    }

    private Long version(Long universeId, LayerVersionStatus status) {
        return versions.saveAndFlush(LayerVersion.builder().universeId(universeId).version(1).branchName("main").message("m").status(status)
                .createdBy("user1").build()).getVersionId();
    }

    private Long bind(Long universeId) {
        return bindings.saveAndFlush(UniverseSource.builder().universeId(universeId).sourceKind(UniverseSourceKind.DB)
                .sourceId(SOURCE).build()).getUniverseSourceId();
    }

    private SemanticTable table(Long versionId, Long universeSourceId, String schema, String tableName) {
        return tables.saveAndFlush(SemanticTable.builder().versionId(versionId).universeSourceId(universeSourceId)
                .schemaName(schema).tableName(tableName).build());
    }

    private void column(Long versionId, SemanticTable table, MaskLevel level, String encKey) {
        columns.saveAndFlush(SemanticColumn.builder().versionId(versionId).tableId(table.getTableId()).name("c")
                .column("c").visibility(ColumnVisibility.INCLUDED).maskLevel(level).encKey(encKey).build());
    }
}
