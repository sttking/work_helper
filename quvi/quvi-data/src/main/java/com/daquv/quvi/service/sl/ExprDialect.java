package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.service.sl.SemanticIdentityHelper.TableIndex;
import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.service.sql.analyze.SqlReferences;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.util.Strings;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 한 version 의 Join·Expression 조각을 그것이 읽는 소스의 방언으로 읽는다 — 저장 관문, 참조 index, 호출 그래프, 이름
 * 고쳐 쓰기가 같은 조각을 같은 방언으로 읽도록 고르는 규칙은 여기 하나다.
 *
 * <p>방언은 읽어 봐야 어느 테이블을 짚는지 알고, 테이블을 알아야 방언을 안다 — 그래서 Universe 의 방언마다 읽어 보고, 짚은
 * 테이블이 모두 그 방언의 소스에 사는 첫 방언을 고른다. 그런 방언이 없으면(소스를 넘나드는 조각, 테이블을 짚지 않는 조각)
 * 기본 소스의 방언으로 읽은 것이다 — 짚은 테이블이 모두 다른 한 방언의 소스에 살면 그 방언이 읽지 못한 조각이라, 저장 관문과
 * version 검증은 {@link Read#sourceDialect()} 로 판정한다. Universe 의 방언이 하나면 고르지 않고 예전처럼 한 번 읽는다.
 *
 * <p>계약: thread-safe(병렬 분석이 함께 쓴다). 한 작업 동안만 쓴다 — 카탈로그와 읽은 결과를 처음 모습으로 기억한다.
 */
public final class ExprDialect {

    private static final String DEFAULT_DIALECT = "postgres";

    private final SlAnalyzerContext context;
    private final Long versionId;
    private final String defaultDialect;
    private final List<String> dialects;
    private final TableIndex tables;
    private final Map<Long, Optional<String>> bindingDialects = new ConcurrentHashMap<>();
    private final Map<String, Read> reads = new ConcurrentHashMap<>();

    private ExprDialect(SlAnalyzerContext context, Long versionId, Supplier<TableIndex> tableSource) {
        List<String> found = context.dialectsForVersion(versionId);
        String first = found == null || found.isEmpty() ? context.resolveDialectForVersion(versionId) : found.get(0);
        this.context = context;
        this.versionId = versionId;
        this.defaultDialect = first == null ? DEFAULT_DIALECT : first;
        this.dialects = found == null || found.size() < 2 ? List.of(defaultDialect) : List.copyOf(found);
        // 방언이 하나면 테이블을 볼 일이 없다. 둘 이상이면 여기서 읽는다 — 병렬 분석의 worker 가 저마다 DB 를 읽지 않게.
        TableIndex loaded = mixed() ? tableSource.get() : null;
        this.tables = loaded != null ? loaded : SemanticIdentityHelper.tableIndex(List.of());
    }

    public static ExprDialect of(SlAnalyzerContext context, Long versionId) {
        return new ExprDialect(context, versionId, () -> context.tableIndex(versionId));
    }

    public static ExprDialect of(SlAnalyzerContext context, Long versionId, TableIndex tables) {
        return new ExprDialect(context, versionId, () -> tables);
    }

    /** Universe 의 소스 방언이 둘 이상인가 — 아니면 모든 조각이 기본 방언이다. */
    public boolean mixed() {
        return dialects.size() > 1;
    }

    public String defaultDialect() {
        return defaultDialect;
    }

    /**
     * 조각을 그 방언으로 읽는다.
     *
     * @param analysis 방언을 받아 조각을 읽는다. {@code null} 은 "부르는 쪽의 기본 방식으로" — 방언이 하나일 때만 받는다
     * @throws RuntimeException 어느 방언으로도 맞지 않고 기본 방언의 읽기가 던졌으면 그 예외
     */
    public Read read(Function<String, AnalyzeSqlResult> analysis) {
        if (!mixed()) {
            return new Read(defaultDialect, analysis.apply(null), defaultDialect);
        }
        Read first = null;
        RuntimeException firstFailure = null;
        for (String dialect : dialects) {
            AnalyzeSqlResult result;
            try {
                result = analysis.apply(dialect);
            } catch (RuntimeException e) {
                if (first == null && firstFailure == null) firstFailure = e;
                continue;
            }
            if (first == null && firstFailure == null) first = new Read(dialect, result, sourceDialect(dialect, result));
            if (result != null && result.isValid()
                    && Set.of(dialect).equals(referencedDialects(result.getReferences()))) {
                return new Read(dialect, result, dialect);
            }
        }
        if (firstFailure != null) throw firstFailure;
        return first;
    }

    /**
     * Expression 본문을 그 방언으로 읽는다 — 같은 작업 안에서 같은 본문을 다시 물으면 처음 읽은 것을 준다.
     *
     * @param client manifest 를 함께 쓸 분석기. null 이면 분석기가 만든다
     */
    public Read expression(ExpressionExprAnalyzer analyzer, String body, SqlAnalysisService client) {
        return remembered("expression\u0000" + body, d -> d == null
                ? analyzer.analyze(versionId, body, client)
                : analyzer.analyzeIn(versionId, body, d, client));
    }

    /** {@link #expression} 의 Join 판. */
    public Read join(JoinExprAnalyzer analyzer, String body, SqlAnalysisService client) {
        return remembered("join\u0000" + body, d -> d == null
                ? analyzer.analyze(versionId, body, client)
                : analyzer.analyzeIn(versionId, body, d, client));
    }

    /** Expression 본문을 읽을 방언. 읽지 못하면 기본 방언이다. 방언이 하나면 읽지 않는다. */
    public Dialect ofExpression(ExpressionExprAnalyzer analyzer, String body, SqlAnalysisService client) {
        return Dialect.of(mixed() ? dialectOr(() -> expression(analyzer, body, client)) : defaultDialect);
    }

    /** {@link #ofExpression} 의 Join 판. */
    public Dialect ofJoin(JoinExprAnalyzer analyzer, String body, SqlAnalysisService client) {
        return Dialect.of(mixed() ? dialectOr(() -> join(analyzer, body, client)) : defaultDialect);
    }

    private String dialectOr(Supplier<Read> read) {
        try {
            Read found = read.get();
            return found == null || found.dialect() == null ? defaultDialect : found.dialect();
        } catch (RuntimeException e) {
            return defaultDialect;
        }
    }

    // 방언이 하나면 기억하지 않는다 — 그때는 읽기가 예전과 같은 횟수로 돈다.
    private Read remembered(String key, Function<String, AnalyzeSqlResult> analysis) {
        if (!mixed()) {
            return read(analysis);
        }
        Read known = reads.get(key);
        if (known != null) return known;
        Read read = read(analysis);
        if (read != null) reads.put(key, read);
        return read;
    }

    private String sourceDialect(String readIn, AnalyzeSqlResult result) {
        Set<String> found = result == null ? Set.of() : referencedDialects(result.getReferences());
        return found.size() == 1 ? found.iterator().next() : readIn;
    }

    private Set<String> referencedDialects(SqlReferences.References references) {
        Set<String> found = new LinkedHashSet<>();
        if (references == null) {
            return found;
        }
        List<String> named = new ArrayList<>(references.tables());
        references.columns().forEach(column -> named.add(column.table()));
        for (String table : named) {
            if (Strings.blankToNull(table) == null || JoinExprAnalyzer.WRAPPER_DUMMY_TABLE.equalsIgnoreCase(table)) {
                continue;
            }
            tables.resolve(table)
                    .map(SemanticTable::getUniverseSourceId)
                    .flatMap(this::dialectOfBinding)
                    .ifPresent(found::add);
        }
        return found;
    }

    private Optional<String> dialectOfBinding(Long binding) {
        return bindingDialects.computeIfAbsent(binding, id -> Optional.ofNullable(context.dialectOfBinding(id)));
    }

    /**
     * 고른 방언과 그 방언으로 읽은 결과.
     *
     * @param sourceDialect 짚은 테이블이 사는 소스의 방언. {@code dialect} 와 다르면 그 소스의 방언으로는 맞게 읽히지 않은
     *                      조각이다 — 참조는 {@code dialect} 로 읽은 것을 쓰고, 돌 수 있는지는 이 방언으로 판정한다
     */
    public record Read(String dialect, AnalyzeSqlResult result, String sourceDialect) {
    }
}
