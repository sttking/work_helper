package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * Purpose: invariant — 조립 SQL 의 {@code LINEAR_FIT}·{@code COX_FIT}·{@code KMEANS_FIT} 는 SQL 이 한 문장으로 표현하지 못하는
 *          적합 하나만 한다: 다중 회귀·Cox 비례위험의 계수와 표준오차를 항마다 한 행으로, k-means 의 중심을 군집·변수마다 한 행으로
 *          새 보관 표에 싣고 호출 자리를 그 표 이름으로 바꾼다. 잔차·위험비·p값·점수·군집 배정·생존곡선은 그 표를 읽는 SQL 이
 *          쓴다. 가려진 열이 인자이거나 입력이 전제를 못 채우면 표 없이 이유와 함께 거절한다.
 *
 *          기준값은 statsmodels(OLS·PHReg Breslow)와 scikit-learn(KMeans)이 같은 데이터에서 낸 것이다. 실제 federation
 *          substrate(DuckDB 1.0) 위에서 돈다 — 시계열 AR 예측과 Kaplan–Meier 가 함수 없이 SQL 로 되는 것도 여기서 잠근다.
 * Rule: AF-I1, AF-I2
 */
class AssemblyAnalysisFunctionsTest {

    private static final String WF = "wf-analysis";

    /** y, x1, x2 */
    private static final double[][] LINEAR = {
            {-2.81, 0.0, 5.0},
            {0.69, 0.3, 2.5},
            {0.96, -0.27, 0.1},
            {-0.7, -0.89, 1.9},
            {-5.62, -0.45, 6.9},
            {-1.78, -0.99, 2.0},
            {-1.11, 0.06, 3.7},
            {5.09, 1.34, 0.0},
            {-4.0, -0.49, 8.3},
            {-1.72, -0.62, 1.5},
            {-0.38, 0.49, 2.7},
            {-3.72, 0.36, 8.8},
            {-4.31, 0.11, 5.1},
            {-6.75, -0.93, 8.5},
            {-3.28, -0.03, 6.4},
            {-1.36, 0.7, 7.4},
            {0.1, -1.34, 0.9},
            {-3.4, -0.46, 5.4},
            {-5.37, -1.9, 5.1},
            {-7.2, -1.29, 8.7},
            {-1.81, -1.84, 3.6},
            {-3.67, -0.24, 6.0},
            {-0.75, -1.27, 0.6},
            {-0.29, 0.27, 3.9},
            {-0.46, 0.16, 3.2},
            {0.28, -0.19, 1.5},
            {-9.68, -2.52, 8.2},
            {-1.86, -0.54, 3.8},
            {-6.45, -0.05, 9.8},
            {-1.16, 0.11, 5.9}
    };

    /** time, event, x1, x2 — 사건 시각에 동점이 있다. */
    private static final double[][] COX = {
            {1.0, 1.0, 0.65, 4.7},
            {6.0, 1.0, -0.02, 2.9},
            {3.0, 0.0, 0.67, 1.7},
            {3.0, 1.0, -0.34, 1.4},
            {1.0, 1.0, 1.05, 4.8},
            {4.0, 1.0, -0.01, 2.2},
            {12.0, 0.0, 0.58, 4.9},
            {12.0, 0.0, -1.29, 2.6},
            {4.0, 0.0, 0.35, 2.6},
            {11.0, 0.0, -1.69, 4.5},
            {13.0, 0.0, -2.04, 3.7},
            {4.0, 0.0, -0.3, 2.9},
            {9.0, 0.0, -0.9, 2.1},
            {9.0, 1.0, 0.16, 4.4},
            {4.0, 1.0, 2.24, 2.1},
            {2.0, 1.0, -0.83, 4.6},
            {1.0, 1.0, -0.62, 0.3},
            {1.0, 1.0, 0.21, 2.1},
            {1.0, 1.0, 0.49, 2.6},
            {12.0, 0.0, -0.18, 4.8},
            {1.0, 1.0, -0.21, 1.3},
            {11.0, 0.0, 0.7, 4.0},
            {1.0, 1.0, 0.52, 3.4},
            {13.0, 0.0, -1.03, 3.6},
            {3.0, 1.0, -0.08, 3.1},
            {2.0, 0.0, 0.04, 4.9},
            {1.0, 1.0, -1.05, 1.7},
            {5.0, 1.0, 0.26, 2.0},
            {9.0, 0.0, -0.86, 1.0},
            {3.0, 1.0, 0.97, 0.3},
            {3.0, 1.0, 0.19, 1.1},
            {5.0, 0.0, 0.09, 4.6},
            {7.0, 0.0, -0.59, 4.2},
            {1.0, 1.0, -0.12, 0.6},
            {3.0, 0.0, -2.0, 3.0},
            {2.0, 1.0, -1.13, 2.4},
            {4.0, 0.0, 0.36, 3.0},
            {10.0, 0.0, -2.13, 3.3},
            {5.0, 1.0, 0.85, 1.5},
            {7.0, 0.0, -1.75, 4.8}
    };

    /** 세 덩어리의 2차원 점. */
    private static final double[][] POINTS = {
            {-1.32, -0.42},
            {-1.18, -1.95},
            {-0.32, 0.8},
            {0.03, -0.7},
            {-0.56, 0.68},
            {0.09, 0.03},
            {-0.03, 0.02},
            {0.48, 0.33},
            {0.13, -0.63},
            {0.31, -0.41},
            {6.66, 0.24},
            {5.92, 1.0},
            {5.21, 2.03},
            {6.88, 0.72},
            {6.46, 1.23},
            {4.43, 1.15},
            {5.96, 1.05},
            {5.35, 0.84},
            {5.89, 1.71},
            {6.2, 1.0},
            {2.92, 6.67},
            {1.77, 5.91},
            {2.94, 7.58},
            {2.55, 7.4},
            {2.07, 7.13},
            {1.85, 6.88},
            {2.03, 7.91},
            {2.33, 6.96},
            {1.65, 6.62},
            {2.96, 7.3}
    };

    private static final double[] SERIES = {20.0, 19.1, 17.85, 15.83, 15.98, 17.5, 16.66, 16.32, 16.09, 16.43, 14.11, 14.52, 13.88, 16.04, 15.07, 16.41, 18.77, 17.67, 16.47, 16.82, 16.77, 15.25, 16.37, 19.48, 18.25, 17.47, 15.66, 16.44, 14.64, 13.59, 16.43, 15.14, 17.22, 19.34, 18.93, 19.08, 21.28, 19.6, 17.83, 15.45};

    private final LoadLineageRegistry lineage = new LoadLineageRegistry();
    private final FederationSubstrate substrate = new FederationSubstrate(lineage);

    @BeforeEach
    void load() {
        substrate.materialize(WF, "linear_1", table(LINEAR, "y", "x1", "x2"));
        substrate.materialize(WF, "cox_1", table(COX, "time", "event", "x1", "x2"));
        substrate.materialize(WF, "points_1", table(POINTS, "a", "b"));
        List<Object[]> series = new ArrayList<>();
        for (int t = 0; t < SERIES.length; t++) {
            series.add(new Object[]{t, SERIES[t]});
        }
        substrate.materialize(WF, "series_1", new SqlResult(List.of(
                new ColumnHeader("t", ColumnType.INTEGER), new ColumnHeader("y", ColumnType.DOUBLE)), series));
        substrate.materialize(WF, "tiny_1", table(new double[][]{{2, 1}, {3, 1}, {3, 0}, {5, 1}}, "time", "event"));
        lineage.record(WF, "linear_1", Map.of("x1", new LoadLineageRegistry.ColumnOrigin("Customer", "income")));
    }

    @AfterEach
    void tearDown() {
        substrate.shutdown();
    }

    private static SqlResult table(double[][] data, String... names) {
        List<ColumnHeader> header = new ArrayList<>();
        for (String n : names) {
            header.add(new ColumnHeader(n, ColumnType.DOUBLE));
        }
        List<Object[]> rows = new ArrayList<>();
        for (double[] r : data) {
            Object[] row = new Object[r.length];
            for (int j = 0; j < r.length; j++) {
                row[j] = r[j];
            }
            rows.add(row);
        }
        return new SqlResult(header, rows);
    }

    private AssemblyFunctions functions(String... maskedColumns) {
        Map<String, MaskFormat> sensitive = new LinkedHashMap<>();
        for (String c : maskedColumns) {
            sensitive.put(c, MaskFormat.FULL);
        }
        SensitiveMasker.Catalog catalog = new SensitiveMasker.Catalog(sensitive, Set.copyOf(sensitive.keySet()));
        return new AssemblyFunctions(substrate, () -> catalog);
    }

    private List<Object[]> run(String sql) {
        return substrate.query(WF, functions().expand(WF, sql)).rows();
    }

    private static void refused(Runnable call, String code, String... mentions) {
        assertThatThrownBy(call::run).isInstanceOf(AssemblyFunctionRefusal.class)
                .satisfies(e -> assertThat(((AssemblyFunctionRefusal) e).code()).isEqualTo(code))
                .satisfies(e -> {
                    for (String m : mentions) {
                        assertThat(e.getMessage()).contains(m);
                    }
                });
    }

    // ── LINEAR_FIT ──

    @Test
    void linearFit_isOneRowPerTerm_matchingTheReferenceLeastSquares() {
        String expanded = functions().expand(WF, "SELECT * FROM LINEAR_FIT(linear_1, y := 'y', x := ['x1', 'x2'])");

        assertThat(expanded).isEqualTo("SELECT * FROM \"linear_fit_1\"");
        List<Object[]> rows = substrate.query(WF, expanded).rows();
        assertThat(rows).extracting(r -> r[0]).containsExactly("(intercept)", "x1", "x2");
        double[] estimate = {1.9296217714603654, 1.6908969965808665, -0.796394624572361};
        double[] stdError = {0.35209015349027784, 0.22275551107243166, 0.06451343428531758};
        for (int j = 0; j < 3; j++) {
            assertThat((Double) rows.get(j)[1]).isCloseTo(estimate[j], within(1e-8));
            assertThat((Double) rows.get(j)[2]).isCloseTo(stdError[j], within(1e-8));
        }
    }

    @Test
    void anAutoregressionIsLinearFitOverLaggedColumns_andTheForecastIsSql() {
        String fit = "SELECT term, estimate, std_error FROM LINEAR_FIT((SELECT y, y_lag FROM"
                + " (SELECT y, lag(y) OVER (ORDER BY t) AS y_lag FROM series_1) WHERE y_lag IS NOT NULL),"
                + " y := 'y', x := ['y_lag']) ORDER BY term";
        List<Object[]> rows = run(fit);

        assertThat(rows).extracting(r -> r[0]).containsExactly("(intercept)", "y_lag");
        double[] estimate = {6.468133588352806, 0.6110690606464445};
        double[] stdError = {2.103250153513905, 0.12353774688774773};
        for (int j = 0; j < 2; j++) {
            assertThat((Double) rows.get(j)[1]).isCloseTo(estimate[j], within(1e-8));
            assertThat((Double) rows.get(j)[2]).isCloseTo(stdError[j], within(1e-8));
        }
        // 다음 값 예측은 계수를 읽는 SQL 이다.
        List<Object[]> next = run("WITH f AS (SELECT * FROM LINEAR_FIT((SELECT y, y_lag FROM (SELECT y, lag(y) OVER"
                + " (ORDER BY t) AS y_lag FROM series_1) WHERE y_lag IS NOT NULL), y := 'y', x := ['y_lag']))"
                + " SELECT max(CASE WHEN term = '(intercept)' THEN estimate END)"
                + " + max(CASE WHEN term = 'y_lag' THEN estimate END) * (SELECT y FROM series_1 ORDER BY t DESC LIMIT 1)"
                + " FROM f");
        assertThat((Double) next.get(0)[0]).isCloseTo(estimate[0] + estimate[1] * SERIES[SERIES.length - 1],
                within(1e-8));
    }

    @Test
    void linearFit_declinesWhatItCannotFit_withTheFixInSql() {
        refused(() -> functions().expand(WF, "SELECT * FROM LINEAR_FIT((SELECT y, x1, x1 * 2 AS twice FROM linear_1),"
                + " y := 'y', x := ['x1', 'twice'])"), AssemblyFunctionRefusal.DECLINED, "SINGULAR");
        refused(() -> functions().expand(WF, "SELECT * FROM LINEAR_FIT((SELECT x1 * 3 + 1 AS y, x1 FROM linear_1),"
                + " y := 'y', x := ['x1'])"), AssemblyFunctionRefusal.DECLINED, "PERFECT_FIT");
        refused(() -> functions().expand(WF, "SELECT * FROM LINEAR_FIT((SELECT y, CASE WHEN x2 > 5 THEN NULL ELSE x2"
                + " END AS x2 FROM linear_1), y := 'y', x := ['x2'])"), AssemblyFunctionRefusal.DECLINED, "MISSING");
        refused(() -> functions().expand(WF, "SELECT * FROM LINEAR_FIT((SELECT y, 'a' AS x2 FROM linear_1),"
                + " y := 'y', x := ['x2'])"), AssemblyFunctionRefusal.DECLINED, "NOT_NUMERIC", "CASE WHEN");
        refused(() -> functions().expand(WF, "SELECT * FROM LINEAR_FIT((SELECT y, x2 FROM linear_1 LIMIT 2),"
                + " y := 'y', x := ['x2'])"), AssemblyFunctionRefusal.DECLINED, "TOO_FEW_ROWS");
        assertThat(substrate.loadedNames(WF)).doesNotContain("linear_fit_1");
    }

    // 적합은 입력 행을 힙으로 꺼내 배열로 복사한다 — 적재 표가 커도 JVM 이 죽지 않게 상한을 넘으면 담지 않고 표본·집계를 요구하며 거절한다.
    @Test
    void anInputBeyondTheRowCeilingIsDeclinedInsteadOfFilledIntoTheHeap() {
        long rows = AssemblyFunctions.MAX_FIT_ROWS + 1L;
        refused(() -> functions().expand(WF, "SELECT * FROM LINEAR_FIT((SELECT i * 1.0 AS y, (i % 7) * 1.0 AS x1"
                + " FROM range(" + rows + ") t(i)), y := 'y', x := ['x1'])"),
                AssemblyFunctionRefusal.DECLINED, "TOO_MANY_ROWS", "sample or aggregate");
        refused(() -> functions().expand(WF, "SELECT * FROM LOGISTIC_FIT((SELECT i % 2 AS y, (i % 7) * 1.0 AS x1"
                + " FROM range(" + rows + ") t(i)), y := 'y', x := ['x1'])"),
                AssemblyFunctionRefusal.DECLINED, "TOO_MANY_ROWS");
        assertThat(substrate.loadedNames(WF)).doesNotContain("linear_fit_1");
    }

    // ── COX_FIT ──

    @Test
    void coxFit_matchesTheReferencePartialLikelihoodFit_withTies() {
        String expanded = functions().expand(WF,
                "SELECT * FROM COX_FIT(cox_1, time := 'time', event := 'event', x := ['x1', 'x2'])");

        assertThat(expanded).isEqualTo("SELECT * FROM \"cox_fit_1\"");
        List<Object[]> rows = substrate.query(WF, expanded).rows();
        assertThat(rows).extracting(r -> r[0]).containsExactly("x1", "x2");
        double[] estimate = {0.458047710066597, -0.3707814636104522};
        double[] stdError = {0.23230644841688372, 0.17330758556716486};
        for (int j = 0; j < 2; j++) {
            assertThat((Double) rows.get(j)[1]).isCloseTo(estimate[j], within(1e-6));
            assertThat((Double) rows.get(j)[2]).isCloseTo(stdError[j], within(1e-6));
        }
    }

    @Test
    void theHazardRatioAndItsPValueAreSqlAroundCoxFit() {
        List<Object[]> rows = run("SELECT term, exp(estimate) AS hazard_ratio,"
                + " 2 * (1 - normal_cdf(abs(estimate / std_error))) AS p FROM COX_FIT(cox_1, time := 'time',"
                + " event := 'event', x := ['x1', 'x2']) ORDER BY term");

        assertThat((Double) rows.get(0)[1]).isCloseTo(Math.exp(0.458047710066597), within(1e-6));
        assertThat((Double) rows.get(0)[2]).isBetween(0.0, 0.1);
    }

    @Test
    void coxFit_declinesWhatItCannotFit() {
        String x = ", x := ['x1'])";
        refused(() -> functions().expand(WF, "SELECT * FROM COX_FIT((SELECT time, event + 1 AS event, x1 FROM cox_1),"
                + " time := 'time', event := 'event'" + x), AssemblyFunctionRefusal.DECLINED, "NOT_BINARY");
        refused(() -> functions().expand(WF, "SELECT * FROM COX_FIT((SELECT time, 0 AS event, x1 FROM cox_1),"
                + " time := 'time', event := 'event'" + x), AssemblyFunctionRefusal.DECLINED, "NO_EVENTS");
        refused(() -> functions().expand(WF, "SELECT * FROM COX_FIT((SELECT time - 100 AS time, event, x1 FROM cox_1),"
                + " time := 'time', event := 'event'" + x), AssemblyFunctionRefusal.DECLINED, "NEGATIVE_TIME");
        refused(() -> functions().expand(WF, "SELECT * FROM COX_FIT((SELECT time, event, 1.0 AS x1 FROM cox_1),"
                + " time := 'time', event := 'event'" + x), AssemblyFunctionRefusal.DECLINED, "SINGULAR");
        // x 가 사건 순서를 거의 완전히 가르면 부분우도에 극대가 없다.
        refused(() -> functions().expand(WF, "SELECT * FROM COX_FIT((SELECT time, 1 AS event, -time AS x1 FROM cox_1),"
                + " time := 'time', event := 'event'" + x), AssemblyFunctionRefusal.DECLINED, "NOT_CONVERGED");
        refused(() -> functions().expand(WF, "SELECT * FROM COX_FIT(cox_1, time := 'time', event := 'time'"
                + x), AssemblyFunctionRefusal.INVALID_CALL, "both time and event");
    }

    // ── KMEANS_FIT ──

    @Test
    void kmeansFit_findsTheReferenceCenters_andTheAssignmentIsSql() {
        List<Object[]> centers = run("SELECT cluster, size, term, center FROM KMEANS_FIT(points_1, x := ['a', 'b'],"
                + " k := 3) ORDER BY cluster, term");

        assertThat(centers).hasSize(6);
        double[][] expected = {{-0.2370000000000001, -0.2250000000000001}, {2.307, 7.0360000000000005}, {5.896, 1.0969999999999995}};
        int[] sizes = {10, 10, 10};
        for (int c = 0; c < 3; c++) {
            for (int j = 0; j < 2; j++) {
                Object[] row = centers.get(c * 2 + j);
                assertThat(row[0]).isEqualTo(c + 1);
                assertThat(row[1]).isEqualTo(sizes[c]);
                assertThat(row[2]).isEqualTo(j == 0 ? "a" : "b");
                assertThat((Double) row[3]).isCloseTo(expected[c][j], within(1e-9));
            }
        }
        // 점마다 군집은 가장 가까운 중심을 고르는 SQL 이다.
        List<Object[]> assigned = run("WITH c AS (SELECT cluster, max(CASE WHEN term = 'a' THEN center END) AS ca,"
                + " max(CASE WHEN term = 'b' THEN center END) AS cb FROM KMEANS_FIT(points_1, x := ['a', 'b'], k := 3)"
                + " GROUP BY cluster), d AS (SELECT p.a, p.b, c.cluster, (p.a - c.ca) * (p.a - c.ca)"
                + " + (p.b - c.cb) * (p.b - c.cb) AS dist FROM points_1 p CROSS JOIN c),"
                + " best AS (SELECT cluster, row_number() OVER (PARTITION BY a, b ORDER BY dist) AS rk FROM d)"
                + " SELECT cluster, count(*) FROM best WHERE rk = 1 GROUP BY cluster ORDER BY cluster");
        assertThat(assigned).extracting(r -> ((Number) r[1]).intValue()).containsExactly(10, 10, 10);
    }

    @Test
    void kmeansFit_isTheSameForTheSameInput() {
        String sql = "SELECT cluster, term, center FROM KMEANS_FIT(points_1, x := ['a', 'b'], k := 4)"
                + " ORDER BY cluster, term";
        List<Object[]> first = run(sql);
        List<Object[]> second = run(sql);
        assertThat(second).hasSameSizeAs(first);
        for (int i = 0; i < first.size(); i++) {
            assertThat(second.get(i)).containsExactly(first.get(i));
        }
    }

    @Test
    void kmeansFit_declinesWhatItCannotCluster() {
        refused(() -> functions().expand(WF, "SELECT * FROM KMEANS_FIT(points_1, x := ['a'], k := 1)"),
                AssemblyFunctionRefusal.INVALID_CALL, "between 2 and");
        refused(() -> functions().expand(WF, "SELECT * FROM KMEANS_FIT(points_1, x := ['a'], k := many)"),
                AssemblyFunctionRefusal.INVALID_CALL, "whole number");
        refused(() -> functions().expand(WF, "SELECT * FROM KMEANS_FIT((SELECT 1.0 AS a, 2.0 AS b FROM points_1),"
                + " x := ['a', 'b'], k := 3)"), AssemblyFunctionRefusal.DECLINED, "TOO_FEW_DISTINCT");
        // 유한하지만 제곱하면 넘치는 값은 거리를 잴 수 없다 — 내부 오류가 아니라 이유와 함께 거절한다.
        refused(() -> functions().expand(WF, "SELECT * FROM KMEANS_FIT((SELECT a * 1e200 AS a, b * 1e200 AS b"
                + " FROM points_1), x := ['a', 'b'], k := 3)"), AssemblyFunctionRefusal.DECLINED, "too large");
        refused(() -> functions().expand(WF, "SELECT * FROM KMEANS_FIT(points_1, x := ['a', 'zzz'], k := 3)"),
                AssemblyFunctionRefusal.INVALID_CALL, "zzz");
        refused(() -> functions().expand(WF, "SELECT * FROM KMEANS_FIT(points_1, x := ['a'], k := 3, y := 'b')"),
                AssemblyFunctionRefusal.INVALID_CALL, "no argument 'y'");
    }

    // k-means 는 요청 스레드에서 돈다 — 계산량 상한에 닿으면 시작·반복을 끝까지 돌지 않고 표본을 요구하며 거절한다.
    @Test
    void kmeansFit_declinesOnceItsComputationBudgetIsSpent() {
        double[][] points = new double[30][];
        for (int i = 0; i < points.length; i++) {
            points[i] = new double[]{i % 3 * 5.0 + i * 0.01, i % 5 * 0.1};
        }
        long onePass = 30L * 3 * 2;
        refused(() -> KMeansFit.fit(points, 3, onePass), AssemblyFunctionRefusal.DECLINED, "TOO_MUCH_WORK",
                "30 rows", "k = 3", "sample rows");
        assertThat(KMeansFit.fit(points, 3).sizes()).containsExactly(10, 10, 10);
    }

    // ── 입력 ──

    // 입력은 계산 중에 먼저 돌고 펼친 문장엔 계산 표 이름만 남는다 — 괄호 입력이 한 SELECT 가 아니면 아무것도 돌기 전에 거절한다.
    @Test
    void aParenthesizedInputThatIsNotOneReadOnlySelect_isRefusedBeforeAnyOfItRuns() {
        refused(() -> functions().expand(WF, "SELECT * FROM LINEAR_FIT((SELECT y, x1 FROM linear_1); DROP TABLE points_1;"
                + " SELECT * FROM (SELECT y, x1 FROM linear_1), y := 'y', x := ['x1'])"),
                AssemblyFunctionRefusal.INVALID_CALL, "read-only SELECT");
        refused(() -> functions().expand(WF, "SELECT * FROM KMEANS_FIT((SELECT a, b FROM points_1);"
                + " INSERT INTO points_1 SELECT * FROM points_1; SELECT * FROM (SELECT a, b FROM points_1),"
                + " x := ['a', 'b'], k := 3)"),
                AssemblyFunctionRefusal.INVALID_CALL, "read-only SELECT");
        refused(() -> functions().expand(WF, "WITH t AS (SELECT * FROM points_1) SELECT * FROM COX_FIT((SELECT time, event,"
                + " x1 FROM cox_1 FOR UPDATE), time := 'time', event := 'event', x := ['x1'])"),
                AssemblyFunctionRefusal.INVALID_CALL, "read-only SELECT");

        assertThat(substrate.loadedNames(WF)).contains("points_1").noneMatch(n -> n.endsWith("_fit_1"));
        assertThat(substrate.query(WF, "SELECT COUNT(*) FROM points_1").rows().get(0)[0]).isEqualTo((long) POINTS.length);
    }

    // ── 가림 ──

    @Test
    void aMaskedArgument_isRefusedBeforeAnyTableIsStored_inEveryFit() {
        refused(() -> functions("income").expand(WF, "SELECT * FROM LINEAR_FIT(linear_1, y := 'y', x := ['x1'])"),
                AssemblyFunctionRefusal.MASKED_COLUMN, "x1");
        refused(() -> functions("event").expand(WF,
                "SELECT * FROM COX_FIT(cox_1, time := 'time', event := 'event', x := ['x1'])"),
                AssemblyFunctionRefusal.MASKED_COLUMN, "event");
        refused(() -> functions("b").expand(WF, "SELECT * FROM KMEANS_FIT(points_1, x := ['a', 'b'], k := 3)"),
                AssemblyFunctionRefusal.MASKED_COLUMN, "b");
        assertThat(substrate.loadedNames(WF)).noneMatch(n -> n.endsWith("_fit_1"));
    }

    @Test
    void aMaskedArgument_isRefusedByItsLineage_whenTheInputIsAHoldoutSelect() {
        refused(() -> functions("income").expand(WF, "SELECT * FROM LINEAR_FIT((SELECT y, x1 FROM linear_1"
                + " WHERE x2 < 8), y := 'y', x := ['x1'])"), AssemblyFunctionRefusal.MASKED_COLUMN, "x1");
        assertThat(substrate.loadedNames(WF)).noneMatch(n -> n.endsWith("_fit_1"));
    }

    @Test
    void aMaskedColumnRenamedInAHoldoutSelect_isRefusedByWhatTheNewNameReads() {
        refused(() -> functions("income").expand(WF, "SELECT * FROM KMEANS_FIT((SELECT x1 AS v, x2 AS w FROM linear_1),"
                + " x := ['v', 'w'], k := 3)"), AssemblyFunctionRefusal.MASKED_COLUMN, "v is a column");
        refused(() -> functions("income").expand(WF, "SELECT * FROM LINEAR_FIT((SELECT y, CASE WHEN x1 > 0 THEN 1"
                + " ELSE 0 END AS high FROM linear_1), y := 'y', x := ['high'])"), AssemblyFunctionRefusal.MASKED_COLUMN,
                "high");
        refused(() -> functions("income").expand(WF, "SELECT * FROM LINEAR_FIT((SELECT y, x2 AS v FROM linear_1"
                + " UNION ALL SELECT y, x1 FROM linear_1), y := 'y', x := ['v'])"), AssemblyFunctionRefusal.MASKED_COLUMN,
                "y, v are columns");
        assertThat(substrate.loadedNames(WF)).noneMatch(n -> n.endsWith("_fit_1"));

        String expanded = functions("income").expand(WF, "SELECT * FROM LINEAR_FIT((SELECT y, x2 * 2 AS w"
                + " FROM linear_1), y := 'y', x := ['w'])");
        assertThat(expanded).isEqualTo("SELECT * FROM \"linear_fit_1\"");
    }

    // 열 목록과 같은 SELECT 에서 다시 부른 별칭도 새 이름이다 — 그 이름이 마침 다른 적재 열(x2)과 같아도 값이 온 열로 판정한다.
    @Test
    void aMaskedColumnRenamedByAColumnListOrAReusedAlias_isRefusedByWhatTheNewNameReads() {
        for (String input : List.of(
                "WITH t(v, w) AS (SELECT x1, x2 FROM linear_1) SELECT v, w FROM t",
                "SELECT v, w FROM (SELECT x1, x2 FROM linear_1) AS t(v, w)",
                "SELECT x1 AS a, a AS v, x2 AS w FROM linear_1",
                "WITH t(p, w) AS (SELECT x1, x2 FROM linear_1) SELECT p AS a, a AS v, w FROM t")) {
            refused(() -> functions("income").expand(WF, "SELECT * FROM KMEANS_FIT((" + input + "),"
                    + " x := ['v', 'w'], k := 3)"), AssemblyFunctionRefusal.MASKED_COLUMN, "KMEANS_FIT: v is a column");
        }
        for (String input : List.of(
                "WITH t(x2, w) AS (SELECT x1, y FROM linear_1) SELECT x2 AS v, w FROM t",
                "SELECT x1 AS x2, x2 AS v, y AS w FROM (SELECT x1, y FROM linear_1)",
                "SELECT x1 AS x2, TRY_CAST(x2 AS DOUBLE) AS v, y AS w FROM (SELECT x1, y FROM linear_1)",
                "SELECT t.x2 AS v, t.y AS w FROM linear_1 AS t(y, x2, z)",
                "WITH t(w, v, z) AS (SELECT * FROM linear_1) SELECT v, w FROM t",
                "WITH t(w, v, z) AS (SELECT * FROM linear_1 UNION ALL SELECT * FROM linear_1) SELECT v, w FROM t",
                "SELECT x2 AS v, y AS w FROM (SELECT * REPLACE (x1 AS x2) FROM linear_1)")) {
            refused(() -> functions("income").expand(WF, "SELECT * FROM KMEANS_FIT((" + input + "),"
                    + " x := ['v', 'w'], k := 3)"), AssemblyFunctionRefusal.MASKED_COLUMN, "v");
        }
        assertThat(substrate.loadedNames(WF)).noneMatch(n -> n.endsWith("_fit_1"));

        assertThat(functions("income").expand(WF, "SELECT * FROM LINEAR_FIT((WITH t(target, v, hidden) AS"
                + " (SELECT y, x2, x1 FROM linear_1) SELECT target, v FROM t), y := 'target', x := ['v'])"))
                .isEqualTo("SELECT * FROM \"linear_fit_1\"");
        assertThat(functions("income").expand(WF, "SELECT * FROM LINEAR_FIT((SELECT * REPLACE (x2 * 2 AS x2)"
                + " FROM linear_1), y := 'y', x := ['x2'])")).isEqualTo("SELECT * FROM \"linear_fit_2\"");
    }

    // 계보는 함수를 지나 첫 인자로 되짚고 집계·연산은 비운다 — 가린 열을 집계·COALESCE·연산으로 실은 적재 열도, 조립 결과를 가리는
    // 판정처럼 추출이 가린 열을 짚었으면 거절한다. 맨 열로 되짚힌 평문 열은 같은 적재에서도 계산된다.
    @Test
    void aLoadColumnComputedFromAMaskedColumn_isRefusedLikeTheResultMaskingJudgesIt() {
        List<ColumnHeader> columns = List.of(new ColumnHeader("a", ColumnType.DOUBLE),
                new ColumnHeader("b", ColumnType.DOUBLE));
        String kmeans = "SELECT * FROM KMEANS_FIT(points_1, x := ['a', 'b'], k := 3)";
        for (String b : List.of("AVG(salary)", "COALESCE(bonus, salary)", "salary * 1.0")) {
            lineage.record(WF, "points_1", Map.of("a", new LoadLineageRegistry.ColumnOrigin("Emp", "dept"),
                    "b", new LoadLineageRegistry.ColumnOrigin("Emp", "bonus")));
            lineage.recordMasking(WF, "points_1", "SELECT dept AS a, " + b + " AS b FROM emp GROUP BY dept",
                    Map.of("a", "dept"), columns);

            refused(() -> functions("salary").expand(WF, kmeans), AssemblyFunctionRefusal.MASKED_COLUMN,
                    "KMEANS_FIT: b is a column");
            refused(() -> functions("salary").expand(WF, "SELECT * FROM LINEAR_FIT((SELECT a, b AS v FROM points_1),"
                    + " y := 'a', x := ['v'])"), AssemblyFunctionRefusal.MASKED_COLUMN, "v is a column");
        }
        assertThat(substrate.loadedNames(WF)).noneMatch(n -> n.endsWith("_fit_1"));

        assertThat(functions("salary").expand(WF, "SELECT * FROM KMEANS_FIT(points_1, x := ['a'], k := 3)"))
                .isEqualTo("SELECT * FROM \"kmeans_fit_1\"");
        lineage.recordMasking(WF, "points_1", "SELECT dept AS a, bonus * 1.0 AS b FROM emp", Map.of("a", "dept"),
                columns);
        assertThat(functions("salary").expand(WF, kmeans)).isEqualTo("SELECT * FROM \"kmeans_fit_2\"");
    }

    // 인자 판정은 WHERE 가 짚은 가린 열을 보지 않는다 — 그 열의 형변환 오류는 보관한 원본 값을 싣는다.
    @Test
    void anInputThatFailsOnAMaskedValue_saysOnlyTheKindOfError() {
        String original = "900101-1234567";
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            rows.add(new Object[]{i * 1.0, i * 2.0, original});
        }
        for (String stored : List.of("ssn", "v")) {
            String load = "people_" + stored + "_1";
            List<ColumnHeader> columns = List.of(new ColumnHeader("y", ColumnType.DOUBLE),
                    new ColumnHeader("amt", ColumnType.DOUBLE), new ColumnHeader(stored, ColumnType.VARCHAR));
            substrate.materialize(WF, load, new SqlResult(columns, rows));
            // 이름을 바꿔 실은 열은 추출 문장으로만 드러난다.
            if (!stored.equals("ssn")) {
                lineage.recordMasking(WF, load, "SELECT y, amt, ssn AS v FROM people",
                        Map.of("y", "y", "amt", "amt", "v", "ssn"), columns);
            }
            String fit = "SELECT * FROM LINEAR_FIT((SELECT y, amt FROM " + load + " WHERE CAST(" + stored
                    + " AS BIGINT) > 0), y := 'y', x := ['amt'])";

            // 가린 열이 없으면 agent 는 엔진의 원문으로 문장을 고친다.
            assertThatThrownBy(() -> functions().expand(WF, fit)).hasMessageContaining(original);
            assertThatThrownBy(() -> functions("ssn").expand(WF, fit))
                    .isInstanceOf(AssemblyFunctionRefusal.class)
                    .hasNoCause()
                    .hasMessageContaining("Conversion Error")
                    .hasMessageNotContaining(original);
        }
        assertThat(substrate.loadedNames(WF)).noneMatch(n -> n.endsWith("_fit_1"));
    }

    // 이름은 풀렸지만 값에서 깨지거나 시간 상한을 넘는 입력은 행을 모을 때에야 실패한다 — 이름이 틀린 입력과 같이 agent 가 고칠 거절이다.
    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void anInputThatFailsWhileItsRowsAreRead_isRefusedLikeOneThatDoesNotRun() {
        refused(() -> run("SELECT * FROM LINEAR_FIT((SELECT y, CAST('n/a' || x1 AS DOUBLE) AS v FROM linear_1),"
                        + " y := 'y', x := ['v'])"),
                AssemblyFunctionRefusal.INVALID_CALL, "LINEAR_FIT: its input does not run", "Conversion Error");
        assertThat(substrate.loadedNames(WF)).noneMatch(n -> n.endsWith("_fit_1"));

        FederationSubstrate limited = new FederationSubstrate(new LoadLineageRegistry(),
                FederationSubstrate.Settings.builder().queryTimeoutSeconds(1).duckDbThreads(1).build());
        try {
            limited.materialize(WF, "linear_1", table(LINEAR, "y", "x1", "x2"));
            // 10^12 행 CROSS JOIN — 상한이 없으면 이 테스트 timeout 안에 끝나지 않는다.
            refused(() -> new AssemblyFunctions(limited, () -> null).expand(WF, "SELECT * FROM LINEAR_FIT((SELECT y, x1"
                            + " FROM linear_1 WHERE x1 < (SELECT count(*) FROM range(1000000) a, range(1000000) b"
                            + " WHERE (a.range + b.range) % 7 = 3)), y := 'y', x := ['x1'])"),
                    AssemblyFunctionRefusal.INVALID_CALL, "LINEAR_FIT: its input does not run", "실행 시간 상한(1초)");
            assertThat(limited.loadedNames(WF)).containsExactly("linear_1");
        } finally {
            limited.shutdown();
        }
    }

    // ── 엔진이 이미 하는 것: 함수를 더하지 않는다 ──

    @Test
    void kaplanMeierNeedsNoFunction() {
        List<Object[]> km = substrate.query(WF, "WITH t AS (SELECT time, sum(event) AS d, count(*) AS c FROM tiny_1 GROUP BY time),"
                + " r AS (SELECT time, d, sum(c) OVER (ORDER BY time DESC) AS at_risk FROM t)"
                + " SELECT time, at_risk, d, CASE WHEN min(at_risk - d) OVER (ORDER BY time) = 0 THEN 0"
                + " ELSE exp(sum(ln(nullif(1 - d * 1.0 / at_risk, 0))) OVER (ORDER BY time)) END AS survival"
                + " FROM r ORDER BY time").rows();

        assertThat(km).hasSize(3);
        double[] survival = {0.75, 0.5, 0.0};
        for (int i = 0; i < 3; i++) {
            assertThat(((Number) km.get(i)[3]).doubleValue()).isCloseTo(survival[i], within(1e-12));
        }
    }
}
