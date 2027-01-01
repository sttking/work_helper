package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.entity.AccessRuleEnforcement;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;
import com.daquv.quvi.service.sl.branch.SlMergeCheckService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — 한 소스의 서로 다른 schema 에 있는 같은 이름의 테이블은 version diff·merge 에서 서로 다른
 * model 이고, 하나뿐인 테이블의 schema 편집도 테이블 이름의 대소문자만 바꾼 편집도 삭제+추가가 아니라 같은 model 의 수정이다.
 *
 * <p>앞쪽이 틀리면 한쪽 model 이 map 에서 덮여 그 변경이 merge 에서 조용히 사라지거나 다른 schema 의 model 에
 * 쓰인다. 뒤쪽이 틀리면 schema 만 고친 merge 가 그 model 을 딛는 expression·join 을 걷는다.
 *
 * <p>같은 branch 가 schema 와 그 model 의 element·Access Rule 을 함께 고쳐도 merge 의 새 main 은 셋을 모두 담는다 —
 * model entry 가 model 을 옮긴 뒤에도 자식 entry 가 그 model 을 찾는다.
 *
 * <p>빈 database·schema 는 null 이든 빈 글이든 소스의 기본값이다 — 둘 사이로만 다른 semantic table 은 수정도 충돌도 아니다.
 *
 * <p>merge·rebase 가 서로 다른 semantic table 둘을 한 물리 테이블에 모으면 멈춘다 — 저장은 막는 상태를 반영이 만들지 않는다.
 *
 * Rule: SL-C3, SL-I4, SL-I6, SV-C4
 */
class SameSourceOtherSchemaDiffTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionDiffService diffService;
    @Autowired private SlVersionDiffApplyService applyService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticAccessRuleRepository accessRuleRepository;
    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SlMergeCheckService mergeCheckService;
    @PersistenceContext private EntityManager em;

    private static final String TABLE = "orders";

    private LayerVersion version(int v, String branchName) {
        return versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1))
                .version(v).branchName(branchName)
                .status(LayerVersionStatus.ACTIVE).build());
    }

    private void model(Long versionId, String name, String schema, String description) {
        tableRepository.save(SemanticTable.builder()
                .versionId(versionId).universeSourceId(universeSourceIdFor(1))
                .name(name).tableName(TABLE).schemaName(schema).description(description).build());
    }

    @Test
    void sameTableInTwoSchemas_bothSurviveTheDiffWithSeparateKeys() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        model(branch.getVersionId(), "sales_orders", "s1", "매출 주문");
        model(branch.getVersionId(), "hr_orders", "s2", "인사 발령");
        em.flush();
        em.clear();

        List<DiffEntry> models = tableEntries(diffService.diffVersions(base.getVersionId(), branch.getVersionId()));

        assertThat(models)
                .extracting(DiffEntry::getName, DiffEntry::getSchemaName, DiffEntry::getStatus)
                .containsExactlyInAnyOrder(tuple(TABLE, "s1", DiffStatus.ADDED), tuple(TABLE, "s2", DiffStatus.ADDED));
        assertThat(models).extracting(DiffEntry::getEntryKey).doesNotHaveDuplicates();
    }

    @Test
    void modifiedEntryLandsOnTheTableOfItsOwnSchema() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        LayerVersion target = version(3, "main-new");
        for (LayerVersion v : List.of(base, branch, target)) {
            model(v.getVersionId(), "sales_orders", "s1", "매출 주문");
            model(v.getVersionId(), "hr_orders", "s2", v == branch ? "인사 발령 — 고침" : "인사 발령");
        }
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), branch.getVersionId());
        applyService.applyDiff(diff, target.getVersionId(), branch.getVersionId());
        em.flush();
        em.clear();

        assertThat(tableRepository.findByVersionIdOrderByNameAsc(target.getVersionId()))
                .extracting(SemanticTable::getSchemaName, SemanticTable::getDescription)
                .containsExactlyInAnyOrder(tuple("s1", "매출 주문"), tuple("s2", "인사 발령 — 고침"));
    }

    @Test
    void schemaEditOfALoneTableIsAModificationOfThatTable() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        model(base.getVersionId(), "orders", null, "주문");
        model(branch.getVersionId(), "orders", "s9", "주문");
        em.flush();
        em.clear();

        List<DiffEntry> models = diffService.diffVersions(base.getVersionId(), branch.getVersionId()).getEntries()
                .stream().filter(e -> e.getCategory() == DiffCategory.TABLE).toList();

        assertThat(models).extracting(DiffEntry::getStatus).containsExactly(DiffStatus.MODIFIED);
        assertThat(models.get(0).getChanges()).extracting(SlDiffResult.FieldChange::getField).contains("schemaName");
    }

    @Test
    void caseOnlyTableNameEditIsAModificationOfThatTableAndMergesOntoIt() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        LayerVersion target = version(3, "main-new");
        for (LayerVersion v : List.of(base, branch, target)) {
            tableRepository.save(SemanticTable.builder()
                    .versionId(v.getVersionId()).universeSourceId(universeSourceIdFor(1))
                    .name("orders").tableName(v == branch ? "ORDERS" : "orders").description("주문").build());
        }
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), branch.getVersionId());
        List<DiffEntry> models = tableEntries(diff);
        assertThat(models).extracting(DiffEntry::getStatus).containsExactly(DiffStatus.MODIFIED);
        assertThat(models.get(0).getChanges()).extracting(SlDiffResult.FieldChange::getField).contains("tableName");

        applyService.applyDiff(diff, target.getVersionId(), branch.getVersionId());
        em.flush();
        em.clear();

        assertThat(tableRepository.findByVersionIdOrderByNameAsc(target.getVersionId()))
                .extracting(SemanticTable::getTableName).containsExactly("ORDERS");
    }

    private void tableWithChildren(Long versionId, String schema, String label, String ruleExpression) {
        SemanticTable model = tableRepository.save(SemanticTable.builder()
                .versionId(versionId).universeSourceId(universeSourceIdFor(1))
                .name("Orders").tableName(TABLE).schemaName(schema).build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(versionId).tableId(model.getTableId())
                .name("id").column("id").label(label).visibility(ColumnVisibility.INCLUDED).build());
        accessRuleRepository.save(SemanticAccessRule.builder()
                .tableId(model.getTableId()).versionId(versionId)
                .ruleType(AccessRuleType.WHERE).enforcement(AccessRuleEnforcement.MANDATORY)
                .expression(ruleExpression).build());
    }

    @Test
    void schemaEditTogetherWithColumnAndAccessRuleEditKeepsAllThree() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        LayerVersion target = version(3, "main-new");
        tableWithChildren(base.getVersionId(), "s1", "옛 라벨", "tenant_id = {{tenant}}");
        tableWithChildren(branch.getVersionId(), "s9", "새 라벨", "tenant_id = {{tenant}} AND deleted = 0");
        tableWithChildren(target.getVersionId(), "s1", "옛 라벨", "tenant_id = {{tenant}}");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), branch.getVersionId());
        applyService.applyDiff(diff, target.getVersionId(), branch.getVersionId());
        em.flush();
        em.clear();

        SemanticTable merged = tableRepository.findByVersionIdOrderByNameAsc(target.getVersionId()).get(0);
        assertThat(merged.getSchemaName()).isEqualTo("s9");
        assertThat(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(
                target.getVersionId(), merged.getTableId(), "id"))
                .get().extracting(SemanticColumn::getLabel).isEqualTo("새 라벨");
        assertThat(accessRuleRepository.findByVersionIdAndTableIdOrderByAccessRuleIdAsc(
                target.getVersionId(), merged.getTableId()))
                .extracting(SemanticAccessRule::getExpression)
                .containsExactly("tenant_id = {{tenant}} AND deleted = 0");
    }

    @Test
    void childEditWhoseTableIsMissingInTargetIsRejectedNotSkipped() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        LayerVersion target = version(3, "main-new");
        tableWithChildren(base.getVersionId(), "s1", "옛 라벨", "tenant_id = {{tenant}}");
        tableWithChildren(branch.getVersionId(), "s1", "새 라벨", "tenant_id = {{tenant}}");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), branch.getVersionId());

        assertThatThrownBy(() -> applyService.applyDiff(diff, target.getVersionId(), branch.getVersionId()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void moveOntoATableTheTargetAlreadyHas_rejectedNamingBoth() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        LayerVersion target = version(3, "main-new");
        model(base.getVersionId(), "sales_orders", "s1", "주문");
        model(branch.getVersionId(), "sales_orders", "S2", "주문");
        model(target.getVersionId(), "sales_orders", "s1", "주문");
        model(target.getVersionId(), "hr_orders", "s2", "인사 발령");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), branch.getVersionId());

        assertThatThrownBy(() -> applyService.applyDiff(diff, target.getVersionId(), branch.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("sales_orders").hasMessageContaining("hr_orders");
    }

    @Test
    void additionOntoATableTheTargetMovedThere_rejectedNotSkipped() {
        LayerVersion base = version(1, "main");
        LayerVersion newMain = version(2, "main-new");
        LayerVersion branch = version(3, "branch");
        model(base.getVersionId(), "sales_orders", "s1", "주문");
        model(newMain.getVersionId(), "sales_orders", "s1", "주문");
        model(newMain.getVersionId(), "hr_orders", "s2", "인사 발령");
        model(branch.getVersionId(), "sales_orders", "s2", "주문");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), newMain.getVersionId());

        assertThatThrownBy(() -> applyService.applyDiff(diff, branch.getVersionId(), newMain.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("sales_orders").hasMessageContaining("hr_orders");
    }

    @Test
    void sameTableAddedAlikeOnBothSides_applied() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        LayerVersion target = version(3, "main-new");
        model(branch.getVersionId(), "sales_orders", "s1", "주문");
        model(target.getVersionId(), "sales_orders", "s1", "주문");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), branch.getVersionId());
        applyService.applyDiff(diff, target.getVersionId(), branch.getVersionId());

        assertThat(tableRepository.findByVersionIdOrderByNameAsc(target.getVersionId()))
                .extracting(SemanticTable::getName).containsExactly("sales_orders");
    }

    /** 화면에서 비운 칸은 빈 글로, 채운 적 없는 칸은 null 로 저장된다. */
    @Test
    void blankSchemaStoredAsNullOrEmptyIsNotAModification() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        model(base.getVersionId(), "orders", null, "주문");
        model(branch.getVersionId(), "orders", "", "주문");
        LayerVersion described = version(3, "described");
        model(described.getVersionId(), "orders", "", "주문 — 고침");
        LayerVersion moved = version(4, "moved");
        model(moved.getVersionId(), "orders", "s1", "주문");
        em.flush();
        em.clear();

        SlDiffResult blankOnly = diffService.diffVersions(base.getVersionId(), branch.getVersionId());
        assertThat(tableEntries(blankOnly)).isEmpty();
        assertThat(blankOnly.getSummary().getModified()).isZero();

        assertThat(tableEntries(diffService.diffVersions(base.getVersionId(), described.getVersionId())))
                .flatExtracting(DiffEntry::getChanges).extracting(SlDiffResult.FieldChange::getField)
                .containsExactly("description");
        assertThat(tableEntries(diffService.diffVersions(moved.getVersionId(), branch.getVersionId())))
                .flatExtracting(DiffEntry::getChanges).extracting(SlDiffResult.FieldChange::getField)
                .containsExactly("schemaName");
    }

    @Test
    void schemaMainSetWhileTheBranchOnlyBlankedIt_mergesWithoutConflictAndKeepsMain() {
        Long universeId = universeIdFor(1);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "initial main");
        model(main.getVersionId(), "orders", null, "주문");
        LayerVersion blanked = versionService.createBranchForUniverse(universeId, "tester/blanked", null, "tester");
        LayerVersion moved = versionService.createBranchForUniverse(universeId, "tester/moved", null, "tester");
        onlyTableOf(blanked).update(null, null, null, "", null);
        model(blanked.getVersionId(), "extra", "s2", "추가");
        onlyTableOf(moved).update(null, null, null, "s1", null);
        em.flush();
        mergeService.merge("tester", moved.getVersionId());

        assertThat(mergeCheckService.checkConflicts(blanked.getVersionId()).isHasConflicts()).isFalse();
        LayerVersion newMain = mergeService.merge("tester", blanked.getVersionId());

        assertThat(tableRepository.findByVersionIdOrderByNameAsc(newMain.getVersionId()))
                .extracting(SemanticTable::getName, SemanticTable::getSchemaName)
                .containsExactly(tuple("extra", "s2"), tuple("orders", "s1"));
    }

    /** 그런 항목이 diff 에 서던 때 연 Pull Request 의 선택은 그 키를 들고 있다. */
    @Test
    void selectionHoldingABlankOnlyTableIsNotRefused() {
        Long universeId = universeIdFor(1);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "initial main");
        model(main.getVersionId(), "orders", null, "주문");
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "tester/open-pr", null, "tester");
        onlyTableOf(branch).update(null, null, null, "", null);
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId()).universeSourceId(universeSourceIdFor(1))
                .name("customers").tableName("customers").build());
        em.flush();

        LayerVersion newMain = mergeService.partialMerge("tester", branch.getVersionId(),
                PrSelectionMatcher.ofPlainKeys(List.of(tableKey(1, TABLE), tableKey(1, "customers"))));

        assertThat(tableRepository.findByVersionIdOrderByNameAsc(newMain.getVersionId()))
                .extracting(SemanticTable::getName).containsExactly("customers", "orders");
    }

    private SemanticTable onlyTableOf(LayerVersion version) {
        List<SemanticTable> tables = tableRepository.findByVersionIdOrderByNameAsc(version.getVersionId());
        assertThat(tables).hasSize(1);
        return tables.get(0);
    }

    private List<DiffEntry> tableEntries(SlDiffResult diff) {
        return diff.getEntries().stream().filter(e -> e.getCategory() == DiffCategory.TABLE).toList();
    }
}
