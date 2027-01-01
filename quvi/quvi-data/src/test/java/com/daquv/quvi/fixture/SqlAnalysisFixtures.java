package com.daquv.quvi.fixture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;

/** substrate(DuckDB) 방언의 실제 분석기를 내주는 {@link SqlServiceFactory} — 조합 문장의 읽기 전용 판정이 진짜로 돈다. */
public final class SqlAnalysisFixtures {

    public static SqlServiceFactory duckdbAnalyzers() {
        SqlServiceFactory analyzers = mock(SqlServiceFactory.class);
        lenient().when(analyzers.createSqlAnalysis(nullable(Long.class), nullable(String.class), eq("duckdb"), any()))
                .thenAnswer(call -> new SqlAnalysisService(null, "duckdb"));
        return analyzers;
    }

    private SqlAnalysisFixtures() {
    }
}
