package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * ClickHouse. 부모를 두지 않는다 — postgres·mysql·duckdb 를 실측했으나 어느 쪽도 고유 문법의
 * 절반을 못 읽었고, 더 나쁘게 <b>읽는 쪽이 조용히 틀렸다</b>: duckdb 는 {@code ARRAY JOIN tags AS tag}
 * 를 {@code FROM events AS ARRAY, tags AS tag}(크로스 조인)로, 모든 근사가 {@code FROM t FINAL} 을
 * {@code FROM t AS FINAL}(별칭)로, {@code ASOF JOIN} 의 {@code ASOF} 를 별칭으로 읽었다.
 *
 * <p>⚠️ {@code SAMPLE k} 의 {@code k} 는 1 미만이면 <b>비율</b>, 1 이상이면 <b>행 수</b>다. 트리는
 * 원문 숫자를 그대로 들고 재생성도 그대로라 왕복은 성립하지만, 이 값을 백분율로 해석하는 코드를
 * 뒤에 붙이면 {@code SAMPLE 1000} 이 1000% 가 된다.
 */
public final class ClickHouse extends Dialect {

    // FINAL·ASOF·ANY·GLOBAL·ARRAY 는 예약하지 않으면 전부 별칭 자리로 먹힌다 — 이 방언에서
    // 조용한 오파싱이 나던 자리가 정확히 여기다. PREWHERE·SETTINGS·FORMAT·TOTALS 는 절 이름이다.
    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(QuotePair.of('"'), QuotePair.of('`')),
            false,
            Keywords.plus("ANY", "ARRAY", "ASOF", "FINAL", "FORMAT", "GLOBAL",
                    "PREWHERE", "SAMPLE", "SETTINGS", "TOTALS"),
            true, false);

    /**
     * 이 방언에서 대소문자를 가리는 타입 이름 — {@code system.data_type_families} 의
     * {@code case_insensitive = 0} 행 전부다(24.8 실측). 나머지(TEXT·INT·DECIMAL·DateTime 등)는
     * MySQL 호환 별칭이라 대문자로 내도 받는다.
     *
     * <p>⚠️ 항목을 지우면 그 타입은 조용히 대문자로 나간다 — 파싱도 왕복도 초록인데 서버만 거절한다.
     */
    private static final Map<String, String> SPELLINGS = Stream.of(
            "AggregateFunction", "Array", "Dynamic", "Enum16", "Enum8", "FixedString", "Float32",
            "Float64", "IPv4", "IPv6", "Int128", "Int16", "Int256", "Int32", "Int64", "Int8",
            "IntervalDay", "IntervalHour", "IntervalMicrosecond", "IntervalMillisecond", "IntervalMinute",
            "IntervalMonth", "IntervalNanosecond", "IntervalQuarter", "IntervalSecond", "IntervalWeek",
            "IntervalYear", "LineString", "LowCardinality", "Map", "MultiLineString", "MultiPolygon",
            "Nested", "Nothing", "Nullable", "Object", "Point", "Polygon", "Ring",
            "SimpleAggregateFunction", "String", "Tuple", "UInt128", "UInt16", "UInt256", "UInt32",
            "UInt64", "UInt8", "Variant")
            .collect(Collectors.toUnmodifiableMap(name -> name.toUpperCase(Locale.ROOT), Function.identity()));

    @Override
    public String token() {
        return "clickhouse";
    }

    @Override
    public TokenizerConfig tokenizerConfig() {
        return TOKENIZER;
    }

    /**
     * 파서가 접은 대문자 이름을 이 방언의 철자로 되돌린다. {@code STRING}·{@code BOOL} 은 파서가
     * 상류 정규 이름({@code TEXT}·{@code BOOLEAN})으로 한 번 더 접으므로 그 자리에서 받는다.
     */
    @Override
    public String typeName(String canonical) {
        if ("TEXT".equals(canonical)) {
            return "String";
        }
        if ("BOOLEAN".equals(canonical)) {
            return "Bool";
        }
        return SPELLINGS.getOrDefault(canonical, canonical);
    }

    /** 이름이 대소문자를 구분한다 — 접으면 실재하는 테이블을 못 찾는다. */
    @Override
    public Folding unquotedFolding() {
        return Folding.NONE;
    }

    /** {@code ->} 는 람다다. JSON 추출로 읽으면 {@code arrayMap(x -> x + 1, arr)} 이 조용히 다른 트리가 된다. */
    @Override
    public boolean supportsLambda() {
        return true;
    }

    @Override
    public boolean finalTableModifier() {
        return true;
    }

    @Override
    public boolean preWhereClause() {
        return true;
    }

    @Override
    public boolean arrayJoinClause() {
        return true;
    }

    @Override
    public boolean limitByClause() {
        return true;
    }

    @Override
    public boolean queryTailDirectives() {
        return true;
    }

    @Override
    public boolean groupByTotals() {
        return true;
    }

    @Override
    public boolean parametricAggregates() {
        return true;
    }

    @Override
    public boolean globalJoinModifier() {
        return true;
    }

    @Override
    public boolean numericFieldAccess() {
        return true;
    }

    @Override
    public boolean namesDifferByCase() {
        return true;
    }
}
