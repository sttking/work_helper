package com.daquv.quvi.service.sl.expr;

import com.daquv.quvi.service.sl.manifest.SemanticNames;
import com.daquv.quvi.service.sql.analyze.SqlReferences;
import com.daquv.quvi.sqlast.AstDump;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.And;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Case;
import com.daquv.quvi.sqlast.exp.Coalesce;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.GT;
import com.daquv.quvi.sqlast.exp.GTE;
import com.daquv.quvi.sqlast.exp.Group;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.If;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.LT;
import com.daquv.quvi.sqlast.exp.LTE;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.NEQ;
import com.daquv.quvi.sqlast.exp.Order;
import com.daquv.quvi.sqlast.exp.Ordered;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Where;
import com.daquv.quvi.sqlast.exp.With;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * expression body 가 gold SQL 안에 나타나는가 — expression-evaluable 라벨의 판정기.
 *
 * <p><b>매칭 규칙</b>
 * <ol>
 *   <li>body 를 형태별 wrapper 로 파싱한다. 각 part 의 별칭 wrapper 는 떼고 본체만 비교.</li>
 *   <li>gold 와 body 양쪽에서 컬럼 한정자 제거 · 식별자 소문자·인용 해제 · 리터럴의 문자열 여부
 *       접기. <b>양쪽에 같은 규칙이 걸리는 한 무엇을 접든 매칭은 안전하다</b> — 판정 기준이 같이
 *       움직이기 때문이다. 접을지는 "저작자가 다르게 쓸 수 있는가" 로 정한다.</li>
 *   <li>비교는 body 형태에 따라 두 갈래다:
 *     <ul>
 *       <li><b>조각 body</b>({@code SUM(x)} · WHERE 조각 · JOIN 절): <b>모든</b> part 가 gold 의
 *           어떤 subtree 와 구조 동등이면 매칭. 일부만 요구하면 {@code COUNT(*)} 같은 흔한 node
 *           하나로 false positive 가 폭발한다.</li>
 *       <li><b>문장형 body</b>({@code SELECT ... FROM ...} · {@code FROM ...} 조각): 단위로 분해해
 *           <b>포함관계</b>로 본다. 전체 동등을 요구하면 gold 가 조건 하나만 더해도 불일치라 라벨이 사실상 안 만들어진다
 *           (실측: 쿼리 전문 13 개 → gold 36 개 중 2 개 매칭 → 분해 후 18 개).</li>
 *     </ul>
 *   </li>
 * </ol>
 *
 * <p><b>알려진 false positive</b>: 한정자를 지우고 비교하므로, 같은 컬럼 이름이 여러 semantic table 에
 * 있고 body 가 짧으면 다른 테이블의 같은 이름과 붙는다.
 *
 * <p><b>동의어 접기는 여기서만 한다.</b> 파서는 원문을 그대로 읽는다({@code NVL} 은 {@code NVL} 로).
 * 파싱 시점에 접으면 재생성이 원문의 철자를 바꾼다 — 접기는 <b>비교에만</b> 필요하고, 여기서 접은
 * 트리는 절대 SQL 로 다시 찍히지 않는다.
 */
@Slf4j
public final class ExpressionMatcher {

    /** gold 재료 캐시 상한. 호출자가 expression 만 바꿔도 gold 전량을 다시 보내므로 재파싱이 반복된다. */
    private static final int GOLD_CACHE_MAX = 1024;

    private static final String INNER = "INNER";

    /** 로그 한 줄이 후보 수만큼 길어지지 않게. */
    private static final int SKIPPED_SAMPLE_CAP = 20;

    private static final Pattern FROM_FRAGMENT = Pattern.compile("^from\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern WHERE_FRAGMENT = Pattern.compile("^where\\b", Pattern.CASE_INSENSITIVE);

    private ExpressionMatcher() {
    }

    public record ExpressionCandidate(long id, String expr) {
    }

    public record MatchExpressionsBatchItem(long id, String sql) {
    }

    public record MatchExpressionsBatchResultItem(long id, List<Long> matchedIds,
                                                  List<String> tables, String error) {
        public MatchExpressionsBatchResultItem {
            matchedIds = matchedIds == null ? List.of() : List.copyOf(matchedIds);
            tables = tables == null ? List.of() : List.copyOf(tables);
        }

        /** 테이블 목록이 필요 없는 호출자용 — semantic table gold 라벨을 안 만드는 경로가 그렇다. */
        public MatchExpressionsBatchResultItem(long id, List<Long> matchedIds, String error) {
            this(id, matchedIds, List.of(), error);
        }
    }

    public record MatchExpressionsBatchOutcome(List<MatchExpressionsBatchResultItem> results,
                                               List<Long> skippedExpressionIds) {
        public MatchExpressionsBatchOutcome {
            results = results == null ? List.of() : List.copyOf(results);
            skippedExpressionIds = skippedExpressionIds == null
                    ? List.of() : List.copyOf(skippedExpressionIds);
        }

        public static MatchExpressionsBatchOutcome of(List<MatchExpressionsBatchResultItem> results) {
            return new MatchExpressionsBatchOutcome(results, List.of());
        }
    }

    /** gold 파싱 실패는 {@code error} 로만 드러난다 — 호출자에서 "추출 0 건" 으로 흐르게. */
    public record MatchExpressionsResult(List<Long> matchedIds, List<Long> skippedExpressionIds,
                                         String error) {
        public MatchExpressionsResult {
            matchedIds = matchedIds == null ? List.of() : List.copyOf(matchedIds);
            skippedExpressionIds = skippedExpressionIds == null
                    ? List.of() : List.copyOf(skippedExpressionIds);
        }
    }

    // -- 진입점 --------------------------------------------------------

    public static MatchExpressionsResult match(String goldSql, String dialectToken,
                                               List<ExpressionCandidate> expressions) {
        return match(goldSql, dialectToken, expressions, SemanticNames.Fold.NONE);
    }

    /**
     * {@code fold} 를 SQL 과 body 양쪽의 table·column 이름에 걸고 대조한다 — 한쪽은 semantic 이름으로, 다른 쪽은
     * physical 이름으로 쓴 같은 조각을 같다고 본다. 양쪽에 같은 규칙이 걸리므로 안전하다(클래스 javadoc).
     */
    public static MatchExpressionsResult match(String goldSql, String dialectToken,
                                               List<ExpressionCandidate> expressions, SemanticNames.Fold fold) {
        Dialect dialect = Dialect.of(dialectToken);
        SemanticNames.Fold names = fold == null ? SemanticNames.Fold.NONE : fold;
        Prepared prepared = prepareCandidates(expressions, dialect, names);
        Matched matched = matchOne(goldSql, dialect, prepared.candidates(), names);
        return new MatchExpressionsResult(
                matched.error() != null ? List.of() : matched.ids(),
                prepared.skipped(), matched.error());
    }

    /**
     * 같은 후보를 N 개 gold 에 재사용한다. 후보 파싱·정규화를 1 회만 하고 전체에 공유한다.
     *
     * <p>{@code tables} 는 semantic table gold 라벨용이다 — gold 는 매칭 때문에 어차피 파싱하므로 여기
     * 같이 실어 보낸다. 없으면 호출자가 같은 SQL 을 분석 경로로 test 당 1 회씩 다시 파싱한다.
     */
    public static MatchExpressionsBatchOutcome matchBatch(List<MatchExpressionsBatchItem> items,
                                                          String dialectToken,
                                                          List<ExpressionCandidate> expressions) {
        Dialect dialect = Dialect.of(dialectToken);
        Prepared prepared = prepareCandidates(expressions, dialect, SemanticNames.Fold.NONE);

        List<MatchExpressionsBatchResultItem> results = new ArrayList<>();
        for (MatchExpressionsBatchItem item : items == null
                ? List.<MatchExpressionsBatchItem>of() : items) {
            Matched matched = matchOne(item.sql(), dialect, prepared.candidates(), SemanticNames.Fold.NONE);
            results.add(new MatchExpressionsBatchResultItem(
                    item.id(), matched.ids(), matched.tables(), matched.error()));
        }
        return new MatchExpressionsBatchOutcome(results, prepared.skipped());
    }

    // -- 후보 ----------------------------------------------------------

    private enum Mode { ALL, CONTAIN }

    /**
     * @param mode {@code ALL} 은 조각 body — 모든 part 가 gold 의 subtree 여야 한다(sources 는 빈 목록).
     *             {@code CONTAIN} 은 문장형 body — sources 전부 포함(게이트) + 모든 단위가 gold 안에 존재.
     */
    private record Candidate(long id, Mode mode, List<Expression> parts, List<Source> sources) {
    }

    private record Source(String kind, Expression node) {
    }

    private record Prepared(List<Candidate> candidates, List<Long> skipped) {
    }

    /**
     * 파싱 실패한 body 는 <b>어떤 gold 와도 매칭되지 않는다</b> — 호출자의 라벨에서 통째로
     * 사라지므로 조용히 버리지 않고 id 를 돌려주고 warn 을 남긴다.
     */
    private static Prepared prepareCandidates(List<ExpressionCandidate> expressions, Dialect dialect,
                                              SemanticNames.Fold fold) {
        List<Candidate> parsed = new ArrayList<>();
        List<Long> skipped = new ArrayList<>();
        int total = 0;
        for (ExpressionCandidate entry : expressions == null
                ? List.<ExpressionCandidate>of() : expressions) {
            if (entry == null || entry.expr() == null || entry.expr().isBlank()) {
                continue;
            }
            total++;
            List<Expression> bodyParts = parseBody(entry.expr(), dialect);
            if (bodyParts == null || bodyParts.isEmpty()) {
                skipped.add(entry.id());
                continue;
            }
            if (bodyParts.size() == 1 && isFullStatement(bodyParts.get(0))) {
                // 문장을 <b>먼저</b> 정규화하고 그 트리에서 단위를 뽑는다 — gold 도 통째로
                // 정규화한 뒤 훑으므로, 순서를 뒤집으면 같은 조각이 문맥에 따라 다른 모양이 된다.
                Expression statement = normalize(bodyParts.get(0), fold);
                parsed.add(new Candidate(entry.id(), Mode.CONTAIN,
                        statementUnits(statement), statementSources(statement)));
                continue;
            }
            List<Expression> normalized = new ArrayList<>();
            for (Expression part : bodyParts) {
                normalized.add(normalize(part, fold));
            }
            parsed.add(new Candidate(entry.id(), Mode.ALL, normalized, List.of()));
        }
        if (!skipped.isEmpty()) {
            log.warn("expression body 파싱 실패로 매칭 후보에서 제외: {}/{} - ids={} "
                            + "(제외된 body 는 어떤 gold SQL 과도 매칭되지 않는다)",
                    skipped.size(), total,
                    skipped.subList(0, Math.min(SKIPPED_SAMPLE_CAP, skipped.size())));
        }
        return new Prepared(parsed, skipped);
    }

    /**
     * body 를 매칭에 쓸 part 목록으로. 어떤 wrapper 로도 파싱되지 않으면 {@code null}.
     *
     * <p>{@code expr} 은 임의의 SQL 조각이다 — scalar · WHERE 조각 · FROM 조각 · 완전한 SELECT/CTE ·
     * table fragment 가 모두 정식 입력이다(저장 게이트 {@link SlExprWrapper} 가 받는 형태 전부). 그래서
     * {@code SELECT body} 하나로는 부족하다: 완전한 SELECT 를 그렇게 감싸면 파싱이 깨지고 그 후보가 통째로 빠진다.
     *
     * <p>wrapper 는 순서대로 시도하고 처음 성공한 것을 쓴다 — 형태를 정규식으로 확정해 하나만
     * 쓰면 {@code LEFT(name, 3)} 같은 이름 충돌에서 오판한다.
     */
    private static List<Expression> parseBody(String body, Dialect dialect) {
        String stripped = ExprComments.strip(body).strip();
        if (stripped.isEmpty()) {
            return null;
        }

        // (a) 완전한 SELECT/CTE. FROM 이 있으면 문장 전체가 하나의 part 다 — projection 으로
        //     쪼개면 FROM/WHERE 가 빠져 흔한 조각 하나만 남고, 그 조각을 가진 아무 gold 에나 붙는다.
        String head = stripped.toLowerCase(Locale.ROOT);
        if (head.startsWith("select") || head.startsWith("with")) {
            Expression parsed = tryParse(stripped, dialect);
            if (parsed != null) {
                if (isProjectionOnlySelect(parsed)) {
                    List<Expression> parts = projections((Select) parsed);
                    if (!parts.isEmpty()) {
                        return parts;
                    }
                } else {
                    return List.of(parsed);
                }
            }
        }

        // (b) projection / predicate 조각 — 가장 흔한 형태.
        Expression wrapped = tryParse("SELECT " + stripped, dialect);
        if (isProjectionOnlySelect(wrapped)) {
            List<Expression> parts = projections((Select) wrapped);
            if (!parts.isEmpty()) {
                return parts;
            }
        }

        // (c) FROM 조각 (FROM a JOIN b ON ...) — 자기 소스를 들고 있으니 문장형 body 로 본다.
        //     projection 자리를 `*` 로 채우는 이유: `*` 는 비교 단위가 아니라 소스와 ON·WHERE 단위만 남는다.
        //     `1` 같은 값을 채우면 그 리터럴이 단위가 되어 아무 gold 에도 붙지 않는다.
        if (FROM_FRAGMENT.matcher(stripped).find()) {
            Expression parsed = tryParse("SELECT * " + stripped, dialect);
            if (isFullStatement(parsed)) {
                return List.of(parsed);
            }
        }

        // (d) table fragment (LEFT JOIN t ON ...) 와 WHERE 조각 — dummy FROM 뒤에 붙여 파싱한다.
        Expression withDummy = tryParse(
                "SELECT 1 FROM " + JoinExprAnalyzer.WRAPPER_DUMMY_TABLE + " " + stripped, dialect);
        if (withDummy instanceof Select select) {
            if (!select.joins().isEmpty()) {
                return List.copyOf(select.joins());
            }
            // WHERE 조각은 술어 단위로 쪼갠다 — gold 는 조건을 덧붙이므로 통째로 비교하면 하나만 더해도
            // 불일치다. dummy 소스와 projection `1` 은 감싼 부분이라 단위에 넣지 않는다.
            if (WHERE_FRAGMENT.matcher(stripped).find() && select.where() != null) {
                List<Expression> parts = clauseUnits(select);
                if (!parts.isEmpty()) {
                    return parts;
                }
            }
        }
        return null;
    }

    private static Expression tryParse(String sql, Dialect dialect) {
        // 실패는 다음 wrapper 로 넘어가는 정상 흐름이라 여기서 로그를 남기지 않는다.
        try {
            return SqlAst.parseOne(sql, dialect);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * projection 목록이 아님을 드러내는 절들. {@code SELECT body} wrap 이 "성공" 했는지 판정한다 —
     * 파서는 관대해서 {@code SELECT LEFT JOIN t ON ...} 을 "LEFT 컬럼 + JOIN 절" 로 멀쩡히 읽는다.
     * 파싱 성공만 보고 projection 을 뽑으면 join fragment 가 컬럼 하나로 둔갑한다.
     */
    private static final List<String> NON_PROJECTION_ARGS = List.of(
            "from", "joins", "where", "group", "having", "qualify", "order", "limit", "offset",
            "with", "distinct");

    private static boolean isProjectionOnlySelect(Expression parsed) {
        if (!(parsed instanceof Select select)) {
            return false;
        }
        return NON_PROJECTION_ARGS.stream().noneMatch(key -> select.arg(key) != null);
    }

    private static List<Expression> projections(Select select) {
        List<Expression> out = new ArrayList<>();
        for (Expression projection : select.projections()) {
            out.add(projection instanceof Alias alias ? alias.node("this") : projection);
        }
        return out;
    }

    private static boolean isFullStatement(Expression node) {
        return node instanceof Select select && select.from() != null;
    }

    // -- gold ----------------------------------------------------------

    private record Gold(List<String> tables, List<Expression> nodes, List<Source> sources,
                        String error) {
    }

    private record Matched(List<Long> ids, List<String> tables, String error) {
    }

    /**
     * gold 한 건에서 후보와 <b>무관하게</b> 정해지는 재료. 그래서 캐시가 성립한다.
     *
     * <p>⚠️ 캐시가 돌려주는 트리를 <b>변형하면 안 된다</b>. 다음 호출이 같은 객체를 받는다.
     * 매칭 경로는 타입 검사와 {@code equals} 만 쓰는 읽기 전용이고, 변형은 전부 {@code normalize}
     * 안에서 사본에 대해 끝난다. 매칭 쪽에 {@code set()} 을 들이면 그 순간 캐시가 조용히 오염된다.
     */
    private static final Map<String, Gold> GOLD_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Gold> eldest) {
                    return size() > GOLD_CACHE_MAX;
                }
            });

    private static Gold prepareGold(String sql, Dialect dialect, SemanticNames.Fold fold) {
        // 접기가 걸린 gold 는 캐시하지 않는다 — 같은 SQL 도 접기가 다르면 다른 트리이고, 그 호출자(분석 근거)는 답마다 한 번이다.
        if (!fold.isEmpty()) {
            return parseGold(sql, dialect, fold);
        }
        return GOLD_CACHE.computeIfAbsent(dialect.token() + " " + sql, key -> parseGold(sql, dialect, fold));
    }

    private static Gold parseGold(String sql, Dialect dialect, SemanticNames.Fold fold) {
        Expression goldAst;
        try {
            goldAst = SqlAst.parseOne(sql, dialect);
        } catch (RuntimeException e) {
            log.warn("match_expressions gold 파싱 실패: {} (sqlLength={})", e.getClass().getSimpleName(), sql.length());
            return new Gold(List.of(), null, List.of(),
                    "gold sql parse failed: " + e.getMessage());
        }
        // ⚠️ 테이블 이름은 정규화 <b>전</b>에서 뽑는다 — 정규화가 한정자를 지우고 소문자로 접는다.
        // 테이블 자리의 이름을 직접 훑으면 CTE 이름까지 담긴다 — 참조 추출이 유일한 기준이다.
        List<String> tables = SqlReferences.extract(goldAst, dialect, null).tables();
        Expression normalized = normalize(goldAst, fold);
        return new Gold(tables, normalized.walk(), allSources(normalized), null);
    }

    private static Matched matchOne(String sql, Dialect dialect, List<Candidate> candidates,
                                    SemanticNames.Fold fold) {
        if (sql == null || sql.isBlank()) {
            return new Matched(List.of(), List.of(), null);
        }
        Gold gold = prepareGold(sql, dialect, fold);
        if (gold.error() != null) {
            return new Matched(List.of(), List.of(), gold.error());
        }
        if (gold.nodes() == null) {
            return new Matched(List.of(), List.of(), null);
        }

        List<Long> matched = new ArrayList<>();
        for (Candidate candidate : candidates) {
            boolean hit = candidate.mode() == Mode.CONTAIN
                    ? containedInGold(candidate, gold)
                    : candidate.parts().stream().allMatch(part -> matchesAny(part, gold.nodes()));
            if (hit) {
                matched.add(candidate.id());
            }
        }
        return new Matched(matched, gold.tables(), null);
    }

    /**
     * 문장형 판정은 <b>포함관계</b>다: expression 의 소스와 단위가 전부 gold 안에 있으면 매칭.
     * "gold 는 이 패턴을 그대로 쓰고 조건을 더한 것" 이라는 뜻이며 역은 요구하지 않는다.
     *
     * <p>소스를 <b>따로 게이트로</b> 두는 이유: 소스를 단위에 섞으면 인라인뷰처럼 큰 node 하나가
     * 일치율을 지배해 WHERE·projection 차이를 못 본다. 반대로 소스만 보고 통과시키면 같은 테이블을
     * 읽는 서로 다른 expression 이 전부 같은 gold 에 붙어 라벨이 뭉개진다.
     *
     * <p>⛔ 일치율 임계(예: 60%)로 완화하지 말 것 — 실측(gold 36, expression 13)에서 임계를 0.7 까지
     * 낮춰도 evaluable 은 18에서 19로 1 건 느는 반면 gold 당 매칭 수가 1.1에서 3.1로 뛰어 라벨이 흐려진다.
     */
    private static boolean containedInGold(Candidate candidate, Gold gold) {
        // 단위가 하나도 없는 body 는 `SELECT * FROM t` 뿐이다(`*` 는 비교 단위가 아니다).
        // 소스만으로 통과시키면 그 테이블을 읽는 <b>모든</b> gold 에 붙는다 — 근거 없는 라벨이다.
        if (candidate.sources().isEmpty() || candidate.parts().isEmpty()) {
            return false;
        }
        for (Source source : candidate.sources()) {
            if (!matchesSource(source, gold.sources())) {
                return false;
            }
        }
        return candidate.parts().stream().allMatch(unit -> matchesAny(unit, gold.nodes()));
    }

    private static boolean matchesAny(Expression normalized, List<Expression> goldNodes) {
        for (Expression node : goldNodes) {
            if (node.getClass() == normalized.getClass() && node.equals(normalized)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesSource(Source source, List<Source> goldSources) {
        for (Source gold : goldSources) {
            if (gold.kind().equals(source.kind())
                    && gold.node().getClass() == source.node().getClass()
                    && gold.node().equals(source.node())) {
                return true;
            }
        }
        return false;
    }

    // -- 분해 ----------------------------------------------------------

    /**
     * {@code FROM a JOIN b} 와 {@code FROM b JOIN a} 는 같은 질의이므로 INNER 계열은 base FROM 과
     * 한 키로 접어 조인 순서에 무관하게 만든다. 반대로 OUTER 계열은 방향이 의미를 바꾸므로
     * ({@code a LEFT JOIN b} 는 {@code b LEFT JOIN a} 와 다르다) 반드시 갈라야 한다.
     */
    private static String joinKind(Join join) {
        String side = join.string("side");
        if (side != null && !side.isBlank()) {
            return side.toUpperCase(Locale.ROOT);
        }
        String kind = join.string("kind");
        return "CROSS".equalsIgnoreCase(kind) ? "CROSS" : INNER;
    }

    /**
     * FROM/JOIN 이 읽는 대상을 (조인 종류, node) 로. 종류를 함께 들지 않으면 {@code LEFT JOIN} 을
     * 쓴 expression 이 {@code INNER JOIN} 인 gold 에 붙는다 — 행 집합이 다른데 같다고 판정한다.
     */
    private static List<Source> statementSources(Expression statement) {
        List<Source> out = new ArrayList<>();
        if (!(statement instanceof Select select)) {
            return out;
        }
        From from = select.from();
        if (from != null && from.node("this") != null) {
            out.add(new Source(INNER, from.node("this")));
        }
        for (Expression node : select.joins()) {
            Join join = (Join) node;
            if (join.target() != null) {
                out.add(new Source(joinKind(join), join.target()));
            }
        }
        return out;
    }

    /**
     * 문장형 body 를 gold 와 대조할 단위로 분해한다 — projection · join ON · WHERE predicate ·
     * GROUP BY/ORDER BY 식. WHERE 와 ON 은 top-level AND 로 쪼갠다: gold 는 보통 조건을
     * <i>덧붙이므로</i>, 통짜로 비교하면 하나만 달라도 전부 불일치가 된다.
     *
     * <p>소스는 여기 넣지 않는다 — 게이트에서 이미 전부 요구하므로, 단위에도 넣으면 일치율이
     * 소스 쪽으로 쏠려 WHERE/projection 차이를 못 본다.
     */
    private static List<Expression> statementUnits(Expression statement) {
        List<Expression> units = new ArrayList<>();
        if (!(statement instanceof Select select)) {
            return units;
        }
        // CTE 정의를 빼면 `WITH x AS (...) SELECT id FROM x` 가 소스 x 만 보고 통과해, 정의가 전혀
        // 다른 gold 에도 붙는다 — CTE 본문이 곧 이 body 의 알맹이다.
        With with = (With) select.node("with");
        if (with != null) {
            units.addAll(with.list("expressions"));
        }
        units.addAll(projections(select));
        units.addAll(clauseUnits(select));
        units.removeIf(unit -> unit == null || unit instanceof Star);
        return units;
    }

    /** projection·CTE 를 뺀 절 단위 — join ON · WHERE predicate · GROUP BY/ORDER BY 식. */
    private static List<Expression> clauseUnits(Select select) {
        List<Expression> units = new ArrayList<>();
        for (Expression node : select.joins()) {
            Join join = (Join) node;
            if (join.on() != null) {
                units.addAll(splitConjunction(join.on()));
            }
        }
        Where where = select.where();
        if (where != null && where.node("this") != null) {
            units.addAll(splitConjunction(where.node("this")));
        }
        Group group = (Group) select.node("group");
        if (group != null) {
            units.addAll(group.list("expressions"));
        }
        Order order = (Order) select.node("order");
        if (order != null) {
            for (Expression item : order.list("expressions")) {
                units.add(item instanceof Ordered ordered ? ordered.node("this") : item);
            }
        }
        units.removeIf(unit -> unit == null || unit instanceof Star);
        return units;
    }

    private static List<Expression> splitConjunction(Expression node) {
        if (node instanceof And and) {
            List<Expression> out = new ArrayList<>(splitConjunction(and.left()));
            out.addAll(splitConjunction(and.right()));
            return out;
        }
        if (node instanceof Paren paren && paren.node("this") != null) {
            return splitConjunction(paren.node("this"));
        }
        List<Expression> single = new ArrayList<>();
        single.add(node);
        return single;
    }

    /** gold 전체(중첩 서브쿼리 포함)의 FROM/JOIN 소스. */
    private static List<Source> allSources(Expression gold) {
        List<Source> out = new ArrayList<>();
        for (Expression node : gold.walk()) {
            if (node instanceof Select) {
                out.addAll(statementSources(node));
            }
        }
        return out;
    }

    // -- 정규화 --------------------------------------------------------

    /** 같은 뜻의 다른 이름. 파싱은 원문대로 두고 <b>비교할 때만</b> 접는다. */
    private static final Set<String> COALESCE_SYNONYMS = Set.of("NVL", "IFNULL", "ISNULL");

    /** {@code a > b} 를 {@code b < a} 로 뒤집을 때 쓰는 짝. EQ/NEQ 는 교환법칙이라 여기 없다. */
    private static final Map<Class<?>, Supplier<Expression>> FLIPPED = Map.of(
            GT.class, LT::new, LT.class, GT::new, GTE.class, LTE::new, LTE.class, GTE::new);

    private static boolean isComparison(Expression node) {
        return node instanceof EQ || node instanceof NEQ || node instanceof GT
                || node instanceof LT || node instanceof GTE || node instanceof LTE;
    }

    /**
     * 같은 의미의 다른 표기를 하나로 접는다. 구조 동등성이 args 동일성 기반이라, 여기서 접지 않은
     * 표기 차이는 전부 불일치가 된다.
     *
     * <p>⛔ {@code kind}/{@code side} 는 접지 말 것 — {@code LEFT JOIN} 과 {@code INNER JOIN} 은
     * 의미가 다르다.
     */
    private static Expression normalize(Expression node, SemanticNames.Fold fold) {
        Expression copy = node.copy();
        for (Column column : copy.findAll(Column.class)) {
            column.set("table", null);
            column.set("db", null);
            column.set("catalog", null);
            column.set("outer", null);
        }
        // 테이블 별칭·스키마 접두. 소스 게이트가 Table node 를 통째로 비교하므로, 안 지우면 별칭
        // 하나(A 대 M)나 스키마 접두 유무만으로 문장형 expression 이 통째로 떨어진다.
        for (Table table : copy.findAll(Table.class)) {
            table.set("alias", null);
            table.set("db", null);
            table.set("catalog", null);
        }
        for (Subquery subquery : copy.findAll(Subquery.class)) {
            subquery.set("alias", null);
        }
        for (Identifier identifier : copy.findAll(Identifier.class)) {
            if (identifier.name() != null) {
                identifier.set("this", identifier.name().toLowerCase(Locale.ROOT));
            }
            identifier.set("quoted", false);
        }
        foldNames(copy, fold);
        // 리터럴의 문자열 여부: '01' 과 01 은 표기 차이일 뿐 같은 자리를 가리킨다.
        // ('1' 과 '01' 은 값 자체가 달라 그대로 구분된다 — 접히는 건 따옴표 유무뿐이다.)
        for (Literal literal : copy.findAll(Literal.class)) {
            literal.set("is_string", false);
        }
        copy = foldSynonyms(copy);
        return canonicalizeComparisons(copy);
    }

    /** 소문자로 접은 뒤에 건다 — {@code fold} 의 키와 값이 소문자다. */
    private static void foldNames(Expression root, SemanticNames.Fold fold) {
        if (fold.isEmpty()) {
            return;
        }
        for (Column column : root.findAll(Column.class)) {
            Identifier identifier = column.identifier();
            if (identifier != null && identifier.name() != null) {
                String folded = fold.columns().get(identifier.name());
                if (folded != null) identifier.set("this", folded);
            }
        }
        for (Table table : root.findAll(Table.class)) {
            Identifier identifier = table.identifier();
            if (identifier != null && identifier.name() != null) {
                String folded = fold.tables().get(identifier.name());
                if (folded != null) identifier.set("this", folded);
            }
        }
    }

    private static Expression foldSynonyms(Expression root) {
        Expression current = root;
        for (Anonymous call : List.copyOf(current.findAll(Anonymous.class))) {
            String name = call.string("this");
            if (name == null) {
                continue;
            }
            String upper = name.toUpperCase(Locale.ROOT);
            List<Expression> arguments = call.list("expressions");
            Expression folded = null;
            if (COALESCE_SYNONYMS.contains(upper) && !arguments.isEmpty()) {
                folded = coalesceOf(arguments);
            } else if ("DECODE".equals(upper) && arguments.size() >= 3) {
                folded = decodeAsCase(arguments);
            }
            if (folded == null) {
                continue;
            }
            Expression replaced = call.replaceWith(folded);
            if (call == current) {
                current = replaced;
            }
        }
        return current;
    }

    private static Expression coalesceOf(List<Expression> arguments) {
        Coalesce folded = new Coalesce();
        folded.set("this", arguments.get(0));
        if (arguments.size() > 1) {
            folded.set("expressions", new ArrayList<>(arguments.subList(1, arguments.size())));
        }
        return folded;
    }

    /**
     * {@code DECODE(x, s1, r1, s2, r2, …, default)} 를 그 뜻인 CASE 로 편다.
     *
     * <p>Oracle 저작자는 CASE 대신 DECODE 를 쓰는 일이 흔하다 — 접지 않으면 같은 조건이 손에 따라
     * 다른 라벨을 받는다. <b>파서가 아니라 여기서 접는 이유</b>는 파싱 시점에 접으면 재생성이
     * 고객의 {@code DECODE} 를 {@code CASE} 로 바꿔 놓기 때문이다.
     */
    private static Expression decodeAsCase(List<Expression> arguments) {
        Expression subject = arguments.get(0);
        List<Expression> branches = new ArrayList<>();
        int at = 1;
        for (; at + 1 < arguments.size(); at += 2) {
            EQ condition = new EQ();
            condition.set("this", subject.copy());
            condition.set("expression", arguments.get(at));
            If branch = new If();
            branch.set("this", condition);
            branch.set("true", arguments.get(at + 1));
            branches.add(branch);
        }
        if (branches.isEmpty()) {
            return null;
        }
        Case folded = new Case();
        folded.set("ifs", branches);
        // 짝을 못 이룬 마지막 인자가 기본값이다.
        if (at < arguments.size()) {
            folded.set("default", arguments.get(at));
        }
        return folded;
    }

    /**
     * 비교식의 좌우를 한 방향으로 정렬한다 — {@code '01' = status} 와 {@code status = '01'},
     * {@code 500000 < amt} 와 {@code amt > 500000} 은 저작 습관 차이일 뿐 같은 조건이다.
     *
     * <p>정렬 키는 정규 AST 덤프다. 의미가 있는 순서가 아니라 <b>결정적이기만 하면</b> 되고,
     * 양쪽에 같은 규칙이 걸리므로 그것으로 충분하다.
     */
    private static Expression canonicalizeComparisons(Expression root) {
        Expression current = root;
        if (isComparison(current)) {
            Expression replacement = reorder(current);
            if (replacement != null) {
                current = replacement;
            }
        }
        for (Expression node : List.copyOf(current.walk())) {
            if (node == current || !isComparison(node)) {
                continue;
            }
            Expression replacement = reorder(node);
            if (replacement != null) {
                node.replaceWith(replacement);
            }
        }
        return current;
    }

    /** @return node 를 갈아야 하면 새 node, 제자리에서 끝났거나 뒤집을 필요가 없으면 {@code null} */
    private static Expression reorder(Expression node) {
        Expression left = node.node("this");
        Expression right = node.node("expression");
        if (left == null || right == null || AstDump.of(left).compareTo(AstDump.of(right)) <= 0) {
            return null;
        }
        if (node instanceof EQ || node instanceof NEQ) {
            // 교환법칙 — 자리만 바꾸면 되고 node 교체가 필요 없다.
            node.set("this", right);
            node.set("expression", left);
            return null;
        }
        Expression flipped = FLIPPED.get(node.getClass()).get();
        flipped.set("this", right);
        flipped.set("expression", left);
        return flipped;
    }
}
