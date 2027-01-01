package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Purpose: invariant — 조립 SQL 은 substrate 의 DuckDB 에 없는 분포 함수(정규·t·χ²·F 의 분포 함수와 역함수, 정규화 불완전
 *          베타·감마)를 부를 수 있고, 그 값은 참조 구현(scipy 1.x)과 상대오차 1e-8 안에서 같다. external access 를 닫은
 *          연결에서도 돈다.
 *
 *          실제 federation substrate(DuckDB) 위에서 돈다.
 * Rule: AF-I1
 */
class SubstrateFunctionsTest {

    private static final String WF = "wf-functions";

    private final FederationSubstrate substrate = new FederationSubstrate(new LoadLineageRegistry());

    @BeforeEach
    void setUp() {
        substrate.materialize(WF, "one_1", new SqlResult(List.of(new ColumnHeader("v", ColumnType.DOUBLE)),
                List.<Object[]>of(new Object[]{1.0})));
    }

    @AfterEach
    void tearDown() {
        substrate.shutdown();
    }

    private double value(String expression) {
        return ((Number) substrate.query(WF, "SELECT " + expression + " FROM one_1").rows().get(0)[0]).doubleValue();
    }

    static Stream<Arguments> reference() {
        return Stream.of(
                Arguments.of("normal_cdf(-1.96)", 0.024997895148220435),
                Arguments.of("normal_cdf(-8)", 6.22096057427174e-16),
                Arguments.of("normal_inv(0.975)", 1.959963984540054),
                Arguments.of("normal_inv(1e-10)", -6.361340902404056),
                Arguments.of("t_cdf(-2, 10)", 0.03669401738537018),
                Arguments.of("t_cdf(3, 5000)", 0.9986434454878571),
                Arguments.of("t_inv(0.975, 10)", 2.228138851986274),
                Arguments.of("t_inv(0.975, 100000)", 1.9599877075346095),
                Arguments.of("chi2_cdf(3.84, 1)", 0.9499564787512949),
                Arguments.of("chi2_inv(0.95, 4)", 9.487729036781154),
                Arguments.of("f_cdf(3.2, 2, 20)", 0.9377326063114151),
                Arguments.of("f_inv(0.95, 2, 20)", 3.4928284767356312),
                Arguments.of("beta_inc(2.5, 0.5, 0.9)", 0.48958974456442755),
                Arguments.of("beta_inc_inv(3, 7, 0.4)", 0.25024168799636937),
                Arguments.of("gamma_inc(4, 2.5)", 0.2424238668669339),
                Arguments.of("gamma_inc_inv(4, 0.3)", 2.7637110426126483));
    }

    @ParameterizedTest
    @MethodSource("reference")
    void agreesWithTheReferenceImplementation(String expression, double expected) {
        assertThat(value(expression)).isCloseTo(expected, within(Math.abs(expected) * 1e-8));
    }

    @Test
    void aColumnArgumentIsEvaluatedPerRow_andAnEmptyArgumentGivesEmpty() {
        List<Object[]> rows = substrate.query(WF,
                "SELECT 2 * (1 - normal_cdf(abs(z))) AS p FROM (VALUES (1.96), (NULL), (0.0)) t(z)").rows();

        assertThat(((Number) rows.get(0)[0]).doubleValue()).isCloseTo(0.04999579029644087, within(1e-12));
        assertThat(rows.get(1)[0]).isNull();
        assertThat(((Number) rows.get(2)[0]).doubleValue()).isEqualTo(1.0);
    }

    @Test
    void anArgumentOutsideTheDomainGivesNaN_notAnError() {
        assertThat(value("t_inv(1.5, 10)")).isNaN();
        assertThat(value("chi2_cdf(1, -2)")).isNaN();
    }
}
