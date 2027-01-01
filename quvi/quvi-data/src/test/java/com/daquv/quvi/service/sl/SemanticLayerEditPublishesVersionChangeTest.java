package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Code Mapping cache 는 그 Version 의 Semantic Layer 해석에 기대어 서므로, semantic table·semantic column 을
 *          만들고 고치고 지우는 쓰기는 그 Version 의 변경을 낸다. 내지 않으면 더한 semantic column 의 mapping 이 inert 로 남고, 지운
 *          semantic column 의 치환과 옛 이름 고지가 계속된다.
 *
 * Rule: CM-I5
 */
@RecordApplicationEvents
@DisplayName("Semantic Layer 편집 — Code Mapping cache 를 위한 Version 변경")
class SemanticLayerEditPublishesVersionChangeTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private ApplicationEvents events;

    private static final Integer DB_CONN_ID = 1;

    @Test
    @DisplayName("Branch 에서 semantic column 을 고치면 그 Branch 의 Version 변경이 난다")
    void editingASemanticColumnPublishesItsVersion() {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        SemanticTable t = tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId()).universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("Orders").tableName("t_orders").build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(t.getVersionId()).tableId(t.getTableId()).name("status_cd").column("status_cd")
                .label("상태").type("varchar").visibility(ColumnVisibility.INCLUDED).build());
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID),
                "cm-" + UUID.randomUUID().toString().substring(0, 6), "code mapping", "tester");
        SemanticTable onBranch = tableRepository.findByVersionIdAndName(branch.getVersionId(), "Orders").orElseThrow();
        List<SemanticColumn> columns = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(
                branch.getVersionId(), onBranch.getTableId());
        events.clear();

        SlColumnDto dto = new SlColumnDto();
        dto.setLabel("주문 상태");
        semanticLayerService.updateColumn(branch.getVersionId(), columns.get(0).getColumnId(), dto, false);

        assertThat(events.stream(SemanticCacheEvents.VersionChanged.class).map(SemanticCacheEvents.VersionChanged::versionId))
                .contains(branch.getVersionId());
    }
}
