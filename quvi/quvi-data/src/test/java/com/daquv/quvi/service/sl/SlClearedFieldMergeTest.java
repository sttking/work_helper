package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import org.springframework.test.util.ReflectionTestUtils;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-08 Branch 에서 element description 을 비우고(JSON import) merge 하자
 *          PR diff 에는 "설명 → null" 이 보였는데 새 main 에는 옛 설명이 그대로 남았고, main 에서 diff 를
 *          보면 아무것도 없었다. 비운 값이 merge 에서 조용히 사라지면 main 에서 지울 길이 없다.
 */
@DisplayName("Branch 에서 비운 값이 merge 로 main 에서도 비워진다")
class SlClearedFieldMergeTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private ColumnDescriptionHelper columnDescriptionHelper;

    private static final Integer DB_CONN_ID = 1;

    @Test
    @DisplayName("Branch 에서 지운 element 의 description·label 과 expression 의 설명 주석이 merge 후 main 에서 비어 있다")
    void clearedFieldsInBranchReachMainOnMerge() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String table = "clr_" + suffix;
        String sql = "SUM(" + table + ".amt)";
        String commented = "/* expression 설명 */ " + sql;
        String name = "sum_" + suffix;
        Long universeId = universeIdFor(DB_CONN_ID);

        LayerVersion main = versionService.createVersionForUniverse(universeId, "init");
        SemanticTable mainTable = tableRepository.saveAndFlush(SemanticTable.builder()
                .versionId(main.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("m_" + suffix)
                .tableName(table)
                .build());
        SemanticColumn mainColumn = columnRepository.saveAndFlush(SemanticColumn.builder()
                .versionId(main.getVersionId())
                .tableId(mainTable.getTableId())
                .name("amt")
                .column("amt")
                .label("금액")
                .visibility(ColumnVisibility.EXCLUDED)
                .build());
        columnDescriptionHelper.write(main.getVersionId(), mainColumn.getColumnId(), "element 설명");
        expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(main.getVersionId())
                .name(name)
                .expr(commented)
                .build());

        LayerVersion branch = versionService.createBranchForUniverse(
                universeId, "clr-" + suffix, "clear fields", "tester");
        Long branchId = branch.getVersionId();
        SemanticColumn branchColumn = columnOf(branchId, table);
        ReflectionTestUtils.setField(branchColumn, "label", null);
        columnRepository.saveAndFlush(branchColumn);
        columnDescriptionHelper.delete(branchId, branchColumn.getColumnId());
        SemanticExpression branchExpression = expressionOf(branchId, name);
        assertThat(branchExpression.getExpr()).as("branch 로 복사된 expr(주석 포함)").isEqualTo(commented);
        branchExpression.setExpr(sql);
        expressionRepository.saveAndFlush(branchExpression);

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());
        Long newMainId = newMain.getVersionId();

        SemanticColumn mergedColumn = columnOf(newMainId, table);
        assertThat(mergedColumn.getLabel()).isNull();
        columnDescriptionHelper.populate(List.of(mergedColumn));
        assertThat(mergedColumn.getDescription()).isNull();
        assertThat(expressionOf(newMainId, name).getExpr()).isEqualTo(sql);
    }

    private SemanticTable modelOf(Long versionId, String table) {
        return tableRepository
                .findAllByVersionIdAndUniverseSourceIdAndTableNameIgnoreCase(
                        versionId, universeSourceIdFor(DB_CONN_ID), table)
                .stream().findFirst().orElseThrow();
    }

    private SemanticColumn columnOf(Long versionId, String table) {
        return columnRepository
                .findByVersionIdAndTableIdAndColumnIgnoreCase(versionId, modelOf(versionId, table).getTableId(), "amt")
                .orElseThrow();
    }

    private SemanticExpression expressionOf(Long versionId, String name) {
        return expressionRepository.findByVersionIdAndName(versionId, name).orElseThrow();
    }
}
