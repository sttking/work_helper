package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 한 update 가 element 의 이름을 바꾸면서 EXCLUDED 로 내리면, rename 이 먼저 본문을 새 이름으로
 * 고쳐 쓴 뒤에도 status cascade 가 그 element 를 가리키는 expression·join 을 걷는다. 걷지 못하면 숨긴 컬럼을 가리키는
 * 식이 프롬프트에 그대로 남는다. 확인 전 미리보기는 두 영향을 합쳐, status cascade 가 지울 것(그 식을 이름으로 부르는 식까지)을
 * 모두 보인다. 설명은 rename 이 다시 쓸 것과 고치지 않고 남는 것을 나눠 싣는다 — 섞으면 확인창이 다시 쓸 인용까지 그대로
 * 남는다고 말한다.
 *
 * Rule: SL-I39, SL-I41, SL-I42
 */
@DisplayName("rename 과 EXCLUDED 가 한 update 에 오면 dependent 가 걷힌다")
class SlRenameAndExcludeCascadeTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private SemanticJoinRepository joinRepository;
    @Autowired private ColumnDescriptionHelper columnDescriptionHelper;

    @Test
    @DisplayName("amount → revenue 로 바꾸며 EXCLUDED 로 내리면 그 컬럼을 딛던 expression·join 이 어느 이름으로도 남지 않는다")
    void renameAndExcludeInOneUpdateRemovesTheDependents() {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "rename-exclude", "rename+exclude", "tester");
        Long v = branch.getVersionId();
        SemanticTable orders = model(v, "orders");
        element(orders, "id");
        SemanticColumn amount = element(orders, "amount");
        element(model(v, "pay"), "amount");
        expressionRepository.save(SemanticExpression.builder().versionId(v).name("총매출").expr("SUM(orders.amount)").build());
        joinRepository.save(SemanticJoin.builder().versionId(v).name("orders_pay").expr("orders.amount = pay.amount").build());

        SlColumnDto dto = new SlColumnDto();
        dto.setName("revenue");
        dto.setVisibility(ColumnVisibility.EXCLUDED);
        semanticLayerService.updateColumn(v, amount.getColumnId(), dto, true);

        assertThat(expressionRepository.findByVersionIdAndName(v, "총매출")).isEmpty();
        assertThat(joinRepository.findByVersionIdAndName(v, "orders_pay")).isEmpty();
        SemanticColumn hidden = columnRepository.findById(new SemanticColumn.PK(amount.getColumnId(), v)).orElseThrow();
        assertThat(hidden.getName()).isEqualTo("revenue");
        assertThat(hidden.getVisibility()).isEqualTo(ColumnVisibility.EXCLUDED);
    }

    @Test
    @DisplayName("확인 전 미리보기는 rename 의 영향과 status cascade 의 영향(이름으로 부르는 식까지)을 함께 보인다")
    void renameAndExcludePreviewShowsWhatTheStatusCascadeWillDelete() {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "rename-exclude-preview", "rename+exclude", "tester");
        Long v = branch.getVersionId();
        SemanticTable orders = model(v, "orders");
        SemanticColumn amount = element(orders, "amount");
        expressionRepository.save(SemanticExpression.builder().versionId(v).name("총매출").expr("SUM(orders.amount)").build());
        expressionRepository.save(SemanticExpression.builder().versionId(v).name("매출비중")
                .expr("EXPRESSION('총매출') / 100").build());

        SlColumnDto dto = new SlColumnDto();
        dto.setName("revenue");
        dto.setVisibility(ColumnVisibility.EXCLUDED);
        SemanticLayerService.ColumnUpdate outcome = semanticLayerService.updateColumn(v, amount.getColumnId(), dto, false);

        assertThat(outcome).isInstanceOf(SemanticLayerService.ColumnCascadePreview.class);
        assertThat(((SemanticLayerService.ColumnCascadePreview) outcome).preview().getExpressions())
                .extracting(CascadeDeletePreviewDto.DependentEntity::getName)
                .containsExactlyInAnyOrder("총매출", "매출비중");
        assertThat(expressionRepository.findByVersionIdAndName(v, "매출비중")).isPresent();
    }

    @Test
    @DisplayName("확인 전 미리보기는 rename 이 다시 쓸 설명과 그대로 남는 설명을 따로 싣는다")
    void renameAndExcludePreviewSeparatesRewrittenFromKeptDescriptions() {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "rename-exclude-citations", "rename+exclude", "tester");
        Long v = branch.getVersionId();
        SemanticTable orders = model(v, "orders");
        SemanticColumn amount = columnRepository.save(SemanticColumn.builder()
                .versionId(v).tableId(orders.getTableId()).name("amt").column("amount").type("NUMBER")
                .visibility(ColumnVisibility.INCLUDED).build());
        SemanticColumn bySemanticName = element(orders, "net");
        SemanticColumn byPhysicalName = element(orders, "tax");
        columnDescriptionHelper.write(v, bySemanticName.getColumnId(), "[[orders.amt]] 에서 세금을 뺀 값");
        columnDescriptionHelper.write(v, byPhysicalName.getColumnId(), "[[orders.amount]] 의 10%");

        SlColumnDto dto = new SlColumnDto();
        dto.setName("revenue");
        dto.setVisibility(ColumnVisibility.EXCLUDED);
        SemanticLayerService.ColumnUpdate outcome = semanticLayerService.updateColumn(v, amount.getColumnId(), dto, false);

        assertThat(outcome).isInstanceOf(SemanticLayerService.ColumnCascadePreview.class);
        CascadeDeletePreviewDto preview = ((SemanticLayerService.ColumnCascadePreview) outcome).preview();
        assertThat(preview.getRewrittenDescriptions())
                .extracting(CascadeDeletePreviewDto.DependentEntity::getId)
                .containsExactly(bySemanticName.getColumnId());
        assertThat(preview.getDescriptions())
                .extracting(CascadeDeletePreviewDto.DependentEntity::getId)
                .containsExactly(byPhysicalName.getColumnId());
    }

    private SemanticTable model(Long versionId, String name) {
        return tableRepository.save(SemanticTable.builder()
                .versionId(versionId)
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(name)
                .tableName(name)
                .build());
    }

    private SemanticColumn element(SemanticTable model, String column) {
        return columnRepository.save(SemanticColumn.builder()
                .versionId(model.getVersionId())
                .tableId(model.getTableId())
                .name(column)
                .column(column)
                .type("NUMBER")
                .visibility(ColumnVisibility.INCLUDED)
                .build());
    }
}
