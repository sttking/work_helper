package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;
import com.daquv.quvi.service.sl.branch.SlMergeCheckService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.dto.sl.ConflictCheckResult;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.RebaseRequest;
import com.daquv.quvi.dto.sl.RebaseResult;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — SL version management 의 git-like branching workflow contract
 *          real Spring + JPA 통합 (`BaseIntegrationTest`) 으로
 *          end-to-end 잠금.
 *          잠그는 시나리오 (14건):
 *            (1) Full merge round-trip — branch 생성 → model/element 추가/수정 → merge → 새
 *                main 에 반영. diff identity 는 *tableName* (물리 키) 사용 — name 변경에도
 *                안정.
 *            (2) **Partial merge** — 선택한 entry 만 main 에 반영 (`SlMergeCheckService` 의
 *                cascade rule 과 페어).
 *            (3) **Revert** — main 을 이전 version 상태로 복원.
 *            (4) **Conflict detection** — 같은 element 같은 필드 양쪽 수정 시 감지.
 *            (5) **Field-level conflict** — 같은 element 의 *다른* 필드 양쪽 수정은 conflict
 *                아님 (의도된 비대칭, 합쳐서 적용 가능).
 *            (6) **Rebase**:
 *                  - 다른 필드 수정한 Branch rebase → sourceVersionId 갱신 + 편집 보존
 *                  - 같은 필드 충돌 → `needs_resolution` 응답 (resolutions 없음)
 *                  - `ours` 선택 → branch 값 유지 + base 만 갱신
 *                  - `theirs` 선택 → main 값 흡수
 *            (7) **branchDiff 의도 보존**: main 이 앞서간 후에도 branch 의 "merge 가 적용할
 *                변경" 만 표시 (transitive diff 노이즈 제거).
 *            (8) **Join description merge** — Join 추가 + description / Join description 수정
 *                모두 보존 (`Joins.description` 누락 incident 의 e2e 회귀 차단).
 *            (9) **Export → Import 일치** — 한 SL 을 export 후 import 결과가 원본과 같음.
 *
 * Rule: SV-C4, SV-C5, SV-I3, SV-I4, SV-I6
 */
@DisplayName("SL Version Management Integration Tests")
class SlVersionManagementTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SlVersionDiffService diffService;
    @Autowired private SlMergeCheckService mergeCheckService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private SemanticJoinRepository joinRepository;

    private static final Integer DB_CONN_ID = 1;


    // ===== helpers =====

    private LayerVersion createMainWithTable(String modelName, String tableName) {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        SemanticTable model = tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(modelName)
                .tableName(tableName)
                .build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(model.getVersionId())
               .tableId(model.getTableId())
                .name("col1")
                .column("col1")
                .type("string")
                .visibility(ColumnVisibility.INCLUDED)
                .build());
        return main;
    }

    // ===== Scenario 1: Full Merge Round-Trip =====

    @Test
    @DisplayName("branch 생성 → model 추가 → merge → main에 반영")
    void fullMerge_addedTable_appearsInNewMain() {
        // Given
        LayerVersion main = createMainWithTable("orders", "t_orders");

        // When: create branch, add model
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-1", "add products", "tester");
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("products")
                .tableName("t_products")
                .build());

        SlDiffResult diff = diffService.diffVersions(main.getVersionId(), branch.getVersionId());
        // diff identity 는 tableName (물리 키) — name "products" 가 아니라 tableName "t_products"
        assertThat(diff.getEntries()).anyMatch(
                e -> "t_products".equals(e.getName()) && e.getStatus() == DiffStatus.ADDED);

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        // Then
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(newMain.getVersionId()))
                .extracting(SemanticTable::getName)
                .contains("orders", "products");

        LayerVersion prevMain = versionRepository.findById(main.getVersionId()).orElseThrow();
        assertThat(prevMain.getStatus()).isEqualTo(LayerVersionStatus.MERGED);
        // branch 는 지워지지 않고 닫힌다 — 정의 data 는 비고, 행은 merge 한 사람과 함께 남아 새 main 이 가리킨다.
        LayerVersion closed = versionRepository.findById(branch.getVersionId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(LayerVersionStatus.MERGED);
        assertThat(closed.getMergedBy()).isEqualTo("tester");
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(branch.getVersionId())).isEmpty();
        assertThat(newMain.getSourceVersionId()).isEqualTo(branch.getVersionId());
    }

    @Test
    @DisplayName("branch에서 element 수정 → merge → main에 변경 반영")
    void fullMerge_modifiedColumn_reflectedInMain() {
        // Given
        LayerVersion main = createMainWithTable("orders", "t_orders");
        SemanticTable branchTable;

        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-2", "modify element", "tester");
        branchTable = tableRepository.findByVersionIdOrderByNameAsc(branch.getVersionId()).get(0);
        SemanticColumn elem = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(branchTable.getVersionId(), branchTable.getTableId()).get(0);
        elem.update(elem.getName(), elem.getVisibility(), elem.getType(), elem.getDescription(), "Updated Label");
        columnRepository.save(elem);

        // When
        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        // Then
        SemanticTable newMainTable = tableRepository.findByVersionIdOrderByNameAsc(newMain.getVersionId()).get(0);
        SemanticColumn newMainElem = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(newMainTable.getVersionId(), newMainTable.getTableId()).get(0);
        assertThat(newMainElem.getLabel()).isEqualTo("Updated Label");
    }

    // ===== Scenario 2: Partial Merge =====

    @Test
    @DisplayName("partial merge — 선택한 model만 main에 반영")
    void partialMerge_onlySelectedItemsMerged() {
        // Given
        LayerVersion main = createMainWithTable("orders", "t_orders");
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-3", "partial", "tester");

        // Add two models on branch
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId()).universeSourceId(universeSourceIdFor(DB_CONN_ID)).name("tableA").tableName("t_a").build());
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId()).universeSourceId(universeSourceIdFor(DB_CONN_ID)).name("tableB").tableName("t_b").build());

        // When: partial merge — only tableA. entryKey 는 (소스, tableName) 기반 ("table:<소스>:t_a")
        LayerVersion newMain = mergeService.partialMerge("tester", branch.getVersionId(),
                PrSelectionMatcher.ofPlainKeys(List.of(tableKey(DB_CONN_ID, "t_a"))));

        // Then: tableA merged, tableB not
        List<String> modelNames = tableRepository.findByVersionIdOrderByNameAsc(newMain.getVersionId())
                .stream().map(SemanticTable::getName).toList();
        assertThat(modelNames).contains("orders", "tableA");
        assertThat(modelNames).doesNotContain("tableB");
    }

    // ===== Scenario 3: Revert =====

    @Test
    @DisplayName("revert — main을 이전 version 상태로 복원")
    void revert_restoresPreviousMainState() {
        // Given: main v1 with orders
        LayerVersion v1 = createMainWithTable("orders", "t_orders");

        // v2: branch + add products + merge
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-4", "add products", "tester");
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId()).universeSourceId(universeSourceIdFor(DB_CONN_ID)).name("products").tableName("t_products").build());
        LayerVersion v2 = mergeService.merge("tester", branch.getVersionId());

        // v2 has both orders and products
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(v2.getVersionId()))
                .extracting(SemanticTable::getName)
                .contains("orders", "products");

        // When: revert to v1
        LayerVersion v3 = versionService.revertMain("tester", v1.getVersionId());

        // Then: v3 only has orders (v1 state)
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(v3.getVersionId()))
                .extracting(SemanticTable::getName)
                .containsExactly("orders");
    }

    // ===== Scenario 4: Conflict Detection =====

    @Test
    @DisplayName("같은 element를 양쪽에서 수정하면 conflict 감지")
    void conflictDetection_bothSidesModifySameColumn() {
        // Given
        LayerVersion main = createMainWithTable("orders", "t_orders");

        // branchA: modify element → merge
        LayerVersion branchA = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchA", "modify A", "tester");
        SemanticTable tableA = tableRepository.findByVersionIdOrderByNameAsc(branchA.getVersionId()).get(0);
        SemanticColumn elemA = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableA.getVersionId(), tableA.getTableId()).get(0);
        elemA.update(elemA.getName(), elemA.getVisibility(), elemA.getType(), elemA.getDescription(), "Label A");
        columnRepository.save(elemA);
        mergeService.merge("tester", branchA.getVersionId());

        // branchB: modify same element (branched from original main)
        LayerVersion branchB = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchB", "modify B", "tester",
                main.getVersionId());
        SemanticTable tableB = tableRepository.findByVersionIdOrderByNameAsc(branchB.getVersionId()).get(0);
        SemanticColumn elemB = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableB.getVersionId(), tableB.getTableId()).get(0);
        elemB.update(elemB.getName(), elemB.getVisibility(), elemB.getType(), elemB.getDescription(), "Label B");
        columnRepository.save(elemB);

        // When
        ConflictCheckResult result = mergeCheckService.checkConflicts(branchB.getVersionId());

        // Then
        assertThat(result.isHasConflicts()).isTrue();
        assertThat(result.getConflicts()).isNotEmpty();
        assertThat(result.getConflicts().get(0).getConflictingFields()).contains("label");
    }

    /** 기동이 표준 context 를 main 과 Branch 에 같은 값으로 맞춘다 — 이것을 충돌로 보면 그런 릴리스마다 merge 가 막힌다. */
    @Test
    @DisplayName("양쪽이 같은 필드를 같은 값으로 바꿨으면 conflict 가 아니다")
    void conflictDetection_identicalChangeOnBothSidesIsNotAConflict() {
        LayerVersion main = createMainWithTable("orders", "t_orders");

        LayerVersion branchA = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchA", "same A", "tester");
        SemanticTable tableA = tableRepository.findByVersionIdOrderByNameAsc(branchA.getVersionId()).get(0);
        SemanticColumn elemA = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableA.getVersionId(), tableA.getTableId()).get(0);
        elemA.update(elemA.getName(), elemA.getVisibility(), elemA.getType(), elemA.getDescription(), "Same label");
        columnRepository.save(elemA);
        mergeService.merge("tester", branchA.getVersionId());

        LayerVersion branchB = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchB", "same B", "tester",
                main.getVersionId());
        SemanticTable tableB = tableRepository.findByVersionIdOrderByNameAsc(branchB.getVersionId()).get(0);
        SemanticColumn elemB = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableB.getVersionId(), tableB.getTableId()).get(0);
        elemB.update(elemB.getName(), elemB.getVisibility(), elemB.getType(), elemB.getDescription(), "Same label");
        columnRepository.save(elemB);

        assertThat(mergeCheckService.checkConflicts(branchB.getVersionId()).isHasConflicts()).isFalse();
    }

    @Test
    @DisplayName("rebase: main이 앞서간 후 다른 필드 수정한 Branch 를 rebase하면 sourceVersionId 갱신 + 편집 보존")
    void rebase_appliesMainAdvanceWhenNoFieldOverlap() {
        // Given: main with one element
        LayerVersion main = createMainWithTable("orders", "t_orders");

        // branchA: modify label → merge → main advances
        LayerVersion branchA = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchA", "modify label", "tester");
        SemanticTable tableA = tableRepository.findByVersionIdOrderByNameAsc(branchA.getVersionId()).get(0);
        SemanticColumn elemA = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableA.getVersionId(), tableA.getTableId()).get(0);
        elemA.update(elemA.getName(), elemA.getVisibility(), elemA.getType(), elemA.getDescription(), "Label A");
        columnRepository.save(elemA);
        LayerVersion newMain = mergeService.merge("tester", branchA.getVersionId());

        // branchB: forked from old main, modify type (different field)
        LayerVersion branchB = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchB", "modify type", "tester",
                main.getVersionId());
        SemanticTable tableB = tableRepository.findByVersionIdOrderByNameAsc(branchB.getVersionId()).get(0);
        SemanticColumn elemB = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableB.getVersionId(), tableB.getTableId()).get(0);
        elemB.update(elemB.getName(), elemB.getVisibility(), "integer", elemB.getDescription(), elemB.getLabel());
        columnRepository.save(elemB);

        // When
        RebaseResult rebaseResult = versionService.rebaseBranch("tester", branchB.getVersionId(), null);

        // Then: status=applied, sourceVersionId now points to newMain, and branch contains both main's label change + branch's type change
        assertThat(rebaseResult.getStatus()).isEqualTo(RebaseResult.Status.APPLIED);
        assertThat(rebaseResult.getBranch().getSourceVersionId()).isEqualTo(newMain.getVersionId());
        SemanticTable tableBAfter = tableRepository.findByVersionIdOrderByNameAsc(branchB.getVersionId()).get(0);
        SemanticColumn elemBAfter = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableBAfter.getVersionId(), tableBAfter.getTableId()).get(0);
        assertThat(elemBAfter.getLabel()).isEqualTo("Label A");      // main의 변경 흡수
        assertThat(elemBAfter.getType()).isEqualTo("integer");        // branch의 편집 보존

        // And: subsequent merge should succeed
        LayerVersion finalMain = mergeService.merge("tester", branchB.getVersionId());
        SemanticTable finalTable = tableRepository.findByVersionIdOrderByNameAsc(finalMain.getVersionId()).get(0);
        SemanticColumn finalElem = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(finalTable.getVersionId(), finalTable.getTableId()).get(0);
        assertThat(finalElem.getLabel()).isEqualTo("Label A");
        assertThat(finalElem.getType()).isEqualTo("integer");
    }

    @Test
    @DisplayName("rebase: 같은 필드 충돌 시 needs_resolution 응답 (resolutions 없음)")
    void rebase_returnsNeedsResolutionWhenSameFieldConflict() {
        // Given
        LayerVersion main = createMainWithTable("orders", "t_orders");

        LayerVersion branchA = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchA", "modify label A", "tester");
        SemanticTable tableA = tableRepository.findByVersionIdOrderByNameAsc(branchA.getVersionId()).get(0);
        SemanticColumn elemA = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableA.getVersionId(), tableA.getTableId()).get(0);
        elemA.update(elemA.getName(), elemA.getVisibility(), elemA.getType(), elemA.getDescription(), "Label A");
        columnRepository.save(elemA);
        mergeService.merge("tester", branchA.getVersionId());

        LayerVersion branchB = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchB", "modify label B", "tester",
                main.getVersionId());
        SemanticTable tableB = tableRepository.findByVersionIdOrderByNameAsc(branchB.getVersionId()).get(0);
        SemanticColumn elemB = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableB.getVersionId(), tableB.getTableId()).get(0);
        elemB.update(elemB.getName(), elemB.getVisibility(), elemB.getType(), elemB.getDescription(), "Label B");
        columnRepository.save(elemB);

        // When
        RebaseResult result = versionService.rebaseBranch("tester", branchB.getVersionId(), null);

        // Then: status=needs_resolution + conflicts에 fieldConflicts 채워짐
        assertThat(result.getStatus()).isEqualTo(RebaseResult.Status.NEEDS_RESOLUTION);
        assertThat(result.getConflicts()).hasSize(1);
        ConflictCheckResult.ConflictEntry entry = result.getConflicts().get(0);
        assertThat(entry.getFieldConflicts()).extracting(ConflictCheckResult.FieldConflict::getField).contains("label");
        ConflictCheckResult.FieldConflict labelConflict = entry.getFieldConflicts().stream()
                .filter(fc -> "label".equals(fc.getField())).findFirst().orElseThrow();
        assertThat(labelConflict.getMainValue()).isEqualTo("Label A");
        assertThat(labelConflict.getBranchValue()).isEqualTo("Label B");
    }

    @Test
    @DisplayName("rebase: 같은 필드 충돌에 ours 선택하면 branch 값 유지 + base만 갱신")
    void rebase_resolvesConflictWithOursChoice() {
        // Given
        LayerVersion main = createMainWithTable("orders", "t_orders");

        LayerVersion branchA = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchA", "main side", "tester");
        SemanticTable tableA = tableRepository.findByVersionIdOrderByNameAsc(branchA.getVersionId()).get(0);
        SemanticColumn elemA = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableA.getVersionId(), tableA.getTableId()).get(0);
        elemA.update(elemA.getName(), elemA.getVisibility(), elemA.getType(), elemA.getDescription(), "From Main");
        columnRepository.save(elemA);
        LayerVersion newMain = mergeService.merge("tester", branchA.getVersionId());

        LayerVersion branchB = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchB", "branch side", "tester",
                main.getVersionId());
        SemanticTable tableB = tableRepository.findByVersionIdOrderByNameAsc(branchB.getVersionId()).get(0);
        SemanticColumn elemB = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableB.getVersionId(), tableB.getTableId()).get(0);
        elemB.update(elemB.getName(), elemB.getVisibility(), elemB.getType(), elemB.getDescription(), "From Branch");
        columnRepository.save(elemB);

        // When: ours 선택 (Branch 값 유지)
        RebaseRequest.Resolution res = new RebaseRequest.Resolution();
        // element entryKey = "column:<소스>:<tableName>.<column>" — model name "orders" 가 아니라
        // 물리명 "t_orders" 이고, 소스가 앞에 붙는다(소스 둘의 동명 테이블을 가르는 자리).
        res.setEntryKey("column:" + universeSourceIdFor(DB_CONN_ID) + ":t_orders.col1");
        res.setField("label");
        res.setChoice(RebaseRequest.Choice.OURS);
        RebaseResult result = versionService.rebaseBranch("tester", branchB.getVersionId(), List.of(res));

        // Then
        assertThat(result.getStatus()).isEqualTo(RebaseResult.Status.APPLIED);
        assertThat(result.getBranch().getSourceVersionId()).isEqualTo(newMain.getVersionId());
        SemanticColumn elemBAfter = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableB.getVersionId(), tableB.getTableId()).get(0);
        assertThat(elemBAfter.getLabel()).isEqualTo("From Branch"); // ours 보존
    }

    @Test
    @DisplayName("rebase: 같은 필드 충돌에 theirs 선택하면 main 값 흡수")
    void rebase_resolvesConflictWithTheirsChoice() {
        // Given
        LayerVersion main = createMainWithTable("orders", "t_orders");

        LayerVersion branchA = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchA", "main side", "tester");
        SemanticTable tableA = tableRepository.findByVersionIdOrderByNameAsc(branchA.getVersionId()).get(0);
        SemanticColumn elemA = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableA.getVersionId(), tableA.getTableId()).get(0);
        elemA.update(elemA.getName(), elemA.getVisibility(), elemA.getType(), elemA.getDescription(), "From Main");
        columnRepository.save(elemA);
        LayerVersion newMain = mergeService.merge("tester", branchA.getVersionId());

        LayerVersion branchB = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchB", "branch side", "tester",
                main.getVersionId());
        SemanticTable tableB = tableRepository.findByVersionIdOrderByNameAsc(branchB.getVersionId()).get(0);
        SemanticColumn elemB = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableB.getVersionId(), tableB.getTableId()).get(0);
        elemB.update(elemB.getName(), elemB.getVisibility(), elemB.getType(), elemB.getDescription(), "From Branch");
        columnRepository.save(elemB);

        // When: theirs 선택 (main 값 가져오기)
        RebaseRequest.Resolution res = new RebaseRequest.Resolution();
        // element entryKey = "column:<소스>:<tableName>.<column>" — model name "orders" 가 아니라
        // 물리명 "t_orders" 이고, 소스가 앞에 붙는다(소스 둘의 동명 테이블을 가르는 자리).
        res.setEntryKey("column:" + universeSourceIdFor(DB_CONN_ID) + ":t_orders.col1");
        res.setField("label");
        res.setChoice(RebaseRequest.Choice.THEIRS);
        RebaseResult result = versionService.rebaseBranch("tester", branchB.getVersionId(), List.of(res));

        // Then
        assertThat(result.getStatus()).isEqualTo(RebaseResult.Status.APPLIED);
        assertThat(result.getBranch().getSourceVersionId()).isEqualTo(newMain.getVersionId());
        SemanticColumn elemBAfter = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableB.getVersionId(), tableB.getTableId()).get(0);
        assertThat(elemBAfter.getLabel()).isEqualTo("From Main"); // theirs 흡수
    }

    @Test
    @DisplayName("같은 element의 다른 필드를 양쪽에서 수정하면 conflict 아님 (field-level)")
    void noConflict_whenDifferentFieldsModifiedOnSameColumn() {
        // Given
        LayerVersion main = createMainWithTable("orders", "t_orders");

        // branchA: modify label → merge
        LayerVersion branchA = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchA", "modify label", "tester");
        SemanticTable tableA = tableRepository.findByVersionIdOrderByNameAsc(branchA.getVersionId()).get(0);
        SemanticColumn elemA = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableA.getVersionId(), tableA.getTableId()).get(0);
        elemA.update(elemA.getName(), elemA.getVisibility(), elemA.getType(), elemA.getDescription(), "Label A");
        columnRepository.save(elemA);
        mergeService.merge("tester", branchA.getVersionId());

        // branchB: modify type (different field, branched from original main)
        LayerVersion branchB = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchB", "modify type", "tester",
                main.getVersionId());
        SemanticTable tableB = tableRepository.findByVersionIdOrderByNameAsc(branchB.getVersionId()).get(0);
        SemanticColumn elemB = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableB.getVersionId(), tableB.getTableId()).get(0);
        elemB.update(elemB.getName(), elemB.getVisibility(), "integer", elemB.getDescription(), elemB.getLabel());
        columnRepository.save(elemB);

        // When
        ConflictCheckResult result = mergeCheckService.checkConflicts(branchB.getVersionId());

        // Then: same entity touched, but different fields → no conflict
        assertThat(result.isHasConflicts()).isFalse();
        assertThat(result.getConflicts()).isEmpty();
    }

    @Test
    @DisplayName("checkConflicts.branchDiff: main이 앞서간 후에도 Branch 의 의도(merge가 적용할 변경)만 표시")
    void branchDiff_showsMergeIntentNotMainAdvance() {
        // Given
        LayerVersion main = createMainWithTable("orders", "t_orders");

        // branchA: modify description → merge
        LayerVersion branchA = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchA", "modify desc", "tester");
        SemanticTable tableA = tableRepository.findByVersionIdOrderByNameAsc(branchA.getVersionId()).get(0);
        SemanticColumn elemA = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableA.getVersionId(), tableA.getTableId()).get(0);
        elemA.update(elemA.getName(), elemA.getVisibility(), elemA.getType(),
                "main-side description", elemA.getLabel());
        columnRepository.save(elemA);
        mergeService.merge("tester", branchA.getVersionId());

        // branchB: forked from old main, modify only label
        LayerVersion branchB = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "branchB", "modify label", "tester",
                main.getVersionId());
        SemanticTable tableB = tableRepository.findByVersionIdOrderByNameAsc(branchB.getVersionId()).get(0);
        SemanticColumn elemB = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(tableB.getVersionId(), tableB.getTableId()).get(0);
        elemB.update(elemB.getName(), elemB.getVisibility(), elemB.getType(),
                elemB.getDescription(), "branch-side label");
        columnRepository.save(elemB);

        // When
        ConflictCheckResult result = mergeCheckService.checkConflicts(branchB.getVersionId());

        // Then: no conflict (different fields)
        assertThat(result.isHasConflicts()).isFalse();

        // And: branchDiff only contains branchB's intent (label), not main's advance (description)
        assertThat(result.getBranchDiff().getEntries()).hasSize(1);
        SlDiffResult.DiffEntry entry = result.getBranchDiff().getEntries().get(0);
        assertThat(entry.getStatus()).isEqualTo(DiffStatus.MODIFIED);
        assertThat(entry.getChanges()).extracting(SlDiffResult.FieldChange::getField)
                .containsExactly("label");
    }

    // ===== Scenario 6: SemanticJoin expr(설명 주석 포함) merge preservation =====

    @Test
    @DisplayName("branch에서 Join 추가 + 설명 주석 작성 → merge → expr(주석 포함) 보존")
    void joinExprPreservedOnMerge_whenAdded() {
        // Given: main with two models
        LayerVersion main = createMainWithTable("orders", "t_orders");
        tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId()).universeSourceId(universeSourceIdFor(DB_CONN_ID)).name("products").tableName("t_products").build());

        // Branch: add a join whose explanation is a comment in the expr
        String joinExpr = "/* orders to products via product_id */ LEFT JOIN products ON orders.product_id = products.id";
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "join-add", "add join", "tester");
        joinRepository.save(SemanticJoin.builder()
                .versionId(branch.getVersionId())
                .name("orders_products")
                .expr(joinExpr)
                .build());

        // When
        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        // Then: the join (with its comment) is present on new main
        SemanticJoin merged = SemanticIdentityHelper.resolveJoin(
                joinRepository, newMain.getVersionId(), "orders_products").orElseThrow();
        assertThat(merged.getExpr())
                .as("join expr(설명 주석 포함) must survive branch → merge (ADDED path)")
                .isEqualTo(joinExpr);
    }

    @Test
    @DisplayName("branch에서 Join 설명 주석 수정 → merge → 새 값 반영")
    void joinExprPreservedOnMerge_whenModified() {
        // Given: main with two models + existing join (comment "old")
        LayerVersion main = createMainWithTable("orders", "t_orders");
        tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId()).universeSourceId(universeSourceIdFor(DB_CONN_ID)).name("products").tableName("t_products").build());
        String oldExpr = "/* old */ orders.product_id = products.id";
        String newExpr = "/* new */ orders.product_id = products.id";
        joinRepository.save(SemanticJoin.builder()
                .versionId(main.getVersionId())
                .name("orders_products")
                .expr(oldExpr)
                .build());

        // Branch: modify the comment to "new" — name 이 식별자라 같은 항목의 수정이다
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "join-mod", "modify join comment", "tester");
        SemanticJoin branchJoin = SemanticIdentityHelper.resolveJoin(
                joinRepository, branch.getVersionId(), "orders_products").orElseThrow();
        branchJoin.setExpr(newExpr);
        joinRepository.save(branchJoin);

        // When
        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        // Then: expr on new main is the new value, and it is still one join
        assertThat(joinRepository.findByVersionIdOrderByNameAsc(newMain.getVersionId())).hasSize(1);
        SemanticJoin merged = SemanticIdentityHelper.resolveJoin(
                joinRepository, newMain.getVersionId(), "orders_products").orElseThrow();
        assertThat(merged.getExpr())
                .as("join comment update must survive branch → merge (MODIFIED path)")
                .isEqualTo(newExpr);
    }

    // ===== Scenario 5: Export → Import Round-Trip =====

    @Test
    @DisplayName("export → import → 데이터 일치 확인")
    void exportImport_roundTrip_preservesData() {
        // Given
        LayerVersion main = createMainWithTable("orders", "t_orders");
        expressionRepository.save(SemanticExpression.builder()
                .versionId(main.getVersionId())
                .name("col1_sum")
                .expr("SUM(orders.col1)")
                .build());

        // Export
        var exported = exportImportService.exportVersion(main.getVersionId(), ExportScope.ALL);

        // When: create branch and import
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "import-test", "import", "tester");
        exportImportService.mergeImport(branch.getVersionId(), exported, ExportScope.ALL);

        // Then: branch has the imported data. expression identity = name.
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(branch.getVersionId()))
                .extracting(SemanticTable::getName)
                .contains("orders");
        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(branch.getVersionId()))
                .extracting(SemanticExpression::getExpr)
                .contains("SUM(orders.col1)");
    }
}
