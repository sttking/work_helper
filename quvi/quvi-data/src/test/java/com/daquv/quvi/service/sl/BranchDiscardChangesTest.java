package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — branch change discard — branch 의 변경 항목 중 선택한 것만 base
 *          상태로 되돌리며 새 commit 은 생기지 않는다.
 *          잠그는 것:
 *            (1) 수정한 필드가 base 값으로 복원되고 그 항목이 branch diff 에서 사라진다
 *            (2) **base 에 없던 값을 채운 경우도 비워진다** — diff 의 null newValue 를 "변경 없음"
 *                으로 읽으면 되돌리기가 조용히 no-op 이 된다.
 *                description 은 text_store 저장이라 행 삭제까지 확인한다. tool·응답 형식의 칼럼도 같다.
 *            (3) branch 가 추가한 model 되돌리기 → 자식 element 까지 함께 (의존 확장)
 *            (3-b) **branch 가 삭제한 model 되돌리기 → 자식 element 도 함께 되살아난다.** 역방향 diff
 *                에서 그 model 은 ADDED 로 보이는데 그건 "추가"가 아니라 cascading delete 의 취소라
 *                자식을 끌어와야 한다 (`ApplyMode.RESTORE` 전용 확장 규칙). 반대로 element 하나만
 *                되돌릴 때 model 까지 끌려오면 안 된다 — 확장은 부모→자식 한 방향뿐이다.
 *            (3-c) tableName 의 대소문자만 다른 semantic table 과 그 아래 항목도 되돌려진다 — 두 방향 diff 가
 *                그것을 다른 표기로 부른다고 조용히 빠지면 "되돌렸다"는 보고가 거짓이 된다.
 *            (4) PR freeze 하에서는 거부 — 되돌리기도 편집이다
 *            (5) branch 변경분에 없는 항목은 조용히 무시하지 않고 거부 (merge 선택 집합과 같은 취지)
 *
 * Rule: SV-C11, SV-C12, SV-I6, SV-I10
 */
@DisplayName("Branch change discard — Branch 변경 되돌리기")
class BranchDiscardChangesTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlVersionDiffService diffService;
    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private ColumnDescriptionHelper columnDescriptionHelper;
    @Autowired private TextStoreService textStoreService;
    @Autowired private ToolMainRepository toolRepository;
    @Autowired private ResponseFormatMainRepository responseFormatRepository;

    private static final Integer DB_CONN_ID = 1;

    /**
     * diff 가 내주는 현재 형식의 선택 키 — {@code "<category>:<소스>:<이름>"}. 이 경로는 화면이 방금
     * 받은 키를 그대로 돌려보내는 자리라 옛 형식을 받아 주지 않는다(저장된 PR 선택과 다른 점이다).
     */
    private String sourceKey(String category, String name) {
        return category + ":" + universeSourceIdFor(DB_CONN_ID) + ":" + name;
    }

    // ===== helpers =====

    private LayerVersion createMainWithTable() {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        SemanticTable model = tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("orders")
                .tableName("t_orders")
                .build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(model.getVersionId())
               .tableId(model.getTableId())
                .name("col1")
                .column("col1")
                .type("string")
                .label("Base Label")
                .visibility(ColumnVisibility.INCLUDED)
                .build());
        return main;
    }

    private SemanticColumn firstColumnOf(Long versionId) {
        SemanticTable model = tableRepository.findAllByVersionIdAndTableNameIgnoreCase(versionId, "t_orders")
                .get(0);
        return columnRepository.findByVersionIdAndTableIdOrderByNameAsc(model.getVersionId(), model.getTableId()).get(0);
    }

    private String storedDescription(SemanticColumn element) {
        return textStoreService.read(TextStoreEntityType.GRAPH_COLUMN,
                SlTextStoreKey.of(element.getVersionId(), element.getColumnId()), "description");
    }

    // ===== (1) 수정 되돌리기 =====

    @Test
    @DisplayName("branch 에서 수정한 element 필드를 되돌리면 base 값으로 복원되고 diff 에서 사라진다")
    void discard_modifiedColumn_restoresBaseValue() {
        // Given: base 에 label "Base Label" 인 element, branch 에서 label 변경
        LayerVersion main = createMainWithTable();
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-discard-1", "modify", "tester");
        SemanticColumn branchElem = firstColumnOf(branch.getVersionId());
        branchElem.update(branchElem.getName(), branchElem.getVisibility(), branchElem.getType(),
                null, "Branch Label");
        columnRepository.save(branchElem);

        SlDiffResult before = diffService.diffVersions(main.getVersionId(), branch.getVersionId());
        assertThat(before.getEntries()).anyMatch(e -> "t_orders.col1".equals(e.getName()));

        // When
        int discarded = versionService.discardBranchChanges("tester", branch.getVersionId(),
                List.of(sourceKey("column", "t_orders.col1")));

        // Then
        assertThat(discarded).isEqualTo(1);
        assertThat(firstColumnOf(branch.getVersionId()).getLabel()).isEqualTo("Base Label");
        SlDiffResult after = diffService.diffVersions(main.getVersionId(), branch.getVersionId());
        assertThat(after.getEntries()).noneMatch(e -> "t_orders.col1".equals(e.getName()));
        // 새 main commit 이 생기지 않는다 (revert 와 다른 연산)
        assertThat(versionService.getMainVersionForUniverse(universeIdFor(DB_CONN_ID)).getVersionId()).isEqualTo(main.getVersionId());
    }

    // ===== (2) base 에 없던 값을 채운 경우 =====

    @Test
    @DisplayName("base 에 없던 description 을 branch 에서 채운 뒤 되돌리면 다시 비워진다")
    void discard_addedDescription_clearsIt() {
        // Given: base element 는 description 없음, branch 에서 채움
        LayerVersion main = createMainWithTable();
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-discard-2", "describe", "tester");
        SemanticColumn branchElem = firstColumnOf(branch.getVersionId());
        columnDescriptionHelper.write(branchElem.getVersionId(), branchElem.getColumnId(),
                "Branch 에서 새로 쓴 설명");
        assertThat(storedDescription(branchElem)).isEqualTo("Branch 에서 새로 쓴 설명");

        // When
        versionService.discardBranchChanges("tester", branch.getVersionId(),
                List.of(sourceKey("column", "t_orders.col1")));

        // Then: text_store 행까지 사라져야 실제로 되돌아간 것
        assertThat(storedDescription(branchElem)).isNull();
        SlDiffResult after = diffService.diffVersions(main.getVersionId(), branch.getVersionId());
        assertThat(after.getEntries()).noneMatch(e -> "t_orders.col1".equals(e.getName()));
    }

    @Test
    @DisplayName("base 에 description 이 없던 tool·응답 형식에 branch 가 채운 description 도 되돌리면 비워진다")
    void discard_addedToolAndResponseFormatDescription_clearsIt() {
        // Given: base 의 tool·응답 형식은 description 없음, branch 에서 채움
        LayerVersion main = createMainWithTable();
        toolRepository.save(ToolMain.builder().versionId(main.getVersionId())
                .toolName("acme_tool").parameters("{\"type\":\"object\"}").build());
        responseFormatRepository.save(ResponseFormatMain.builder().versionId(main.getVersionId())
                .formatName("acme_format").schema("{\"type\":\"object\"}").build());
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-discard-9", "describe", "tester");
        ToolMain branchTool = toolRepository.findByVersionIdAndToolName(branch.getVersionId(), "acme_tool").orElseThrow();
        branchTool.setDescription("Branch 에서 쓴 tool 설명");
        toolRepository.save(branchTool);
        ResponseFormatMain branchFormat = responseFormatRepository
                .findByVersionIdAndFormatName(branch.getVersionId(), "acme_format").orElseThrow();
        branchFormat.setDescription("Branch 에서 쓴 응답 형식 설명");
        responseFormatRepository.save(branchFormat);

        // When
        int discarded = versionService.discardBranchChanges("tester", branch.getVersionId(),
                List.of("tool:acme_tool", "response_format:acme_format"));

        // Then
        assertThat(discarded).isEqualTo(2);
        assertThat(toolRepository.findByVersionIdAndToolName(branch.getVersionId(), "acme_tool").orElseThrow()
                .getDescription()).isNull();
        assertThat(responseFormatRepository.findByVersionIdAndFormatName(branch.getVersionId(), "acme_format")
                .orElseThrow().getDescription()).isNull();
        SlDiffResult after = diffService.diffVersions(main.getVersionId(), branch.getVersionId());
        assertThat(after.getEntries()).noneMatch(e -> "acme_tool".equals(e.getName()));
        assertThat(after.getEntries()).noneMatch(e -> "acme_format".equals(e.getName()));
    }

    // ===== (3) 추가한 model 되돌리기 (의존 확장) =====

    @Test
    @DisplayName("branch 에서 추가한 model 을 되돌리면 자식 element 까지 함께 사라진다")
    void discard_addedTable_removesTableWithChildren() {
        // Given
        createMainWithTable();
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-discard-3", "add", "tester");
        SemanticTable added = tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId()).universeSourceId(universeSourceIdFor(DB_CONN_ID)).name("products").tableName("t_products").build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(added.getVersionId())
               .tableId(added.getTableId()).name("pcol").column("pcol")
                .type("string").visibility(ColumnVisibility.INCLUDED).build());

        // When
        versionService.discardBranchChanges("tester", branch.getVersionId(), List.of(sourceKey("table", "t_products")));

        // Then
        assertThat(tableRepository.findAllByVersionIdAndTableNameIgnoreCase(branch.getVersionId(), "t_products"))
                .isEmpty();
        assertThat(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(added.getVersionId(), added.getTableId())).isEmpty();
        // 원래 있던 모델은 그대로
        assertThat(tableRepository.findAllByVersionIdAndTableNameIgnoreCase(branch.getVersionId(), "t_orders"))
                .hasSize(1);
    }

    // ===== (3-b) 삭제한 model 되돌리기 (역방향 의존 확장) =====

    @Test
    @DisplayName("branch 에서 삭제한 model 을 되돌리면 자식 element 와 그 description 까지 함께 돌아온다")
    void discard_deletedTable_restoresTableWithChildren() {
        // Given: base 의 element 에 description 이 있는 상태에서 branch 가 모델을 통째로 삭제
        LayerVersion main = createMainWithTable();
        SemanticColumn mainElem = firstColumnOf(main.getVersionId());
        columnDescriptionHelper.write(mainElem.getVersionId(), mainElem.getColumnId(), "base 설명");

        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-discard-6", "delete model", "tester");
        SemanticTable branchTable = tableRepository
                .findAllByVersionIdAndTableNameIgnoreCase(branch.getVersionId(), "t_orders").get(0);
        semanticLayerService.deleteTable(branchTable.getVersionId(), branchTable.getTableId(), true);
        assertThat(tableRepository.findAllByVersionIdAndTableNameIgnoreCase(branch.getVersionId(), "t_orders"))
                .isEmpty();

        // When: 모델 항목 하나만 되돌린다 (자식은 의존 확장이 끌어와야 한다)
        int discarded = versionService.discardBranchChanges("tester", branch.getVersionId(),
                List.of(sourceKey("table", "t_orders")));

        // Then: 빈 모델만 살아나면 안 된다 — element 까지 복원돼야 되돌리기가 성립한다
        assertThat(discarded).isGreaterThanOrEqualTo(2);
        SemanticColumn restored = firstColumnOf(branch.getVersionId());
        assertThat(restored.getColumn()).isEqualTo("col1");
        assertThat(restored.getLabel()).isEqualTo("Base Label");
        assertThat(storedDescription(restored)).isEqualTo("base 설명");
        SlDiffResult after = diffService.diffVersions(main.getVersionId(), branch.getVersionId());
        assertThat(after.getEntries()).noneMatch(e -> "t_orders".equals(e.getName()));
        assertThat(after.getEntries()).noneMatch(e -> "t_orders.col1".equals(e.getName()));
    }

    @Test
    @DisplayName("삭제한 element 하나만 되돌리면 그 element 만 돌아온다 (과잉 확장 금지)")
    void discard_deletedColumn_restoresOnlyThatColumn() {
        // Given: base 에 컬럼 2개, branch 는 그 중 하나만 삭제
        LayerVersion main = createMainWithTable();
        SemanticTable mainTable = tableRepository
                .findAllByVersionIdAndTableNameIgnoreCase(main.getVersionId(), "t_orders").get(0);
        columnRepository.save(SemanticColumn.builder()
                .versionId(mainTable.getVersionId())
               .tableId(mainTable.getTableId()).name("col2").column("col2")
                .type("string").visibility(ColumnVisibility.INCLUDED).build());

        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-discard-7", "delete col", "tester");
        SemanticTable branchTable = tableRepository
                .findAllByVersionIdAndTableNameIgnoreCase(branch.getVersionId(), "t_orders").get(0);
        SemanticColumn toDelete = columnRepository
                .findByVersionIdAndTableIdAndColumnIgnoreCase(branchTable.getVersionId(), branchTable.getTableId(), "col2").orElseThrow();
        columnRepository.delete(toDelete);

        // When
        int discarded = versionService.discardBranchChanges("tester", branch.getVersionId(),
                List.of(sourceKey("column", "t_orders.col2")));

        // Then: model 을 함께 끌어오지 않는다 — 확장은 부모→자식 한 방향뿐이다
        assertThat(discarded).isEqualTo(1);
        assertThat(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(branchTable.getVersionId(), branchTable.getTableId(), "col2"))
                .isPresent();
        SlDiffResult after = diffService.diffVersions(main.getVersionId(), branch.getVersionId());
        assertThat(after.getEntries()).isEmpty();
    }

    // ===== (3-c) tableName 대소문자만 다른 semantic table =====

    @Test
    @DisplayName("tableName 의 대소문자만 바꾼 semantic table 아래 항목도 되돌려진다 — 조용히 빠지지 않는다")
    void discard_underCaseOnlyTableNameChange_restoresItems() {
        // Given: branch 가 tableName 의 대소문자를 바꾸고 그 아래 semantic column 의 label 도 고친다
        LayerVersion main = createMainWithTable();
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-discard-8", "case", "tester");
        SemanticTable branchTable = tableRepository
                .findAllByVersionIdAndTableNameIgnoreCase(branch.getVersionId(), "t_orders").get(0);
        branchTable.update(null, null, null, null, "T_ORDERS");
        tableRepository.save(branchTable);
        SemanticColumn branchElem = firstColumnOf(branch.getVersionId());
        branchElem.update(branchElem.getName(), branchElem.getVisibility(), branchElem.getType(),
                null, "Branch Label");
        columnRepository.save(branchElem);

        // When: diff(base→branch) 가 내준 키(base 표기)로 둘 다 되돌린다
        int discarded = versionService.discardBranchChanges("tester", branch.getVersionId(),
                List.of(sourceKey("column", "t_orders.col1"), sourceKey("table", "t_orders")));

        // Then
        assertThat(discarded).isEqualTo(2);
        assertThat(firstColumnOf(branch.getVersionId()).getLabel()).isEqualTo("Base Label");
        assertThat(tableRepository.findAllByVersionIdAndTableNameIgnoreCase(branch.getVersionId(), "t_orders"))
                .extracting(SemanticTable::getTableName).containsExactly("t_orders");
        SlDiffResult after = diffService.diffVersions(main.getVersionId(), branch.getVersionId());
        assertThat(after.getEntries()).isEmpty();
    }

    // ===== (4) PR freeze =====

    @Test
    @DisplayName("PR 이 열린 branch 는 되돌리기도 거부된다 (PR open 이 곧 freeze)")
    void discard_onPrOpenBranch_rejected() {
        // Given
        createMainWithTable();
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-discard-4", "pr", "tester");
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId()).universeSourceId(universeSourceIdFor(DB_CONN_ID)).name("products").tableName("t_products").build());
        versionService.openPullRequest(branch.getVersionId(), "PR title", "", List.of(sourceKey("table", "t_products")));

        // When / Then
        assertThatThrownBy(() -> versionService.discardBranchChanges("tester", branch.getVersionId(),
                List.of(sourceKey("table", "t_products"))))
                .isInstanceOf(BusinessException.class);
    }

    // ===== (5) 존재하지 않는 항목 =====

    @Test
    @DisplayName("branch 변경분에 없는 항목은 조용히 무시하지 않고 거부한다")
    void discard_unknownEntry_rejected() {
        // Given
        createMainWithTable();
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "feat-discard-5", "noop", "tester");

        // When / Then
        assertThatThrownBy(() -> versionService.discardBranchChanges("tester", branch.getVersionId(),
                List.of("table:t_nonexistent")))
                .isInstanceOf(BusinessException.class);
    }
}
