package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-12 column 편집에서 설명을 비우고 저장하면 "수정됨" 이 뜨지만 다시 읽으면 옛 설명이 돌아왔다 (#8591).
 */
@DisplayName("Semantic Column 설명 비우기")
class ClearingAColumnDescriptionTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private EntityManager entityManager;

    private static final Integer DB_CONN_ID = 1;

    @Test
    @DisplayName("빈 설명으로 저장하면 다시 읽어도 설명이 비어 있다")
    void emptyDescriptionClearsTheStoredOne() {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID),
                "desc-" + UUID.randomUUID().toString().substring(0, 6), "description", "tester");
        SemanticTable table = tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("Orders")
                .tableName("t_orders")
                .build());
        SemanticColumn column = columnRepository.save(SemanticColumn.builder()
                .versionId(branch.getVersionId())
                .tableId(table.getTableId())
                .name("amount")
                .column("amount")
                .type("numeric")
                .visibility(ColumnVisibility.INCLUDED)
                .build());

        update(branch, column, "주문 금액");
        assertThat(reread(branch, table).getDescription()).isEqualTo("주문 금액");

        update(branch, column, "");
        assertThat(reread(branch, table).getDescription()).isNullOrEmpty();
    }

    private void update(LayerVersion version, SemanticColumn column, String description) {
        SlColumnDto dto = new SlColumnDto();
        dto.setDescription(description);
        semanticLayerService.updateColumn(version.getVersionId(), column.getColumnId(), dto, false);
    }

    // 영속성 컨텍스트가 들고 있는 entity 는 @Transient 설명을 메모리에 쥐고 있어 text_store 를 거치지 않는다.
    private SemanticColumn reread(LayerVersion version, SemanticTable table) {
        entityManager.flush();
        entityManager.clear();
        return semanticLayerService.getColumns(version.getVersionId(), table.getTableId()).get(0);
    }
}
