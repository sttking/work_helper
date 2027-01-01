package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-08-03 확인. 설명 없이 만든 Branch 를 merge 하면 커밋 메시지가
 *          {@code "Merge: 새로운 Branch - "} 로 꼬리가 매달린 채 main history 에 영구히 남았다
 *          (운영 DB 에 실제로 그 행이 있다). 설명 없이 만드는 Branch 가 다수라 상시 노출되는 경로다.
 *
 *          길이 케이스를 같은 클래스에 두는 이유: 꼬리를 없애려고 라벨 조립을 한 곳으로 모았고, 그
 *          조립이 {@code message VARCHAR(1000)} 안에 들어가는지까지가 한 책임이다. 라벨이 예산을
 *          넘겨 뒤의 {@code "(n/m items)"} 가 잘리면 부분 merge 였다는 사실이 기록에서 사라진다.
 */
@DisplayName("SL merge 커밋 메시지 — 설명 없는 Branch 에 꼬리가 남지 않는다")
class SlMergeCommitMessageTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SemanticTableRepository tableRepository;

    private static final Integer DB_CONN_ID = 1;


    private LayerVersion branchWithTables(String branchName, String message, String... tableNames) {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), branchName, message, "tester");
        for (String tableName : tableNames) {
            tableRepository.save(SemanticTable.builder()
                    .versionId(branch.getVersionId())
                    .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                    .name(tableName)
                    .tableName(tableName)
                    .build());
        }
        return branch;
    }

    @Test
    @DisplayName("설명이 없으면 Branch 명에서 끝난다 — ' - ' 가 매달리지 않는다")
    void merge_withoutBranchMessage_hasNoTrailingSeparator() {
        LayerVersion branch = branchWithTables("tester/no-message", null, "t_a");

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        assertThat(newMain.getMessage()).isEqualTo("Merge: tester/no-message");
    }

    @Test
    @DisplayName("설명이 공백뿐이어도 꼬리가 매달리지 않는다")
    void merge_withBlankBranchMessage_hasNoTrailingSeparator() {
        LayerVersion branch = branchWithTables("tester/blank-message", "   ", "t_a");

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        assertThat(newMain.getMessage()).isEqualTo("Merge: tester/blank-message");
    }

    @Test
    @DisplayName("설명이 있으면 Branch 명 뒤에 붙는다")
    void merge_withBranchMessage_appendsDescription() {
        LayerVersion branch = branchWithTables("tester/with-message", "배송비 컬럼 추가", "t_a");

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        assertThat(newMain.getMessage()).isEqualTo("Merge: tester/with-message - 배송비 컬럼 추가");
    }

    @Test
    @DisplayName("설명이 길면 라벨만 잘린다 — 항목 수는 남고 저장 폭을 넘지 않는다")
    void partialMerge_withLongBranchMessage_truncatesLabelKeepsItemCount() {
        // Given: 그 자체로는 저장 폭(1000바이트) 안이지만 접두사·꼬리까지 붙으면 넘치는 설명
        // (330자 × 3바이트 = 990) + 부분 merge 가 되도록 항목 2개 중 1개만 선택
        LayerVersion branch = branchWithTables(
                "tester/long", "가".repeat(330), "t_a", "t_b");

        LayerVersion newMain = mergeService.partialMerge(
                "tester", branch.getVersionId(), PrSelectionMatcher.ofPlainKeys(List.of(tableKey(DB_CONN_ID, "t_a"))));

        String message = newMain.getMessage();
        assertThat(message).startsWith("Partial merge: tester/long - ");
        // 총 항목 수는 diff 구성에 따라 달라질 수 있어 고정하지 않는다 — 잘리지 않고 남는 것이 요점
        assertThat(message).matches(".* \\(1/\\d+ items\\)$");
        assertThat(message.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(1000);
    }
}
