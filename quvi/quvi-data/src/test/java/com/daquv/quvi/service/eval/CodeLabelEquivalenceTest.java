package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — {@code codeLabelEquivalent} 를 켜면 코드값과 그 이름을 같은 값으로 보되, 컬럼 한 쌍의
 * 값이 사전 하나에 모두 들어맞을 때만 그렇다. 꺼져 있으면 아무것도 바뀌지 않는다.
 * (2026-10 Eval: 같은 의도를 다른 모양으로 쓴 SQL 의 한쪽만 역라벨돼 gold·pred 가 갈렸다.)
 *
 * Rule: SE-I88
 */
class CodeLabelEquivalenceTest {

    private static final Map<String, String> REGION = dictionary("00001", "서울", "00002", "부산");
    private static final Map<String, String> SEX = dictionary("1", "남", "2", "여");

    private final SqlResultEvaluator evaluator = new SqlResultEvaluator();

    private static Map<String, String> dictionary(String... pairs) {
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put(pairs[i], pairs[i + 1]);
        return out;
    }

    private static SqlResult result(List<String> names, Object[]... rows) {
        List<ColumnHeader> cols = new ArrayList<>();
        for (String n : names) cols.add(new ColumnHeader(n, ColumnType.VARCHAR));
        return new SqlResult(cols, new ArrayList<>(Arrays.asList(rows)));
    }

    @SafeVarargs
    private static EvalOptions options(boolean on, Map<String, String>... dictionaries) {
        return EvalOptions.builder()
                .codeLabelEquivalent(on)
                .codeDictionaries(List.of(dictionaries))
                .build();
    }

    @Test
    void 코드값_컬럼과_이름_컬럼이_켜면_같은_값이다() {
        SqlResult gold = result(List.of("지역"), new Object[] {"서울"}, new Object[] {"부산"});
        SqlResult pred = result(List.of("지역"), new Object[] {"00001"}, new Object[] {"00002"});

        SqlEvalResult on = evaluator.evaluate(gold, pred, options(true, REGION));

        assertThat(on.isPass()).isTrue();
        assertThat(on.getColumnMatches().get(0).getDetail()).contains("코드값과 이름");
    }

    @Test
    void 꺼져_있으면_코드값과_이름은_다른_값이다() {
        SqlResult gold = result(List.of("지역"), new Object[] {"서울"});
        SqlResult pred = result(List.of("지역"), new Object[] {"00001"});

        assertThat(evaluator.evaluate(gold, pred, options(false, REGION)).isPass()).isFalse();
        assertThat(evaluator.evaluate(gold, pred, EvalOptions.builder().codeDictionaries(List.of(REGION)).build())
                .isPass()).isFalse();
    }

    @Test
    void 이미_맞는_컬럼은_그대로_맞고_사전이_없으면_켜도_달라지지_않는다() {
        SqlResult same = result(List.of("지역"), new Object[] {"서울"});
        assertThat(evaluator.evaluate(same, same, options(true, REGION)).isPass()).isTrue();

        SqlResult gold = result(List.of("지역"), new Object[] {"서울"});
        SqlResult pred = result(List.of("지역"), new Object[] {"00001"});
        assertThat(evaluator.evaluate(gold, pred, EvalOptions.builder().codeLabelEquivalent(true).build())
                .isPass()).isFalse();
    }

    @Test
    void 사전에_없는_값이_하나라도_있으면_그_사전으로는_보지_않는다() {
        SqlResult gold = result(List.of("지역"), new Object[] {"서울"}, new Object[] {"제주"});
        SqlResult pred = result(List.of("지역"), new Object[] {"00001"}, new Object[] {"00003"});

        assertThat(evaluator.evaluate(gold, pred, options(true, REGION)).isPass()).isFalse();
    }

    @Test
    void 이름이_다른_코드를_가리키면_통과하지_않는다() {
        SqlResult gold = result(List.of("지역"), new Object[] {"서울"});
        SqlResult pred = result(List.of("지역"), new Object[] {"00002"});

        assertThat(evaluator.evaluate(gold, pred, options(true, REGION)).isPass()).isFalse();
    }

    @Test
    void 사전은_컬럼_한_쌍마다_따로_고른다() {
        SqlResult gold = result(List.of("지역", "성별"),
                new Object[] {"서울", "남"}, new Object[] {"부산", "여"});
        SqlResult pred = result(List.of("지역", "성별"),
                new Object[] {"00001", "1"}, new Object[] {"00002", "2"});

        assertThat(evaluator.evaluate(gold, pred, options(true, SEX, REGION)).isPass()).isTrue();
    }

    @Test
    void 숫자로_나온_코드값도_그_사전의_코드다() {
        SqlResult gold = result(List.of("성별"), new Object[] {"남"}, new Object[] {"여"});
        SqlResult integers = result(List.of("성별"), new Object[] {1}, new Object[] {2L});
        SqlResult decimals = result(List.of("성별"), new Object[] {new BigDecimal("1")}, new Object[] {2.0});

        assertThat(evaluator.evaluate(gold, integers, options(true, SEX)).isPass()).isTrue();
        assertThat(evaluator.evaluate(gold, decimals, options(true, SEX)).isPass()).isTrue();
    }

    @Test
    void 공백이_붙은_고정폭_코드값도_그_사전의_코드다() {
        SqlResult gold = result(List.of("지역"), new Object[] {"서울"}, new Object[] {"부산"});
        SqlResult pred = result(List.of("지역"), new Object[] {"00001  "}, new Object[] {" 00002"});

        assertThat(evaluator.evaluate(gold, pred, options(true, REGION)).isPass()).isTrue();
    }

    @Test
    void 숫자_코드값은_앞자리_0_이_다른_코드나_사전에_없는_숫자와_같아지지_않는다() {
        SqlResult gold = result(List.of("지역"), new Object[] {"서울"});
        SqlResult numeric = result(List.of("지역"), new Object[] {1});
        assertThat(evaluator.evaluate(gold, numeric, options(true, REGION)).isPass()).isFalse();

        SqlResult sexGold = result(List.of("성별"), new Object[] {"남"}, new Object[] {"여"});
        SqlResult outside = result(List.of("성별"), new Object[] {1}, new Object[] {3});
        assertThat(evaluator.evaluate(sexGold, outside, options(true, SEX)).isPass()).isFalse();
    }

    @Test
    void 값_종류가_많은_큰_사전의_코드_컬럼도_모든_값이_사전에_있으면_같은_값이다() {
        int size = 6_000;
        Map<String, String> branch = new LinkedHashMap<>();
        Object[][] goldRows = new Object[size][];
        Object[][] predRows = new Object[size][];
        for (int i = 0; i < size; i++) {
            String code = String.format("B%05d", i);
            branch.put(code, "지점" + i);
            goldRows[i] = new Object[] {"지점" + i};
            predRows[i] = new Object[] {code};
        }
        SqlResult gold = result(List.of("지점"), goldRows);
        SqlResult pred = result(List.of("지점"), predRows);

        assertThat(evaluator.evaluate(gold, pred, options(true, branch)).isPass()).isTrue();
    }

    @Test
    void 행_묶음_대조도_같은_사전으로_이름_쪽에서_한다() {
        SqlResult gold = result(List.of("지역", "성별"),
                new Object[] {"서울", "남"}, new Object[] {"부산", "여"});
        SqlResult swapped = result(List.of("지역", "성별"),
                new Object[] {"00001", "2"}, new Object[] {"00002", "1"});
        SqlResult aligned = result(List.of("지역", "성별"),
                new Object[] {"00001", "1"}, new Object[] {"00002", "2"});

        assertThat(evaluator.evaluate(gold, aligned, options(true, REGION, SEX), true).isPass()).isTrue();
        assertThat(evaluator.evaluate(gold, swapped, options(true, REGION, SEX), true).isPass()).isFalse();
    }
}
