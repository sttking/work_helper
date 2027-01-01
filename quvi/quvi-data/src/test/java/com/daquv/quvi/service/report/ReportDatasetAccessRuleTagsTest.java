package com.daquv.quvi.service.report;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationQueryExecutor.ShapedStream;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShaper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 보고서 dataset 의 결과는 그 dataset 의 문장에 실제로 들어간 Access Rule 을 semantic table 이름·유형·운영자가
 * 쓴 설명으로만 싣는다(식·물리 이름 없이). 공유 보고서를 다시 돌린 사람 칸에도 소유자 칸에도 행과 함께 살아, 실행이 없는 두 번째
 * 열람에서도 같은 것을 말한다. 규칙 없이 다시 돈 행이 앞 실행의 규칙을 물려받지 않는다.
 *
 * Rule: AS-C2
 */
class ReportDatasetAccessRuleTagsTest extends BaseIntegrationTest {

    private static final AccessShaper.AppliedRule BRANCH_RULE = new AccessShaper.AppliedRule(
            "sales_fact", "where", "sales_fact.branch_cd = 'B01'", "지점 매출", "내 지점 행만");

    @Autowired private ReportDataStorageService dataStorageService;

    @Test
    void viewerDatasetPageCarriesTheRulesThatEnteredItsStatement() {
        DatasetInfo ds = runWith(List.of(BRANCH_RULE));
        dataStorageService.saveDatasetsForViewer(930_101L, "tag-viewer", "stamp-1", List.of(), List.of(ds));

        assertThat(dataStorageService.getDatasetPageForViewer(930_101L, "tag-viewer", 0, 0, 100).getAccessRules())
                .containsExactly(Map.of("table", "지점 매출", "type", "where", "description", "내 지점 행만"));
    }

    @Test
    void ownerDatasetCarriesTheRulesThroughStorage() {
        DatasetInfo ds = runWith(List.of(BRANCH_RULE));
        dataStorageService.saveDatasets(930_102L, List.of(ds));

        assertThat(dataStorageService.getDatasetPage(930_102L, 0, 0, 100).getAccessRules())
                .as("식과 물리 이름은 결과에 실리지 않는다")
                .containsExactly(Map.of("table", "지점 매출", "type", "where", "description", "내 지점 행만"));
        assertThat(dataStorageService.getAllDatasets(930_102L).get(0).getAccessRules())
                .as("옛 스냅샷을 받아 둘 때도 그 행을 낸 실행의 규칙이 함께 간다")
                .containsExactly(Map.of("table", "지점 매출", "type", "where", "description", "내 지점 행만"));
    }

    @Test
    void rowsRerunWithoutRulesDropTheEarlierTags() {
        dataStorageService.saveDatasets(930_103L, List.of(runWith(List.of(BRANCH_RULE))));

        dataStorageService.saveDatasets(930_103L, List.of(runWith(List.of())));

        assertThat(dataStorageService.getDatasetPage(930_103L, 0, 0, 100).getAccessRules()).isNull();
    }

    private DatasetInfo runWith(List<AccessShaper.AppliedRule> applied) {
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);
        List<ColumnHeader> columns = List.of(new ColumnHeader("branch", ColumnType.VARCHAR));
        when(executor.executeShapedStreaming(anyString(), any(), any(), anyString(), anyString(), anyInt(), any()))
                .thenAnswer(inv -> {
                    SqlExecutor.RowBatchHandler sink = inv.getArgument(6);
                    sink.onHeader(columns);
                    List<Object[]> batch = new ArrayList<>();
                    batch.add(new Object[]{"B01"});
                    sink.onBatch(batch);
                    return new ShapedStream(columns, !applied.isEmpty(), Set.of(), Map.of(), Map.of(), applied);
                });
        ReportDatasetRunner.Run run = new ReportDatasetRunner(executor, dataStorageService)
                .run("SELECT branch FROM sales", null, "wf-tags", "tag-user");
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel("dataset");
        run.applyTo(ds);
        return ds;
    }
}
