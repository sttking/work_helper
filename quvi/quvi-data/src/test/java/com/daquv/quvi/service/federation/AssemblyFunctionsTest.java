package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * Purpose: invariant — 조립 SQL 의 {@code LOGISTIC_FIT} 은 SQL 이 표현하지 못하는 적합 하나만 한다: 입력(보관 표 또는 그 위의
 *          SELECT)의 최대우도 계수와 표준오차를 항마다 한 행으로 새 보관 표에 싣고 호출 자리를 그 표 이름으로 바꾼다. 분할·확률·
 *          순위·p값은 그 표를 읽는 SQL 이 쓴다. 인자 열이 일반 사용자에게 가려진 열이거나 입력이 적합의 전제를 못 채우면(결측·
 *          0/1 아닌 결과·완전 분리) 표 없이 이유와 함께 거절한다.
 *
 *          기준 계수는 numpy 로 같은 Newton 을 따로 돌려 구했다. 실제 federation substrate(DuckDB) 위에서 돈다.
 * Rule: AF-I1
 */
class AssemblyFunctionsTest {

    private static final String WF = "wf-assembly";
    private static final String CUSTOMERS = "customers_1";

    /** x1, x2, churned — 앞 45 행은 2026-01~03, 뒤 15 행은 2026-04. */
    private static final double[][] DATA = {
            {0.03, 0.2, 1},
            {1.36, 8.4, 1},
            {1.22, 4.7, 1},
            {-0.51, 1.3, 0},
            {-0.3, 7.4, 1},
            {-0.53, 2.0, 0},
            {0.57, 0.6, 1},
            {-0.06, 6.0, 1},
            {0.75, 9.0, 1},
            {-1.85, 0.3, 0},
            {1.57, 8.1, 0},
            {-0.1, 1.9, 1},
            {0.68, 0.9, 1},
            {-0.14, 0.2, 0},
            {-0.38, 2.9, 0},
            {0.46, 7.3, 0},
            {0.82, 4.9, 0},
            {-0.2, 8.5, 1},
            {-0.15, 2.2, 0},
            {0.69, 3.2, 0},
            {-0.87, 2.6, 1},
            {-1.51, 9.8, 0},
            {0.39, 9.4, 1},
            {-0.67, 3.4, 0},
            {-1.92, 4.4, 0},
            {-0.81, 3.1, 0},
            {-0.47, 7.5, 0},
            {-1.19, 0.4, 0},
            {-1.49, 0.7, 0},
            {0.04, 4.0, 1},
            {0.9, 2.5, 1},
            {-0.23, 8.5, 1},
            {-0.74, 7.4, 0},
            {0.38, 5.5, 1},
            {0.72, 6.6, 1},
            {-0.3, 6.9, 0},
            {0.54, 7.8, 1},
            {1.04, 9.3, 1},
            {-0.21, 1.5, 0},
            {-0.81, 6.3, 0},
            {0.35, 1.4, 1},
            {0.25, 4.4, 0},
            {1.1, 7.9, 1},
            {-1.28, 8.9, 0},
            {-0.66, 7.6, 0},
            {-0.84, 0.4, 0},
            {-1.73, 3.6, 0},
            {0.13, 1.6, 0},
            {0.53, 10.0, 1},
            {-0.74, 1.4, 0},
            {1.39, 2.4, 1},
            {0.82, 3.6, 1},
            {0.63, 0.6, 1},
            {0.4, 8.7, 0},
            {0.96, 6.4, 0},
            {-1.33, 1.6, 0},
            {0.61, 5.0, 0},
            {0.6, 0.8, 0},
            {-1.77, 6.1, 0},
            {0.35, 2.3, 0}
    };

    private final LoadLineageRegistry lineage = new LoadLineageRegistry();
    private final FederationSubstrate substrate = new FederationSubstrate(lineage);

    @BeforeEach
    void loadCustomers() {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < DATA.length; i++) {
            rows.add(new Object[]{String.format("C%02d", i), "2026-0" + (i < 45 ? i / 15 + 1 : 4), DATA[i][0], DATA[i][1],
                    (int) DATA[i][2]});
        }
        substrate.materialize(WF, CUSTOMERS, new SqlResult(List.of(
                new ColumnHeader("id", ColumnType.VARCHAR),
                new ColumnHeader("ym", ColumnType.VARCHAR),
                new ColumnHeader("x1", ColumnType.DOUBLE),
                new ColumnHeader("x2", ColumnType.DOUBLE),
                new ColumnHeader("churned", ColumnType.INTEGER)), rows));
        lineage.record(WF, CUSTOMERS, Map.of("x1", new LoadLineageRegistry.ColumnOrigin("Customer", "income")));
    }

    @AfterEach
    void tearDown() {
        substrate.shutdown();
    }

    private AssemblyFunctions functions(String... maskedColumns) {
        Map<String, MaskFormat> sensitive = new LinkedHashMap<>();
        for (String c : maskedColumns) {
            sensitive.put(c, MaskFormat.FULL);
        }
        SensitiveMasker.Catalog catalog = new SensitiveMasker.Catalog(sensitive, Set.copyOf(sensitive.keySet()));
        return new AssemblyFunctions(substrate, () -> catalog);
    }

    private static final String FIT = "SELECT term, estimate, std_error FROM LOGISTIC_FIT(customers_1, y := 'churned',"
            + " x := ['x1', 'x2'])";

    @Test
    void theFitIsStoredAsOneRowPerTerm_andTheCallBecomesThatTable() {
        String expanded = functions().expand(WF, FIT);

        assertThat(expanded).isEqualTo("SELECT term, estimate, std_error FROM \"logistic_fit_1\"");
        List<Object[]> rows = substrate.query(WF, expanded).rows();
        assertThat(rows).extracting(r -> r[0]).containsExactly("(intercept)", "x1", "x2");
        double[] estimate = {-0.7384143546959673, 1.5225423161042728, 0.07035402604273722};
        double[] stdError = {0.5562154052845961, 0.45543358517903276, 0.1007782878250535};
        for (int j = 0; j < 3; j++) {
            assertThat((Double) rows.get(j)[1]).isCloseTo(estimate[j], within(1e-6));
            assertThat((Double) rows.get(j)[2]).isCloseTo(stdError[j], within(1e-6));
        }
    }

    // 평균을 뺀 큰 금액은 계수가 1e-9 대라, 원래 단위로 수렴을 재면 첫 걸음의 값이 결과로 나간다.
    @Test
    void theUnitOfX_onlyRescalesItsCoefficientAndError() {
        double[] estimate = {1.5225423161042728, 0.07035402604273722};
        double[] stdError = {0.45543358517903276, 0.1007782878250535};
        for (double unit : new double[]{1e9, 1, 1e-6}) {
            List<Object[]> rows = substrate.query(WF, functions().expand(WF, FIT.replace("customers_1",
                    "(SELECT churned, (x1 - avg(x1) OVER ()) * " + unit + " AS x1, (x2 - avg(x2) OVER ()) * " + unit
                            + " AS x2 FROM customers_1)"))).rows();
            for (int j = 0; j < 2; j++) {
                assertThat((Double) rows.get(j + 1)[1] * unit).as("unit %s", unit).isCloseTo(estimate[j], within(1e-6));
                assertThat((Double) rows.get(j + 1)[2] * unit).as("unit %s", unit).isCloseTo(stdError[j], within(1e-6));
            }
        }
    }

    @Test
    void holdoutProbabilityAndPValueAreSqlAroundTheFit() {
        String sql = "WITH f AS (SELECT * FROM LOGISTIC_FIT((SELECT * FROM customers_1 WHERE ym < '2026-04'),"
                + " y := 'churned', x := ['x1', 'x2'])),"
                + " b AS (SELECT max(CASE WHEN term = '(intercept)' THEN estimate END) AS b0,"
                + "  max(CASE WHEN term = 'x1' THEN estimate END) AS b1,"
                + "  max(CASE WHEN term = 'x2' THEN estimate END) AS b2 FROM f)"
                + " SELECT c.id, 1 / (1 + exp(-(b.b0 + b.b1 * c.x1 + b.b2 * c.x2))) AS probability"
                + " FROM customers_1 c CROSS JOIN b WHERE c.ym = '2026-04' ORDER BY c.id";

        List<Object[]> scored = substrate.query(WF, functions().expand(WF, sql)).rows();

        double[] expected = {0.155664462065, 0.04742134611, 0.493667944077, 0.743419308204, 0.186252726613,
                0.890855426833, 0.771670168068, 0.679354669977, 0.686245512772, 0.830875097544, 0.080153390813,
                0.719436005167, 0.670702664151, 0.050257812143, 0.592471396522};
        assertThat(scored).hasSize(15);
        for (int i = 0; i < 15; i++) {
            assertThat((Double) scored.get(i)[1]).isCloseTo(expected[i], within(1e-6));
        }

        List<Object[]> p = substrate.query(WF, functions().expand(WF,
                "SELECT term, 2 * (1 - normal_cdf(abs(estimate / std_error))) AS p FROM LOGISTIC_FIT(customers_1,"
                        + " y := 'churned', x := ['x1', 'x2']) WHERE term <> '(intercept)' ORDER BY term")).rows();
        assertThat((Double) p.get(0)[1]).isLessThan(0.01);
        assertThat((Double) p.get(1)[1]).isGreaterThan(0.4);
    }

    @Test
    void anArgumentMaskedFromUsers_byLineageOrName_isRefusedBeforeAnyTableIsStored() {
        assertThatThrownBy(() -> functions("income").expand(WF, FIT))
                .isInstanceOf(AssemblyFunctionRefusal.class)
                .satisfies(e -> assertThat(((AssemblyFunctionRefusal) e).code())
                        .isEqualTo(AssemblyFunctionRefusal.MASKED_COLUMN))
                .hasMessageContaining("x1");
        assertThatThrownBy(() -> functions("x2").expand(WF,
                FIT.replace("customers_1", "(SELECT * FROM customers_1)")))
                .satisfies(e -> assertThat(((AssemblyFunctionRefusal) e).code())
                        .isEqualTo(AssemblyFunctionRefusal.MASKED_COLUMN));
        assertThat(substrate.loadedNames(WF)).containsExactly(CUSTOMERS);
    }

    // 2026-11-12 테스트 서버·고객사망: WITH 이름을 넘겨 거절된 agent 가 "load=true" 를 보관 표 위 SELECT 에 붙여 소스 DB 로
    // 보냈다(ORA-00942 / JDBC-8033). 거절이 괄호 입력과 "load=true 없이" 를 먼저 말해야 한다.
    @Test
    void aWithNamePassedBare_isToldToPassItAsAParenthesizedSelect() {
        assertThatThrownBy(() -> functions().expand(WF, "WITH filtered AS (SELECT * FROM customers_1) "
                + FIT.replace("customers_1", "filtered")))
                .isInstanceOf(AssemblyFunctionRefusal.class)
                .satisfies(e -> assertThat(((AssemblyFunctionRefusal) e).code())
                        .isEqualTo(AssemblyFunctionRefusal.NOT_STORED))
                .hasMessageContaining("LOGISTIC_FIT((SELECT * FROM filtered)")
                .hasMessageContaining("never with load=true");
    }

    // 짚어 주는 정의가 실제로 괄호 입력으로 읽히는 것일 때만 그 정의를 이름으로 안내한다 — 적합 호출을 품은 정의는 아직 계산되지 않았다.
    @Test
    void aNameNoUsableWithDefines_isNotPointedAtAsAWithName() {
        assertThatThrownBy(() -> functions().expand(WF, FIT.replace("customers_1", "accounts")))
                .hasMessageNotContaining("WITH defines")
                .hasMessageContaining("(SELECT … FROM <loadedTable>)");
        assertThatThrownBy(() -> functions().expand(WF, "WITH fitted AS (SELECT * FROM LINEAR_FIT(customers_1, "
                + "y := 'x1', x := ['x2'])) " + FIT.replace("customers_1", "fitted")))
                .hasMessageNotContaining("WITH defines");
    }

    // 소스 표를 읽는 WITH 정의는 괄호로 옮겨도 substrate 에 그 표가 없다 — "load=true 없이" 가 아니라 그 표를 먼저 보관하라고 한다.
    @Test
    void aWithNameOverASourceTable_isToldToStoreThatTableFirst() {
        assertThatThrownBy(() -> functions().expand(WF, "WITH filtered AS (SELECT * FROM sales WHERE ym < '2026-04') "
                + FIT.replace("customers_1", "filtered")))
                .hasMessageNotContaining("never with load=true")
                .hasMessageContaining("over 'sales'")
                .hasMessageContaining("with load=true (not this statement)");
        assertThatThrownBy(() -> functions().expand(WF, "WITH base AS (SELECT * FROM sales), filtered AS "
                + "(SELECT b.* FROM base b JOIN customers_1 c ON b.id = c.id) " + FIT.replace("customers_1", "filtered")))
                .hasMessageNotContaining("never with load=true")
                .hasMessageContaining("over 'sales'");
    }

    @Test
    void aTableNotStoredInThisQuestion_isRefusedWithTheStoredNames() {
        assertThatThrownBy(() -> functions().expand(WF, FIT.replace("customers_1", "accounts")))
                .isInstanceOf(AssemblyFunctionRefusal.class)
                .satisfies(e -> assertThat(((AssemblyFunctionRefusal) e).code())
                        .isEqualTo(AssemblyFunctionRefusal.NOT_STORED))
                .hasMessageContaining("load=true").hasMessageContaining(CUSTOMERS);
    }

    // incident 2026-11-09: 입력이 바깥 WITH 이름을 읽어 DuckDB 원문 'Table with name prep does not exist' 로 실패했다.
    @Test
    void anInputReadingTheOuterWithNames_isFitOnThoseDefinitions() {
        String sql = "WITH base AS (SELECT * FROM customers_1),"
                + " prep AS (SELECT churned, x1, x2 FROM base)"
                + " SELECT term, estimate FROM LOGISTIC_FIT((SELECT * FROM prep), y := 'churned', x := ['x1', 'x2'])";

        List<Object[]> rows = substrate.query(WF, functions().expand(WF, sql)).rows();

        assertThat(rows).extracting(r -> r[0]).containsExactly("(intercept)", "x1", "x2");
        double[] estimate = {-0.7384143546959673, 1.5225423161042728, 0.07035402604273722};
        for (int j = 0; j < 3; j++) {
            assertThat((Double) rows.get(j)[1]).isCloseTo(estimate[j], within(1e-6));
        }
        String ownWith = sql.replace("(SELECT * FROM prep)", "(WITH h AS (SELECT * FROM prep) SELECT * FROM h)");
        assertThat(substrate.query(WF, functions().expand(WF, ownWith)).rows()).hasSize(3);
    }

    // incident 2026-11-13: 미래 날짜를 만드는 다른 정의의 `INTERVAL (n) DAY` 를 읽지 못해 바깥 WITH 가 입력에 실리지 않았고, agent 는
    // 'Table with name train does not exist' 만 받아 같은 문장을 되풀이했다.
    @Test
    void anInputReadingTheOuterWith_isFitEvenWhenAnotherDefinitionBuildsDatesWithAParenthesizedInterval() {
        String sql = "WITH train AS (" + HOLDOUT + "),\n"
                + " coef AS (" + String.format(LOGIT, "(SELECT * FROM train)") + "),\n"
                + " fut AS (SELECT DATE '2026-11-13' + INTERVAL (n) DAY AS d FROM range(0, 3) r(n))\n"
                + "SELECT term, estimate FROM coef CROSS JOIN (SELECT COUNT(*) AS days FROM fut) f";

        assertThat(substrate.query(WF, functions().expand(WF, sql)).rows()).hasSize(3);
    }

    @Test
    void anInputThatFailsBecauseTheStatementCouldNotBeRead_saysTheWithWasNotPassedAndWhereReadingStops() {
        String sql = "WITH train AS (" + HOLDOUT + "),\n"
                + " coef AS (" + String.format(LOGIT, "(SELECT * FROM train)") + "),\n"
                + " s AS (SELECT * FROM customers_1 USING SAMPLE 10)\n"
                + "SELECT term, estimate FROM coef";

        assertThatThrownBy(() -> functions().expand(WF, sql))
                .isInstanceOf(AssemblyFunctionRefusal.class)
                .hasMessageContaining("Table with name train does not exist")
                .hasMessageContaining("WITH defines were not passed into the input")
                .hasMessageContaining("USING SAMPLE 10")
                .hasMessageContaining("load=true");
        // 읽히는 문장에서 입력이 도는 데 실패한 것은 WITH 탓으로 돌리지 않는다.
        assertThatThrownBy(() -> functions().expand(WF, "WITH train AS (" + HOLDOUT + ") "
                + String.format(LOGIT, "(SELECT * FROM nowhere)")))
                .hasMessageContaining("Table with name nowhere does not exist")
                .hasMessageNotContaining("not passed");
    }

    // 테스트 서버 2026-11-13: 펼친 문장을 조립 판정이 읽지 못해 "보관 이름만 읽으라" 가 돌아갔는데, 그 문장은 이미 보관 이름만 읽었다.
    @Test
    void aStatementTheAssemblyJudgmentCouldNotRead_isToldSoAndWhereReadingStops() {
        assertThat(AssemblyFunctions.notAssembledReason("SELECT term FROM \"linear_fit_1\",\n"
                + " (SELECT * FROM customers_1 USING SAMPLE 10) s"))
                .contains("could not be read").contains("USING SAMPLE 10")
                .doesNotContain("join only loadedTable names");
        assertThat(AssemblyFunctions.notAssembledReason("SELECT term FROM \"linear_fit_1\" CROSS JOIN sales"))
                .contains("join only loadedTable names");
    }

    @Test
    void anOuterWithNameThatIsOnlyAColumnNameInTheInput_doesNotChangeTheFit() {
        String sql = "WITH x1 AS (SELECT 1 AS one)"
                + " SELECT term FROM LOGISTIC_FIT((SELECT churned, x1, x2 FROM customers_1), y := 'churned',"
                + " x := ['x1', 'x2'])";

        assertThat(substrate.query(WF, functions().expand(WF, sql)).rows()).hasSize(3);
    }

    // incident 2026-11-09: 이어지는 질문이 앞 질문의 loadedTable 을 짚어 내부 오류 문구('적재된 테이블이 없습니다')가 agent 에게 갔다.
    @Test
    void aFitInAQuestionThatStoredNothing_isRefusedSayingEarlierResultsAreGone() {
        assertThatThrownBy(() -> functions().expand("wf-next-question",
                FIT.replace("customers_1", "(SELECT * FROM customers_1)")))
                .isInstanceOf(AssemblyFunctionRefusal.class)
                .satisfies(e -> assertThat(((AssemblyFunctionRefusal) e).code())
                        .isEqualTo(AssemblyFunctionRefusal.NOT_STORED))
                .hasMessageContaining("earlier question").hasMessageContaining("load=true");
    }

    @Test
    void anInputTheFitCannotTake_isRefusedWithWhatToFixInSql_andNoTableIsStored() {
        assertThatThrownBy(() -> functions().expand(WF, FIT.replace("y := 'churned'", "y := 'x2'")
                .replace("'x1', 'x2'", "'x1'")))
                .satisfies(e -> assertThat(((AssemblyFunctionRefusal) e).code())
                        .isEqualTo(AssemblyFunctionRefusal.DECLINED))
                .hasMessageContaining("NOT_BINARY");
        assertThatThrownBy(() -> functions().expand(WF, FIT.replace("customers_1",
                "(SELECT churned, CASE WHEN id = 'C03' THEN NULL ELSE x1 END AS x1, x2 FROM customers_1)")))
                .hasMessageContaining("MISSING").hasMessageContaining("1 rows");
        assertThatThrownBy(() -> functions().expand(WF, FIT.replace("customers_1",
                "(SELECT CASE WHEN x1 > 0 THEN 1 ELSE 0 END AS churned, x1, x2 FROM customers_1)")))
                .hasMessageContaining("SEPARATION");
        // 열이 서로 종속이면 표준오차가 1e4 로 부풀어 정상 표처럼 나가지 않고 SINGULAR 로 거절한다.
        assertThatThrownBy(() -> functions().expand(WF, FIT.replace("customers_1",
                "(SELECT churned, x1, x1 * 2 AS x2 FROM customers_1)")))
                .hasMessageContaining("SINGULAR");
        assertThatThrownBy(() -> functions().expand(WF, FIT.replace("customers_1",
                "(SELECT churned, x1, 1.0 AS x2 FROM customers_1)")))
                .hasMessageContaining("SINGULAR");
        assertThatThrownBy(() -> functions().expand(WF, FIT.replace("'x1', 'x2'", "'x1', 'id'")))
                .hasMessageContaining("NOT_NUMERIC").hasMessageContaining("CASE WHEN");
        assertThatThrownBy(() -> functions().expand(WF, FIT.replace("y := 'churned'", "y := 'id'")))
                .hasMessageContaining("NOT_NUMERIC").hasMessageContaining("CASE WHEN");
        assertThat(substrate.loadedNames(WF)).containsExactly(CUSTOMERS);
    }

    // 남은 계산 표는 어떤 결과에도 짚이지 않은 채 보관명으로 남아, 다음 거절의 "stored now" 와 재시도의 이름 순번에 섞인다.
    @Test
    void aStatementThatDoesNotRun_leavesNoComputedTable() {
        String laterCallRefused = FIT + " UNION ALL SELECT term, estimate, std_error FROM LOGISTIC_FIT(accounts,"
                + " y := 'churned', x := ['x1'])";
        assertThatThrownBy(() -> functions().expand(WF, laterCallRefused))
                .satisfies(e -> assertThat(((AssemblyFunctionRefusal) e).code())
                        .isEqualTo(AssemblyFunctionRefusal.NOT_STORED));
        assertThat(substrate.loadedNames(WF)).containsExactly(CUSTOMERS);

        AssemblyFunctions refusedByCaller = functions();
        assertThat(refusedByCaller.expand(WF, FIT)).contains("\"logistic_fit_1\"");
        refusedByCaller.discard(WF);
        assertThat(substrate.loadedNames(WF)).containsExactly(CUSTOMERS);
        assertThat(functions().expand(WF, FIT)).contains("\"logistic_fit_1\"");
    }

    @Test
    void anUnknownMissingOrAbsentArgumentIsRefusedNamingWhatItTakes() {
        assertThatThrownBy(() -> functions().expand(WF, FIT.replace("y := 'churned'", "outcome := 'churned'")))
                .hasMessageContaining("no argument 'outcome'").hasMessageContaining("y, x");
        assertThatThrownBy(() -> functions().expand(WF, "SELECT * FROM LOGISTIC_FIT(customers_1, y := 'churned')"))
                .hasMessageContaining("missing x");
        assertThatThrownBy(() -> functions().expand(WF, FIT.replace("'x2'", "'tenure'")))
                .hasMessageContaining("no column 'tenure'").hasMessageContaining("x2");
    }

    // 어느 WITH 가 호출 자리에서 보이는지는 파서의 이름 범위 규칙을 따른다 — 글자 훑기가 놓치던 모양(incident 2026-11-10)까지.
    private static final String LOGIT = "SELECT term, estimate FROM LOGISTIC_FIT(%s, y := 'churned', x := ['x1', 'x2'])";
    private static final String HOLDOUT = "SELECT * FROM customers_1 WHERE ym < '2026-04'";

    private Map<String, Double> fitOf(String sql) {
        Map<String, Double> out = new TreeMap<>();
        for (Object[] row : substrate.query(WF, functions().expand(WF, sql)).rows()) {
            out.put((String) row[0], ((Number) row[1]).doubleValue());
        }
        return out;
    }

    private void assertSameFit(String sql, Map<String, Double> expected) {
        Map<String, Double> actual = fitOf(sql);
        for (Map.Entry<String, Double> e : expected.entrySet()) {
            assertThat(actual.get(e.getKey())).as(sql + " / " + e.getKey()).isCloseTo(e.getValue(), within(1e-9));
        }
    }

    @Test
    void aWithIsReadWhereverItIsVisibleToTheCall() {
        Map<String, Double> holdout = fitOf(String.format(LOGIT, "(" + HOLDOUT + ")"));
        String tr = "WITH tr AS (" + HOLDOUT + ") ";
        String fit = String.format(LOGIT, "(SELECT * FROM tr)");

        for (String sql : List.of(
                tr + fit,
                "-- forecast\n" + tr + fit,
                "/* forecast */ " + tr + fit,
                "(" + tr + fit + ") ORDER BY term",
                "WITH -- defs\n a AS (SELECT * FROM customers_1), /* it's ( */ tr AS (SELECT * FROM a WHERE ym < '2026-04') " + fit,
                "SELECT * FROM (" + tr + fit + ") s",
                "WITH m AS (" + tr + fit + ") SELECT * FROM m",
                "SELECT 'x' AS term, 0.0 AS estimate UNION ALL (" + tr + fit + ")",
                tr + ", m AS (" + fit + ") SELECT * FROM m")) {
            assertSameFit(sql, holdout);
        }
    }

    @Test
    void aWithIsReadByACallInsideExists() {
        String sql = "SELECT 'e' AS term, 1.0 AS estimate WHERE EXISTS (WITH tr AS (" + HOLDOUT + ") "
                + String.format(LOGIT, "(SELECT * FROM tr)") + ")";

        // EXISTS 는 행이 있는지만 묻는다 — 입력이 읽혔고 적합이 돌았다는 것만 본다.
        assertThat(substrate.query(WF, functions().expand(WF, sql)).rows()).hasSize(1);
    }

    @Test
    void aWithTheParserScopesAway_isNotVisibleToACallOutsideIt() {
        String fit = String.format(LOGIT, "(SELECT * FROM p)");

        // 앞 괄호 안에서만 보이는 WITH — DuckDB 도 이 이름을 못 찾는다.
        assertThatThrownBy(() -> functions().expand(WF,
                "(WITH p AS (SELECT * FROM customers_1) SELECT 'x' AS term, 0.0 AS estimate) UNION ALL " + fit))
                .isInstanceOf(AssemblyFunctionRefusal.class).hasMessageContaining("Table with name p does not exist");
        // 뒤에 정의된 WITH 는 앞 정의에서 보이지 않는다.
        assertThatThrownBy(() -> functions().expand(WF,
                "WITH m AS (" + fit + "), p AS (SELECT * FROM customers_1) SELECT * FROM m"))
                .isInstanceOf(AssemblyFunctionRefusal.class).hasMessageContaining("Table with name p does not exist");
    }

    @Test
    void aSameNamedWithInside_isReadTheWayDuckDbReadsTheStatement() {
        Map<String, Double> all = fitOf(String.format(LOGIT, "(SELECT * FROM customers_1)"));
        // 안쪽 a 를 직접 읽으면 안쪽 정의가 이긴다.
        assertSameFit("WITH a AS (" + HOLDOUT + ") SELECT * FROM (WITH a AS (SELECT * FROM customers_1) "
                + String.format(LOGIT, "(SELECT * FROM a)") + ") s", all);

        // 바깥 정의 b 안의 a 까지 안쪽 a 로 풀리는 것은 DuckDB 고유 동작이다(표준 SQL 의 렉시컬 범위와 다르다). 입력은 DuckDB 가
        // 같은 문장에서 주는 행을 그대로 읽어야 하므로, 일반 조회로 DuckDB 가 보는 행 수를 먼저 재고 그 데이터의 적합과 견준다.
        String outer = "WITH a AS (" + HOLDOUT + "), b AS (SELECT * FROM a) SELECT * FROM (WITH a AS (SELECT * FROM customers_1) ";
        long seen = ((Number) substrate.query(WF, outer + "SELECT count(*) FROM b) s").rows().get(0)[0]).longValue();
        Map<String, Double> expected = fitOf(String.format(LOGIT, "(SELECT * FROM customers_1"
                + (seen == 45 ? " WHERE ym < '2026-04'" : "") + ")"));

        assertSameFit(outer + String.format(LOGIT, "(SELECT * FROM b)") + ") s", expected);
    }

    @Test
    void twoCallsInOneStatementEachReadTheirOwnScope() {
        Map<String, Double> holdout = fitOf(String.format(LOGIT, "(" + HOLDOUT + ")"));
        Map<String, Double> all = fitOf(String.format(LOGIT, "(SELECT * FROM customers_1)"));
        String sql = "WITH a AS (" + HOLDOUT + "), b AS (SELECT * FROM customers_1) "
                + "SELECT 'a_' || term AS term, estimate FROM (" + String.format(LOGIT, "(SELECT * FROM a)") + ") x "
                + "UNION ALL SELECT 'b_' || term, estimate FROM (" + String.format(LOGIT, "(SELECT * FROM b)") + ") y";

        Map<String, Double> both = fitOf(sql);
        for (String term : holdout.keySet()) {
            assertThat(both.get("a_" + term)).isCloseTo(holdout.get(term), within(1e-9));
            assertThat(both.get("b_" + term)).isCloseTo(all.get(term), within(1e-9));
        }
    }

    // incident 2026-11-10: 보관 결과와 같은 이름의 WITH 를 입력이 읽으면 필터가 빠진 보관 결과로 조용히 적합됐다.
    @Test
    void aWithNamedLikeAStoredResult_isRefusedInsteadOfFittingTheUnfilteredLoad() {
        String sql = "WITH customers_1 AS (" + HOLDOUT + ") " + String.format(LOGIT, "(SELECT * FROM customers_1)");

        assertThatThrownBy(() -> functions().expand(WF, sql))
                .isInstanceOf(AssemblyFunctionRefusal.class).hasMessageContaining("customers_1");
    }

    @Test
    void aDefinitionHoldingOrReadingAFitIsNotCarried_andAFitOfAFitResultFails() {
        String sql = "WITH f1 AS (" + String.format(LOGIT, "customers_1") + "), g AS (SELECT * FROM f1) "
                + String.format(LOGIT, "(SELECT * FROM g)");

        // g 는 아직 계산되지 않은 f1 을 읽으므로 싣지 않는다 — 입력은 g 를 찾지 못한다.
        assertThatThrownBy(() -> functions().expand(WF, sql))
                .isInstanceOf(AssemblyFunctionRefusal.class).hasMessageContaining("Table with name g does not exist");
    }

    // 2026-11-15 배터리: 날짜를 만드는 재귀 정의가 같은 WITH RECURSIVE 에 있으면, 그것과 상관없는 prep 까지 실리지 않아 입력이 prep 를 못 찾았다.
    @Test
    void aRecursiveWithCarriesTheDefinitionsThatDoNotReadThemselvesOrLaterOnes() {
        String sql = "WITH RECURSIVE prep AS (SELECT * FROM customers_1),"
                + " fit AS (" + String.format(LOGIT, "(SELECT * FROM prep)") + "),"
                + " dates(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM dates WHERE n < 3)"
                + " SELECT term, estimate, (SELECT COUNT(*) FROM dates) AS days FROM fit";

        assertThat(substrate.query(WF, functions().expand(WF, sql)).rows()).hasSize(3);
    }

    @Test
    void aRecursiveDefinitionItselfOrOneReadingALaterDefinitionIsNotCarried() {
        String self = "WITH RECURSIVE prep(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM prep WHERE n < 3) "
                + String.format(LOGIT, "(SELECT * FROM prep)");
        String forward = "WITH RECURSIVE a AS (SELECT * FROM b), b AS (SELECT * FROM customers_1) "
                + String.format(LOGIT, "(SELECT * FROM a)");

        assertThatThrownBy(() -> functions().expand(WF, self))
                .isInstanceOf(AssemblyFunctionRefusal.class).hasMessageContaining("Table with name prep does not exist");
        assertThatThrownBy(() -> functions().expand(WF, forward))
                .isInstanceOf(AssemblyFunctionRefusal.class).hasMessageContaining("Table with name a does not exist");
    }

    @Test
    void aStatementTheParserCannotRead_isLeftAsItWas() {
        // 파서가 못 읽는 문장은 정의를 싣지 않고 입력이 예전처럼 혼자 돌아 이름을 못 찾는다(조립 판정도 같은 파서라 어차피 거기서
        // 막힌다). 지금은 NOT MATERIALIZED 가 그런 문법이다 — 파서가 그 문법을 배우면 이 테스트의 문장을 다른 것으로 바꾼다.
        String sql = "WITH prep AS NOT MATERIALIZED (SELECT * FROM customers_1) " + String.format(LOGIT, "(SELECT * FROM prep)");

        assertThatThrownBy(() -> functions().expand(WF, sql))
                .isInstanceOf(AssemblyFunctionRefusal.class).hasMessageContaining("prep");
    }

    @Test
    void aMaskedColumnIsStillRefusedWhenTheInputReadsANestedWith() {
        String sql = "SELECT * FROM (WITH p AS (SELECT * FROM customers_1) " + String.format(LOGIT, "(SELECT * FROM p)") + ") s";

        assertThatThrownBy(() -> functions("income").expand(WF, sql))
                .isInstanceOf(AssemblyFunctionRefusal.class)
                .satisfies(e -> assertThat(((AssemblyFunctionRefusal) e).code())
                        .isEqualTo(AssemblyFunctionRefusal.MASKED_COLUMN));
    }

    // property: 주석·공백·줄바꿈·문장 전체 괄호를 어떻게 섞어도 적합 결과는 같다.
    @Test
    void commentsWhitespaceAndWholeStatementParentheses_neverChangeTheFit() {
        Map<String, Double> holdout = fitOf(String.format(LOGIT, "(" + HOLDOUT + ")"));
        String body = "WITH tr AS (" + HOLDOUT + ") " + String.format(LOGIT, "(SELECT * FROM tr)");
        String[] fillers = {" ", "\n", "\t", "\r\n", "-- a\n", "-- it's (\n", "/* b */", "/* ( ) ' */", "/**/"};
        Random random = new Random(2026);
        for (int k = 0; k < 40; k++) {
            StringBuilder pre = new StringBuilder(fillers[random.nextInt(fillers.length)]);
            StringBuilder post = new StringBuilder();
            for (int layer = random.nextInt(3); layer > 0; layer--) {
                pre.append('(').append(fillers[random.nextInt(fillers.length)]);
                post.insert(0, fillers[random.nextInt(fillers.length)] + ")");
            }
            assertSameFit(pre + body + post + (random.nextBoolean() ? ";" : ""), holdout);
        }
    }
}
