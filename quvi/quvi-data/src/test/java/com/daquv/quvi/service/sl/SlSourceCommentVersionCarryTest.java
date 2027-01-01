package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.TableSourceCommentHelper.SourceComments;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — source comment 는 version 축 안에 산다. description 과 같은 수명이어야 하므로
 *          version 복사를 따라가고, Branch 에서 바뀐 값은 model 의 {@code sourceComments} 필드로 merge 를
 *          타고 새 main 에 닿는다. import-from-db 는 Branch 에서만 돌기 때문에 이 경로가 끊기면 기록이
 *          main 에 영영 못 닿고, 다음 Branch 는 옛 기준점에서 시작해 같은 변경을 매번 다시 보고한다.
 *          text_store 행은 FK 가 없으므로 model 이 지워질 때 app 이 함께 거둔다.
 *
 * Rule: SL-I63
 */
@DisplayName("source comment 가 version 축(복사·merge·삭제)을 따라간다")
class SlSourceCommentVersionCarryTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private TableSourceCommentHelper sourceCommentHelper;

    private static final Integer DB_CONN_ID = 1;

    @Test
    @DisplayName("Branch 생성은 main 의 기록을 그대로 들고 간다")
    void branchStartsFromMainRecord() {
        String table = "sc_copy_" + suffix();
        Long universeId = universeIdFor(DB_CONN_ID);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "init");
        SemanticTable model = saveTable(main.getVersionId(), table);
        SourceComments recorded = new SourceComments("주문", Map.of("ORDER_ID", "주문 번호"));
        sourceCommentHelper.write(main.getVersionId(), model.getTableId(), recorded);

        LayerVersion branch = versionService.createBranchForUniverse(universeId, "sc-copy-" + suffix(), "b", "tester");

        assertThat(sourceCommentHelper.read(branch.getVersionId(), modelOf(branch.getVersionId(), table).getTableId()))
                .contains(recorded);
    }

    @Test
    @DisplayName("Branch 에서 바뀐 기록이 merge 로 새 main 에 닿는다")
    void recordChangedInBranchReachesMainOnMerge() {
        String table = "sc_merge_" + suffix();
        Long universeId = universeIdFor(DB_CONN_ID);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "init");
        SemanticTable model = saveTable(main.getVersionId(), table);
        sourceCommentHelper.write(main.getVersionId(), model.getTableId(),
                new SourceComments("주문", Map.of("ORDER_ID", "주문 번호")));

        LayerVersion branch = versionService.createBranchForUniverse(universeId, "sc-merge-" + suffix(), "b", "tester");
        SourceComments moved = new SourceComments("주문 (취소 포함)", Map.of("ORDER_ID", "주문 번호"));
        sourceCommentHelper.write(branch.getVersionId(), modelOf(branch.getVersionId(), table).getTableId(), moved);

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        assertThat(sourceCommentHelper.read(newMain.getVersionId(), modelOf(newMain.getVersionId(), table).getTableId()))
                .contains(moved);
    }

    @Test
    @DisplayName("Branch 에서 새로 import 된 model 의 기록이 merge 로 새 main 에 닿는다")
    void recordOfBranchAddedTableReachesMainOnMerge() {
        String table = "sc_add_" + suffix();
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "sc-add-" + suffix(), "b", "tester");
        SemanticTable model = saveTable(branch.getVersionId(), table);
        SourceComments recorded = new SourceComments(null, Map.of("AMOUNT", "금액(원)"));
        sourceCommentHelper.write(branch.getVersionId(), model.getTableId(), recorded);

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        assertThat(sourceCommentHelper.read(newMain.getVersionId(), modelOf(newMain.getVersionId(), table).getTableId()))
                .contains(recorded);
    }

    @Test
    @DisplayName("model 을 지우면 기록도 사라진다")
    void deletingTableRemovesRecord() {
        String table = "sc_del_" + suffix();
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "sc-del-" + suffix(), "b", "tester");
        SemanticTable model = saveTable(branch.getVersionId(), table);
        sourceCommentHelper.write(branch.getVersionId(), model.getTableId(), new SourceComments("주문", Map.of()));

        semanticLayerService.deleteTable(branch.getVersionId(), model.getTableId(), true);

        assertThat(sourceCommentHelper.read(branch.getVersionId(), model.getTableId())).isEmpty();
    }

    private SemanticTable saveTable(Long versionId, String table) {
        return tableRepository.saveAndFlush(SemanticTable.builder()
                .versionId(versionId)
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(table)
                .tableName(table)
                .build());
    }

    private SemanticTable modelOf(Long versionId, String table) {
        return tableRepository.findAllByVersionIdAndUniverseSourceIdAndTableNameIgnoreCase(
                versionId, universeSourceIdFor(DB_CONN_ID), table).stream().findFirst().orElseThrow();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
