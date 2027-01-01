package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentFunctionRunner;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-11-13~15 보관 결과 위의 예측 문장이 단계마다 다른 이유로 막혔다(미래 날짜를 만드는 `INTERVAL (n) DAY`·`range()`,
 * 같은 WITH RECURSIVE 안의 정의). 예측 문장이 흔히 취하는 모양이 오케스트레이터 경로(보관 표를 읽는 조립 + 분석 함수)에서 끝까지 도는지
 * 실제 해석·substrate 로 잠근다. 고객 DB 로는 한 문장도 나가지 않아야 한다.
 */
class AgentSqlForecastStatementsTest {
    static final String USER = "u-operator";
    static final String SCOPE = AgentSqlService.sessionScope("quvibot", "s-1");
    // 보관본이 사는 이름 — 세션 이름에 읽는 신원(Universe 는 mock 기본값 0, Request Attributes 없음)을 더한 것이다.
    static final String KEPT = AgentSqlService.identityScope(SCOPE, USER, 0L, RequestAttributes.empty());
    static final DbSource CONNECTION = DbSource.builder().id(7L).dbType(DbType.ORACLE).databaseName("db").build();
    final List<String> reachedSource = new ArrayList<>();

    private static void add(Map<String, String> cases, Map<String, Integer> expected, String label,
                            int rows, String sql) {
        cases.put(label, sql);
        expected.put(label, rows);
    }

    @Test
    void forecastStatementShapesRunOverStoredResultsAndNeverReachTheDatabase() throws Exception {
        LoadLineageRegistry lineage = new LoadLineageRegistry();
        FederationSubstrate substrate = new FederationSubstrate(lineage);
        SemanticService semantic = mock(SemanticService.class);
        when(semantic.findActiveMainSemanticLayerJson(anyString())).thenReturn("{}");
        FederationQueryExecutor federation = new FederationQueryExecutor(null, substrate,
                new SqlServiceFactory(), semantic, null, null, lineage,
                BeanProviders.absent(), BeanProviders.absent());
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        SemanticSqlGateway gw = mock(SemanticSqlGateway.class);
        when(gw.rewrite(any())).thenAnswer(inv -> { reachedSource.add(((SemanticSqlRequest) inv.getArgument(0)).sql()); throw new IllegalStateException("REACHED_SOURCE"); });
        DbBrowseService browse = new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), mock(SqlExecutor.class), gw,
                mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping, mock(ReverseCodeMappingApplier.class));
        AgentSqlService agent = new AgentSqlService(browse, mock(SettingService.class), BeanProviders.absent(), federation,
                substrate, mock(SqlSourceRouter.class), mock(ReverseCodeMappingApplier.class), shaping,
                mock(DocumentFunctionRunner.class), BeanProviders.absent(), 30, Clock.systemUTC());

        List<Object[]> rows = new ArrayList<>();
        int i = 0;
        for (LocalDate d = LocalDate.of(2025, 1, 3); !d.isAfter(LocalDate.of(2026, 10, 18)); d = d.plusDays(1)) {
            DayOfWeek w = d.getDayOfWeek();
            if (w != DayOfWeek.FRIDAY && w != DayOfWeek.SATURDAY && w != DayOfWeek.SUNDAY) continue;
            double v = 30_000_000_000.0 + i * 4_000_000 + (w == DayOfWeek.FRIDAY ? 0 : 19_000_000_000.0) + (d.getMonthValue() % 5) * 1_500_000_000.0 + (i * 7919 % 100) * 10_000_000.0;
            rows.add(new Object[]{d.toString().replace("-", ""), new BigDecimal(String.format("%.0f", v))});
            i++;
        }
        substrate.materialize(KEPT, "federation_daily_sales", new SqlResult(List.of(
                new ColumnHeader("DAY_ID", ColumnType.VARCHAR), new ColumnHeader("AMOUNT", ColumnType.DECIMAL)), rows));

        String T = "federation_daily_sales";
        String PREP13 = "prep AS (SELECT CAST(AMOUNT AS DOUBLE) AS y, date_diff('day', DATE '2025-01-01', strptime(DAY_ID, '%Y%m%d')) AS trend, "
                + "CASE WHEN dayofweek(strptime(DAY_ID, '%Y%m%d')) IN (0, 6) THEN 1 ELSE 0 END AS wknd, "
                + "CASE WHEN month(strptime(DAY_ID, '%Y%m%d')) = 11 THEN 1 ELSE 0 END AS m11, "
                + "CASE WHEN month(strptime(DAY_ID, '%Y%m%d')) = 12 THEN 1 ELSE 0 END AS m12, "
                + "strptime(DAY_ID, '%Y%m%d') AS d FROM " + T + " WHERE DAY_ID < '20261014')";
        String FIT = "model AS (SELECT * FROM LINEAR_FIT((SELECT * FROM prep), y := 'y', x := ['trend','wknd','m11','m12'])), "
                + "cp AS (SELECT MAX(CASE WHEN term='(intercept)' THEN estimate END) b0, MAX(CASE WHEN term='trend' THEN estimate END) bt, "
                + "MAX(CASE WHEN term='wknd' THEN estimate END) bw, MAX(CASE WHEN term='m11' THEN estimate END) b11, "
                + "MAX(CASE WHEN term='m12' THEN estimate END) b12 FROM model)";
        String FUTSEL = "SELECT strftime(dt,'%Y%m%d') AS day_key, date_diff('day', DATE '2025-01-01', dt) AS trend, "
                + "CASE WHEN dayofweek(dt) IN (0,6) THEN 1 ELSE 0 END AS wknd, CASE WHEN month(dt)=11 THEN 1 ELSE 0 END AS m11, "
                + "CASE WHEN month(dt)=12 THEN 1 ELSE 0 END AS m12 FROM dates WHERE dayofweek(dt) IN (5,6,0)";
        String PRED = "SELECT f.day_key, ROUND(c.b0 + c.bt*f.trend + c.bw*f.wknd + c.b11*f.m11 + c.b12*f.m12) AS pred FROM fut f CROSS JOIN cp c";

        int all = rows.size();
        Map<String, String> cases = new LinkedHashMap<>();
        Map<String, Integer> expected = new LinkedHashMap<>();
        add(cases, expected, "a range with a parenthesized interval", 1, "WITH " + PREP13 + ", " + FIT + ", dates AS (SELECT DATE '2026-11-13' + INTERVAL (n) DAY AS dt FROM range(0, 49) r(n)), fut AS (" + FUTSEL + ") SELECT COUNT(*) AS n, ROUND(SUM(pred)) AS total FROM (" + PRED + ")");
        add(cases, expected, "generate_series in FROM", 21, "WITH " + PREP13 + ", " + FIT + ", dates AS (SELECT CAST(g AS DATE) AS dt FROM generate_series(DATE '2026-11-13', DATE '2026-12-31', INTERVAL 1 DAY) t(g)), fut AS (" + FUTSEL + ") " + PRED + " ORDER BY 1");
        add(cases, expected, "unnest of range in the select list", 21, "WITH " + PREP13 + ", " + FIT + ", dates AS (SELECT DATE '2026-11-13' + unnest(range(0, 49))::INTEGER AS dt), fut AS (" + FUTSEL + ") " + PRED + " ORDER BY 1");
        add(cases, expected, "n times an interval literal", 21, "WITH " + PREP13 + ", " + FIT + ", dates AS (SELECT DATE '2026-11-13' + n * INTERVAL 1 DAY AS dt FROM range(0, 49) r(n)), fut AS (" + FUTSEL + ") " + PRED + " ORDER BY 1");
        add(cases, expected, "date plus to_days", 21, "WITH " + PREP13 + ", " + FIT + ", dates AS (SELECT DATE '2026-11-13' + to_days(n::INTEGER) AS dt FROM range(0, 49) r(n)), fut AS (" + FUTSEL + ") " + PRED + " ORDER BY 1");
        add(cases, expected, "dates built by a recursive definition beside the fit definitions", 21, "WITH RECURSIVE " + PREP13 + ", " + FIT + ", dates(dt) AS (SELECT DATE '2026-11-13' UNION ALL SELECT dt + INTERVAL 1 DAY FROM dates WHERE dt < DATE '2026-12-31'), fut AS (" + FUTSEL + ") " + PRED + " ORDER BY 1");
        add(cases, expected, "dates built by a nested recursive WITH", 21, "WITH " + PREP13 + ", " + FIT + ", dates AS (WITH RECURSIVE x(dt) AS (SELECT DATE '2026-11-13' UNION ALL SELECT dt + INTERVAL 1 DAY FROM x WHERE dt < DATE '2026-12-31') SELECT dt FROM x), fut AS (" + FUTSEL + ") " + PRED + " ORDER BY 1");
        add(cases, expected, "validation and forecast in one statement", 2, "WITH " + PREP13 + ", " + FIT + ", val AS (SELECT strftime(strptime(DAY_ID,'%Y%m%d'),'%Y%m%d') AS day_key, CAST(AMOUNT AS DOUBLE) AS y, date_diff('day', DATE '2025-01-01', strptime(DAY_ID,'%Y%m%d')) AS trend, CASE WHEN dayofweek(strptime(DAY_ID,'%Y%m%d')) IN (0,6) THEN 1 ELSE 0 END AS wknd, CASE WHEN month(strptime(DAY_ID,'%Y%m%d'))=11 THEN 1 ELSE 0 END AS m11, CASE WHEN month(strptime(DAY_ID,'%Y%m%d'))=12 THEN 1 ELSE 0 END AS m12 FROM " + T + " WHERE DAY_ID >= '20261014'), dates AS (SELECT DATE '2026-11-13' + INTERVAL (n) DAY AS dt FROM range(0, 49) r(n)), fut AS (" + FUTSEL + ") SELECT 'val' AS kind, COUNT(*) AS n FROM val UNION ALL SELECT 'fut', COUNT(*) FROM fut");
        add(cases, expected, "history and forecast in one result", all + 21, "WITH " + PREP13 + ", " + FIT + ", dates AS (SELECT DATE '2026-11-13' + INTERVAL (n) DAY AS dt FROM range(0, 49) r(n)), fut AS (" + FUTSEL + ") SELECT DAY_ID AS day_key, CAST(AMOUNT AS DOUBLE) AS v, 'actual' AS kind FROM " + T + " UNION ALL SELECT day_key, pred, 'forecast' FROM (" + PRED + ") ORDER BY 1");
        add(cases, expected, "same weekday last year by a left join", 21, "WITH dates AS (SELECT DATE '2026-11-13' + INTERVAL (n) DAY AS dt FROM range(0, 49) r(n)) SELECT strftime(d.dt,'%Y%m%d') AS day_key, s.AMOUNT AS last_year FROM dates d LEFT JOIN " + T + " s ON s.DAY_ID = strftime(d.dt - INTERVAL (364) DAY, '%Y%m%d') WHERE dayofweek(d.dt) IN (5,6,0) ORDER BY 1");
        add(cases, expected, "moving average over an interval range", all, "SELECT DAY_ID, AVG(CAST(AMOUNT AS DOUBLE)) OVER (ORDER BY strptime(DAY_ID,'%Y%m%d') RANGE BETWEEN INTERVAL (21) DAY PRECEDING AND CURRENT ROW) AS ma FROM " + T + " ORDER BY 1");
        add(cases, expected, "monthly regr_slope forecast", 2, "WITH m AS (SELECT date_trunc('month', strptime(DAY_ID,'%Y%m%d')) AS mo, SUM(CAST(AMOUNT AS DOUBLE)) AS y FROM " + T + " GROUP BY 1), t AS (SELECT row_number() OVER (ORDER BY mo) AS k, y FROM m), c AS (SELECT regr_slope(y,k) AS b, regr_intercept(y,k) AS a, COUNT(*) AS n FROM t) SELECT c.n + g.i AS k, c.a + c.b*(c.n + g.i) AS pred FROM c CROSS JOIN range(1, 3) g(i)");
        add(cases, expected, "power term through pow", 3, "WITH prep AS (SELECT CAST(AMOUNT AS DOUBLE) AS y, date_diff('day', DATE '2025-01-01', strptime(DAY_ID,'%Y%m%d')) AS t, pow(date_diff('day', DATE '2025-01-01', strptime(DAY_ID,'%Y%m%d')), 2) AS t2 FROM " + T + ") SELECT term FROM LINEAR_FIT((SELECT * FROM prep), y := 'y', x := ['t','t2'])");
        add(cases, expected, "two fits in one statement", 2, "WITH prep AS (SELECT CAST(AMOUNT AS DOUBLE) AS y, date_diff('day', DATE '2025-01-01', strptime(DAY_ID,'%Y%m%d')) AS t, DAY_ID FROM " + T + "), a AS (SELECT term, estimate FROM LINEAR_FIT((SELECT * FROM prep WHERE DAY_ID < '20261001'), y := 'y', x := ['t'])), b AS (SELECT term, estimate FROM LINEAR_FIT((SELECT * FROM prep), y := 'y', x := ['t'])) SELECT a.term, a.estimate AS train_est, b.estimate AS full_est FROM a JOIN b USING (term)");
        add(cases, expected, "range inside a subquery", 3, "SELECT x.n, (SELECT COUNT(*) FROM " + T + ") AS cnt FROM (SELECT * FROM range(0, 3) r(n)) x");

        try {
            for (var e : cases.entrySet()) {
                reachedSource.clear();
                var r = agent.read(AgentSqlService.Statement.of(CONNECTION, USER, null, e.getValue())
                        .inScope(SCOPE, false, 8000), 0, 1000, false);
                assertThat(r.rows().rows()).as(e.getKey()).hasSize(expected.get(e.getKey()));
                assertThat(reachedSource).as(e.getKey() + " reached the customer database").isEmpty();
                if (e.getValue().contains("_FIT(")) {
                    // 분해는 펼치기 전, agent 가 쓴 문장의 것이다 — 계산 표 이름은 어디에도 없다.
                    assertThat(r.breakdown()).as(e.getKey()).isNotNull();
                    assertThat(r.breakdown().path("partial").asBoolean()).as(e.getKey()).isTrue();
                    assertThat(r.breakdown().toString()).as(e.getKey()).contains("LINEAR_FIT((SELECT * FROM prep")
                            .doesNotContain("linear_fit_");
                }
            }
        } finally {
            substrate.shutdown();
        }
    }
}
