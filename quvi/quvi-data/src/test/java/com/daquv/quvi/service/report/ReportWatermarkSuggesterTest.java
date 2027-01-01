package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SqlTableResolver;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 감시 대상 후보는 그 보고서가 실제로 읽는 테이블뿐이다. 읽는 테이블을 semantic table
 * 로 옮기지 못하면 후보가 없고(예약한 시점마다 항상 갱신), Universe 의 다른 semantic table 로 넓히지 않는다.
 * dataset 이 있는 보고서는 dataset 목록만 보고, 보고서 행의 flat Saved SQL 참조로 물러나지 않는다.
 *
 * Rule: CR-C27, CR-I18
 */
class ReportWatermarkSuggesterTest {

    private static final Long VERSION_ID = 11L;
    private static final String SQL = "SELECT SUM(amount) FROM sales.orders";

    private ReportRefreshTargetResolver targets;
    private SavedSqlBindingService savedSqlBinding;
    private EvalCaseSqlAnalyzer analyzer;
    private SqlTableResolver tableResolver;
    private ReportWatermarkSuggester suggester;
    private Report report;

    @BeforeEach
    void setUp() {
        LayerVersion main = mock(LayerVersion.class);
        when(main.getVersionId()).thenReturn(VERSION_ID);
        SlVersionQueryService versions = mock(SlVersionQueryService.class);
        when(versions.getMainVersion(anyLong())).thenReturn(main);

        targets = mock(ReportRefreshTargetResolver.class);
        DatasetInfo dataset = new DatasetInfo();
        dataset.setSqlQuery(SQL);
        when(targets.datasets(any())).thenReturn(List.of(dataset));
        when(targets.resolve(any(), any())).thenReturn(Optional.empty());

        analyzer = mock(EvalCaseSqlAnalyzer.class);
        tableResolver = mock(SqlTableResolver.class);

        savedSqlBinding = mock(SavedSqlBindingService.class);
        suggester = new ReportWatermarkSuggester(targets, savedSqlBinding,
                analyzer, tableResolver, versions, mock(SemanticColumnRepository.class));

        report = Report.builder().userId("owner@daquv.com").universeId(1L).title("월간 매출").build();
        ReflectionTestUtils.setField(report, "reportId", 7L);
    }

    @Test
    void unreadableReportSqlOffersNoWatchedTarget() {
        when(analyzer.analyze(VERSION_ID, SQL)).thenThrow(new IllegalStateException("analyzer down"));

        assertThat(suggester.candidates(report))
                .as("읽는 테이블을 모르면 고를 것이 없다 — Universe 의 아무 semantic table 이나 감시 대상이 되면 안 된다")
                .isEmpty();
    }

    @Test
    void reportWithDatasetsDoesNotFallBackToFlatSavedSql() {
        Report withFlat = Report.builder().userId("owner@daquv.com").universeId(1L).bookmarkId(100L)
                .title("월간 매출").build();
        ReflectionTestUtils.setField(withFlat, "reportId", 8L);
        DatasetInfo unreadable = new DatasetInfo();
        unreadable.setBookmarkId(200L);
        when(targets.datasets(any())).thenReturn(List.of(unreadable));
        when(savedSqlBinding.resolveBoundSql(eq(200L), any())).thenThrow(new IllegalStateException("gone"));
        String flatSql = "SELECT * FROM sales.returns";
        when(savedSqlBinding.resolveBoundSql(eq(100L), any())).thenReturn(flatSql);
        when(analyzer.analyze(VERSION_ID, flatSql))
                .thenReturn(AnalysisFixtures.analyzed().tables("sales.returns").build());
        SemanticTable returns = SemanticTable.builder()
                .versionId(VERSION_ID).name("반품").tableName("returns").build();
        ReflectionTestUtils.setField(returns, "tableId", 4L);
        when(tableResolver.resolveTables(eq(VERSION_ID), any()))
                .thenReturn(new SqlTableResolver.TableResult(List.of(returns), Set.of()));

        assertThat(suggester.candidates(withFlat))
                .as("dataset 목록이 있으면 flat 대표 bookmark 의 테이블은 이 보고서가 읽는 테이블이 아니다")
                .isEmpty();
    }

    @Test
    void oldReportWithoutDatasetsReadsFlatSavedSql() {
        Report old = Report.builder().userId("owner@daquv.com").universeId(1L).bookmarkId(100L)
                .title("월간 매출").build();
        ReflectionTestUtils.setField(old, "reportId", 9L);
        when(targets.datasets(any())).thenReturn(List.of());
        when(targets.resolveAll(any())).thenReturn(List.of());
        String flatSql = "SELECT * FROM sales.returns";
        when(savedSqlBinding.resolveBoundSql(eq(100L), any())).thenReturn(flatSql);
        when(analyzer.analyze(VERSION_ID, flatSql))
                .thenReturn(AnalysisFixtures.analyzed().tables("sales.returns").build());
        SemanticTable returns = SemanticTable.builder()
                .versionId(VERSION_ID).name("반품").tableName("returns").build();
        ReflectionTestUtils.setField(returns, "tableId", 4L);
        when(tableResolver.resolveTables(eq(VERSION_ID), any()))
                .thenReturn(new SqlTableResolver.TableResult(List.of(returns), Set.of()));

        assertThat(suggester.candidates(old))
                .extracting(ReportWatermarkSuggester.Candidate::qualifiedTable)
                .containsExactly("sales.returns");
    }

    @Test
    void tablesThatMapToNoSemanticTableOfferNoWatchedTarget() {
        when(analyzer.analyze(VERSION_ID, SQL))
                .thenReturn(AnalysisFixtures.analyzed().tables("sales.orders").build());
        when(tableResolver.resolveTables(eq(VERSION_ID), any()))
                .thenReturn(new SqlTableResolver.TableResult(List.of(), Set.of("sales.orders")));

        assertThat(suggester.candidates(report)).isEmpty();
    }

    @Test
    void candidatesAreOnlyTheTablesTheReportReads() {
        when(analyzer.analyze(VERSION_ID, SQL))
                .thenReturn(AnalysisFixtures.analyzed().tables("sales.orders").build());
        SemanticTable orders = SemanticTable.builder()
                .versionId(VERSION_ID).name("주문").tableName("orders").build();
        ReflectionTestUtils.setField(orders, "tableId", 3L);
        when(tableResolver.resolveTables(eq(VERSION_ID), any()))
                .thenReturn(new SqlTableResolver.TableResult(List.of(orders), Set.of()));

        assertThat(suggester.candidates(report))
                .extracting(ReportWatermarkSuggester.Candidate::qualifiedTable)
                .containsExactly("sales.orders");
    }
}
