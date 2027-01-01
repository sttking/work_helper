package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-07 main 에 merge 된 컬럼의 암복호화 정책(encKey/decKey)을 Branch 에서
 *          빈 값으로 저장해 지운 뒤 merge 해도 새 main 에 정책이 그대로 남았다. diff 는 "B → null" 을
 *          싣는데 MERGE 의 applyScalarFields 가 null newValue 를 건너뛴다. main 은 읽기 전용이라
 *          Branch 를 거치는 것 말고는 정책을 지울 길이 없다.
 *
 * Rule: SL-I12
 */
@DisplayName("Branch 에서 지운 element 암복호화 정책이 merge 로 main 에서도 지워진다")
class SlColumnPolicyKeyMergeTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;

    private static final Integer DB_CONN_ID = 1;

    @Test
    @DisplayName("편집 화면처럼 빈 값으로 저장해 지운 encKey/decKey 가 merge 후 main 에서 null 이다")
    void clearedPolicyKeysInBranchReachMainOnMerge() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String table = "enc_clear_" + suffix;
        Long universeId = universeIdFor(DB_CONN_ID);

        LayerVersion main = versionService.createVersionForUniverse(universeId, "init");
        SemanticTable mainTable = tableRepository.saveAndFlush(SemanticTable.builder()
                .versionId(main.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("m_" + suffix)
                .tableName(table)
                .build());
        columnRepository.saveAndFlush(SemanticColumn.builder()
                .versionId(main.getVersionId())
                .tableId(mainTable.getTableId())
                .column("acno")
                .visibility(ColumnVisibility.INCLUDED)
                .encKey("PA")
                .decKey("PA")
                .build());

        LayerVersion branch = versionService.createBranchForUniverse(
                universeId, "enc-clear-" + suffix, "clear policy keys", "tester");
        SemanticColumn branchColumn = columnOf(branch.getVersionId(), table);
        SlColumnDto dto = new SlColumnDto();
        dto.setEncKey("");
        dto.setDecKey("");
        semanticLayerService.updateColumn(branch.getVersionId(), branchColumn.getColumnId(), dto, false);
        columnRepository.flush();
        assertThat(columnOf(branch.getVersionId(), table).getEncKey())
                .as("Branch 저장은 빈 값을 null 로 지운다").isNull();

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        SemanticColumn merged = columnOf(newMain.getVersionId(), table);
        assertThat(merged.getEncKey())
                .as("남으면 게이트웨이가 평문 컬럼의 조건 값을 계속 암호화한다").isNull();
        assertThat(merged.getDecKey()).isNull();
    }

    private SemanticColumn columnOf(Long versionId, String table) {
        SemanticTable model = tableRepository
                .findAllByVersionIdAndUniverseSourceIdAndTableNameIgnoreCase(
                        versionId, universeSourceIdFor(DB_CONN_ID), table)
                .stream().findFirst().orElseThrow();
        return columnRepository
                .findByVersionIdAndTableIdAndColumnIgnoreCase(versionId, model.getTableId(), "acno")
                .orElseThrow();
    }
}
