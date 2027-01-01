package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-11-15 테스트 서버: 미래 날짜를 만드는 {@code range(0, 7)} 를 조립 판정이 보관되지 않은 소스 표로 보아,
 * 보관 결과 위의 예측 문장이 "보관하지 않은 표와 섞였다" 로 막혔다(#3127 후속). 테이블 함수는 소스 표가 아니다.
 */
class FederationAssemblyTableFunctionsTest {

    private static final String WF = "wf-generators";
    private static final String USER = "user-1";
    private static final String SALES = "federation_sales";

    private final LoadLineageRegistry lineage = new LoadLineageRegistry();
    private final FederationSubstrate substrate = new FederationSubstrate(lineage);
    private final SemanticService semanticService = mock(SemanticService.class);
    private final FederationQueryExecutor federation = new FederationQueryExecutor(
            null, substrate, new SqlServiceFactory(), semanticService,
            null, null, lineage, BeanProviders.absent(), BeanProviders.absent());

    @BeforeEach
    void loadSales() {
        when(semanticService.findActiveMainSemanticLayerJson(anyString())).thenReturn("{}");
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            rows.add(new Object[]{String.format("2026%02d%02d", 1 + i / 28, 1 + i % 28), 100.0 + 3 * i + (i % 7 >= 5 ? 50 : 0)});
        }
        substrate.materialize(WF, SALES, new SqlResult(List.of(
                new ColumnHeader("day_key", ColumnType.VARCHAR),
                new ColumnHeader("sales_amt", ColumnType.DOUBLE)), rows));
    }

    @AfterEach
    void tearDown() {
        substrate.shutdown();
    }

    private Set<String> references(String sql) {
        return federation.analyzeAssembly(USER, sql).references();
    }

    @Test
    void aTableFunctionBesideAStoredResult_isNotTakenForATable() {
        assertThat(references("SELECT f.day_key, r.d FROM " + SALES + " f CROSS JOIN range(0, 7) r(d)"))
                .containsExactly(SALES);
        assertThat(references("SELECT * FROM " + SALES + " f, RANGE(0, 3) AS r(d)")).containsExactly(SALES);
        assertThat(references("SELECT * FROM " + SALES + " f CROSS JOIN generate_series(DATE '2026-11-13',"
                + " DATE '2026-12-31', INTERVAL 1 DAY) g(d), unnest([1, 2]) u(v)"))
                .containsExactly(SALES);
        // 이름 목록이 아니라 모양으로 판단한다 — 처음 보는 함수도 같다.
        assertThat(references("SELECT * FROM " + SALES + " f CROSS JOIN some_future_generator(3) g(d)"))
                .containsExactly(SALES);
    }

    @Test
    void whatATableFunctionReads_andSystemFunctions_stayReferences() {
        // 생성 함수의 인자가 소스 표를 읽으면 그 호출은 표로 남아 섞임으로 막힌다.
        assertThat(references("SELECT * FROM " + SALES + " f, range((SELECT MAX(n) FROM source_tbl)) r(d)"))
                .contains(SALES).hasSizeGreaterThan(1);
        // substrate 의 카탈로그·설정을 읽는 시스템 함수는 전처럼 표로 남아 섞임으로 막힌다.
        assertThat(references("SELECT * FROM " + SALES + " f, duckdb_settings() s"))
                .containsExactlyInAnyOrder(SALES, "duckdb_settings");
        assertThat(references("SELECT * FROM " + SALES + " f, pragma_version() v"))
                .containsExactlyInAnyOrder(SALES, "pragma_version");
        // 데이터베이스 한정자가 붙은 호출은 카탈로그 접근이라 남긴다.
        assertThat(references("SELECT * FROM " + SALES + " f, main.range(0, 3) r"))
                .containsExactlyInAnyOrder(SALES, "range");
        // 같은 이름의 표를 따로 읽으면 그 이름은 표다.
        assertThat(references("SELECT * FROM " + SALES + " f, range(0, 3) r(d), range x"))
                .containsExactlyInAnyOrder(SALES, "range");
    }

    @Test
    void aForecastOverStoredRows_buildsItsFutureDatesAndRunsOnTheStoredResult() {
        String sql = "WITH prep AS (\n"
                + "  SELECT sales_amt AS y, date_diff('day', DATE '2026-01-01', strptime(day_key, '%Y%m%d')) AS trend\n"
                + "  FROM " + SALES + "\n),\n"
                + "model AS (SELECT * FROM LINEAR_FIT((SELECT * FROM prep), y := 'y', x := ['trend'])),\n"
                + "coef AS (SELECT MAX(CASE WHEN term = '(intercept)' THEN estimate END) AS b0,\n"
                + "  MAX(CASE WHEN term = 'trend' THEN estimate END) AS b1 FROM model),\n"
                + "dates AS (SELECT DATE '2026-11-13' + INTERVAL (d) DAY AS dt FROM range(0, 7) tbl(d))\n"
                + "SELECT strftime(dt, '%Y%m%d') AS day_key,\n"
                + "  ROUND(c.b0 + c.b1 * date_diff('day', DATE '2026-01-01', dt)) AS pred\n"
                + "FROM dates CROSS JOIN coef c ORDER BY day_key";

        String expanded = new AssemblyFunctions(substrate,
                () -> new SensitiveMasker.Catalog(Map.<String, MaskFormat>of(), Set.of())).expand(WF, sql);
        Set<String> loaded = substrate.loadedNames(WF);

        assertThat(references(expanded)).isNotEmpty().allMatch(loaded::contains);
        assertThat(substrate.query(WF, expanded).rows()).hasSize(7);
    }
}
