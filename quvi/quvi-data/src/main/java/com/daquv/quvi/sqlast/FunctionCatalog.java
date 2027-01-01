package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.exp.Abs;
import com.daquv.quvi.sqlast.exp.AggFunc;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Avg;
import com.daquv.quvi.sqlast.exp.Ceil;
import com.daquv.quvi.sqlast.exp.Coalesce;
import com.daquv.quvi.sqlast.exp.Concat;
import com.daquv.quvi.sqlast.exp.Count;
import com.daquv.quvi.sqlast.exp.Distinct;
import com.daquv.quvi.sqlast.exp.Floor;
import com.daquv.quvi.sqlast.exp.Func;
import com.daquv.quvi.sqlast.exp.Greatest;
import com.daquv.quvi.sqlast.exp.Least;
import com.daquv.quvi.sqlast.exp.Length;
import com.daquv.quvi.sqlast.exp.Lower;
import com.daquv.quvi.sqlast.exp.Max;
import com.daquv.quvi.sqlast.exp.Min;
import com.daquv.quvi.sqlast.exp.Round;
import com.daquv.quvi.sqlast.exp.RowNumber;
import com.daquv.quvi.sqlast.exp.Sqrt;
import com.daquv.quvi.sqlast.exp.StddevSamp;
import com.daquv.quvi.sqlast.exp.Sum;
import com.daquv.quvi.sqlast.exp.Trim;
import com.daquv.quvi.sqlast.exp.Upper;
import com.daquv.quvi.sqlast.exp.Variance;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 이름이 클래스로 승격된 함수들. <b>여기 있는 것이 우리가 의미를 아는 함수의 전부</b>이고,
 * 없는 이름은 {@code Anonymous} 로 남아 이름과 인자를 그대로 실어 나른다.
 *
 * <p>승격 여부는 취향이 아니라 <b>쓰임</b>이 정한다: 집계인지 알아야 하는 것(GROUP BY 판정,
 * semi-join 재작성 안전성), null 대체인지 알아야 하는 것, 인자 위치에 이름이 필요한 것.
 * 나머지를 승격하면 표만 길어지고 아무 판단도 달라지지 않는다.
 *
 * <p>⚠️ 상류는 600개 넘는 함수를 승격한다. 그 목록을 따라가면 안 된다 — 우리가 소유하기로 한
 * 이상 이 표는 <b>우리 소비자가 실제로 판단에 쓰는 것</b>만 담는다. 대신 상류와 대조할 때는
 * 승격 차이가 그대로 불일치로 잡히므로, 늘릴 때마다 통과율이 오르는 것으로 표를 관리한다.
 */
public final class FunctionCatalog {

    private FunctionCatalog() {
    }

    /** 인자를 args 에 어떻게 싣는가. */
    public enum Shape {
        /** {@code this} 하나. 인자가 없으면 키도 없다. */
        SINGLE,
        /** 첫 인자는 {@code this}, 나머지는 {@code expressions}. */
        HEAD_REST,
        /** 전부 {@code expressions}. */
        ALL,
        /** {@code this} 와 {@code decimals}. */
        ROUND
    }

    public record Entry(Supplier<Func> factory, Shape shape) {
    }

    private static final Map<String, Entry> PROMOTED = Map.ofEntries(
            // 집계 — GROUP BY 판정과 재작성 안전성이 이 타입에 걸린다
            Map.entry("COUNT", new Entry(Count::new, Shape.SINGLE)),
            Map.entry("SUM", new Entry(Sum::new, Shape.SINGLE)),
            Map.entry("AVG", new Entry(Avg::new, Shape.SINGLE)),
            Map.entry("MIN", new Entry(Min::new, Shape.SINGLE)),
            Map.entry("MAX", new Entry(Max::new, Shape.SINGLE)),
            Map.entry("STDDEV_SAMP", new Entry(StddevSamp::new, Shape.SINGLE)),
            Map.entry("VAR_SAMP", new Entry(Variance::new, Shape.SINGLE)),
            // null 대체. ⚠️ 같은 뜻의 다른 철자(`NVL`·`IFNULL`)는 <b>일부러 넣지 않았다</b> —
            // 넣으면 재생성이 `NVL(a,b)` 를 `COALESCE(a,b)` 로 바꾼다. 상류는 접지만, 우리 소비자
            // 중 "coalesce 인지" 로 갈라지는 것이 없어서 접을 이유가 없다. 그런 소비자가 생기면
            // 그때 넣고, 그 순간 철자가 바뀐다는 것을 같이 안다.
            Map.entry("COALESCE", new Entry(Coalesce::new, Shape.HEAD_REST)),
            // 스칼라 — 리터럴 치환·식별자 rename 이 인자 위치를 알아야 하는 것들
            Map.entry("GREATEST", new Entry(Greatest::new, Shape.HEAD_REST)),
            Map.entry("LEAST", new Entry(Least::new, Shape.HEAD_REST)),
            Map.entry("CONCAT", new Entry(Concat::new, Shape.ALL)),
            Map.entry("ROUND", new Entry(Round::new, Shape.ROUND)),
            Map.entry("UPPER", new Entry(Upper::new, Shape.SINGLE)),
            Map.entry("LOWER", new Entry(Lower::new, Shape.SINGLE)),
            Map.entry("ABS", new Entry(Abs::new, Shape.SINGLE)),
            Map.entry("LENGTH", new Entry(Length::new, Shape.SINGLE)),
            Map.entry("TRIM", new Entry(Trim::new, Shape.SINGLE)),
            Map.entry("SQRT", new Entry(Sqrt::new, Shape.SINGLE)),
            Map.entry("FLOOR", new Entry(Floor::new, Shape.SINGLE)),
            Map.entry("CEIL", new Entry(Ceil::new, Shape.SINGLE)),
            Map.entry("CEILING", new Entry(Ceil::new, Shape.SINGLE)),
            Map.entry("ROW_NUMBER", new Entry(RowNumber::new, Shape.ALL)));

    /**
     * 재생성할 때 쓸 <b>정규 철자</b>. 여러 철자가 한 클래스로 접히므로({@code NVL}·{@code IFNULL}
     * → {@code Coalesce}) 되돌릴 때는 하나를 골라야 한다 — 고른 것이 이 표다.
     *
     * <p>⚠️ <b>승격표에 별칭을 더하는 것은 곧 재생성이 원문의 철자를 바꾸는 자리를 늘리는 일이다.</b>
     * 그래서 지금 표의 이름은 전부 자기 자신으로 되돌아간다 — 접히는 별칭이 하나도 없다.
     */
    private static final Map<String, String> CANONICAL_NAMES = Map.ofEntries(
            Map.entry("Count", "COUNT"), Map.entry("Sum", "SUM"), Map.entry("Avg", "AVG"),
            Map.entry("Min", "MIN"), Map.entry("Max", "MAX"),
            Map.entry("StddevSamp", "STDDEV_SAMP"), Map.entry("Variance", "VAR_SAMP"),
            Map.entry("Coalesce", "COALESCE"), Map.entry("Greatest", "GREATEST"),
            Map.entry("Least", "LEAST"), Map.entry("Concat", "CONCAT"),
            Map.entry("Round", "ROUND"), Map.entry("Upper", "UPPER"), Map.entry("Lower", "LOWER"),
            Map.entry("Abs", "ABS"), Map.entry("Length", "LENGTH"), Map.entry("Trim", "TRIM"),
            Map.entry("Sqrt", "SQRT"), Map.entry("Floor", "FLOOR"), Map.entry("Ceil", "CEIL"),
            Map.entry("RowNumber", "ROW_NUMBER"));

    private static final Map<String, List<String>> SPELLINGS = spellings();

    private static Map<String, List<String>> spellings() {
        Map<String, List<String>> byKind = new HashMap<>();
        PROMOTED.forEach((name, entry) ->
                byKind.computeIfAbsent(entry.factory().get().kind(), kind -> new ArrayList<>()).add(name));
        byKind.forEach((kind, names) -> names.sort(Comparator
                .comparing((String name) -> !name.equals(CANONICAL_NAMES.get(kind)))
                .thenComparing(Comparator.naturalOrder())));
        byKind.replaceAll((kind, names) -> List.copyOf(names));
        return Map.copyOf(byKind);
    }

    /**
     * 이름으로 집계인 줄 아는 함수들 — 클래스로 승격되지 않은 방언 함수({@code Anonymous})를 받는다.
     * 승격된 집계는 {@link AggFunc} 타입으로 잡히지만, 승격 이름도 여기 둔다: 이전에 각자 목록을 쓰던
     * 소비자가 {@code Anonymous} 로 들어온 같은 이름을 집계로 읽던 것을 그대로 지킨다.
     */
    private static final Set<String> AGGREGATE_NAMES = Set.of(
            "COUNT", "SUM", "AVG", "MIN", "MAX", "STDDEV", "VARIANCE",
            "STDDEV_POP", "STDDEV_SAMP", "VAR_POP", "VAR_SAMP", "LISTAGG", "STRING_AGG",
            "GROUP_CONCAT", "ARRAY_AGG", "JSON_AGG", "JSONB_AGG", "MEDIAN",
            "PERCENTILE_CONT", "PERCENTILE_DISC", "BOOL_AND", "BOOL_OR");

    /**
     * 이 node 가 집계 함수 호출인가. <b>"집계인가" 의 유일한 판정이다</b> — Access Rule 왜곡·별칭 되짚기·절
     * 분해·결과 유도 가능성이 각자 판정하면 갈리고, 그 갈림은 어느 쪽도 에러를 내지 않는다.
     * 윈도({@code Window})는 보지 않는다 — 호출하는 쪽이 따로 다룬다.
     */
    public static boolean isAggregate(Expression node) {
        // DISTINCT 인자는 집계만 받는다 — 이름 목록에 없는 방언 집계(COUNT_BIG·WM_CONCAT)도 이것으로 안다.
        if (node instanceof AggFunc || hasDistinctArgument(node)) {
            return true;
        }
        if (node instanceof Anonymous anonymous) {
            String name = anonymous.string("this");
            return name != null && AGGREGATE_NAMES.contains(name.toUpperCase(Locale.ROOT));
        }
        return false;
    }

    /** {@code COUNT(DISTINCT x)} — 인자 전부를 감싼 DISTINCT. 호출 바로 아래만 본다. */
    public static boolean hasDistinctArgument(Expression node) {
        if (!(node instanceof Func)) {
            return false;
        }
        for (Object value : node.args().values()) {
            if (value instanceof Distinct) {
                return true;
            }
            if (value instanceof List<?> arguments && arguments.stream().anyMatch(Distinct.class::isInstance)) {
                return true;
            }
        }
        return false;
    }

    /** 승격되지 않은 이름이면 {@code null}. */
    public static Entry lookup(String name) {
        return PROMOTED.get(name.toUpperCase(Locale.ROOT));
    }

    /**
     * 이 node 로 접히는 철자 전부, 정규 철자가 먼저. 원문이 그중 어느 것이었는지는 트리에 남지 않는다.
     *
     * @return 승격된 node 가 아니면 빈 목록
     */
    public static List<String> spellingsOf(Func function) {
        return SPELLINGS.getOrDefault(function.kind(), List.of());
    }

    /** @throws UnsupportedOperationException 승격은 됐는데 정규 철자를 안 정한 node — 표가 갈렸다는 뜻이다. */
    public static String nameOf(Func function) {
        String name = CANONICAL_NAMES.get(function.kind());
        if (name == null) {
            throw new UnsupportedOperationException("정규 철자가 없는 함수 node: " + function.kind());
        }
        return name;
    }
}
