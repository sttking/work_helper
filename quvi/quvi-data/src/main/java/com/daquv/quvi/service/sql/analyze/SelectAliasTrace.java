package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.FunctionCatalog;
import com.daquv.quvi.sqlast.exp.Add;
import com.daquv.quvi.sqlast.exp.And;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Binary;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Case;
import com.daquv.quvi.sqlast.exp.Cast;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Concat;
import com.daquv.quvi.sqlast.exp.Count;
import com.daquv.quvi.sqlast.exp.DPipe;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.Exists;
import com.daquv.quvi.sqlast.exp.Filter;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.Func;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Keep;
import com.daquv.quvi.sqlast.exp.Lateral;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Null;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;
import com.daquv.quvi.sqlast.exp.TryCast;
import com.daquv.quvi.sqlast.exp.Values;
import com.daquv.quvi.sqlast.exp.Where;
import com.daquv.quvi.sqlast.exp.Window;
import com.daquv.quvi.sqlast.exp.WithinGroup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 최외곽 SELECT 의 projection 별칭 → 그 값이 온 원본 컬럼.
 *
 * <p>결과 헤더 이름만으로는 그것이 어느 컬럼인지 알 수 없다. Code Mapping 역매핑이 헤더 직접 매칭에
 * 실패했을 때 이 표로 별칭을 되짚는다 — 이 표가 비면 <b>별칭을 거친 코드 컬럼이 통째로 역매핑에서
 * 빠진다</b>.
 *
 * <p><b>값이 변환되는 표현은 뺀다</b> — 집계·윈도우 함수의 결과는 원본 컬럼의 값이 아니다.
 * searched CASE 도 마찬가지고, simple CASE 는 switch 대상만 되짚는다(적재 계보는 그것도 뺀다 — {@link #extractLineage}).
 * 집계가 아닌 함수({@code NVL(x,0)})는 역매핑·라벨용으로는 되짚는다 — 코드값이 그대로 지나가서다.
 *
 * <p>Masking 판정은 {@link #extractForMasking} 을 쓴다. 거기서는 <b>함수·CASE·이어 붙이기를 거친 자리를 전부</b> 값이
 * 변환된 것으로 본다 — {@code COALESCE(nick_name, ssn)} 을 첫 인자 {@code nick_name} 으로 되짚으면 뒤 인자의
 * 민감 값이 "되짚힌 평문" 으로 통과한다. 되짚지 못한 자리는 Masking 이 fail-closed 로 가린다.
 *
 * <p>별칭 키는 소문자다 — DB 가 인용하지 않은 별칭을 소문자로 접으므로 대소문자를 가리면 안 맞는다.
 *
 * <p>원본 컬럼이 어느 <b>실테이블</b>에서 왔는지도 함께 되짚는다({@link #extractTables}). 같은 컬럼명이
 * 여러 테이블에 있으면 이름만으로는 라벨을 고를 수 없어서다. 소속을 단정할 수 없는 자리(소스가 여럿인
 * 데 한정자가 없는 컬럼 등)는 비워 둔다.
 */
public final class SelectAliasTrace {

    /** 되짚기 깊이 상한. 상호 참조하는 파생 테이블에서 끝나지 않는 것을 막는다. */
    private static final int MAX_DEPTH = 10;

    /**
     * 별칭 없는 파생 테이블의 자리 키 — <b>식별자는 빈 문자열일 수 없어</b> 실제 별칭과 겹치지 않는다.
     * 한정자로는 부를 수 없는 자리라 한정자 없는 컬럼과 {@code *} 만 이 표를 거친다.
     */
    private static final String ANONYMOUS_SOURCE = "";

    /**
     * 자리의 표에 이 키가 있으면 표에 없는 컬럼은 <b>되짚지 못한 것</b>이다 — 무엇을 내는지 모르는 자리(UNPIVOT·표 함수 등).
     * 없으면 표에 없는 컬럼은 안쪽 실테이블의 같은 이름 컬럼으로 읽는다. Masking 모드에서만 넣는다. {@code *} 로 바깥에 옮아간다.
     */
    private static final String ANY_OTHER_COLUMN = "";

    /** LATERAL 본문을 되짚는 동안만 문맥에 있는 자리 — 앞 소스들의 표를 합친 것. 본문은 그 컬럼을 한정자 없이도 부른다. */
    private static final String LATERAL_OUTER = "*";

    private SelectAliasTrace() {
    }

    /**
     * @param sourceTable     원본 컬럼이 속한 실테이블. 단정할 수 없으면 {@code null}
     * @param aggregated      값이 변환됐다 — 되짚어도 원본 컬럼의 값이 아니다
     * @param candidateTables 소속을 단정하지 못했을 때 그 자리의 실테이블들 — 호출자가 스키마로 가린다
     * @param parts           여러 컬럼을 이어 붙인 자리면 그 조각들(순서대로). 그때 {@code sourceColumn} 은
     *                        {@code null} 이다 — 이어 붙인 값은 어느 한 컬럼의 값이 아니다
     */
    private record ColumnTrace(String sourceColumn, String sourceTable, boolean aggregated,
                               List<String> candidateTables, List<ColumnTrace> parts) {

        ColumnTrace(String sourceColumn, String sourceTable, boolean aggregated) {
            this(sourceColumn, sourceTable, aggregated, List.of(), null);
        }
    }

    /** 원본 컬럼 하나. {@code table} 은 실테이블 이름이고, 소속을 단정할 수 없으면 {@code null}. */
    public record SourceColumn(String table, String column) {
    }

    /** 문장이 같다고 건 두 컬럼 — {@code AND} 로만 이어진 ON·WHERE 의 {@code 컬럼 = 컬럼}. */
    public record ColumnEquality(SourceColumn left, SourceColumn right) {
    }

    /**
     * 역매핑만 읽는 재료 — 이어 붙인 결과 헤더와 그 조각을 다른 컬럼과 같다고 볼 근거(조합 코드), 그리고
     * {@link #extractCodeValueTrace} 의 추론.
     *
     * @param codeValueTrace 결과 헤더(소문자) → 추론한 원본 컬럼. 별칭 되짚기 위에 덮어 읽는다
     * @param setOperation   결과를 낸 문장에 집합 연산이 있다 — 헤더 이름은 첫 갈래가 정하고 값은 모든 갈래에서 오므로
     *                       어느 컬럼에도 라벨을 달지 않는다. 이름으로 찾는 길도 닫는다
     * @param changedHeaders {@link #extractChangedHeaders} — 이 문장이 추출이면 조립 문장이 조각으로 쓸 수 없는 적재 컬럼들
     */
    public record Concatenations(Map<String, List<SourceColumn>> byHeader, List<ColumnEquality> equalities,
                                 Map<String, String> codeValueTrace, boolean setOperation,
                                 Set<String> changedHeaders) {

        public static final Concatenations NONE = new Concatenations(Map.of(), List.of());

        public Concatenations {
            byHeader = byHeader == null ? Map.of() : byHeader;
            equalities = equalities == null ? List.of() : equalities;
            codeValueTrace = codeValueTrace == null ? Map.of() : codeValueTrace;
            changedHeaders = changedHeaders == null ? Set.of() : changedHeaders;
        }

        public Concatenations(Map<String, List<SourceColumn>> byHeader, List<ColumnEquality> equalities,
                              Map<String, String> codeValueTrace, boolean setOperation) {
            this(byHeader, equalities, codeValueTrace, setOperation, Set.of());
        }

        public Concatenations(Map<String, List<SourceColumn>> byHeader, List<ColumnEquality> equalities,
                              Map<String, String> codeValueTrace) {
            this(byHeader, equalities, codeValueTrace, false);
        }

        public Concatenations(Map<String, List<SourceColumn>> byHeader, List<ColumnEquality> equalities) {
            this(byHeader, equalities, Map.of(), false);
        }
    }

    /**
     * 한정자 없는 컬럼의 소속을 스키마로 가린다. 후보 중 그 컬럼을 가진 테이블이 하나뿐일 때만 그 이름,
     * 아니면 {@code null}.
     */
    @FunctionalInterface
    public interface ColumnOwner {
        String tableOf(String column, List<String> candidateTables);

        ColumnOwner NONE = (column, candidates) -> null;
    }

    /**
     * 한 SELECT 의 FROM·JOIN 자리.
     *
     * @param keys   자리 키를 FROM·JOIN 순서대로 — {@code *} 가 이 순서로 펼친다
     * @param tables 실테이블 자리의 한정자(소문자) → 실테이블 이름
     */
    private record Sources(List<String> keys, Map<String, String> tables) {

        /** 자리가 실테이블 하나뿐일 때만 그 이름 — 한정자 없는 컬럼의 소속은 그때만 단정된다. */
        String soleTable() {
            return keys.size() == 1 ? tables.get(keys.get(0)) : null;
        }
    }

    private static final Sources NO_SOURCES = new Sources(List.of(), Map.of());

    /** Masking 모드에서 되짚지 못한 자리. */
    private static final ColumnTrace UNTRACED = new ColumnTrace(null, null, true);

    /**
     * 되짚기 한 번의 방식.
     *
     * @param strict Masking 모드 — 함수·CASE 를 거친 자리는 값이 변환된 것으로 보고, 파생 테이블 안에서 변환된
     *               컬럼도 바깥에 <b>변환된 채</b> 보인다(없는 것으로 치면 바깥 별칭이 실컬럼처럼 되짚힌다)
     * @param infers 역매핑 추론 — searched CASE 도 되짚는다({@link #extractCodeValueTrace})
     * @param lineage 적재 계보({@link #extractLineage}) — CASE 는 simple 이라도 값이 변환된 것으로 보고, 파생 테이블 안에서
     *                변환되거나 되짚지 못한 컬럼은 Masking 모드처럼 바깥에 변환된 채 보인다. 함수는 PLAIN 처럼 되짚는다.
     *                {@code infers} 와 함께면 조립 결과의 역매핑이다({@link #extractAssembly})
     * @param pieces 이어 붙인 조각 — {@code lineage} 에 더해 함수를 거친 자리도 값이 변환된 것으로 본다. 컬럼 하나에 빈 문자열을
     *               붙인 것은 Masking 모드와 달리 그 컬럼이다
     */
    private record Walk(boolean strict, boolean infers, boolean lineage, boolean pieces) {

        static final Walk PLAIN = new Walk(false, false, false, false);
        static final Walk MASKING = new Walk(true, false, false, false);
        static final Walk INFER = new Walk(false, true, false, false);
        static final Walk LINEAGE = new Walk(false, false, true, false);
        static final Walk ASSEMBLY = new Walk(false, true, true, false);
        static final Walk PIECES = new Walk(false, false, true, true);

        /** 변환되거나 되짚지 못한 자리를 문맥에 남긴다 — 빼면 바깥 별칭이 같은 이름의 실컬럼으로 되짚힌다. */
        boolean keepsTransformed() {
            return strict || lineage;
        }

        /** 무엇을 내는지 모르는 자리의 컬럼. {@code null} 이면 그 자리를 넣지 않고 이름 그대로 읽는다. */
        ColumnTrace unknownOutput() {
            return strict ? UNTRACED : null;
        }
    }

    public static Map<String, String> extract(Expression parsed) {
        return collect(trace(parsed));
    }

    /**
     * Masking 판정용 — 맨 컬럼(캐스트·파생 테이블 pass-through 포함)만 되짚고, 함수·CASE·윈도우·이어 붙이기를 거친 자리는
     * 빈 문자열로 싣는다. 빈 문자열은 "되짚지 못한 파생식" 이고, 표에 없는 헤더(실테이블의 {@code SELECT *})와 다르다 —
     * 없는 헤더는 Masking 이 이름 그대로 민감 컬럼에 맞춰 보지만, 파생식 별칭이 민감 컬럼과 같은 이름이면 그 컬럼의
     * Masking Format 이 변환된 값에 걸려 원본이 드러난다.
     */
    public static Map<String, String> extractForMasking(Expression parsed) {
        Map<String, String> result = new LinkedHashMap<>();
        trace(parsed, true).forEach((alias, trace) -> {
            if (!ANY_OTHER_COLUMN.equals(alias)) {
                result.put(alias, trace.aggregated() || trace.sourceColumn() == null ? "" : trace.sourceColumn());
            }
        });
        return result;
    }

    /**
     * {@link #extractForMasking(Expression)} 에 실테이블의 {@code *} 가 내는 컬럼을 제 물리 컬럼으로 더한다. {@code * REPLACE}·
     * 열 목록처럼 이름과 값의 짝을 바꾸는 꼴이나 무엇을 내는지 모르는 자리가 섞였으면 더하지 않는다 — 같은 이름의 다른 값이 그
     * 물리 컬럼으로 통한다.
     *
     * @param tables 실테이블 이름(소문자, 한정자 없음) → 그 물리 컬럼들. 여기 없는 컬럼은 싣지 않는다
     */
    public static Map<String, String> extractForMasking(Expression parsed, Map<String, Set<String>> tables) {
        if (parsed == null || !projectsStar(parsed) || rebindsNames(parsed)) {
            return extractForMasking(parsed);
        }
        Map<String, Map<String, ColumnTrace>> context = new LinkedHashMap<>();
        tables.forEach((table, columns) -> {
            Map<String, ColumnTrace> traces = new LinkedHashMap<>();
            columns.forEach(column -> traces.put(column.toLowerCase(Locale.ROOT), new ColumnTrace(column, null, false)));
            context.put(table, traces);
        });
        Map<String, ColumnTrace> traced = traceSelect(parsed, context, 0, Walk.MASKING);
        if (hasUnknownOutputs(traced)) {
            return extractForMasking(parsed);
        }
        Map<String, String> result = new LinkedHashMap<>();
        traced.forEach((alias, trace) -> result.put(alias,
                trace.aggregated() || trace.sourceColumn() == null ? "" : trace.sourceColumn()));
        return result;
    }

    /**
     * 적재를 읽는 조립 문장의 {@code *} 를 펼친 Masking 되짚기 — 결과 헤더(소문자) → 물리 컬럼, 되짚지 못하면 빈 문자열.
     * {@code *} 로 컬럼을 내는 SELECT 가 없으면 비어 있다({@link #extractForMasking} 이 헤더를 다 안다).
     *
     * <p>이름이 같은 자리가 여럿이면 물리 컬럼까지 같아야 되짚은 것이다. {@code * REPLACE}·열 목록({@code t(a, b)})·PIVOT 처럼
     * 컬럼 이름과 값의 짝을 바꾸는 꼴이 있으면 문장이 짚는 이름을 모두 되짚지 못한 것으로 둔다.
     *
     * @param loads 적재 이름(소문자) → 그 적재의 컬럼(소문자) → 물리 컬럼. 추출이 되짚지 못한 컬럼은 빈 문자열
     */
    public static Map<String, String> extractLoadStars(Expression parsed, Map<String, Map<String, String>> loads) {
        Map<String, String> result = new LinkedHashMap<>();
        if (parsed == null || !projectsStar(parsed)) {
            return result;
        }
        Map<String, Map<String, ColumnTrace>> context = new LinkedHashMap<>();
        loads.forEach((load, columns) -> {
            Map<String, ColumnTrace> traces = new LinkedHashMap<>();
            columns.forEach((column, origin) -> {
                traces.put(column, origin.isEmpty() ? UNTRACED : new ColumnTrace(origin, null, false));
                // 되짚기에 끝내 나오지 않는 적재 컬럼(깊이 상한)이 이름으로 판정되지 않게 먼저 비워 둔다.
                result.put(column, "");
            });
            context.put(load, traces);
        });
        traceSelect(parsed, context, 0, Walk.MASKING).forEach((alias, trace) -> result.put(alias,
                trace.aggregated() || trace.sourceColumn() == null ? "" : trace.sourceColumn()));
        if (rebindsNames(parsed)) {
            result.replaceAll((header, origin) -> "");
            for (Identifier identifier : parsed.findAll(Identifier.class)) {
                if (identifier.name() != null) {
                    result.put(identifier.name().toLowerCase(Locale.ROOT), "");
                }
            }
        }
        return result;
    }

    /**
     * 적재를 읽는 조립 문장의 {@code *} 를 펼친 역매핑 되짚기 — 결과 헤더(소문자) → {@code loads} 가 그 적재 컬럼에 준 출처, 값이
     * 바뀌었거나 출처가 없거나 같은 이름의 자리들이 다른 출처를 가리키면 빈 문자열. {@code *} 로 컬럼을 내는 SELECT 가 없으면
     * 비어 있고({@link #extractAssembly} 가 헤더를 다 안다), {@code loads} 의 컬럼으로 되짚지 못한 헤더는 싣지 않는다.
     *
     * @param loads 적재 이름(소문자) → 그 적재의 컬럼(소문자) → 출처. 출처가 같은지는 이 문자열로 가른다. 출처 없는 컬럼은 빈 문자열
     */
    public static Map<String, String> extractAssemblyStars(Expression parsed, Map<String, Map<String, String>> loads) {
        Map<String, String> result = new LinkedHashMap<>();
        if (parsed == null || !projectsStar(parsed)) {
            return result;
        }
        Map<String, Map<String, ColumnTrace>> context = new LinkedHashMap<>();
        loads.forEach((load, columns) -> {
            Map<String, ColumnTrace> traces = new LinkedHashMap<>();
            columns.forEach((column, origin) ->
                    traces.put(column, origin.isEmpty() ? UNTRACED : new ColumnTrace(origin, load, false)));
            context.put(load, traces);
        });
        traceSelect(parsed, context, 0, Walk.ASSEMBLY).forEach((alias, trace) -> {
            if (trace.aggregated()) {
                result.put(alias, "");
            } else if (trace.sourceColumn() != null && trace.sourceTable() != null
                    && loads.containsKey(trace.sourceTable().toLowerCase(Locale.ROOT))) {
                // 소속이 loads 밖이면(조립 함수의 계산 표) 원본 컬럼 자리가 출처가 아니라 적재 컬럼 이름이다.
                result.put(alias, trace.sourceColumn());
            }
        });
        return result;
    }

    private static boolean projectsStar(Expression parsed) {
        for (Select select : parsed.findAll(Select.class)) {
            for (Expression projection : select.projections()) {
                if (projection instanceof Star
                        || projection instanceof Column column && column.node("this") instanceof Star) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean rebindsNames(Expression parsed) {
        return parsed.findAll(Star.class).stream()
                        .anyMatch(star -> !star.list("rename").isEmpty() || !star.list("replace").isEmpty())
                || parsed.findAll(TableAlias.class).stream().anyMatch(alias -> !alias.list("columns").isEmpty())
                || parsed.findAll(Table.class).stream().anyMatch(table -> !table.list("pivots").isEmpty())
                || parsed.findAll(Subquery.class).stream().anyMatch(query -> !query.list("pivots").isEmpty());
    }

    /**
     * Code Mapping 역매핑만 읽는 추론 — {@link #extract} 가 되짚지 못한 searched CASE 중 THEN·ELSE 갈래가 상수이거나
     * 모두 같은 컬럼 하나로 되짚히는 결과 컬럼만 그 컬럼으로 싣는다. 컬럼 갈래가 하나도 없거나 다른 컬럼·계산식이 섞이면
     * 정하지 않는다. 역매핑은 이 표를 {@link #extract} 위에 덮어 읽는다. 다른 호출자(Masking·Column Label·계보)는 이것을
     * 읽지 않는다 — 추론이지 계보가 아니다.
     */
    public static Map<String, String> extractCodeValueTrace(Expression parsed) {
        Map<String, String> result = new LinkedHashMap<>();
        if (parsed == null) {
            return result;
        }
        Map<String, String> plain = extract(parsed);
        // 추론이 바꾼 자리만 싣는다. 안쪽 CASE 를 바깥이 부르면 plain 은 그 별칭 이름 그대로(identity)를 주므로
        // "plain 에 없는 것" 이 아니라 "plain 과 다른 것" 이다.
        traceSelect(parsed, Map.of(), 0, Walk.INFER).forEach((alias, trace) -> {
            if (!trace.aggregated() && trace.sourceColumn() != null
                    && !trace.sourceColumn().equalsIgnoreCase(plain.get(alias))) {
                result.put(alias, trace.sourceColumn());
            }
        });
        return result;
    }

    /**
     * 적재 계보용 — {@link #extract} 와 달리 simple CASE 도 되짚지 않는다. 값이 THEN 갈래라 대상 컬럼의 코드가 아니어서,
     * 계보로 남기면 조립 결과의 역매핑이 대상 컬럼의 사전으로 엉뚱한 라벨을 단다.
     */
    public static Map<String, String> extractLineage(Expression parsed) {
        return collect(parsed == null ? Map.of() : traceSelect(parsed, Map.of(), 0, Walk.LINEAGE));
    }

    /**
     * 조립 결과의 역매핑용 — 결과 헤더(소문자) → 적재 컬럼과 그 적재표. {@link #extractLineage} 처럼 simple CASE 를 되짚지 않되
     * searched CASE 는 {@link #extractCodeValueTrace} 의 추론을 함께 싣는다. 집계·윈도우·CASE 로 값이 바뀐 헤더는 빼지 않고
     * 컬럼을 빈 문자열로 싣는다 — 빼면 역매핑이 그 헤더 이름으로 적재 계보나 사전을 찾아 집계값에 코드명을 단다.
     */
    public static Map<String, SourceColumn> extractAssembly(Expression parsed) {
        Map<String, SourceColumn> result = new LinkedHashMap<>();
        if (parsed == null) {
            return result;
        }
        traceSelect(parsed, Map.of(), 0, Walk.ASSEMBLY).forEach((alias, trace) -> {
            if (trace.aggregated()) {
                result.put(alias, new SourceColumn(null, ""));
            } else if (trace.sourceColumn() != null) {
                result.put(alias, new SourceColumn(trace.sourceTable(), trace.sourceColumn()));
            }
        });
        return result;
    }

    /**
     * 결과 열마다 그 값이 온 원본 컬럼 — {@link #extract} 와 같은 규칙으로 되짚되 헤더 이름이 아니라 projection 의 자리로 찾아,
     * 별칭 없는 식({@code SELECT TRIM(ym)})도 되짚는다. {@code *} 가 낸 열과, projection 수가 결과 열 수와 맞지 않는 문장의
     * 열은 자리를 알 수 없어 헤더 이름으로 찾는다.
     *
     * @param headers 결과 헤더를 순서대로
     * @return {@code headers} 와 같은 길이. 되짚지 못한 열은 {@code null}
     */
    public static List<SourceColumn> extractByPosition(Expression parsed, List<String> headers) {
        List<ColumnTrace> outputs = new ArrayList<>();
        Map<String, ColumnTrace> byName = parsed == null ? Map.of()
                : traceSelect(parsed, Map.of(), 0, Walk.PLAIN, outputs);
        int width = headers.size();
        int leading = outputs.indexOf(null);
        int trailing = 0;
        if (leading < 0) {
            leading = outputs.size() == width ? width : 0;
        } else {
            trailing = outputs.size() - 1 - outputs.lastIndexOf(null);
            if (leading + trailing > width) {
                leading = 0;
                trailing = 0;
            }
        }
        List<SourceColumn> result = new ArrayList<>(width);
        for (int i = 0; i < width; i++) {
            ColumnTrace trace;
            if (i < leading) {
                trace = outputs.get(i);
            } else if (i >= width - trailing) {
                trace = outputs.get(outputs.size() - (width - i));
            } else {
                String header = headers.get(i);
                trace = header == null ? null : byName.get(header.toLowerCase(Locale.ROOT));
            }
            result.add(trace == null || trace.aggregated() || trace.sourceColumn() == null ? null
                    : new SourceColumn(trace.sourceTable(), trace.sourceColumn()));
        }
        return result;
    }

    private static Map<String, String> collect(Map<String, ColumnTrace> traces) {
        Map<String, String> result = new LinkedHashMap<>();
        traces.forEach((alias, trace) -> {
            if (!trace.aggregated() && trace.sourceColumn() != null) {
                result.put(alias, trace.sourceColumn());
            }
        });
        return result;
    }

    /**
     * 최외곽 SELECT 의 별칭 → 이어 붙인 원본 컬럼들(순서대로). 컬럼 둘 이상을 {@code ||}·{@code +}·
     * {@code CONCAT} 으로 이어 붙인 자리만 싣는다. 사이에 낀 문자열 리터럴은 조각이 아니다 — 값에 이미 들어 있다.
     *
     * <p>조각 하나라도 맨 컬럼(캐스트 포함)이 아니면 그 자리는 싣지 않는다 — {@code RIGHT('00'+x, 2)} 처럼 값을
     * 바꾸는 식이 끼면 이어 붙인 값이 원본 컬럼들의 값이 아니다. 그 식이 캐스트나 파생 테이블·CTE 안에 있으면 조각마다
     * {@code SourceColumn(null, "")} 로 싣는다 — 빼면 역매핑이 그 헤더 이름으로 사전을 찾는다.
     */
    public static Map<String, List<SourceColumn>> extractConcatenations(Expression parsed, ColumnOwner owner) {
        Map<String, List<SourceColumn>> result = new LinkedHashMap<>();
        ColumnOwner resolve = owner == null ? ColumnOwner.NONE : owner;
        Map<String, ColumnTrace> pieces = tracePieces(parsed);
        trace(parsed).forEach((alias, plain) -> {
            if (plain.aggregated() || plain.parts() == null) {
                return;
            }
            ColumnTrace trace = pieces.get(alias);
            if (trace == null || trace.aggregated() || trace.parts() == null) {
                result.put(alias, Collections.nCopies(plain.parts().size(), new SourceColumn(null, "")));
                return;
            }
            List<SourceColumn> parts = new ArrayList<>(trace.parts().size());
            for (ColumnTrace part : trace.parts()) {
                parts.add(new SourceColumn(tableOf(part, resolve), part.sourceColumn()));
            }
            result.put(alias, List.copyOf(parts));
        });
        return result;
    }

    /**
     * 값이 함수·CASE·집계·윈도우를 거친 결과 헤더(소문자). {@link #extractLineage} 는 {@code NVL(x,0)} 을 위해 함수를 지나
     * 되짚으므로, 적재 컬럼을 이어 붙인 조각으로 쓸 수 있는지는 이것으로 가른다.
     */
    public static Set<String> extractChangedHeaders(Expression parsed) {
        Set<String> result = new LinkedHashSet<>();
        tracePieces(parsed).forEach((alias, trace) -> {
            if (trace.aggregated()) {
                result.add(alias);
            }
        });
        return result;
    }

    private static Map<String, ColumnTrace> tracePieces(Expression parsed) {
        return parsed == null ? Map.of() : traceSelect(parsed, Map.of(), 0, Walk.PIECES);
    }

    /**
     * 문장 안의 모든 SELECT 에서 {@code AND} 로만 이어진 ON·WHERE 조건 중 {@code 컬럼 = 컬럼} 을 모은다.
     * 두 컬럼 다 실테이블 소속이 정해진 것만 싣는다 — 파생 테이블·CTE 를 거친 컬럼은 싣지 않는다.
     *
     * <p>{@code OR} 아래의 등식은 모든 행에서 성립하지 않아 싣지 않는다.
     */
    public static List<ColumnEquality> extractColumnEqualities(Expression parsed, ColumnOwner owner) {
        return equalities(parsed, owner, null);
    }

    /**
     * SL join 조각용 — 조각의 ON 은 FROM 에 없는 테이블(join 의 왼쪽)을 부르므로, 문맥에 없는 한정자를 그 이름의
     * 테이블로 읽는다. {@code placeholderTable} 은 조각을 감싸느라 넣은 자리표시자라 싣지 않는다.
     */
    public static List<ColumnEquality> extractFragmentEqualities(Expression parsed, String placeholderTable) {
        List<ColumnEquality> all = equalities(parsed, ColumnOwner.NONE, placeholderTable == null ? "" : placeholderTable);
        List<ColumnEquality> result = new ArrayList<>(all.size());
        for (ColumnEquality equality : all) {
            if (!equality.left().table().equalsIgnoreCase(placeholderTable)
                    && !equality.right().table().equalsIgnoreCase(placeholderTable)) {
                result.add(equality);
            }
        }
        return result;
    }

    // fragmentPlaceholder 가 null 이면 문장 모드 — 문맥에 없는 한정자는 소속을 단정할 수 없다.
    private static List<ColumnEquality> equalities(Expression parsed, ColumnOwner owner, String fragmentPlaceholder) {
        List<ColumnEquality> result = new ArrayList<>();
        if (parsed == null) {
            return result;
        }
        ColumnOwner resolve = owner == null ? ColumnOwner.NONE : owner;
        for (Select select : parsed.findAll(Select.class)) {
            Map<String, String> tables = new LinkedHashMap<>();
            boolean derived = collectRealTables(select, tables);
            List<Expression> conditions = new ArrayList<>();
            Where where = select.where();
            if (where != null) {
                conditions.add(where.node("this"));
            }
            for (Expression node : select.joins()) {
                conditions.add(((Join) node).on());
            }
            for (Expression condition : conditions) {
                List<Expression> conjuncts = new ArrayList<>();
                splitAnd(condition, conjuncts);
                for (Expression conjunct : conjuncts) {
                    if (conjunct instanceof EQ eq
                            && unparen(eq.left()) instanceof Column left
                            && unparen(eq.right()) instanceof Column right) {
                        SourceColumn l = ownColumn(left, tables, derived, resolve, fragmentPlaceholder != null);
                        SourceColumn r = ownColumn(right, tables, derived, resolve, fragmentPlaceholder != null);
                        if (l != null && r != null) {
                            result.add(new ColumnEquality(l, r));
                        }
                    }
                }
            }
        }
        return result;
    }

    private static String tableOf(ColumnTrace part, ColumnOwner owner) {
        if (part.sourceTable() != null) {
            return part.sourceTable();
        }
        return part.candidateTables().isEmpty() ? null
                : owner.tableOf(part.sourceColumn(), part.candidateTables());
    }

    /** FROM·JOIN 의 실테이블을 한정자(소문자) → 이름으로 담는다. 파생 자리가 하나라도 있으면 {@code true}. */
    private static boolean collectRealTables(Select select, Map<String, String> tables) {
        boolean derived = false;
        List<Expression> sources = new ArrayList<>();
        if (select.from() != null) {
            sources.add(select.from().node("this"));
        }
        for (Expression node : select.joins()) {
            sources.add(((Join) node).target());
        }
        for (Expression source : sources) {
            if (source instanceof Table table && table.name() != null && !table.name().isBlank()) {
                tables.put(table.aliasOrName().toLowerCase(Locale.ROOT), table.name());
            } else if (source != null) {
                derived = true;
            }
        }
        return derived;
    }

    private static SourceColumn ownColumn(Column column, Map<String, String> tables, boolean derived,
                                          ColumnOwner owner, boolean qualifierNamesTable) {
        String name = column.name();
        if (name == null || name.isBlank()) {
            return null;
        }
        String qualifier = column.qualifier();
        if (qualifier != null && !qualifier.isBlank()) {
            // 문맥에 없는 한정자는 CTE·파생 테이블이거나 바깥 SELECT 의 것이다 — 소속을 단정할 수 없다.
            String table = tables.get(qualifier.toLowerCase(Locale.ROOT));
            if (table == null && qualifierNamesTable) {
                table = qualifier;
            }
            return table == null ? null : new SourceColumn(table, name);
        }
        if (derived) {
            return null;
        }
        List<String> candidates = List.copyOf(new LinkedHashSet<>(tables.values()));
        if (candidates.size() == 1) {
            return new SourceColumn(candidates.get(0), name);
        }
        String table = candidates.isEmpty() ? null : owner.tableOf(name, candidates);
        return table == null ? null : new SourceColumn(table, name);
    }

    private static void splitAnd(Expression node, List<Expression> out) {
        Expression inner = unparen(node);
        if (inner instanceof And and) {
            splitAnd(and.left(), out);
            splitAnd(and.right(), out);
        } else if (inner != null) {
            out.add(inner);
        }
    }

    private static Expression unparen(Expression node) {
        return node == null ? null : node.unnest();
    }

    /**
     * 최외곽 SELECT 의 projection 별칭 → 그 값이 온 실테이블. 소속을 단정한 자리만 싣는다.
     *
     * <p>{@link #extract} 와 달리 집계·윈도우를 거친 자리도 싣는다 — 값은 변환됐어도 그 컬럼이 어느
     * 테이블의 것인지는 그대로라서다({@code SUM(c.amt) AS amt}).
     */
    public static Map<String, String> extractTables(Expression parsed) {
        Map<String, String> result = new LinkedHashMap<>();
        trace(parsed).forEach((alias, trace) -> {
            if (trace.sourceTable() != null) {
                result.put(alias, trace.sourceTable());
            }
        });
        return result;
    }

    /**
     * {@code *}·{@code t.*} 로 컬럼 전부를 내는 실테이블 이름(쓰인 그대로) — 최외곽만이 아니라 문장 안 어느 SELECT 든.
     * 되짚기는 실테이블의 컬럼 목록을 몰라 그 자리를 비워 두므로, 문장이 무엇을 읽는지 물어야 하는 쪽은 이 표들을 "모든
     * 컬럼을 읽는다"로 따로 본다. 안쪽 SELECT 의 {@code *} 가 결과까지 닿는지는 가리지 않는다(과하게 싣는 쪽) — 값을 읽지 않는
     * {@code EXISTS (SELECT * …)} 만 뺀다.
     */
    public static Set<String> extractStarTables(Expression parsed) {
        Set<String> result = new LinkedHashSet<>();
        if (parsed == null) {
            return result;
        }
        Set<String> cteNames = new HashSet<>();
        for (CTE cte : parsed.findAll(CTE.class)) {
            String name = cteNameOf(cte);
            if (name != null && !name.isBlank()) {
                cteNames.add(name.toLowerCase(Locale.ROOT));
            }
        }
        for (Select select : parsed.findAll(Select.class)) {
            if (select.parent() instanceof Exists) {
                continue;
            }
            List<Table> tables = new ArrayList<>();
            From from = select.from();
            if (from != null) {
                collectTables(from.node("this"), tables);
            }
            for (Expression join : select.joins()) {
                collectTables(((Join) join).target(), tables);
            }
            for (Expression projection : select.projections()) {
                String qualifier;
                if (projection instanceof Star) {
                    qualifier = null;
                } else if (projection instanceof Column column && column.node("this") instanceof Star) {
                    qualifier = column.qualifier();
                } else {
                    continue;
                }
                for (Table table : tables) {
                    String name = table.name();
                    if (name == null || name.isBlank()
                            || cteNames.contains(name.toLowerCase(Locale.ROOT)) && !insideCteNamed(table, name)) {
                        continue;
                    }
                    if (qualifier == null || qualifier.isBlank() || qualifier.equalsIgnoreCase(table.aliasOrName())) {
                        result.add(name);
                    }
                }
            }
        }
        return result;
    }

    // 괄호로 묶은 조인 (a JOIN b) 의 테이블까지 — 인라인뷰의 것은 그 안쪽 SELECT 가 따로 본다.
    private static void collectTables(Expression source, List<Table> tables) {
        if (source instanceof Table table) {
            tables.add(table);
        } else if (source instanceof Subquery subquery && !isQuery(subquery.node("this"))) {
            collectTables(subquery.node("this"), tables);
        }
        if (source != null) {
            for (Expression join : source.list("joins")) {
                collectTables(((Join) join).target(), tables);
            }
        }
    }

    // WITH emp AS (SELECT * FROM emp) — 본문 안의 emp 는 그 CTE 가 아니라 실테이블이다.
    private static boolean insideCteNamed(Table table, String name) {
        for (Expression at = table.parent(); at != null; at = at.parent()) {
            if (at instanceof CTE cte && name.equalsIgnoreCase(cteNameOf(cte))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 결과 헤더 중 {@code maskingTrace} 에 없는 것이 전부 실테이블 {@code *} 의 물리 컬럼인가 — 그렇다면 그 헤더의 이름이 곧
     * 물리 컬럼명이다. 집합연산, 별칭 없는 식(헤더 이름을 DBMS 가 정한다), 실테이블·파생 테이블이 아닌 FROM 자리, 되짚기 깊이를
     * 넘는 SELECT 가 결과에 닿을 수 있으면 아니라고 답한다 — 그 헤더들도 표에서 빠진다.
     *
     * <p>{@code maskingTrace} 가 이 문장의 {@link #extractForMasking} 과 다르면 아니라고 답한다 — 분석이 실패하면 표가 비어
     * 오고, 그 표를 믿으면 파생식 별칭까지 이름으로 판정된다.
     */
    public static boolean leavesOutOnlyStarColumns(Expression parsed, Map<String, String> maskingTrace) {
        return parsed != null && leavesOutOnlyStarColumns(parsed, 0) && extractForMasking(parsed).equals(maskingTrace);
    }

    // 깊이는 traceSelect 와 같게 센다 — 그 깊이를 넘은 SELECT 는 되짚기에서 통째로 빠진다.
    private static boolean leavesOutOnlyStarColumns(Expression node, int depth) {
        if (node == null || depth > MAX_DEPTH) {
            return false;
        }
        if (node instanceof Subquery subquery) {
            return leavesOutOnlyStarColumns(subquery.node("this"), depth + 1);
        }
        if (!(node instanceof Select select)) {
            return false;
        }
        Expression with = select.node("with");
        if (with != null) {
            for (Expression cte : with.list("expressions")) {
                if (!leavesOutOnlyStarColumns(cte.node("this"), depth + 1)) {
                    return false;
                }
            }
        }
        List<Expression> sources = new ArrayList<>();
        From from = select.from();
        if (from != null) {
            sources.add(from.node("this"));
        }
        for (Expression join : select.joins()) {
            sources.add(((Join) join).target());
        }
        for (Expression source : sources) {
            if (source != null && !source.list("pivots").isEmpty()) {
                return false; // PIVOT·UNPIVOT 이 만든 컬럼은 이름이 같아도 물리 컬럼이 아니다
            }
            if (source instanceof Subquery subquery) {
                if (!leavesOutOnlyStarColumns(subquery.node("this"), depth + 1)) {
                    return false;
                }
            } else if (!(source instanceof Table table) || table.identifier() == null
                    || table.name() == null || table.name().isBlank()) {
                // 표 함수(FROM t, upper(t.ssn) AS x)도 Table 이고 name() 은 함수 이름이다 — 그 헤더는 물리 컬럼명이 아니다.
                return false;
            }
        }
        for (Expression projection : select.projections()) {
            if (projection instanceof Star
                    || projection instanceof Column column && column.node("this") instanceof Star) {
                continue;
            }
            String name = projection instanceof Alias alias ? aliasName(alias.node("alias"))
                    : projection instanceof Column column ? column.name() : null;
            if (name == null || name.isBlank()) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, ColumnTrace> trace(Expression parsed) {
        return trace(parsed, false);
    }

    /** @param strict Masking 모드({@link Walk#strict}) */
    private static Map<String, ColumnTrace> trace(Expression parsed, boolean strict) {
        return parsed == null ? Map.of() : traceSelect(parsed, Map.of(), 0, strict ? Walk.MASKING : Walk.PLAIN);
    }

    private static Map<String, ColumnTrace> traceSelect(Expression node,
                                                        Map<String, Map<String, ColumnTrace>> context,
                                                        int depth, Walk walk) {
        return traceSelect(node, context, depth, walk, null);
    }

    /**
     * @param outputs {@code null} 이 아니면 최외곽 projection 의 되짚기를 자리 순서대로 담는다 — 되짚지 못한 식은
     *                {@link #UNTRACED}, 몇 열을 내는지 모르는 자리({@code *})는 {@code null}
     */
    private static Map<String, ColumnTrace> traceSelect(Expression node,
                                                        Map<String, Map<String, ColumnTrace>> context,
                                                        int depth, Walk walk, List<ColumnTrace> outputs) {
        if (node == null || depth > MAX_DEPTH) {
            return unknownOutputs(walk.unknownOutput());
        }
        if (node instanceof SetOperation setOperation) {
            // 집합 연산의 헤더는 첫 갈래가 정한다. 문장 머리의 WITH 는 첫 SELECT 가 아니라 집합 연산에 붙는다.
            Map<String, Map<String, ColumnTrace>> local = new LinkedHashMap<>(context);
            registerCtes(setOperation, local, walk.unknownOutput(), body -> traceSelect(body, local, depth + 1, walk));
            return traceSelect(setOperation.left(), local, depth + 1, walk, outputs);
        }
        if (node instanceof Subquery subquery) {
            return traceSelect(subquery.node("this"), context, depth + 1, walk, outputs);
        }
        if (!(node instanceof Select select)) {
            return unknownOutputs(walk.unknownOutput());
        }

        Map<String, Map<String, ColumnTrace>> local = new LinkedHashMap<>(context);
        Function<Expression, Map<String, ColumnTrace>> traceBody = body -> traceSelect(body, local, depth + 1, walk);
        registerCtes(select, local, walk.unknownOutput(), traceBody);
        Sources fromSources = registerFromSources(select, local, walk.unknownOutput(), traceBody);

        Map<String, ColumnTrace> result = new LinkedHashMap<>();
        Function<Expression, ColumnTrace> traceValue =
                value -> traceExpression(value, local, fromSources, depth + 1, walk);
        for (Expression projection : select.projections()) {
            if (outputs != null) {
                ColumnTrace output = traceValue.apply(
                        projection instanceof Alias alias ? alias.node("this") : projection);
                outputs.add(hasUnknownWidth(projection) ? null : output == null ? UNTRACED : output);
            }
            if (projection instanceof Star star) {
                expandStar(star, fromSources.keys(), local, result, walk, traceValue);
                continue;
            }
            String aliasName;
            Expression inner;
            if (projection instanceof Alias alias) {
                aliasName = aliasName(alias.node("alias"));
                inner = alias.node("this");
            } else if (projection instanceof Column column) {
                if (column.node("this") instanceof Star star) {
                    // `t.*` — 헤더 하나가 아니라 그 자리의 컬럼 전부다
                    expandStar(star, starSources(column, fromSources.keys()), local, result, walk, traceValue);
                    continue;
                }
                aliasName = column.name();
                inner = column;
            } else {
                continue;
            }
            if (aliasName == null || aliasName.isBlank()) {
                continue;
            }
            ColumnTrace trace = traceValue.apply(inner);
            if (trace == null && walk.infers() && !changesValue(inner)) {
                // 상수·스칼라 서브쿼리처럼 집계·윈도우·CASE 가 없는 식은 되짚지 못한 채로 둔다 — 이름으로 찾는 길이 남는다.
                continue;
            }
            if (walk.keepsTransformed()) {
                // 되짚지 못한 projection 도 자리는 남긴다 — 파생 테이블의 이 별칭을 바깥이 부르면 "변환된 값" 이지
                // 실테이블의 같은 이름 컬럼이 아니다.
                putStrict(result, aliasName.toLowerCase(Locale.ROOT), trace == null ? UNTRACED : trace);
            } else if (trace != null) {
                result.put(aliasName.toLowerCase(Locale.ROOT), trace);
            }
        }
        return result;
    }

    /**
     * Masking 모드의 헤더 충돌 — 판정은 헤더 이름으로 찾으므로 같은 이름의 두 자리를 가를 수 없다. 원천이
     * 다르면 어느 쪽이 이겨도 다른 쪽이 그 판정으로 나가니, 그 이름은 되짚지 못한 것으로 둔다.
     */
    private static void putStrict(Map<String, ColumnTrace> result, String key, ColumnTrace trace) {
        ColumnTrace earlier = result.get(key);
        boolean sameSource = earlier != null && !earlier.aggregated() && !trace.aggregated()
                && earlier.parts() == null && trace.parts() == null
                && earlier.sourceColumn() != null && earlier.sourceColumn().equalsIgnoreCase(trace.sourceColumn());
        result.put(key, earlier == null || sameSource ? trace : UNTRACED);
    }

    /**
     * {@code *} 는 헤더 하나가 아니라 그 자리의 컬럼 전부다 — 자리의 표를 그대로 펼친다.
     * <b>실테이블은 문맥에 표가 없어 아무것도 나오지 않는다</b>(컬럼 목록을 모른다 — 없는 것은
     * 비워 두지 추측하지 않는다).
     *
     * <p>앞 소스가 이긴다 — 한정자 없는 컬럼 되짚기가 문맥을 훑는 순서와 같게 둔다.
     */
    private static void expandStar(Star star, List<String> sources,
                                   Map<String, Map<String, ColumnTrace>> context,
                                   Map<String, ColumnTrace> result, Walk walk,
                                   Function<Expression, ColumnTrace> traceValue) {
        // EXCLUDE 로 뺀 컬럼은 결과에 없다 — 남겨 두면 같은 이름의 다른 자리와 부딪혀 그 자리까지 되짚지 못한 것이 된다.
        Set<String> excluded = new HashSet<>();
        for (Expression except : star.list("except")) {
            String name = except instanceof Column column ? column.name() : aliasName(except);
            if (name != null) {
                excluded.add(name.toLowerCase(Locale.ROOT));
            }
        }
        Map<String, String> renamed = new HashMap<>();
        if (walk.lineage()) {
            // REPLACE 는 이름을 두고 값을 바꾸고 RENAME 은 값을 두고 이름을 바꾼다 — 자리의 표 그대로 펼치면 바뀐 값이 원본으로 읽힌다.
            for (Expression replace : star.list("replace")) {
                String name = aliasName(replace.node("alias"));
                if (name != null) {
                    ColumnTrace trace = traceValue.apply(replace.node("this"));
                    excluded.add(name.toLowerCase(Locale.ROOT));
                    putStrict(result, name.toLowerCase(Locale.ROOT), trace == null ? UNTRACED : trace);
                }
            }
            for (Expression rename : star.list("rename")) {
                String name = aliasName(rename.node("alias"));
                if (name != null && rename.node("this") instanceof Column column) {
                    renamed.put(column.name().toLowerCase(Locale.ROOT), name.toLowerCase(Locale.ROOT));
                }
            }
        }
        for (String key : sources) {
            Map<String, ColumnTrace> source = context.get(key);
            if (source == null) {
                continue;
            }
            for (Map.Entry<String, ColumnTrace> entry : source.entrySet()) {
                if (excluded.contains(entry.getKey())) {
                    continue;
                }
                if (walk.keepsTransformed()) {
                    putStrict(result, renamed.getOrDefault(entry.getKey(), entry.getKey()), entry.getValue());
                    continue;
                }
                // 값이 변환된 자리는 앞에 있어도 뒤 소스의 원본 자리를 가리지 않는다 — passThrough 와 같은 규칙.
                ColumnTrace earlier = result.get(entry.getKey());
                if (earlier == null || (earlier.aggregated() && !entry.getValue().aggregated())) {
                    result.put(entry.getKey(), entry.getValue());
                }
            }
        }
    }

    /** 한정자가 붙은 {@code t.*} 는 그 자리 하나만, 맨 {@code *} 는 FROM 자리 전부를 펼친다. */
    private static List<String> starSources(Column star, List<String> fromSources) {
        String qualifier = star.qualifier();
        return qualifier == null || qualifier.isBlank()
                ? fromSources : List.of(qualifier.toLowerCase(Locale.ROOT));
    }

    /**
     * CTE 는 선언 순서대로 — 앞 CTE 가 뒤 CTE 의 문맥에 보인다. {@code traceBody} 는 CTE 본문을 {@code context} 로
     * 되짚어야 한다 — 그래야 앞서 넣은 CTE 가 보인다.
     *
     * @param unknown 무엇을 내는지 모르는 컬럼에 둘 값. {@code null} 이면 그 컬럼을 표에 넣지 않는다
     */
    private static <X> void registerCtes(Expression statement, Map<String, Map<String, X>> context, X unknown,
                                         Function<Expression, Map<String, X>> traceBody) {
        Expression with = statement.node("with");
        if (with == null) {
            return;
        }
        for (Expression node : with.list("expressions")) {
            String name = cteNameOf((CTE) node);
            if (name == null || name.isBlank()) {
                continue;
            }
            Expression body = node.node("this");
            context.put(name.toLowerCase(Locale.ROOT),
                    renamed(traceBody.apply(body), body, aliasColumns(node), unknown));
        }
    }

    /** {@code traceSubquery} 는 FROM·JOIN 의 인라인뷰 본문을 {@code context} 로 되짚는다. {@code unknown} 은 {@link #registerCtes} 의 것. */
    private static <X> Sources registerFromSources(Select select, Map<String, Map<String, X>> context, X unknown,
                                                   Function<Expression, Map<String, X>> traceSubquery) {
        // 바깥 select 의 익명 자리는 여기서 보이면 안 된다 — 이름이 없어 내 것과 구분할 수단이 없다.
        context.remove(ANONYMOUS_SOURCE);
        Sources sources = new Sources(new ArrayList<>(), new HashMap<>());
        From from = select.from();
        if (from != null) {
            registerSource(from.node("this"), context, sources, unknown, traceSubquery);
        }
        registerJoins(select.joins(), context, sources, unknown, traceSubquery);
        return sources;
    }

    private static <X> void registerJoins(List<Expression> joins, Map<String, Map<String, X>> context, Sources sources,
                                          X unknown, Function<Expression, Map<String, X>> traceSubquery) {
        for (Expression join : joins) {
            registerSource(((Join) join).target(), context, sources, unknown, traceSubquery);
            if (unknown != null && join.flag("array")) {
                // ARRAY JOIN arr AS x — 소스 없이 별칭만 새 컬럼이 된다.
                List<Expression> names = new ArrayList<>();
                for (Expression item : join.list("expressions")) {
                    if (item instanceof Alias alias && alias.node("alias") != null) {
                        names.add(alias.node("alias"));
                    }
                }
                addDerived(ANONYMOUS_SOURCE, renamed(Map.of(), null, names, unknown), context, sources, unknown);
            }
        }
    }

    private static <X> void registerSource(Expression source, Map<String, Map<String, X>> context, Sources sources,
                                           X unknown, Function<Expression, Map<String, X>> traceSubquery) {
        if (source == null) {
            return;
        }
        List<Expression> pivots = source.list("pivots");
        if (unknown != null && !pivots.isEmpty()) {
            String pivotAlias = tableAliasName(pivots.get(pivots.size() - 1));
            addDerived(pivotAlias != null ? pivotAlias : sourceName(source), unknownOutputs(unknown),
                    context, sources, unknown);
        } else if (source instanceof Subquery subquery) {
            registerSubquery(subquery, context, sources, unknown, traceSubquery);
        } else if (source instanceof Lateral lateral) {
            registerLateral(lateral, context, sources, unknown, traceSubquery);
        } else if (source instanceof Table table) {
            registerTable(table, context, sources, unknown);
        }
        // 괄호로 묶은 조인은 안쪽 조인을 첫 소스가 든다.
        registerJoins(source.list("joins"), context, sources, unknown, traceSubquery);
    }

    private static <X> void registerSubquery(Subquery subquery, Map<String, Map<String, X>> context, Sources sources,
                                             X unknown, Function<Expression, Map<String, X>> traceSubquery) {
        Expression body = subquery.node("this");
        // 오라클은 인라인뷰에 별칭을 요구하지 않는다 — 없으면 이름 없는 자리로 든다.
        String key = sourceName(subquery);
        if (isQuery(body)) {
            addDerived(key, renamed(traceSubquery.apply(body), body, aliasColumns(subquery), unknown),
                    context, sources, unknown);
            return;
        }
        // (a JOIN b) — 질의가 아니라 소스 묶음이다.
        registerSource(body, context, sources, unknown, traceSubquery);
        if (unknown != null && !key.equals(ANONYMOUS_SOURCE)) {
            addDerived(key, unknownOutputs(unknown), context, sources, unknown);
        }
    }

    private static <X> void registerLateral(Lateral lateral, Map<String, Map<String, X>> context, Sources sources,
                                            X unknown, Function<Expression, Map<String, X>> traceSubquery) {
        if (lateral.flag("view")) {
            if (unknown != null) {
                List<Expression> columns = lateral.list("columns");
                addDerived(sourceName(lateral), columns.isEmpty() ? unknownOutputs(unknown)
                        : renamed(Map.of(), null, columns, unknown), context, sources, unknown);
            }
            return;
        }
        Expression target = lateral.node("this");
        if (unknown == null && !(target instanceof Subquery)) {
            return;
        }
        Map<String, X> enclosing = context.get(LATERAL_OUTER);
        Map<String, X> outer = enclosing == null ? new LinkedHashMap<>() : new LinkedHashMap<>(enclosing);
        for (String key : sources.keys()) {
            mergeInto(outer, context.get(key), unknown);
        }
        context.put(LATERAL_OUTER, outer);
        registerSource(target, context, sources, unknown, traceSubquery);
        if (enclosing == null) {
            context.remove(LATERAL_OUTER);
        } else {
            context.put(LATERAL_OUTER, enclosing);
        }
    }

    private static <X> void registerTable(Table table, Map<String, Map<String, X>> context, Sources sources, X unknown) {
        List<Expression> columns = aliasColumns(table);
        if (unknown != null && table.identifier() == null) {
            // 표 함수 — 별칭의 컬럼 목록이 일부만 적은 것일 수 있어 나머지도 모르는 것으로 둔다.
            addDerived(sourceName(table), renamed(unknownOutputs(unknown), null, columns, unknown),
                    context, sources, unknown);
            return;
        }
        // CTE 참조는 한정자(별칭이 있으면 별칭)가 그 CTE 표를 가리키는 자리 키다. 실테이블은 문맥에 없어 펼칠 표가 없다.
        String name = table.name();
        if (name == null || name.isBlank()) {
            return;
        }
        if (context.containsKey(name.toLowerCase(Locale.ROOT))) {
            String qualifier = cteQualifier(table, context);
            sources.keys().add(qualifier);
            context.put(qualifier, renamed(context.get(qualifier), null, columns, unknown));
            return;
        }
        // 실테이블은 한정자(별칭이 있으면 별칭)로 부른다 — 그 한정자가 컬럼의 소속을 정한다.
        String qualifier = table.aliasOrName().toLowerCase(Locale.ROOT);
        sources.keys().add(qualifier);
        sources.tables().put(qualifier, name);
        if (unknown != null && !columns.isEmpty()) {
            // emp x(dept) — 실테이블의 컬럼 순서를 몰라 목록의 이름이 어느 컬럼인지 알 수 없다.
            context.put(qualifier, renamed(Map.of(), null, columns, unknown));
        }
    }

    /** 이름 없는 자리는 여럿이 한 키를 나눠 쓴다 — 뒤 자리가 앞 자리의 표를 덮으면 앞 자리의 컬럼이 실컬럼으로 읽힌다. */
    private static <X> void addDerived(String key, Map<String, X> derived, Map<String, Map<String, X>> context,
                                       Sources sources, X unknown) {
        if (!sources.keys().contains(key)) {
            sources.keys().add(key);
            context.put(key, derived);
            return;
        }
        Map<String, X> merged = new LinkedHashMap<>();
        mergeInto(merged, context.get(key), unknown);
        mergeInto(merged, derived, unknown);
        context.put(key, merged);
    }

    private static <X> void mergeInto(Map<String, X> target, Map<String, X> added, X unknown) {
        if (added != null) {
            added.forEach((name, value) -> target.merge(name, value,
                    (earlier, later) -> unknown == null || earlier.equals(later) ? earlier : unknown));
        }
    }

    private static <X> Map<String, X> unknownOutputs(X unknown) {
        return unknown == null ? Map.of() : Map.of(ANY_OTHER_COLUMN, unknown);
    }

    private static boolean hasUnknownOutputs(Map<String, ColumnTrace> source) {
        return source != null && source.containsKey(ANY_OTHER_COLUMN);
    }

    /**
     * 컬럼 목록({@code t(a, b)})을 안쪽 컬럼에 자리로 맞춘다. 목록이 짧으면 나머지 컬럼은 제 이름을 지킨다.
     *
     * @param body {@code trace} 를 낸 질의. {@code null} 이면 자리를 모른다
     */
    private static <X> Map<String, X> renamed(Map<String, X> trace, Expression body, List<Expression> columns, X unknown) {
        if (columns.isEmpty()) {
            return trace;
        }
        List<String> names = leadingOutputNames(body);
        Map<String, X> result = new LinkedHashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            String inner = i < names.size() ? names.get(i) : "";
            // 같은 이름의 두 자리는 표가 이름으로만 들고 있어 가를 수 없다.
            X value = inner.isEmpty() || Collections.frequency(names, inner) > 1
                    ? unknown : trace.getOrDefault(inner, unknown);
            String outer = aliasName(columns.get(i));
            if (outer != null && value != null) {
                result.put(outer.toLowerCase(Locale.ROOT), value);
            }
        }
        List<String> replaced = names.subList(0, Math.min(names.size(), columns.size()));
        trace.forEach((name, value) -> {
            if (name.equals(ANY_OTHER_COLUMN) || !replaced.contains(name)) {
                result.putIfAbsent(name, value);
            }
        });
        return result;
    }

    /** 질의가 내는 컬럼 이름(소문자)을 자리 순서대로 — 몇 자리인지 모르는 {@code *} 앞까지만. 이름 없는 식은 빈 문자열. */
    private static List<String> leadingOutputNames(Expression body) {
        Expression query = body;
        while (query instanceof Subquery || query instanceof SetOperation) {
            query = query instanceof SetOperation setOperation ? setOperation.left() : query.node("this");
        }
        List<String> names = new ArrayList<>();
        if (!(query instanceof Select select)) {
            return names;
        }
        for (Expression projection : select.projections()) {
            if (hasUnknownWidth(projection)) {
                break;
            }
            String name = projection instanceof Alias alias ? aliasName(alias.node("alias"))
                    : projection instanceof Column column ? column.name() : null;
            names.add(name == null ? "" : name.toLowerCase(Locale.ROOT));
        }
        return names;
    }

    private static boolean hasUnknownWidth(Expression projection) {
        return projection instanceof Star
                || projection instanceof Column column && column.node("this") instanceof Star
                || projection instanceof Alias alias && !alias.list("columns").isEmpty();
    }

    private static boolean isQuery(Expression node) {
        if (node instanceof Subquery subquery) {
            return subquery.node("alias") == null && subquery.list("joins").isEmpty()
                    && subquery.list("pivots").isEmpty() && isQuery(subquery.node("this"));
        }
        return node instanceof Select || node instanceof SetOperation || node instanceof Values;
    }

    private static List<Expression> aliasColumns(Expression source) {
        return source.node("alias") instanceof TableAlias alias ? alias.list("columns") : List.of();
    }

    /** 소문자. 별칭이 없으면 {@code null}. */
    private static String tableAliasName(Expression source) {
        String name = source.node("alias") instanceof TableAlias alias ? aliasName(alias.node("this")) : null;
        return name == null || name.isBlank() ? null : name.toLowerCase(Locale.ROOT);
    }

    /** 자리 키 — 별칭, 없으면 테이블 이름, 그것도 없으면 이름 없는 자리. */
    private static String sourceName(Expression source) {
        String alias = tableAliasName(source);
        if (alias != null) {
            return alias;
        }
        String name = source instanceof Table table ? table.name() : null;
        return name == null || name.isBlank() ? ANONYMOUS_SOURCE : name.toLowerCase(Locale.ROOT);
    }

    /**
     * CTE 참조의 한정자를 그 CTE 표를 가리키는 자리 키로 넣고 돌려준다. {@code context} 는 그 SELECT 의 local 문맥이어야
     * 한다 — 별칭이 같은 이름의 바깥 CTE 를 가리는 것은 이 SELECT 안에서만이다.
     */
    private static <T> String cteQualifier(Table table, Map<String, T> context) {
        // 별칭을 넣지 않으면 b.rc_cd 의 b 가 문맥에 없어 실테이블 별칭으로 읽히고, 원천이 CTE 안의 별칭 이름이 된다.
        String qualifier = table.aliasOrName().toLowerCase(Locale.ROOT);
        context.put(qualifier, context.get(table.name().toLowerCase(Locale.ROOT)));
        return qualifier;
    }

    // -- 식 되짚기 ------------------------------------------------------

    private static ColumnTrace traceExpression(Expression expression,
                                               Map<String, Map<String, ColumnTrace>> context,
                                               Sources sources, int depth, Walk walk) {
        if (expression == null || depth > MAX_DEPTH) {
            return null;
        }
        if (expression instanceof Column column) {
            return traceColumn(column, context, sources, walk);
        }
        // EXPRESSION('name') 은 값을 괄호로 싸서 편다 — 괄호에서 멈추면 같은 식이 부를 때만 역매핑을 잃는다.
        // 괄호는 깊이를 쓰지 않는다: 안쪽 호출마다 한 겹씩 늘어, 세면 깊은 문장에서 MAX_DEPTH 에 먼저 걸린다.
        if (expression instanceof Paren) {
            return traceExpression(expression.node("this"), context, sources, depth, walk);
        }
        if (expression instanceof Cast || expression instanceof TryCast) {
            return traceExpression(expression.node("this"), context, sources, depth + 1, walk);
        }
        if (expression instanceof Case) {
            // simple CASE 의 대상만 되짚는다 — searched CASE 는 값이 조건마다 달라진다.
            // Masking 모드에서는 대상도 변환된 값이다 — THEN 갈래가 다른(민감한) 컬럼을 낼 수 있다. 계보도 같다.
            Expression subject = expression.node("this");
            if (subject == null && walk.infers()) {
                return traceSearchedCase(expression, context, sources, depth, walk);
            }
            ColumnTrace inner = subject == null ? null
                    : traceExpression(subject, context, sources, depth + 1, walk);
            return inner == null || !walk.keepsTransformed() ? inner
                    : new ColumnTrace(inner.sourceColumn(), inner.sourceTable(), true);
        }
        if (isConcatenation(expression)) {
            return traceConcatenation(expression, context, sources, depth, walk);
        }
        if (expression instanceof Window window) {
            ColumnTrace inner = traceExpression(window.node("this"), context, sources, depth + 1, walk);
            return inner == null ? null
                    : new ColumnTrace(inner.sourceColumn(), inner.sourceTable(), true);
        }
        if (expression instanceof Func) {
            // 집계가 아닌 함수는 인자 중 처음 되짚히는 컬럼으로 — 코드값이 그대로 지나가는 NVL(x,0) 이 역매핑된다.
            // Masking 모드에서는 어떤 함수든 변환된 값이다 — COALESCE(nick_name, ssn) 의 둘째 인자가 샌다.
            // 이어 붙인 조각도 그렇다 — RIGHT('00'+x, 2) 는 x 의 값이 아니다.
            boolean aggregate = walk.strict() || walk.pieces() || FunctionCatalog.isAggregate(expression);
            for (Object value : expression.args().values()) {
                List<?> children = value instanceof List<?> list ? list : List.of(value);
                for (Object child : children) {
                    if (!(child instanceof Expression node)) {
                        continue;
                    }
                    ColumnTrace inner = traceExpression(node, context, sources, depth + 1, walk);
                    if (inner != null) {
                        return new ColumnTrace(inner.sourceColumn(), inner.sourceTable(),
                                aggregate || inner.aggregated());
                    }
                }
            }
        }
        return null;
    }

    private static ColumnTrace traceColumn(Column column,
                                           Map<String, Map<String, ColumnTrace>> context,
                                           Sources sources, Walk walk) {
        String name = column.name();
        if (name == null || name.isBlank()) {
            return null;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        String qualifier = column.qualifier();

        if (qualifier != null && !qualifier.isBlank()) {
            String key = qualifier.toLowerCase(Locale.ROOT);
            ColumnTrace derived = passThrough(context.get(key), lower, walk);
            if (derived != null) {
                return derived;
            }
            if (hasUnknownOutputs(context.get(key))) {
                return UNTRACED;
            }
            // 문맥에 없으면 실테이블 별칭이다 — 컬럼 이름이 곧 원본이다.
            return new ColumnTrace(name, sources.tables().get(key), false);
        }
        // 이 SELECT 의 FROM/JOIN 자리만 본다 — 문맥에는 FROM 에 없는 CTE·바깥 소스도 들어 있어, 그것이 실테이블의
        // 같은 이름 컬럼을 가리면 Masking 이 엉뚱한 원천으로 판정한다.
        for (String key : sources.keys()) {
            ColumnTrace derived = passThrough(context.get(key), lower, walk);
            if (derived != null) {
                return derived;
            }
        }
        for (String key : sources.keys()) {
            if (hasUnknownOutputs(context.get(key))) {
                return UNTRACED;
            }
        }
        Map<String, ColumnTrace> outer = context.get(LATERAL_OUTER);
        ColumnTrace outerColumn = passThrough(outer, lower, walk);
        if (outerColumn != null && sources.keys().isEmpty()) {
            return outerColumn;
        }
        // 안쪽 실테이블의 컬럼인지 앞 소스의 컬럼인지 가를 수 없다.
        if (walk.keepsTransformed() && outerColumn != null || hasUnknownOutputs(outer)) {
            return UNTRACED;
        }
        String sole = sources.soleTable();
        List<String> candidates = sole != null || sources.keys().size() != sources.tables().size()
                ? List.of() : List.copyOf(new LinkedHashSet<>(sources.tables().values()));
        return new ColumnTrace(name, sole, false, candidates, null);
    }

    // -- 역매핑 추론 (extractCodeValueTrace) ------------------------------------

    private static Literal constantOf(Expression node) {
        Expression current = unparen(node);
        while (current instanceof Cast || current instanceof TryCast) {
            current = unparen(current.node("this"));
        }
        return current instanceof Literal literal && literal.value() != null ? literal : null;
    }

    /** THEN·ELSE 갈래가 상수이거나 모두 같은 컬럼 하나로 되짚힐 때만 그 컬럼. */
    private static ColumnTrace traceSearchedCase(Expression expression, Map<String, Map<String, ColumnTrace>> context,
                                                 Sources sources, int depth, Walk walk) {
        List<Expression> branches = new ArrayList<>();
        for (Expression branch : expression.list("ifs")) {
            branches.add(branch.node("true"));
        }
        branches.add(expression.node("default"));
        ColumnTrace column = null;
        for (Expression branch : branches) {
            Expression value = unparen(branch);
            if (value == null || value instanceof Null || constantOf(value) != null) {
                continue;
            }
            ColumnTrace trace = traceExpression(value, context, sources, depth + 1, walk);
            if (trace == null || trace.aggregated() || trace.parts() != null || trace.sourceColumn() == null) {
                return null;
            }
            if (column == null) {
                column = trace;
            } else if (!column.sourceColumn().equalsIgnoreCase(trace.sourceColumn())
                    || !sameTable(column.sourceTable(), trace.sourceTable())) {
                return null;
            }
        }
        return column;
    }

    /** 식의 값이 집계·윈도우·CASE 를 거치는가. 서브쿼리는 그것이 내는 값만 본다 — 안쪽 조건의 집계는 값을 바꾸지 않는다. */
    private static boolean changesValue(Expression node) {
        if (node instanceof Case || node instanceof Window || FunctionCatalog.isAggregate(node)) {
            return true;
        }
        List<Expression> values = node instanceof Select select ? select.projections()
                : node instanceof Subquery ? List.of(node.node("this")) : node.children();
        return values.stream().anyMatch(SelectAliasTrace::changesValue);
    }

    private static boolean sameTable(String a, String b) {
        return a == null ? b == null : a.equalsIgnoreCase(b);
    }

    // `+` 는 숫자 덧셈일 수 있다 — 숫자 리터럴이 끼면 이어 붙이기가 아니다(traceConcatenation 이 거른다).
    private static boolean isConcatenation(Expression expression) {
        return expression instanceof DPipe || expression instanceof Add || expression instanceof Concat
                || (expression instanceof Anonymous anonymous
                        && "CONCAT_WS".equalsIgnoreCase(anonymous.string("this")));
    }

    /**
     * 이어 붙인 식 — 조각이 컬럼 하나뿐이면({@code CONCAT(col, '')}) 그 컬럼(Masking 모드에서는 변환된 값)이고,
     * 둘 이상이면 조각 목록을 든 자리다. 조각 하나라도 되짚을 수 없으면 {@code null}.
     */
    private static ColumnTrace traceConcatenation(Expression expression,
                                                  Map<String, Map<String, ColumnTrace>> context,
                                                  Sources sources, int depth, Walk walk) {
        List<ColumnTrace> parts = new ArrayList<>();
        if (!collectParts(expression, context, sources, depth, parts, walk) || parts.isEmpty()) {
            return null;
        }
        if (parts.size() == 1) {
            // Masking 모드에서는 변환된 값이다 — 붙은 리터럴이 Masking Format 의 고정 자리(뒤 다섯 자리 등)를 차지하면
            // 원본이 밀려나 보인다.
            ColumnTrace sole = parts.get(0);
            return walk.strict() ? new ColumnTrace(sole.sourceColumn(), sole.sourceTable(), true) : sole;
        }
        return new ColumnTrace(null, null, false, List.of(), List.copyOf(parts));
    }

    private static boolean collectParts(Expression node, Map<String, Map<String, ColumnTrace>> context,
                                        Sources sources, int depth, List<ColumnTrace> parts, Walk walk) {
        if (node == null || depth > MAX_DEPTH) {
            return false;
        }
        Expression inner = unparen(node);
        if (inner instanceof Literal literal) {
            // 문자열 리터럴은 구분 문자다. 숫자 리터럴은 `+` 를 덧셈으로 만든다.
            return literal.isString();
        }
        if (inner instanceof DPipe || inner instanceof Add) {
            Binary binary = (Binary) inner;
            return collectParts(binary.left(), context, sources, depth + 1, parts, walk)
                    && collectParts(binary.right(), context, sources, depth + 1, parts, walk);
        }
        if (inner instanceof Concat || inner instanceof Anonymous) {
            if (!isConcatenation(inner)) {
                return false;
            }
            for (Expression argument : inner.list("expressions")) {
                if (!collectParts(argument, context, sources, depth + 1, parts, walk)) {
                    return false;
                }
            }
            return true;
        }
        if (inner instanceof Column || inner instanceof Cast || inner instanceof TryCast) {
            ColumnTrace trace = traceExpression(inner, context, sources, depth + 1, walk);
            if (trace == null || trace.aggregated()) {
                return false;
            }
            if (trace.parts() != null) {
                // 파생 테이블이 이미 이어 붙인 컬럼 — 그 조각들이 이 자리의 조각이다.
                parts.addAll(trace.parts());
                return true;
            }
            if (trace.sourceColumn() == null) {
                return false;
            }
            parts.add(trace);
            return true;
        }
        return false;
    }

    /**
     * 파생 자리의 컬럼을 바깥에서 부를 때의 유래. 안쪽에서 값이 변환된 컬럼은 <b>없는 것으로 친다</b> —
     * 바깥에서는 그 별칭 자체가 원본처럼 보이고, 그래야 {@link #extract} 의 identity 항목이 유지된다.
     */
    private static ColumnTrace passThrough(Map<String, ColumnTrace> derived, String column, Walk walk) {
        ColumnTrace trace = derived == null ? null : derived.get(column);
        // Masking·계보 모드는 변환된 자리도 돌려준다 — 없는 것으로 치면 바깥 별칭이 실테이블의 같은 이름 평문 컬럼으로
        // 되짚혀 가려지지 않는다(SELECT nick_name FROM (SELECT SUBSTR(ssn,1,6) AS nick_name ...)).
        return trace == null || (trace.aggregated() && !walk.keepsTransformed()) ? null : trace;
    }

    private static String aliasName(Expression node) {
        return node instanceof Identifier identifier ? identifier.name() : null;
    }

    // -- 값 출처 (API 응답에 싣는 마스킹 정책명) ------------------------------------
    //
    // 위 되짚기는 결과 컬럼이 "어느 한 컬럼 그 자체인가" 를 묻는다. 호출자 정책명은 "어느 컬럼의 값이 이 자리로 나오는가"
    // 를 묻는다 — NVL(acno,'-')·SUBSTR(acno,1,6)·name || phone 은 앞의 물음에는 답이 없지만 뒤의 물음에는 답이 있다.

    /** 값이 나온 원본 컬럼. {@code table} 은 소속을 단정하지 못하면 null. */
    private record ValueSource(String column, String table) {

        /** 분석 결과(JSON)로 나르는 모양 — {@code 테이블.컬럼}, 테이블을 모르면 {@code 컬럼}. 모두 소문자. */
        String encoded() {
            String c = column.toLowerCase(Locale.ROOT);
            return table == null || table.isBlank() ? c : table.toLowerCase(Locale.ROOT) + "." + c;
        }
    }

    /** projection 한 자리 — 이름이 없을 수 있다(별칭 없는 식). 집합연산의 갈래를 자리로 맞추는 데 순서가 쓰인다. */
    private record Slot(String name, Set<ValueSource> sources) {
    }

    /**
     * @param aligned  자리가 projection 과 하나씩 맞는다 — 실테이블의 {@code *} 가 끼면 몇 자리인지 모른다
     * @param stars    이 SELECT 가 {@code *} 로 컬럼 전부를 내는 실테이블들({@link #ALL_COLUMNS}) — 집합연산이 다른 갈래와 합칠 때만 읽는다.
     *                 홀로 선 {@code SELECT *} 의 결과 컬럼은 이름이 곧 물리 컬럼명이라 따로 싣지 않는다
     * @param anywhere 자리를 맞추지 못한 집합연산에서 어느 결과 컬럼으로든 나올 수 있는 출처 — {@code slots} 에 없는 결과 컬럼에도 닿는다
     */
    private record Slots(List<Slot> slots, boolean aligned, Set<ValueSource> stars, Set<ValueSource> anywhere) {

        Slots(List<Slot> slots, boolean aligned) {
            this(slots, aligned, Set.of(), Set.of());
        }
    }

    /** 값 출처의 컬럼 자리 — 실테이블의 {@code *}, 그 테이블의 어느 컬럼이든. */
    public static final String ALL_COLUMNS = "*";

    /** {@link #extractValueSources} 의 키 — 어느 결과 컬럼으로든 나올 수 있는 출처. 결과 컬럼 이름은 비어 있을 수 없어 겹치지 않는다. */
    public static final String ANY_RESULT_COLUMN = "";

    /**
     * 최외곽 SELECT 의 결과 컬럼(소문자) → 그 값이 나오는 원본 컬럼들({@code 테이블.컬럼} 또는 {@code 컬럼}), SQL 에 나온 순서.
     *
     * <p>함수 인자·연산·CASE 의 THEN/ELSE 를 따라 들어간다. 값이 나오지 않는 자리는 따르지 않는다 — {@code COUNT} 의 인자,
     * CASE 의 WHEN 조건, 윈도우의 PARTITION BY·ORDER BY. 집합연산은 갈래마다 같은 자리의 출처를 합친다(자리를 맞추지
     * 못하면 모든 결과 컬럼에 모든 갈래의 출처를 싣고, 갈래가 실테이블의 {@code *} 면 그 테이블을 {@code 테이블.*} 로 싣는다).
     * 값 출처가 없는 결과 컬럼은 빈 목록이고, 표에 없는 결과 컬럼은 되짚지 못한 것이다({@code SELECT *} 등). 자리를 맞추지 못한
     * 집합연산의 출처는 {@link #ANY_RESULT_COLUMN} 키에도 싣는다 — 첫 갈래가 {@code *} 면 결과 컬럼이 표에 하나도 없다.
     */
    public static Map<String, List<String>> extractValueSources(Expression parsed) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (parsed == null) {
            return out;
        }
        Slots slots = valueSlots(parsed, Map.of(), 0);
        for (Slot slot : slots.slots()) {
            if (slot.name() == null || slot.name().isBlank()) {
                continue;
            }
            List<String> encoded = new ArrayList<>();
            slot.sources().forEach(source -> {
                String e = source.encoded();
                if (!encoded.contains(e)) encoded.add(e);
            });
            String key = slot.name().toLowerCase(Locale.ROOT);
            List<String> earlier = out.get(key);
            if (earlier == null) {
                out.put(key, encoded);
            } else {
                // 같은 이름의 두 자리는 판정이 이름으로 찾으므로 가를 수 없다 — 둘의 출처를 합친다.
                encoded.stream().filter(e -> !earlier.contains(e)).forEach(earlier::add);
            }
        }
        if (!slots.anywhere().isEmpty()) {
            List<String> encoded = new ArrayList<>();
            slots.anywhere().forEach(source -> {
                String e = source.encoded();
                if (!encoded.contains(e)) encoded.add(e);
            });
            out.put(ANY_RESULT_COLUMN, encoded);
        }
        return out;
    }

    private static Slots valueSlots(Expression node, Map<String, Map<String, Set<ValueSource>>> context, int depth) {
        if (node == null || depth > MAX_DEPTH) {
            return new Slots(List.of(), false);
        }
        if (node instanceof SetOperation setOperation) {
            Map<String, Map<String, Set<ValueSource>>> local = new LinkedHashMap<>(context);
            registerCtes(setOperation, local, null, body -> byName(valueSlots(body, local, depth + 1)));
            Slots left = valueSlots(setOperation.left(), local, depth + 1);
            Slots right = valueSlots(setOperation.right(), local, depth + 1);
            List<Slot> merged = new ArrayList<>();
            boolean aligned = left.aligned() && right.aligned() && left.slots().size() == right.slots().size();
            Set<ValueSource> everything = new LinkedHashSet<>();
            if (!aligned) {
                // 실테이블 * 의 갈래는 자리가 없으니 그 테이블 컬럼 전부가 어느 자리로든 나올 수 있다 — 빼면 그 갈래가 판정에서 빠진다.
                for (Slots branch : List.of(left, right)) {
                    branch.slots().forEach(slot -> everything.addAll(slot.sources()));
                    everything.addAll(branch.stars());
                    everything.addAll(branch.anywhere());
                }
            }
            for (int i = 0; i < left.slots().size(); i++) {
                Slot slot = left.slots().get(i);
                Set<ValueSource> sources = new LinkedHashSet<>(slot.sources());
                sources.addAll(aligned ? right.slots().get(i).sources() : everything);
                merged.add(new Slot(slot.name(), sources));
            }
            return new Slots(merged, aligned, Set.of(), everything);
        }
        if (node instanceof Subquery subquery) {
            return valueSlots(subquery.node("this"), context, depth + 1);
        }
        if (!(node instanceof Select select)) {
            return new Slots(List.of(), false);
        }

        Map<String, Map<String, Set<ValueSource>>> local = new LinkedHashMap<>(context);
        Function<Expression, Map<String, Set<ValueSource>>> traceBody =
                body -> byName(valueSlots(body, local, depth + 1));
        registerCtes(select, local, null, traceBody);
        Sources sources = registerFromSources(select, local, null, traceBody);

        List<Slot> slots = new ArrayList<>();
        boolean aligned = true;
        Set<ValueSource> stars = new LinkedHashSet<>();
        for (Expression projection : select.projections()) {
            List<String> starSources = null;
            if (projection instanceof Star) {
                starSources = sources.keys();
            } else if (projection instanceof Column column && column.node("this") instanceof Star) {
                starSources = starSources(column, sources.keys());
            }
            if (starSources != null) {
                for (String key : starSources) {
                    Map<String, Set<ValueSource>> derived = local.get(key);
                    if (derived == null) {
                        aligned = false; // 실테이블의 * — 컬럼 목록을 모른다
                        String table = sources.tables().get(key);
                        if (table != null) {
                            stars.add(new ValueSource(ALL_COLUMNS, table));
                        }
                        continue;
                    }
                    derived.forEach((name, from2) -> slots.add(new Slot(name, from2)));
                }
                continue;
            }
            String name = projection instanceof Alias alias ? aliasName(alias.node("alias"))
                    : projection instanceof Column column ? column.name() : null;
            Expression inner = projection instanceof Alias alias ? alias.node("this") : projection;
            slots.add(new Slot(name, values(inner, local, sources, depth + 1)));
        }
        return new Slots(slots, aligned, stars, Set.of());
    }

    private static Map<String, Set<ValueSource>> byName(Slots slots) {
        Map<String, Set<ValueSource>> out = new LinkedHashMap<>();
        for (Slot slot : slots.slots()) {
            if (slot.name() != null && !slot.name().isBlank()) {
                out.computeIfAbsent(slot.name().toLowerCase(Locale.ROOT), k -> new LinkedHashSet<>())
                        .addAll(slot.sources());
            }
        }
        return out;
    }

    /** 이 식의 값으로 나오는 원본 컬럼들. */
    private static Set<ValueSource> values(Expression expression, Map<String, Map<String, Set<ValueSource>>> context,
                                           Sources sources, int depth) {
        Set<ValueSource> out = new LinkedHashSet<>();
        if (expression == null || depth > MAX_DEPTH) {
            return out;
        }
        if (expression instanceof Column column) {
            if (!(column.node("this") instanceof Star)) {
                out.addAll(valueColumn(column, context, sources));
            }
            return out;
        }
        if (expression instanceof Subquery subquery) {
            // 스칼라 서브쿼리 — 첫 자리의 값이 나온다.
            List<Slot> slots = valueSlots(subquery.node("this"), context, depth + 1).slots();
            if (!slots.isEmpty()) {
                out.addAll(slots.get(0).sources());
            }
            return out;
        }
        if (isCount(expression)) {
            return out; // 건수다 — 인자의 값은 나오지 않는다
        }
        if (expression instanceof Case) {
            for (Expression branch : expression.list("ifs")) {
                out.addAll(values(branch.node("true"), context, sources, depth + 1));
            }
            out.addAll(values(expression.node("default"), context, sources, depth + 1));
            return out;
        }
        if (expression instanceof Window || expression instanceof WithinGroup
                || expression instanceof Keep || expression instanceof Filter) {
            // PARTITION BY·ORDER BY·FILTER 조건은 값이 아니다.
            return values(expression.node("this"), context, sources, depth + 1);
        }
        for (Object value : expression.args().values()) {
            List<?> children = value instanceof List<?> list ? list : List.of(value);
            for (Object child : children) {
                if (child instanceof Expression node) {
                    out.addAll(values(node, context, sources, depth + 1));
                }
            }
        }
        return out;
    }

    private static Set<ValueSource> valueColumn(Column column, Map<String, Map<String, Set<ValueSource>>> context,
                                                Sources sources) {
        String name = column.name();
        if (name == null || name.isBlank()) {
            return Set.of();
        }
        String lower = name.toLowerCase(Locale.ROOT);
        String qualifier = column.qualifier();
        if (qualifier != null && !qualifier.isBlank()) {
            String key = qualifier.toLowerCase(Locale.ROOT);
            Map<String, Set<ValueSource>> derived = context.get(key);
            if (derived != null && derived.containsKey(lower)) {
                return derived.get(lower);
            }
            // 파생 자리인데 그 컬럼을 모르면(안쪽이 실테이블 *) 이름만 남긴다 — 테이블은 단정하지 못한다.
            return Set.of(new ValueSource(name, derived != null ? null : sources.tables().get(key)));
        }
        for (String key : sources.keys()) {
            Map<String, Set<ValueSource>> derived = context.get(key);
            if (derived != null && derived.containsKey(lower)) {
                return derived.get(lower);
            }
        }
        return Set.of(new ValueSource(name, sources.soleTable()));
    }

    private static boolean isCount(Expression node) {
        if (node instanceof Count) {
            return true;
        }
        return node instanceof Anonymous anonymous && "COUNT".equalsIgnoreCase(anonymous.string("this"));
    }

    // -- 절 분해가 함께 쓰는 것 -------------------------------------------
    //
    // 이 셋은 절 분해(ClauseBreakdown)와 공유한다 — 같은 판정을 두 벌 두면 "집계인가" 가
    // 표시와 되짚기에서 갈릴 수 있고, 그 갈림은 어느 쪽도 에러를 내지 않는다.

    static String aliasNameOf(Alias alias) {
        return aliasName(alias.node("alias"));
    }

    static String cteNameOf(CTE cte) {
        return aliasName(cte.node("alias") instanceof TableAlias tableAlias
                ? tableAlias.node("this") : null);
    }

    /** 이 식의 값이 온 원본 컬럼. 되짚을 수 없으면 {@code null}. */
    static String sourceColumnOf(Expression expression) {
        ColumnTrace trace = traceExpression(expression, Map.of(), NO_SOURCES, 0, Walk.PLAIN);
        return trace == null ? null : trace.sourceColumn();
    }

    /** 이 식의 값이 <b>변환됐는가</b> — 집계·윈도를 거쳤으면 원본 컬럼의 값이 아니다. */
    static boolean isAggregatedValue(Expression expression) {
        ColumnTrace trace = traceExpression(expression, Map.of(), NO_SOURCES, 0, Walk.PLAIN);
        return trace != null && trace.aggregated();
    }
}
