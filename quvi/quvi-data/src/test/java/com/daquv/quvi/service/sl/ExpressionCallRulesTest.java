package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.dto.sl.SlExpressionDto;
import com.daquv.quvi.dto.sl.SlValidationResult;
import com.daquv.quvi.dto.sl.ValidationIssue;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — {@code EXPRESSION('name')} 호출은 의존이다. 부를 수 있게 켠 것만 부를 수 있고, 누가 부르는 동안은
 *          끄거나 모양을 바꿀 수 없으며, 이름을 바꾸면 부르는 본문이 따라 바뀌고, 지우면 부르는 쪽도(거슬러 올라가며) 함께
 *          지워진다. 지우기 전의 미리보기는 이름을 [[...]] 로 인용한 설명과 Universe 소유 custom context 본문을 고치지 않고
 *          남는 것으로 보인다. 켜짐 표시는 branch·merge·export/import 를 따라간다.
 *
 * Rule: SL-C7, SL-I23, SL-I24, SL-I27, SL-I29, SL-I42, SL-I43, SL-I65
 */
@DisplayName("Expression 호출 — 저장 규칙과 cascade")
class ExpressionCallRulesTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SlValidationService validationService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private AgentCustomContextRepository customContextRepository;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private TextStoreService textStoreService;

    private static final Integer DB_CONN_ID = 1;
    private static final String CLOSED = "'0010', '0142', '1582'";
    private static final String ACTIVE = "TB_PROD.sale_stat_cd = '01' AND TB_PROD.brch_cd NOT IN (EXPRESSION('closed_branch'))";

    @Test
    @DisplayName("켜짐 표시는 저장소를 거쳐 다시 읽히고, branch 로 복사되고, merge 로 main 에 간다")
    void flagTravelsThroughStorageBranchAndMerge() {
        LayerVersion branch = branch();
        create(branch, "closed_branch", CLOSED, true);
        expressionRepository.flush();

        assertThat(named(branch, "closed_branch").isReferenceable()).isTrue();

        LayerVersion main = mergeService.merge("tester", branch.getVersionId());
        assertThat(named(main, "closed_branch").isReferenceable()).as("merge").isTrue();

        LayerVersion next = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID),
                "next-" + UUID.randomUUID().toString().substring(0, 6), "fork", "tester");
        assertThat(named(next, "closed_branch").isReferenceable()).as("fork").isTrue();
    }

    @Test
    @DisplayName("켜지지 않은 expression 은 부를 수 없다")
    void cannotCallASwitchedOffExpression() {
        LayerVersion branch = branch();
        create(branch, "closed_branch", CLOSED, false);

        assertThatThrownBy(() -> create(branch, "active_product", ACTIVE, true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("closed_branch");
    }

    @Test
    @DisplayName("부를 수 있게 켜려면 모든 컬럼에 테이블 이름이 있어야 한다")
    void referenceableBodyNeedsQualifiedColumns() {
        LayerVersion branch = branch();

        assertThatThrownBy(() -> create(branch, "loose", "sale_stat_cd = '01'", true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("sale_stat_cd");
    }

    @Test
    @DisplayName("본문 서브쿼리 안의 테이블 이름 없는 컬럼은 그 서브쿼리가 읽는 테이블 하나에 있을 때만 받는다")
    void unqualifiedColumnInASubqueryMustBelongToItsOnlyTable() {
        LayerVersion branch = branch();

        create(branch, "above_average", "TB_PROD.bal_amt > (SELECT AVG(bal_amt) FROM TB_PROD)", true);
        assertThatThrownBy(() -> create(branch, "stray",
                "EXISTS (SELECT 1 FROM TB_PROD WHERE TB_PROD.brch_cd = prod_brch_cd)", true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("prod_brch_cd");

        // merge·import 처럼 관문 없이 들어온 상태
        expressionRepository.save(SemanticExpression.builder().versionId(branch.getVersionId()).name("stray")
                .expr("EXISTS (SELECT 1 FROM TB_PROD WHERE TB_PROD.brch_cd = prod_brch_cd)")
                .referenceable(true).build());
        expressionRepository.flush();
        assertThat(validationService.validateVersion(branch.getVersionId()).getIssues())
                .filteredOn(i -> i.getType() == ValidationIssue.IssueType.EXPRESSION_REFERENCEABLE_INVALID)
                .extracting(ValidationIssue::getEntityName)
                .containsExactly("stray");
    }

    @Test
    @DisplayName("서로 부르는 저장은 거부된다")
    void cycleIsRejected() {
        LayerVersion branch = branch();
        create(branch, "a", "TB_PROD.sale_stat_cd = '01'", true);
        create(branch, "b", "TB_PROD.brch_cd = '1' AND EXPRESSION('a')", true);

        assertThatThrownBy(() -> update(branch, "a", null, "TB_PROD.sale_stat_cd = '01' AND EXPRESSION('b')", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("서로");
    }

    @Test
    @DisplayName("이름을 바꾸는 저장은 부르는 쪽이 새 이름을 부르게 된 모습으로 판정된다")
    void renameIsJudgedWithCallersCallingTheNewName() {
        LayerVersion branch = branch();
        create(branch, "a", "TB_PROD.sale_stat_cd = '01'", true);
        create(branch, "x", "TB_PROD.brch_cd = '1' AND EXPRESSION('a')", true);

        assertThatThrownBy(() -> update(branch, "a", "b", "TB_PROD.sale_stat_cd = '01' AND EXPRESSION('x')", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("서로");
        assertThat(named(branch, "x").getExpr()).isEqualTo("TB_PROD.brch_cd = '1' AND EXPRESSION('a')");

        create(branch, "closed_branch", CLOSED, true);
        create(branch, "active_product", ACTIVE, true);
        create(branch, "Retired_Branch", "'0010'", true);
        assertThatThrownBy(() -> update(branch, "closed_branch", "retired_branch", null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("active_product");
    }

    @Test
    @DisplayName("누가 부르는 동안은 끌 수 없고 모양도 바꿀 수 없다")
    void calledExpressionKeepsItsFlagAndShape() {
        LayerVersion branch = branch();
        create(branch, "closed_branch", CLOSED, true);
        create(branch, "active_product", ACTIVE, true);

        assertThatThrownBy(() -> update(branch, "closed_branch", null, null, false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("active_product");
        assertThatThrownBy(() -> update(branch, "closed_branch", null, "TB_PROD.brch_cd = '0010'", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("active_product");
    }

    @Test
    @DisplayName("이름을 바꾸면 부르는 본문의 EXPRESSION('옛 이름') 이 새 이름이 된다")
    void renameFollowsIntoCallers() {
        LayerVersion branch = branch();
        create(branch, "closed_branch", CLOSED, true);
        create(branch, "active_product", "/* 주석은 그대로 */ " + ACTIVE, true);

        update(branch, "closed_branch", "deactivated_branch", null, null);

        assertThat(named(branch, "active_product").getExpr())
                .isEqualTo("/* 주석은 그대로 */ TB_PROD.sale_stat_cd = '01' "
                        + "AND TB_PROD.brch_cd NOT IN (EXPRESSION('deactivated_branch'))");
    }

    @Test
    @DisplayName("지우면 먼저 부르는 쪽을 보여 주고, 확인하면 거슬러 올라가며 함께 지운다")
    void deleteShowsCallersThenTakesThemAlong() {
        LayerVersion branch = branch();
        create(branch, "closed_branch", CLOSED, true);
        create(branch, "active_product", ACTIVE, true);
        create(branch, "active_kpi", "COUNT(CASE WHEN EXPRESSION('active_product') THEN 1 END)", false);
        create(branch, "unrelated", "SUM(TB_PROD.bal_amt)", false);
        Long target = named(branch, "closed_branch").getExpressionId();

        CascadeDeletePreviewDto preview = semanticLayerService.deleteExpression(branch.getVersionId(), target, false);
        assertThat(preview).isNotNull();
        assertThat(preview.getExpressions()).extracting(CascadeDeletePreviewDto.DependentEntity::getName)
                .containsExactly("active_product", "active_kpi");
        assertThat(names(branch)).contains("closed_branch");

        semanticLayerService.deleteExpression(branch.getVersionId(), target, true);
        assertThat(names(branch)).containsExactly("unrelated");
    }

    @Test
    @DisplayName("부르는 식이 없어도 이름을 인용한 설명이 있으면 지우기 전에 보이고, 그 설명은 고치지 않고 남긴다")
    void deleteShowsCitingDescriptionsEvenWithoutCallers() {
        LayerVersion branch = branch();
        create(branch, "closed_branch", CLOSED, true);
        create(branch, "balance", "/* [[closed_branch]] 를 뺀 잔액과 견준다 */ SUM(TB_PROD.bal_amt)", false);
        Long target = named(branch, "closed_branch").getExpressionId();

        CascadeDeletePreviewDto preview = semanticLayerService.deleteExpression(branch.getVersionId(), target, false);

        assertThat(preview).isNotNull();
        assertThat(preview.getExpressions()).isEmpty();
        assertThat(preview.getDescriptions()).extracting(CascadeDeletePreviewDto.DependentEntity::getKind,
                CascadeDeletePreviewDto.DependentEntity::getName).containsExactly(tuple("EXPRESSION", "balance"));
        assertThat(names(branch)).contains("closed_branch");

        semanticLayerService.deleteExpression(branch.getVersionId(), target, true);
        assertThat(names(branch)).containsExactly("balance");
        assertThat(named(branch, "balance").getExpr()).contains("[[closed_branch]]");
    }

    @Test
    @DisplayName("함께 지워질 부르는 식을 이름으로 인용한 설명도 지우기 전에 보이고, 그 설명은 고치지 않고 남긴다")
    void deleteShowsDescriptionsCitingCallersItTakesAlong() {
        LayerVersion branch = branch();
        create(branch, "closed_branch", CLOSED, true);
        create(branch, "active_product", ACTIVE, true);
        create(branch, "balance", "/* [[active_product]] 의 잔액과 견준다 */ SUM(TB_PROD.bal_amt)", false);
        Long target = named(branch, "closed_branch").getExpressionId();

        CascadeDeletePreviewDto preview = semanticLayerService.deleteExpression(branch.getVersionId(), target, false);

        assertThat(preview).isNotNull();
        assertThat(preview.getExpressions()).extracting(CascadeDeletePreviewDto.DependentEntity::getName)
                .containsExactly("active_product");
        assertThat(preview.getDescriptions()).extracting(CascadeDeletePreviewDto.DependentEntity::getKind,
                CascadeDeletePreviewDto.DependentEntity::getName).containsExactly(tuple("EXPRESSION", "balance"));

        semanticLayerService.deleteExpression(branch.getVersionId(), target, true);
        assertThat(names(branch)).containsExactly("balance");
        assertThat(named(branch, "balance").getExpr()).contains("[[active_product]]");
    }

    @Test
    @DisplayName("Universe 소유 Skill 본문이 이름을 인용해도 지우기 전에 보이고, 그 본문은 고치지 않고 남긴다")
    void deleteShowsCitingCustomContextBodies() {
        LayerVersion branch = branch();
        create(branch, "closed_branch", CLOSED, true);
        AgentCustomContext skill = customContextRepository.saveAndFlush(AgentCustomContext.builder()
                .versionId(branch.getVersionId()).ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).kind(AgentCustomContextKind.SKILL)
                .title("branch_results").description("지점 실적을 물을 때")
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build());
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(skill.getId()), "body",
                "실적에서 [[closed_branch]] 지점은 뺀다.");
        Long target = named(branch, "closed_branch").getExpressionId();

        CascadeDeletePreviewDto preview = semanticLayerService.deleteExpression(branch.getVersionId(), target, false);

        assertThat(preview).isNotNull();
        assertThat(preview.getExpressions()).isEmpty();
        assertThat(preview.getDescriptions()).extracting(CascadeDeletePreviewDto.DependentEntity::getKind,
                CascadeDeletePreviewDto.DependentEntity::getName).containsExactly(tuple("SKILL", "branch_results"));

        semanticLayerService.deleteExpression(branch.getVersionId(), target, true);
        assertThat(names(branch)).doesNotContain("closed_branch");
        assertThat(customContextService.readBody(skill.getId())).contains("[[closed_branch]]");
    }

    @Test
    @DisplayName("저장 관문을 지나지 않고 들어온 깨진 호출은 version 검사가 ERROR 로 잡는다")
    void versionCheckCatchesCallsThatSkippedTheGate() {
        LayerVersion branch = branch();
        create(branch, "closed_branch", CLOSED, true);
        create(branch, "active_product", ACTIVE, true);
        // merge·import 처럼 관문 없이 불리는 쪽만 사라진 상태
        expressionRepository.delete(named(branch, "closed_branch"));
        expressionRepository.flush();

        SlValidationResult result = validationService.validateVersion(branch.getVersionId());
        assertThat(result.getIssues())
                .filteredOn(i -> i.getType() == ValidationIssue.IssueType.EXPRESSION_CALL_BROKEN)
                .extracting(ValidationIssue::getEntityName)
                .containsExactly("active_product");
    }

    @Test
    @DisplayName("대소문자만 다른 expression 둘에 맞는 호출은 저장되지 않고, 불리는 이름과 대소문자만 다른 이름도 들일 수 없다")
    void callFoldingOntoTwoExpressionsIsRejectedAtSave() {
        LayerVersion branch = branch();
        create(branch, "closed_branch", CLOSED, true);
        create(branch, "Closed_Branch", "'0010'", true);

        assertThatThrownBy(() -> create(branch, "active_product", ACTIVE, true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("closed_branch")
                .hasMessageContaining("Closed_Branch");

        create(branch, "open_branch", "'0200', '0300'", true);
        create(branch, "open_product", "TB_PROD.brch_cd IN (EXPRESSION('open_branch'))", true);
        assertThatThrownBy(() -> create(branch, "OPEN_BRANCH", "'0400'", true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("open_product");
        assertThatThrownBy(() -> update(branch, "Closed_Branch", "Open_Branch", null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("open_product");
    }

    @Test
    @DisplayName("관문 없이 들어온 대소문자만 다른 둘은 version 검사가 잡고, 한쪽 이름을 바꾸면 그 이름 그대로 쓴 호출만 따라간다")
    void namesakesThatSkippedTheGateAreFlaggedAndRenameFollowsTheExactSpelling() {
        LayerVersion branch = branch();
        create(branch, "closed_branch", CLOSED, true);
        create(branch, "active_product", ACTIVE, true);
        // merge·import 처럼 관문 없이 들어온 상태
        expressionRepository.save(SemanticExpression.builder().versionId(branch.getVersionId())
                .name("Closed_Branch").expr("'0010'").referenceable(true).build());
        expressionRepository.save(SemanticExpression.builder().versionId(branch.getVersionId())
                .name("legacy_product").expr("TB_PROD.brch_cd IN (EXPRESSION('Closed_Branch'))")
                .referenceable(true).build());
        expressionRepository.flush();

        assertThat(validationService.validateVersion(branch.getVersionId()).getIssues())
                .filteredOn(i -> i.getType() == ValidationIssue.IssueType.EXPRESSION_CALL_AMBIGUOUS)
                .extracting(ValidationIssue::getEntityName)
                .containsExactlyInAnyOrder("active_product", "legacy_product");

        update(branch, "Closed_Branch", "retired_branch", null, null);

        assertThat(named(branch, "legacy_product").getExpr())
                .isEqualTo("TB_PROD.brch_cd IN (EXPRESSION('retired_branch'))");
        assertThat(named(branch, "active_product").getExpr()).isEqualTo(ACTIVE);
        assertThat(validationService.validateVersion(branch.getVersionId()).getIssues())
                .filteredOn(i -> i.getType() == ValidationIssue.IssueType.EXPRESSION_CALL_AMBIGUOUS)
                .isEmpty();
    }

    @Test
    @DisplayName("켜짐도 꺼짐도 export 에 실리고, import 는 키가 없으면 그대로 두고 false 면 끈다")
    void exportImportCarriesTheFlag() {
        LayerVersion branch = branch();
        create(branch, "closed_branch", CLOSED, true);
        create(branch, "open_branch", "'0200'", false);

        Map<String, Object> exported = exportImportService.exportVersion(branch.getVersionId(), ExportScope.SL);
        Map<String, Object> entry = expressionEntry(exported, "closed_branch");
        assertThat(entry).containsEntry("referenceable", true);
        assertThat(expressionEntry(exported, "open_branch")).containsEntry("referenceable", false);

        // 들여오는 쪽에서 켜져 있어도 내보낸 version 의 꺼짐이 따라간다
        update(branch, "open_branch", "open_branch", null, true);
        exportImportService.mergeImport(branch.getVersionId(), exported, ExportScope.SL);
        assertThat(named(branch, "open_branch").isReferenceable()).isFalse();

        entry.remove("referenceable");
        exportImportService.mergeImport(branch.getVersionId(), exported, ExportScope.SL);
        assertThat(named(branch, "closed_branch").isReferenceable()).as("옛 파일은 끄지 않는다").isTrue();

        entry.put("referenceable", false);
        exportImportService.mergeImport(branch.getVersionId(), exported, ExportScope.SL);
        assertThat(named(branch, "closed_branch").isReferenceable()).isFalse();
    }

    @Test
    @DisplayName("import 가 payload 에 없는 expression 여럿을 지울 때 서로 부르는 것도 한 번씩만 지우고, payload 가 부르는 것은 남긴다")
    void importRemovesAbsentExpressionsTogetherWithTheirCallers() {
        LayerVersion branch = branch();
        create(branch, "closed_branch", CLOSED, true);
        create(branch, "active_product", ACTIVE, true);
        create(branch, "active_kpi", "COUNT(CASE WHEN EXPRESSION('active_product') THEN 1 END)", false);
        create(branch, "unrelated", "SUM(TB_PROD.bal_amt)", false);
        create(branch, "stale", "MAX(TB_PROD.bal_amt)", false);
        create(branch, "open_branch", "'0200'", true);
        create(branch, "open_product", "TB_PROD.brch_cd IN (EXPRESSION('open_branch'))", false);

        Map<String, Object> exported = exportImportService.exportVersion(branch.getVersionId(), ExportScope.SL);
        // closed_branch 를 부르는 사슬은 payload 에서 모두 빠졌고, open_branch 는 빠졌지만 payload 의 open_product 가 부른다
        ((List<Map<String, Object>>) exported.get("expressions"))
                .removeIf(e -> List.of("closed_branch", "active_product", "active_kpi", "stale", "open_branch")
                        .contains(e.get("name")));

        exportImportService.mergeImport(branch.getVersionId(), exported, ExportScope.SL);

        assertThat(names(branch)).containsExactlyInAnyOrder("unrelated", "open_branch", "open_product");
    }

    // ===== fixtures =====

    private LayerVersion branch() {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        SemanticTable m = tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("TB_PROD")
                .tableName("TB_PROD")
                .build());
        for (String column : List.of("sale_stat_cd", "brch_cd", "bal_amt")) {
            columnRepository.save(SemanticColumn.builder()
                    .versionId(m.getVersionId())
                    .tableId(m.getTableId())
                    .name(column)
                    .column(column)
                    .type("varchar")
                    .visibility(ColumnVisibility.INCLUDED)
                    .build());
        }
        return versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID),
                "calls-" + UUID.randomUUID().toString().substring(0, 6), "expression calls", "tester");
    }

    private void create(LayerVersion version, String name, String expr, boolean referenceable) {
        semanticLayerService.createExpression(version.getVersionId(), new SlExpressionDto(name, expr, referenceable));
    }

    private void update(LayerVersion version, String name, String newName, String newExpr, Boolean referenceable) {
        SlExpressionDto dto = new SlExpressionDto(newName, newExpr, referenceable);
        semanticLayerService.updateExpression(version.getVersionId(), named(version, name).getExpressionId(), dto);
    }

    private SemanticExpression named(LayerVersion version, String name) {
        return expressionRepository.findByVersionIdAndName(version.getVersionId(), name)
                .orElseThrow(() -> new AssertionError("expression not found: " + name));
    }

    private List<String> names(LayerVersion version) {
        return expressionRepository.findByVersionIdOrderByExpressionIdAsc(version.getVersionId()).stream()
                .map(SemanticExpression::getName).toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> expressionEntry(Map<String, Object> exported, String name) {
        return ((List<Map<String, Object>>) exported.get("expressions")).stream()
                .filter(e -> name.equals(e.get("name")))
                .findFirst()
                .orElseThrow();
    }
}
