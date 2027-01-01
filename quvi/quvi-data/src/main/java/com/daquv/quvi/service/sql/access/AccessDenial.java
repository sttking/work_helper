package com.daquv.quvi.service.sql.access;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quvi.agent.nl2sql.prompt.SemanticSchemaBuilder;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.ScopeBuilder;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.And;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.In;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.NEQ;
import com.daquv.quvi.sqlast.exp.Not;
import com.daquv.quvi.sqlast.exp.Or;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Where;

import lombok.extern.slf4j.Slf4j;

/**
 * {@code type: deny} 규칙의 판정 — 조건이 참이 아니면 그 semantic table 을 짚은 질의를 <b>거부</b>한다.
 *
 * <p>나머지 세 종류와 달리 SQL 을 다시 쓰지 않는다. 조건은 Request Attribute 만 보고, <b>컬럼을 쓸 수
 * 없다</b> — 답이 SQL 을 쓰기 전에 나와야 하므로 DB 에 물어볼 수 없다.
 *
 * <p><b>조건은 SQL 에 들어가지 않는다.</b> 파싱은 조건을 읽기 위한 것이고, 읽은 결과는 참·거짓
 * 하나다. 그래서 값을 문자열로 꽂는 일도 여기서는 없다 — placeholder 는 속성 목록으로 바로 풀린다.
 *
 * <p><b>판정은 3치가 아니라 2치다 — 참이 아니면 전부 거부다.</b> 속성이 안 왔든, 조건이 읽을 수
 * 없는 모양이든, 조건이 거짓이든 결과는 같다. 못 걸면 그냥 열리는 규칙은 권한이라는 말이 성립하지
 * 않는다.
 *
 * <p><b>목록값의 의미</b>: 한 속성이 값을 여럿 들고 있으면 그 사람이 그 값을 <b>전부</b> 가진
 * 것이다. 그래서 {@code {{depts}} IN ('A','B')} 는 "내 부서 중 하나라도 A·B 에 있으면 참"이다.
 * 빈 목록은 어떤 값과도 겹치지 않으므로 거짓이다.
 */
@Slf4j
public final class AccessDenial {

    /**
     * 조건을 읽는 방언 — 연결 방언을 따르지 않는다.
     *
     * <p>조건에는 식별자가 없고 리터럴과 연산자뿐이라 방언마다 달라질 것이 없다. 반대로 연결
     * 방언을 따르면 <b>같은 조건이 연결마다 다르게 판정될</b> 수 있고, 판정이 갈리는 방향은
     * 아무도 예측하지 못한다. 등록 시점 검증과 실행 시점 판정이 같은 눈으로 읽는 것이 요점이다.
     */
    private static final Dialect CONDITION_DIALECT = Dialect.of("postgres");

    private AccessDenial() {}

    /**
     * 이 질의가 짚은 semantic table 중 조건이 참이 아닌 것들의 <b>운영 로그용</b> 이름. 비어 있으면 통과다.
     *
     * <p>⚠️ 돌려주는 이름은 로그까지다 — 응답·거부 사유에 실으면 그 문자열이 답변으로 새어
     * "그런 테이블이 있다"를 알린다.
     *
     * @param dialect        {@code parsed} 를 읽은 방언
     * @param targetSourceId 문장이 실행될 소스의 binding. 모르면 {@code null} — 같은 이름의 모든 소스 후보를 본다
     */
    static List<String> deniedTables(Map<String, Object> manifest, Expression parsed, Dialect dialect,
                                     RequestAttributes attributes, Long targetSourceId) {
        SemanticTableIndex<List<String>> conditionsByTable = denyConditions(manifest, targetSourceId);
        if (!conditionsByTable.hasValues()) {
            return List.of();
        }
        RequestAttributes attrs = attributes != null ? attributes : RequestAttributes.empty();
        // 이름 해소가 안 되는 문장은 CTE 를 가려낼 수 없다 — 그때는 모든 이름을 판정한다(fail-closed).
        Set<Table> cteReferences = ScopeBuilder.build(parsed, dialect)
                .map(AccessShaper::cteReferences).orElse(Set.of());
        Set<String> denied = new LinkedHashSet<>();
        for (Table table : parsed.findAll(Table.class)) {
            if (cteReferences.contains(table)) {
                continue;
            }
            String name = table.name();
            if (name == null) {
                continue;
            }
            // schema 를 안 밝혀 같은 이름의 어느 테이블인지 모르면 그 후보 중 하나라도 닫혔을 때 막는다.
            SemanticTableIndex.Lookup<List<String>> lookup = conditionsByTable.find(table);
            for (List<String> conditions : lookup.candidates()) {
                if (conditions != null && conditions.stream().anyMatch(condition -> !isTrue(condition, attrs))) {
                    denied.add(name);
                    break;
                }
            }
        }
        return List.copyOf(denied);
    }

    /**
     * 이번 요청자에게 닫힌 semantic table 의 <b>논리 이름</b>들 — 에이전트가 읽는 카탈로그에서 빼기 위한 것이다.
     *
     * <p><b>이것은 방어선이 아니다.</b> 방어선은 실행 전 판정({@link #deniedTables})이고, 여기서
     * 빠뜨린 경로가 있어도 새는 것은 행이 아니라 헛돈 turn 이다. 그래서 이름 해소 분석기·셰이퍼에는
     * 걸지 않는다 — 둘이 막힌 semantic table 을 모르면 판정할 재료를 잃는다.
     */
    @SuppressWarnings("unchecked")
    public static Set<String> deniedTableNames(Map<String, Object> manifest,
                                               RequestAttributes attributes) {
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> semanticTables)) {
            return Set.of();
        }
        RequestAttributes attrs = attributes != null ? attributes : RequestAttributes.empty();
        Set<String> denied = new LinkedHashSet<>();
        for (Object entry : semanticTables) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Object name = ((Map<String, Object>) raw).get("name");
            if (name == null) {
                continue;
            }
            // 그 semantic table 자신의 조건이다 — 이름으로 찾으면 다른 semantic table 의 물리 이름이 같은 키를 먼저 차지할 수 있다.
            List<String> conditions = conditionsOf((Map<String, Object>) raw);
            if (conditions.isEmpty()) {
                continue;
            }
            for (String condition : conditions) {
                if (!isTrue(condition, attrs)) {
                    denied.add(name.toString());
                    break;
                }
            }
        }
        return denied;
    }

    /**
     * 이번 요청자에게 닫힌 semantic table 을 뺀 manifest — 에이전트가 읽는 표면들이 이것을 본다.
     *
     * <p>닫힌 semantic table 이 없으면 <b>받은 인스턴스를 그대로</b> 돌려준다. 로더가 인스턴스 캐시라 참조
     * 동일성이 "같은 SL version" 을 뜻하는 자리가 있고, 규칙을 안 쓰는 배포에서 복사본을 만들면 그
     * 동일성이 깨진다.
     */
    public static Map<String, Object> withoutDenied(Map<String, Object> manifest,
                                                    RequestAttributes attributes) {
        Set<String> denied = deniedTableNames(manifest, attributes);
        if (denied.isEmpty()) {
            return manifest;
        }
        // 닫힌 semantic table 을 잇는 join 과 그 semantic table 을 쓰는 expression 도 함께 뺀다 — 남으면 agent 가 그 semantic table 을 다시 끌어온다.
        return SemanticSchemaBuilder.withoutTables(manifest, denied);
    }

    @SuppressWarnings("unchecked")
    private static SemanticTableIndex<List<String>> denyConditions(Map<String, Object> manifest, Long targetSourceId) {
        SemanticTableIndex<List<String>> byTable = new SemanticTableIndex<>(targetSourceId);
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> semanticTables)) {
            return byTable;
        }
        for (Object entry : semanticTables) {
            if (entry instanceof Map<?, ?> raw) {
                List<String> conditions = conditionsOf((Map<String, Object>) raw);
                byTable.add((Map<String, Object>) raw, conditions.isEmpty() ? null : conditions);
            }
        }
        return byTable;
    }

    private static List<String> conditionsOf(Map<String, Object> semanticTable) {
        List<?> rules = AccessRuleType.rulesOf(semanticTable);
        if (rules == null || rules.isEmpty()) {
            return List.of();
        }
        List<String> conditions = new ArrayList<>();
        for (Object ruleEntry : rules) {
            if (!(ruleEntry instanceof Map<?, ?> rule)) {
                continue;
            }
            Object type = rule.get("type");
            if (type == null
                    || !AccessRuleType.DENY.token().equals(type.toString().strip().toLowerCase(Locale.ROOT))) {
                continue;
            }
            Object expression = rule.get("expression");
            String text = expression == null ? null : expression.toString().strip();
            // 조건이 비면 "아무 조건 없이 전원 차단" 이 된다 — 그건 semantic table 을 Semantic Layer 에서
            // 빼는 것과 같은 일이라 규칙으로 표현하지 않는다. 등록 검증이 먼저 막는다.
            if (text != null && !text.isEmpty()) {
                conditions.add(text);
            }
        }
        return conditions;
    }

    // -- 등록 검증 -----------------------------------------------------

    /**
     * 이 조건을 {@code deny} 규칙으로 저장할 수 있는가 — 못 쓰는 이유 한 문장, 쓸 수 있으면 {@code null}.
     *
     * <p>런타임 판정이 참이 아닌 모든 것을 거부로 접으므로, 여기서 안 막으면 <b>영영 아무도 못 보는</b>
     * 규칙이 조용히 저장된다. 그 침묵이 이 검증이 막는 실패다.
     */
    public static String rejectionOf(String condition) {
        String text = condition == null ? "" : condition.strip();
        if (text.isEmpty()) {
            return "테이블 거부 규칙에는 조건이 있어야 합니다 — 조건 없는 거부는 그 Semantic Table 을 "
                    + "Semantic Layer 에서 빼는 것과 같은 일입니다.";
        }
        return rejectionOf(text, "테이블 거부 규칙");
    }

    /**
     * 같은 판정을 다른 규칙의 조건에 — 열 제한(COLUMN)의 "볼 사람" 조건도 이 문법이다. {@code label} 은
     * 문장 앞머리에 들어갈 규칙 이름이다. 빈 조건은 호출자가 먼저 거른다.
     */
    public static String rejectionOf(String condition, String label) {
        String text = condition == null ? "" : condition.strip();
        Values.Sentinels sentinels = new Values.Sentinels();
        String sentinelized = sentinels.sentinelize(text);
        if (sentinelized.equals(text)) {
            return label + "의 조건에는 Request Attribute 자리({{변수}})가 하나 이상 있어야 합니다 — "
                    + "속성을 안 보는 조건은 전원에게 똑같이 걸립니다: " + text;
        }
        Expression parsed;
        try {
            parsed = parseCondition(sentinelized);
        } catch (RuntimeException e) {
            return label + "의 조건을 읽을 수 없습니다: " + text;
        }
        if (parsed == null) {
            return label + "의 조건이 술어가 아닙니다: " + text;
        }
        if (!parsed.findAll(Column.class).isEmpty()) {
            return label + "의 조건에는 컬럼을 쓸 수 없습니다 — 답이 SQL 을 쓰기 전에 나와야 "
                    + "하므로 DB 에 물어볼 수 없습니다: " + text;
        }
        return supported(parsed)
                ? null
                : label + "의 조건에 판정할 수 없는 모양이 있습니다 — 쓸 수 있는 것은 "
                        + "=, <>, IN, NOT, AND, OR 와 괄호뿐입니다: " + text;
    }

    // 등록 시점 검증(rejectionOf·satisfyingValues)과 실행 시점 판정(isTrue)이 이 한 곳으로 읽는다 —
    // 갈라지면 저장 때 통과한 조건이 실행 때 다르게 판정된다.
    private static Expression parseCondition(String sentinelized) {
        return parsePredicate(sentinelized, CONDITION_DIALECT);
    }

    /**
     * 술어 조각 하나를 WHERE 자리에 놓고 읽는다. 술어가 아니면 {@code null}, 읽지 못하면 던진다 —
     * 두 경우의 거부 문구가 호출자마다 달라서 예외를 접지 않는다.
     */
    static Expression parsePredicate(String predicate, Dialect dialect) {
        Expression holder = SqlAst.parseOne("SELECT 1 WHERE " + predicate, dialect);
        Where where = holder instanceof Select select ? select.where() : null;
        return where == null ? null : where.node("this");
    }

    /** {@link #evaluate} 가 읽을 수 있는 모양인가 — 둘이 같이 움직여야 한다. */
    private static boolean supported(Expression node) {
        if (node instanceof Paren paren) {
            return supported(paren.node("this"));
        }
        if (node instanceof Not not) {
            return supported(not.operand());
        }
        if (node instanceof And and) {
            return supported(and.left()) && supported(and.right());
        }
        if (node instanceof Or or) {
            return supported(or.left()) && supported(or.right());
        }
        if (node instanceof In in) {
            if (in.arg("query") != null || !supportedValue(in.node("this"))) {
                return false;
            }
            for (Expression element : in.list("expressions")) {
                if (!supportedValue(element)) {
                    return false;
                }
            }
            return true;
        }
        if (node instanceof EQ eq) {
            return supportedValue(eq.left()) && supportedValue(eq.right());
        }
        if (node instanceof NEQ neq) {
            return supportedValue(neq.left()) && supportedValue(neq.right());
        }
        return false;
    }

    private static boolean supportedValue(Expression node) {
        if (node instanceof Paren paren) {
            return supportedValue(paren.node("this"));
        }
        return node instanceof Literal;
    }

    /**
     * 이 조건을 참으로 만드는 값들 — {@code 속성 이름 → 값 목록}. 겹침을 <b>저장 시점에</b> 보려는
     * 쪽이 쓴다. 이름은 {@link RequestAttributes#normalize} 로 접은 키다 — 판정이 그 키로 읽으므로,
     * 표기만 다른 두 자리({@code {{deptCd}}}·{@code {{dept_cd}}})를 다른 속성으로 보면 겹침을 놓친다.
     *
     * <p><b>모양이 단순할 때만 답한다.</b> {@code {{x}} = 'a'} 와 {@code {{x}} IN ('a','b')},
     * 그리고 그 둘을 {@code OR} 로만 이은 것까지다. {@code AND}·{@code NOT} 이 섞이면 값을 넣어
     * 보지 않고는 알 수 없으므로 {@code null} 을 돌려준다 — 모르는 것을 아는 척하면 안 겹치는
     * 조건이 겹친다고 거부된다.
     *
     * @return 못 읽거나 단순하지 않으면 {@code null}
     */
    public static Map<String, List<String>> satisfyingValues(String condition) {
        if (condition == null || condition.isBlank()) {
            return null;
        }
        Values.Sentinels sentinels = new Values.Sentinels();
        Expression parsed;
        try {
            parsed = parseCondition(sentinels.sentinelize(condition));
        } catch (RuntimeException e) {
            return null;
        }
        if (parsed == null) {
            return null;
        }
        Map<String, List<String>> out = new LinkedHashMap<>();
        return collectSatisfying(parsed, sentinels, out) ? out : null;
    }

    private static boolean collectSatisfying(Expression node, Values.Sentinels sentinels,
                                             Map<String, List<String>> out) {
        if (node instanceof Paren paren) {
            return collectSatisfying(paren.node("this"), sentinels, out);
        }
        if (node instanceof Or or) {
            return collectSatisfying(or.left(), sentinels, out)
                    && collectSatisfying(or.right(), sentinels, out);
        }
        if (node instanceof In in) {
            String name = placeholderName(in.node("this"), sentinels);
            if (name == null || in.arg("query") != null) {
                return false;
            }
            for (Expression element : in.list("expressions")) {
                String literal = plainLiteral(element, sentinels);
                if (literal == null) {
                    return false;
                }
                out.computeIfAbsent(RequestAttributes.normalize(name), key -> new ArrayList<>()).add(literal);
            }
            return true;
        }
        if (node instanceof EQ eq) {
            String name = placeholderName(eq.left(), sentinels);
            String literal = plainLiteral(eq.right(), sentinels);
            if (name == null) {
                name = placeholderName(eq.right(), sentinels);
                literal = plainLiteral(eq.left(), sentinels);
            }
            if (name == null || literal == null) {
                return false;
            }
            out.computeIfAbsent(RequestAttributes.normalize(name), key -> new ArrayList<>()).add(literal);
            return true;
        }
        return false;
    }

    /** placeholder 자리면 그 속성 이름, 아니면 {@code null}. */
    private static String placeholderName(Expression node, Values.Sentinels sentinels) {
        Expression at = node instanceof Paren paren ? paren.node("this") : node;
        return at instanceof Literal literal ? sentinels.nameOf(literal.value()) : null;
    }

    /** placeholder 가 아닌 리터럴이면 그 값, 아니면 {@code null}. */
    private static String plainLiteral(Expression node, Values.Sentinels sentinels) {
        Expression at = node instanceof Paren paren ? paren.node("this") : node;
        if (!(at instanceof Literal literal) || sentinels.nameOf(literal.value()) != null) {
            return null;
        }
        return literal.value();
    }

    // -- 조건 판정 -----------------------------------------------------

    /**
     * 조건 문자열 하나의 판정. 참이 아닌 모든 경우(거짓·못 읽음·값 없음)가 {@code false} 다.
     *
     * <p>{@code deny} 규칙 밖에서도 쓴다 — 범위 Assignment Condition 이 같은 문법·같은 제약·같은 fail 방향을
     * 가지므로 판정기가 하나다. 갈라지는 순간 운영자가 두 문법을 배우게 된다.
     */
    public static boolean isTrue(String condition, RequestAttributes attributes) {
        Values.Sentinels sentinels = new Values.Sentinels();
        Expression parsed;
        try {
            parsed = parseCondition(sentinels.sentinelize(condition));
        } catch (RuntimeException e) {
            log.warn("조건을 읽을 수 없어 거부한다: [{}] {}", condition, e.getMessage());
            return false;
        }
        if (parsed == null) {
            log.warn("조건이 술어가 아니라 거부한다: [{}]", condition);
            return false;
        }
        Boolean verdict = evaluate(parsed, sentinels, attributes);
        return Boolean.TRUE.equals(verdict);
    }

    /** {@code null} = 읽을 수 없거나 값이 없다 — 호출자가 거부로 접는다. */
    private static Boolean evaluate(Expression node, Values.Sentinels sentinels,
                                    RequestAttributes attributes) {
        if (node instanceof Paren paren) {
            return evaluate(paren.node("this"), sentinels, attributes);
        }
        if (node instanceof Not not) {
            Boolean operand = evaluate(not.operand(), sentinels, attributes);
            return operand == null ? null : !operand;
        }
        // AND·OR 는 한쪽만으로 답이 나면 나머지를 안 본다 — 3치 논리다.
        // {@code 참 OR 모름} 을 모름으로 접으면 "부서가 맞으면 통과" 규칙이 직급 속성이 안 왔다는
        // 이유로 막히고, 그 거부는 운영자가 쓴 조건 어디에도 안 적혀 있다.
        if (node instanceof And and) {
            Boolean left = evaluate(and.left(), sentinels, attributes);
            if (Boolean.FALSE.equals(left)) {
                return false;
            }
            Boolean right = evaluate(and.right(), sentinels, attributes);
            if (Boolean.FALSE.equals(right)) {
                return false;
            }
            return left == null || right == null ? null : true;
        }
        if (node instanceof Or or) {
            Boolean left = evaluate(or.left(), sentinels, attributes);
            if (Boolean.TRUE.equals(left)) {
                return true;
            }
            Boolean right = evaluate(or.right(), sentinels, attributes);
            if (Boolean.TRUE.equals(right)) {
                return true;
            }
            return left == null || right == null ? null : false;
        }
        if (node instanceof In in) {
            List<String> left = values(in.node("this"), sentinels, attributes);
            if (left == null || in.arg("query") != null) {
                // 서브쿼리는 DB 에 물어보는 것이라 이 자리에 올 수 없다.
                return null;
            }
            Set<String> right = new LinkedHashSet<>();
            for (Expression element : in.list("expressions")) {
                List<String> columnValues = values(element, sentinels, attributes);
                if (columnValues == null) {
                    return null;
                }
                right.addAll(columnValues);
            }
            return intersects(left, right);
        }
        if (node instanceof EQ eq) {
            return equality(eq.left(), eq.right(), sentinels, attributes);
        }
        if (node instanceof NEQ neq) {
            Boolean equal = equality(neq.left(), neq.right(), sentinels, attributes);
            return equal == null ? null : !equal;
        }
        log.warn("조건에 판정할 수 없는 모양이 있어 거부한다: {}", node.kind());
        return null;
    }

    private static Boolean equality(Expression left, Expression right, Values.Sentinels sentinels,
                                    RequestAttributes attributes) {
        List<String> leftValues = values(left, sentinels, attributes);
        List<String> rightValues = values(right, sentinels, attributes);
        if (leftValues == null || rightValues == null) {
            return null;
        }
        return intersects(leftValues, new LinkedHashSet<>(rightValues));
    }

    private static boolean intersects(List<String> left, Set<String> right) {
        for (String value : left) {
            if (right.contains(value)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 이 자리가 내놓는 값들. placeholder 면 이번 요청의 속성, 리터럴이면 그 값 하나.
     * 그 밖(컬럼·함수 등)은 {@code null} 이다 — 조건은 DB 를 볼 수 없다.
     */
    private static List<String> values(Expression node, Values.Sentinels sentinels,
                                       RequestAttributes attributes) {
        if (node instanceof Paren paren) {
            return values(paren.node("this"), sentinels, attributes);
        }
        if (!(node instanceof Literal literal)) {
            return null;
        }
        String placeholderName = sentinels.nameOf(literal.value());
        if (placeholderName == null) {
            return List.of(literal.value());
        }
        return attributes.values(placeholderName);
    }

    /** sentinel 짝짓기 — {@link AccessShaper} 의 것과 같은 일을 하되 이름을 되돌려준다. */
    static final class Values {

        private Values() {}

        static final class Sentinels {

            private static final Pattern PLACEHOLDER =
                    Pattern.compile("\\{\\{\\s*(" + RequestAttributes.NAME + ")\\s*\\}\\}");

            private final Map<String, String> sentinelToName = new LinkedHashMap<>();

            String sentinelize(String value) {
                Matcher matcher = PLACEHOLDER.matcher(value);
                StringBuilder out = new StringBuilder();
                while (matcher.find()) {
                    String sentinel = "__DENY_PH_" + sentinelToName.size() + "__";
                    sentinelToName.put(sentinel, matcher.group(1));
                    matcher.appendReplacement(out,
                            Matcher.quoteReplacement("'" + sentinel + "'"));
                }
                matcher.appendTail(out);
                return out.toString();
            }

            /** 이 리터럴이 placeholder 자리였으면 그 이름, 아니면 {@code null}. */
            String nameOf(String literalValue) {
                return literalValue == null ? null : sentinelToName.get(literalValue);
            }
        }
    }
}
