package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.dto.sl.SlBulkColumnStatusResultDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 컬럼을 질의 표면에서 내리고 올리는 일은 model 범위 일괄로도 되고, 그 축은
 *          INCLUDED ⇄ EXCLUDED 하나뿐이다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>일괄 전환의 목표와 대상은 INCLUDED/EXCLUDED 만이다. DEPRECATED 는 import-from-db 만
 *       마킹한다.
 *   <li>어긋난 것이 하나라도 섞이면 <b>한 건도 바뀌지 않는다</b> — 일부만 처리하고 성공을
 *       돌려주면 응답 뒤에 처리되지 않은 선택이 남고, 그 상태는 화면에서 성공으로 보인다.
 *   <li>내려가는 컬럼을 참조하는 expression 은 단건과 같이 함께 걷힌다 — 걷힐 것이 있으면 cascade
 *       없는 호출은 preview 만 돌려주고 아무것도 바꾸지 않는다.
 *   <li>걷힐 것 없이 그 컬럼을 인용한 설명만 있으면 preview 없이 바로 내린다 — 설명은 지우지도 고치지도 않고 남는다.
 *       agent 의 호출(stopOnCitations)은 그때도 확인 전에는 그 설명을 보이는 preview 만 돌려주고 아무것도 바꾸지 않는다.
 *   <li>이미 목표 상태인 것은 바꾼 건수와 따로 센다.
 *   <li>활성 main 에는 쓰지 못한다 — 편집은 branch 에서만 일어난다.
 * </ul>
 *
 * Rule: SL-I41, SL-I48, SL-I50
 */
@DisplayName("SL 컬럼 일괄 전환 — 범위 축소는 한 번에, 축은 하나만")
class SlBulkColumnStatusTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SlVersionService versionService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;

    private Long branchVersionId;
    private Long tableId;

    /** main 하나 + 작업 branch 하나를 만들고 branch 에 컬럼 넷을 심는다. */
    private void givenBranchWithColumns() {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "tester/scope-down", "범위 축소", "tester");
        branchVersionId = branch.getVersionId();

        SemanticTable model = tableRepository.save(SemanticTable.builder()
                .versionId(branchVersionId)
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("orders")
                .tableName("orders")
                .build());
        tableId = model.getTableId();

        saveColumn("order_no", ColumnVisibility.INCLUDED);
        saveColumn("amount", ColumnVisibility.INCLUDED);
        saveColumn("row_hash", ColumnVisibility.INCLUDED);
        saveColumn("legacy_flag", ColumnVisibility.EXCLUDED);
    }

    private SemanticColumn saveColumn(String column, ColumnVisibility type) {
        return columnRepository.save(SemanticColumn.builder()
                .versionId(branchVersionId)
                .tableId(tableId)
                .name(column)
                .column(column)
                .type("varchar")
                .visibility(type)
                .build());
    }

    private Long idOf(String column) {
        return columnRepository.findByVersionIdAndTableIdOrderByNameAsc(branchVersionId, tableId).stream()
                .filter(e -> column.equals(e.getColumn()))
                .findFirst().orElseThrow().getColumnId();
    }

    private ColumnVisibility typeOf(String column) {
        return columnRepository.findByVersionIdAndTableIdOrderByNameAsc(branchVersionId, tableId).stream()
                .filter(e -> column.equals(e.getColumn()))
                .findFirst().orElseThrow().getVisibility();
    }

    @Test
    @DisplayName("여러 컬럼을 한 번에 내리고, 고르지 않은 컬럼은 그대로 둔다")
    void excludesSelectedColumnsOnly() {
        givenBranchWithColumns();

        SlBulkColumnStatusResultDto result = (SlBulkColumnStatusResultDto) semanticLayerService.setColumnStatuses(
                branchVersionId, tableId, List.of(idOf("amount"), idOf("row_hash")),
                ColumnVisibility.EXCLUDED, false);

        assertThat(result.getChanged()).isEqualTo(2);
        assertThat(result.getUnchanged()).isZero();
        assertThat(typeOf("amount")).isEqualTo(ColumnVisibility.EXCLUDED);
        assertThat(typeOf("row_hash")).isEqualTo(ColumnVisibility.EXCLUDED);
        assertThat(typeOf("order_no")).isEqualTo(ColumnVisibility.INCLUDED);
    }

    @Test
    @DisplayName("내린 컬럼을 다시 올릴 수 있다 — 숨김은 가역 결정이다")
    void reIncludesExcludedColumns() {
        givenBranchWithColumns();

        SlBulkColumnStatusResultDto result = (SlBulkColumnStatusResultDto) semanticLayerService.setColumnStatuses(
                branchVersionId, tableId, List.of(idOf("legacy_flag")), ColumnVisibility.INCLUDED, false);

        assertThat(result.getChanged()).isEqualTo(1);
        assertThat(typeOf("legacy_flag")).isEqualTo(ColumnVisibility.INCLUDED);
    }

    @Test
    @DisplayName("이미 그 상태인 컬럼은 바꾼 건수와 따로 센다")
    void countsAlreadyTargetSeparately() {
        givenBranchWithColumns();

        SlBulkColumnStatusResultDto result = (SlBulkColumnStatusResultDto) semanticLayerService.setColumnStatuses(
                branchVersionId, tableId, List.of(idOf("amount"), idOf("legacy_flag")),
                ColumnVisibility.EXCLUDED, false);

        assertThat(result.getChanged()).isEqualTo(1);
        assertThat(result.getUnchanged()).isEqualTo(1);
    }

    @Test
    @DisplayName("내린 컬럼을 참조하는 expression 이 있으면 cascade 없는 호출은 preview 만 돌려주고 아무것도 바꾸지 않는다")
    void previewsDependentsBeforeExcluding() {
        givenBranchWithColumns();
        expressionRepository.save(SemanticExpression.builder().name("총금액")
                .versionId(branchVersionId)
                .expr("SUM(orders.amount)")
                .build());

        Object outcome = semanticLayerService.setColumnStatuses(
                branchVersionId, tableId, List.of(idOf("amount")), ColumnVisibility.EXCLUDED, false);

        assertThat(outcome).isInstanceOf(CascadeDeletePreviewDto.class);
        CascadeDeletePreviewDto preview = (CascadeDeletePreviewDto) outcome;
        assertThat(preview.isHasDependencies()).isTrue();
        assertThat(preview.getExpressions()).extracting(CascadeDeletePreviewDto.DependentEntity::getName)
                .containsExactly("총금액");
        assertThat(typeOf("amount")).isEqualTo(ColumnVisibility.INCLUDED);
        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(branchVersionId)).hasSize(1);
    }

    @Test
    @DisplayName("cascade 로 확인하면 내린 컬럼을 참조하는 expression 이 함께 걷힌다 — 남기면 숨긴 이름이 식을 통해 샌다")
    void excludesWithCascade_deletesDependents() {
        givenBranchWithColumns();
        expressionRepository.save(SemanticExpression.builder().name("expression_" + System.nanoTime())
                .versionId(branchVersionId)
                .expr("SUM(orders.amount)")
                .build());

        SlBulkColumnStatusResultDto result = (SlBulkColumnStatusResultDto) semanticLayerService.setColumnStatuses(
                branchVersionId, tableId, List.of(idOf("amount")), ColumnVisibility.EXCLUDED, true);

        assertThat(result.getChanged()).isEqualTo(1);
        assertThat(typeOf("amount")).isEqualTo(ColumnVisibility.EXCLUDED);
        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(branchVersionId)).isEmpty();
    }

    @Test
    @DisplayName("걷힐 것 없이 내린 컬럼을 인용한 설명만 있으면 cascade 없는 호출도 바로 내리고 설명은 그대로 둔다")
    void excludesAtOnce_whenOnlyCitingDescriptions() {
        givenBranchWithColumns();
        String citing = "[[orders.amount]] 를 가진 주문의 고객";
        tableRepository.save(SemanticTable.builder()
                .versionId(branchVersionId)
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("customers")
                .tableName("customers")
                .description(citing)
                .build());

        Object outcome = semanticLayerService.setColumnStatuses(
                branchVersionId, tableId, List.of(idOf("amount")), ColumnVisibility.EXCLUDED, false);

        assertThat(outcome).isInstanceOf(SlBulkColumnStatusResultDto.class);
        assertThat(((SlBulkColumnStatusResultDto) outcome).getChanged()).isEqualTo(1);
        assertThat(typeOf("amount")).isEqualTo(ColumnVisibility.EXCLUDED);
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(branchVersionId))
                .extracting(SemanticTable::getDescription)
                .contains(citing);
    }

    @Test
    @DisplayName("agent 의 호출은 인용한 설명만 있어도 확인 전에는 내리지 않고 그 설명을 preview 로 보인다")
    void agentCall_previewsFirst_whenOnlyCitingDescriptions() {
        givenBranchWithColumns();
        String citing = "[[orders.amount]] 를 가진 주문의 고객";
        tableRepository.save(SemanticTable.builder()
                .versionId(branchVersionId)
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("customers")
                .tableName("customers")
                .description(citing)
                .build());

        Object preview = semanticLayerService.setColumnStatuses(
                branchVersionId, tableId, List.of(idOf("amount")), ColumnVisibility.EXCLUDED, false, true);

        assertThat(preview).isInstanceOf(CascadeDeletePreviewDto.class);
        assertThat(((CascadeDeletePreviewDto) preview).getDescriptions())
                .extracting(CascadeDeletePreviewDto.DependentEntity::getName)
                .contains("customers");
        assertThat(typeOf("amount")).isEqualTo(ColumnVisibility.INCLUDED);

        Object applied = semanticLayerService.setColumnStatuses(
                branchVersionId, tableId, List.of(idOf("amount")), ColumnVisibility.EXCLUDED, true, true);

        assertThat(applied).isInstanceOf(SlBulkColumnStatusResultDto.class);
        assertThat(typeOf("amount")).isEqualTo(ColumnVisibility.EXCLUDED);
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(branchVersionId))
                .extracting(SemanticTable::getDescription)
                .contains(citing);
    }

    @Test
    @DisplayName("DEPRECATED 를 목표로 삼을 수 없다 — 그 마킹은 import-from-db 의 것이다")
    void rejectsDeprecatedTarget() {
        givenBranchWithColumns();
        Long id = idOf("amount");

        assertThatThrownBy(() -> semanticLayerService.setColumnStatuses(
                branchVersionId, tableId, List.of(id), ColumnVisibility.DEPRECATED, false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("INCLUDED 또는 EXCLUDED");
        assertThat(typeOf("amount")).isEqualTo(ColumnVisibility.INCLUDED);
    }

    @Test
    @DisplayName("INCLUDED/EXCLUDED 가 아닌 컬럼이 섞이면 통째로 거절하고 한 건도 바꾸지 않는다")
    void rejectsWholeBatchWhenIneligibleMixedIn() {
        givenBranchWithColumns();
        saveColumn("memo_body", ColumnVisibility.DEPRECATED);
        List<Long> ids = List.of(idOf("amount"), idOf("memo_body"));

        assertThatThrownBy(() -> semanticLayerService.setColumnStatuses(
                branchVersionId, tableId, ids, ColumnVisibility.EXCLUDED, false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("memo_body");
        assertThat(typeOf("amount")).isEqualTo(ColumnVisibility.INCLUDED);
    }

    @Test
    @DisplayName("이 model 소속이 아닌 id 가 섞이면 통째로 거절한다")
    void rejectsWholeBatchWhenForeignIdMixedIn() {
        givenBranchWithColumns();
        List<Long> ids = List.of(idOf("amount"), 999_999L);

        assertThatThrownBy(() -> semanticLayerService.setColumnStatuses(
                branchVersionId, tableId, ids, ColumnVisibility.EXCLUDED, false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("999999");
        assertThat(typeOf("amount")).isEqualTo(ColumnVisibility.INCLUDED);
    }

    @Test
    @DisplayName("활성 main 에는 일괄 전환도 쓸 수 없다 — 편집은 branch 에서만 일어난다")
    void rejectsWriteToActiveMain() {
        LayerVersion main = versionService.createVersionForUniverse(
                universeIdFor(DB_CONN_ID), "initial main");
        SemanticTable model = tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("orders")
                .tableName("orders")
                .build());
        SemanticColumn element = columnRepository.save(SemanticColumn.builder()
                .versionId(main.getVersionId())
                .tableId(model.getTableId())
                .name("amount")
                .column("amount")
                .type("number")
                .visibility(ColumnVisibility.INCLUDED)
                .build());

        assertThatThrownBy(() -> semanticLayerService.setColumnStatuses(
                main.getVersionId(), model.getTableId(), List.of(element.getColumnId()),
                ColumnVisibility.EXCLUDED, false))
                .isInstanceOf(BusinessException.class);
    }
}
