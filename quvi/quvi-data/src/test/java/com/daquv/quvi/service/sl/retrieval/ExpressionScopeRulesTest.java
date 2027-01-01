package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.service.sl.ColumnRef;
import com.daquv.quvi.service.sl.expr.ExprReferences;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.retrieval.ExpressionScopeResolver.ScopeContext;

/**
 * Purpose: invariant — 선택 semantic table scope 에 들 Expression 은 SQL 분석 references 로 가린다: 참조 테이블이
 * 있으면 그중 선택 semantic table 이 하나라도 있어야 들고, 참조 테이블 없는 조각은 foreign 컬럼(qualifier 가 타
 * semantic table 이거나, 선택 쪽엔 없고 타 쪽 카탈로그에만 있는 unqualified 컬럼)이 하나라도 있으면 빠지며,
 * 판정 근거가 없으면 주석 밖 본문이 타 semantic table 이름만 담을 때만 빠진다. 제외는 positive evidence 로만 한다.
 *
 * Rule: SLR-I10
 */
class ExpressionScopeRulesTest {

    private static final SemanticTable SALES = table("sales", "t_sales", 1L);
    private static final SemanticTable RATES = table("rates", "t_rates", 2L);
    // 물리명 t_shared 를 두 semantic table 이 나눠 가진다 — 어느 쪽으로도 풀리지 않는다.
    private static final SemanticTable LEDGER_A = table("ledger_a", "t_shared", 3L);
    private static final SemanticTable LEDGER_B = table("ledger_b", "t_shared", 4L);

    private static final ScopeContext SCOPE = new ScopeContext(
            List.of(SALES, LEDGER_A),
            SemanticIdentityHelper.tableIndex(List.of(SALES, RATES, LEDGER_A, LEDGER_B)),
            Set.of("amount", "sold_at"),
            Set.of("amount", "rate"),
            Set.of("sales", "t_sales", "ledger_a"),
            Set.of("rates", "t_rates", "ledger_b"));

    static Stream<Arguments> rules() {
        return Stream.of(
                // 참조 테이블 있음
                Arguments.of("참조 테이블 중 선택 semantic table 이 있으면 든다",
                        refs(Set.of("sales", "rates")), "", true),
                Arguments.of("선택 semantic table 의 물리명도 참조로 친다",
                        refs(Set.of("T_SALES")), "", true),
                Arguments.of("참조 테이블이 전부 타 semantic table 이면 빠진다",
                        refs(Set.of("rates")), "", false),
                Arguments.of("서브쿼리가 타 semantic table 을 읽어도 선택 semantic table 로 한정된 바깥 컬럼이 있으면 든다",
                        refs(Set.of("rates"), new ColumnRef("sales", "amount"), new ColumnRef("rates", "rate")), "", true),
                Arguments.of("참조 테이블이 타 semantic table 이고 한정된 컬럼도 전부 타 쪽이면 빠진다",
                        refs(Set.of("rates"), new ColumnRef("rates", "rate"), new ColumnRef(null, "amount")), "", false),
                Arguments.of("여러 semantic table 이 나눠 가진 물리명은 선택 semantic table 이 아니다",
                        refs(Set.of("t_shared")), "", false),
                // 참조 테이블 없음 — 컬럼으로 판정
                Arguments.of("qualifier 가 타 semantic table 이면 공유 컬럼명이어도 빠진다",
                        refs(Set.of(), new ColumnRef("rates", "amount")), "", false),
                Arguments.of("qualifier 가 선택 semantic table 이면 든다",
                        refs(Set.of(), new ColumnRef("sales", "amount")), "", true),
                Arguments.of("선택 쪽엔 없고 타 쪽 카탈로그에만 있는 unqualified 컬럼이면 빠진다",
                        refs(Set.of(), new ColumnRef(null, "RATE")), "", false),
                Arguments.of("양쪽에 다 있는 unqualified 공유 컬럼은 든다",
                        refs(Set.of(), new ColumnRef(null, "amount")), "", true),
                Arguments.of("어느 semantic table 에도 없는 unqualified 컬럼은 든다",
                        refs(Set.of(), new ColumnRef(null, "mystery")), "", true),
                Arguments.of("foreign 컬럼이 하나라도 섞이면 빠진다",
                        refs(Set.of(), new ColumnRef("sales", "amount"), new ColumnRef("rates", "rate")), "", false),
                // 판정 근거 없음 — 본문의 semantic table 이름
                Arguments.of("index miss 이고 본문이 선택 semantic table 을 부르면 든다",
                        null, "SELECT COUNT(*) FROM sales", true),
                Arguments.of("빈 refs 이고 본문이 선택·타 semantic table 을 다 부르면 든다",
                        refs(Set.of()), "sales JOIN rates", true),
                Arguments.of("index miss 이고 본문이 타 semantic table 만 부르면 빠진다",
                        null, "rates WHERE kind = 'FX'", false),
                Arguments.of("빈 refs 이고 본문이 타 semantic table 물리명만 부르면 빠진다",
                        refs(Set.of()), "SELECT * FROM T_RATES", false),
                Arguments.of("주석 속 이름은 근거가 아니다",
                        null, "/* rates 참고 */ SUM(x)", true),
                Arguments.of("이름은 단어 경계로만 맞춘다",
                        null, "SUM(rates_hist.x)", true),
                Arguments.of("근거가 전혀 없으면 든다",
                        null, "COUNT(*)", true));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rules")
    void judgesExpressionScope(String rule, ExprReferences refs, String body, boolean admitted) {
        assertThat(SCOPE.inScope(refs, body)).as(rule).isEqualTo(admitted);
    }

    private static SemanticTable table(String name, String tableName, long id) {
        // tableId 는 @GeneratedValue 라 builder 로 못 넣음 — reflection 으로 세팅 (SlTestFixtures 패턴).
        SemanticTable t = SemanticTable.builder().versionId(1L).universeSourceId(1L)
                .name(name).tableName(tableName).build();
        ReflectionTestUtils.setField(t, "tableId", id);
        return t;
    }

    private static ExprReferences refs(Set<String> tables, ColumnRef... columns) {
        return new ExprReferences(new HashSet<>(tables), List.of(columns));
    }
}
