package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.dto.sl.SlBulkColumnStatusResultDto;
import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.entity.AccessRuleEnforcement;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 컬럼을 EXCLUDED 로 내릴 때 그 컬럼을 쓰는 Access Rule 은 영향 목록에 따로 실리고, 확인 없이는 아무것도
 * 바뀌지 않는다. 확인해도 Access Rule 은 지워지거나 고쳐지지 않는다 — 내린 뒤 그 규칙은 고칠 때까지 결함이라, 알리지 않으면
 * 그 table 의 질의가 모두 규칙 결함으로 막히는데 운영자는 원인을 모른다. 규칙이 그 컬럼을 semantic 이름으로 쓰든 physical
 * 이름으로 쓰든 같고, {@code {{변수}}}·문자열 리터럴 안의 같은 글자는 쓰는 것이 아니다.
 *
 * Rule: SL-I48, SL-I41
 */
class ExcludingAColumnAnAccessRuleUsesTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SlVersionService versionService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticAccessRuleRepository accessRuleRepository;

    private Long v;
    private SemanticTable orders;

    private void givenBranch(String branchName) {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), branchName, "exclude with access rule", "tester");
        v = branch.getVersionId();
        orders = tableRepository.save(SemanticTable.builder()
                .versionId(v).universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("orders").tableName("orders").build());
    }

    private SemanticColumn column(String name, String physical) {
        return columnRepository.save(SemanticColumn.builder()
                .versionId(v).tableId(orders.getTableId())
                .name(name).column(physical).type("varchar")
                .visibility(ColumnVisibility.INCLUDED).build());
    }

    private SemanticAccessRule rule(AccessRuleType type, AccessRuleEnforcement enforcement, String expression) {
        return accessRuleRepository.save(SemanticAccessRule.builder()
                .versionId(v).tableId(orders.getTableId())
                .ruleType(type).enforcement(enforcement).expression(expression).build());
    }

    private ColumnVisibility visibilityOf(SemanticColumn c) {
        return columnRepository.findById(new SemanticColumn.PK(c.getColumnId(), v)).orElseThrow().getVisibility();
    }

    @Test
    void bulkExcludeListsTheRuleApartFromDependents_andMovesNothingUntilConfirmed() {
        givenBranch("tester/exclude-rule-bulk");
        SemanticColumn branch = column("branch", "br_cd");
        column("amount", "amount");
        SemanticAccessRule where = rule(AccessRuleType.WHERE, AccessRuleEnforcement.MANDATORY, "br_cd = {{branch}}");

        Object outcome = semanticLayerService.setColumnStatuses(
                v, orders.getTableId(), List.of(branch.getColumnId()), ColumnVisibility.EXCLUDED, false);

        assertThat(outcome).isInstanceOf(CascadeDeletePreviewDto.class);
        CascadeDeletePreviewDto preview = (CascadeDeletePreviewDto) outcome;
        assertThat(preview.getAccessRules()).singleElement().satisfies(r -> {
            assertThat(r.getId()).isEqualTo(where.getAccessRuleId());
            assertThat(r.getType()).isEqualTo("where");
            assertThat(r.getEnforcement()).isEqualTo("mandatory");
            assertThat(r.getExpression()).isEqualTo("br_cd = {{branch}}");
        });
        assertThat(preview.getDescriptions()).isEmpty();
        assertThat(visibilityOf(branch)).isEqualTo(ColumnVisibility.INCLUDED);

        SlBulkColumnStatusResultDto done = (SlBulkColumnStatusResultDto) semanticLayerService.setColumnStatuses(
                v, orders.getTableId(), List.of(branch.getColumnId()), ColumnVisibility.EXCLUDED, true);

        assertThat(done.getChanged()).isEqualTo(1);
        assertThat(visibilityOf(branch)).isEqualTo(ColumnVisibility.EXCLUDED);
        assertThat(accessRuleRepository.findByVersionIdAndTableIdOrderByAccessRuleIdAsc(v, orders.getTableId()))
                .extracting(SemanticAccessRule::getExpression).containsExactly("br_cd = {{branch}}");
    }

    @Test
    void singleEditAsksTheSameForAColumnRuleNamingTheSemanticName() {
        givenBranch("tester/exclude-rule-single");
        SemanticColumn salary = column("salary", "sal_amt");
        rule(AccessRuleType.COLUMN, AccessRuleEnforcement.MANDATORY, "emp_no, salary");

        SlColumnDto dto = new SlColumnDto();
        dto.setVisibility(ColumnVisibility.EXCLUDED);
        SemanticLayerService.ColumnUpdate outcome = semanticLayerService.updateColumn(v, salary.getColumnId(), dto, false);

        assertThat(outcome).isInstanceOf(SemanticLayerService.ColumnCascadePreview.class);
        assertThat(((SemanticLayerService.ColumnCascadePreview) outcome).preview().getAccessRules())
                .extracting(CascadeDeletePreviewDto.AffectedAccessRule::getType).containsExactly("column");
        assertThat(visibilityOf(salary)).isEqualTo(ColumnVisibility.INCLUDED);
    }

    @Test
    void theSameLettersInsideAPlaceholderOrALiteralAreNotAUse() {
        givenBranch("tester/exclude-rule-none");
        SemanticColumn region = column("region", "region");
        rule(AccessRuleType.WHERE, AccessRuleEnforcement.BEST_EFFORT, "dept = {{region}} OR note = 'region'");

        Object outcome = semanticLayerService.setColumnStatuses(
                v, orders.getTableId(), List.of(region.getColumnId()), ColumnVisibility.EXCLUDED, false);

        assertThat(outcome).isInstanceOf(SlBulkColumnStatusResultDto.class);
        assertThat(visibilityOf(region)).isEqualTo(ColumnVisibility.EXCLUDED);
    }
}
