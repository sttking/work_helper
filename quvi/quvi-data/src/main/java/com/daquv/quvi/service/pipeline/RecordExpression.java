package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.ParseException;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Add;
import com.daquv.quvi.sqlast.exp.And;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Binary;
import com.daquv.quvi.sqlast.exp.BooleanLiteral;
import com.daquv.quvi.sqlast.exp.Case;
import com.daquv.quvi.sqlast.exp.Cast;
import com.daquv.quvi.sqlast.exp.Coalesce;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.DPipe;
import com.daquv.quvi.sqlast.exp.DataType;
import com.daquv.quvi.sqlast.exp.Div;
import com.daquv.quvi.sqlast.exp.Dot;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.Extract;
import com.daquv.quvi.sqlast.exp.GT;
import com.daquv.quvi.sqlast.exp.GTE;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.In;
import com.daquv.quvi.sqlast.exp.Is;
import com.daquv.quvi.sqlast.exp.LT;
import com.daquv.quvi.sqlast.exp.LTE;
import com.daquv.quvi.sqlast.exp.Length;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Lower;
import com.daquv.quvi.sqlast.exp.Mul;
import com.daquv.quvi.sqlast.exp.NEQ;
import com.daquv.quvi.sqlast.exp.Neg;
import com.daquv.quvi.sqlast.exp.Not;
import com.daquv.quvi.sqlast.exp.Null;
import com.daquv.quvi.sqlast.exp.Or;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Round;
import com.daquv.quvi.sqlast.exp.Sub;
import com.daquv.quvi.sqlast.exp.Substring;
import com.daquv.quvi.sqlast.exp.Trim;
import com.daquv.quvi.sqlast.exp.TryCast;
import com.daquv.quvi.sqlast.exp.Upper;
import com.daquv.quvi.sqlast.exp.Var;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.DecimalNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.UnsupportedTemporalTypeException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 한 레코드 안에서 값을 만드는 SQL 꼴의 식 — 칸 식과 행 조건. 대상 DB 가 아니라 quvi-data 가 레코드 위에서 평가하므로 dialect 와 무관하게
 * 같은 값이 나오고, replay 가 같은 행을 싣는다. 식 안의 이름은 레코드 경로다(따옴표로 묶은 이름은 점까지 통째로 한 경로).
 *
 * <p>NULL 은 SQL 대로 퍼진다: {@code ||}·비교·함수는 인자 하나가 NULL 이면 NULL 이고(COALESCE·NULLIF·CASE 는 빼고), 행 조건은 참인
 * 레코드만 싣는다. 한쪽이 수이고 다른 쪽이 수로 읽히면 수로, 수로 읽히지 않으면 NULL 이며, 둘 다 수가 아니면 글로 견준다. 계산은
 * 짐작하지 않는다 — 수가 아닌 글을 계산에 쓰면 그 레코드를 평가할 수 없다({@code TRY_CAST} 만 읽지 못한 값을 NULL 로 둔다).
 *
 * <p>값은 null·String·BigDecimal·Boolean·LocalDate 다. 정규식·날짜 패턴·캐스트 타입은 식에 쓴 글이어야 저장 때 검사하고 한 번만
 * 컴파일한다.
 *
 * <p>{@code OCCURRENCE} 만 이전 레코드를 안다 — 호출 자리마다 {@link Occurrences} 에 같은 내용을 센다. 레코드마다 {@link #count} 를
 * 먼저 불러야 하고, CASE·COALESCE 가 그 호출을 건너뛰어도 그 레코드의 순번은 센 채로 남는다.
 */
public final class RecordExpression {

    // 식은 대상과 무관한 quvi-data 의 것이다 — 어느 대상이든 같은 문법으로 읽는다.
    private static final Dialect GRAMMAR = Dialect.of("postgres");
    private static final String OCCURRENCE = "OCCURRENCE";

    // 나눗셈은 유효숫자 34자리까지, 반올림은 HALF_UP — 어느 JVM 에서도 같은 몫이다.
    private static final MathContext QUOTIENT = new MathContext(34, RoundingMode.HALF_UP);
    private static final int MAX_DIGITS = 1000;

    private final String text;
    private final Expression tree;
    private final Set<String> paths;
    private final Map<Expression, Object> compiled;
    private final List<Anonymous> occurrenceCalls;

    private RecordExpression(String text, Expression tree, Checked checked, List<Anonymous> occurrenceCalls) {
        this.text = text;
        this.tree = tree;
        this.paths = Collections.unmodifiableSet(checked.paths);
        this.compiled = checked.compiled;
        this.occurrenceCalls = occurrenceCalls;
    }

    // 저장 검사의 결과 — 식이 읽는 경로와, 글로 쓴 정규식·패턴을 컴파일한 것(레코드마다 다시 컴파일하지 않는다).
    private static final class Checked {
        final Set<String> paths = new LinkedHashSet<>();
        final Map<Expression, Object> compiled = new IdentityHashMap<>();
    }

    private record RegexGroup(Pattern pattern, int group) {
    }

    private record RegexReplace(Pattern pattern, String replacement, boolean all) {
    }

    // reducedYear: 두 자리 해(yy) — java.time 은 2000–2099 로 읽지만 이 식은 50 이상을 1900 대로 읽는다.
    private record DateFormat(DateTimeFormatter formatter, boolean reducedYear) {
    }

    /** @throws Invalid 읽을 수 없거나, 고른 연산 밖의 것을 쓴 식 — 사유에 식의 조각만 담는다 */
    public static RecordExpression parse(String text) {
        return parse(text, false);
    }

    /**
     * @param lowerPaths 경로를 소문자로 읽는가 — DB 원천의 행은 결과 칸 이름을 소문자로 적는다
     * @throws Invalid 읽을 수 없거나, 고른 연산 밖의 것을 쓴 식 — 사유에 식의 조각만 담는다
     */
    public static RecordExpression parse(String text, boolean lowerPaths) {
        return parse(text, lowerPaths, true);
    }

    /**
     * @param lowerPaths 경로를 소문자로 읽는가 — DB 원천의 행은 결과 칸 이름을 소문자로 적는다
     * @param counts     OCCURRENCE 를 받는가 — Stream 의 칸 식만 받는다(행 조건과 자식 칸은 순번을 셀 자리가 없다)
     * @throws Invalid 읽을 수 없거나, 고른 연산 밖의 것을 쓴 식 — 사유에 식의 조각만 담는다
     */
    public static RecordExpression parse(String text, boolean lowerPaths, boolean counts) {
        if (text == null || text.isBlank()) throw new Invalid("식이 비었습니다");
        Expression tree;
        try {
            tree = SqlAst.parseOne(text, GRAMMAR);
        } catch (ParseException | IllegalArgumentException e) {
            throw new Invalid("식을 읽을 수 없습니다");
        }
        Checked checked = new Checked();
        check(tree, checked);
        if (lowerPaths) {
            // 검사를 지난 식의 이름은 모두 경로 조각이다.
            for (Identifier id : tree.findAll(Identifier.class)) id.set("this", id.name().toLowerCase(Locale.ROOT));
            checked = new Checked();
            check(tree, checked);
        }
        List<Anonymous> calls = new ArrayList<>();
        for (Anonymous a : tree.findAll(Anonymous.class)) {
            if (isCall(a, OCCURRENCE)) calls.add(a);
        }
        if (!counts && !calls.isEmpty()) throw unsupported("여기서는 쓸 수 없는 OCCURRENCE");
        return new RecordExpression(text, tree, checked, List.copyOf(calls));
    }

    public String text() {
        return text;
    }

    /** 식이 읽는 레코드 경로들. */
    public Set<String> paths() {
        return paths;
    }

    /**
     * 칸 식의 값 — 경로 하나뿐인 식은 그 경로의 값을 받은 그대로 낸다.
     *
     * @param blankAsNull 빈 글을 NULL 로 읽는가(Stream 의 설정)
     * @throws Unevaluable 식이 읽는 경로가 객체나 배열이다
     */
    public JsonNode value(JsonNode record, boolean blankAsNull) {
        return value(record, blankAsNull, null);
    }

    /**
     * @param occurrences 이 레코드를 {@link #count} 한 순번 — OCCURRENCE 가 없는 식이면 null 도 된다
     * @throws Unevaluable 식이 읽는 경로가 객체나 배열이다
     */
    public JsonNode value(JsonNode record, boolean blankAsNull, Occurrences occurrences) {
        Read rd = new Read(blankAsNull, occurrences);
        String whole = path(tree);
        if (whole != null) {
            JsonNode v = RecordTransformer.at(record, whole);
            if (v == null) return null;
            if (blankAsNull && v.isTextual() && v.asText().isBlank()) return NullNode.getInstance();
            return v;
        }
        return node(eval(tree, record, rd));
    }

    /** 식이 OCCURRENCE 를 부르는가 — 부르면 레코드마다 {@link #count} 를 먼저 불러야 한다. */
    public boolean counts() {
        return !occurrenceCalls.isEmpty();
    }

    /**
     * 이 레코드를 OCCURRENCE 호출마다 센다 — 같은 호출에서 인자 값이 같은 레코드끼리 받은 순서로 1, 2, 3 …. 값을 만들 레코드
     * 모두에 한 번씩 부른다: 뒤에서 격리되는 레코드도 순번을 쓴다.
     *
     * @throws Unevaluable 인자가 읽는 경로가 객체나 배열이다
     */
    public void count(JsonNode record, boolean blankAsNull, Occurrences occurrences) {
        Read rd = new Read(blankAsNull, null);
        for (Anonymous call : occurrenceCalls) {
            StringBuilder content = new StringBuilder();
            for (Expression a : call.arguments()) {
                Object v = eval(a, record, rd);
                if (v == null) {
                    content.append('N');
                } else {
                    String t = text(v);
                    content.append('V').append(t.length()).append(':').append(t);
                }
            }
            occurrences.numbers.put(call, occurrences.seen.computeIfAbsent(call, k -> new HashMap<>())
                    .merge(digest("SHA-256", content.toString()), 1, Integer::sum));
        }
    }

    /**
     * 식의 값 하나 — null·String·BigDecimal·Boolean·LocalDate. 레코드 간 변환의 key·순서·집계가 읽는다.
     *
     * @throws Unevaluable 식을 평가할 수 없다
     */
    public Object scalar(JsonNode record, boolean blankAsNull) {
        return eval(tree, record, new Read(blankAsNull, null));
    }

    /** 두 값의 순서 — 견줄 수 없으면(NULL 이 끼었거나 수와 수 아닌 글) null. 값은 {@link #scalar} 가 낸 것이다. */
    public static Integer compare(Object left, Object right) {
        return left == null || right == null ? null : order(left, right);
    }

    /**
     * 정렬·MIN·MAX 가 쓰는 전순서 — 수(수로 읽히는 글 포함) &lt; 날짜 &lt; 참·거짓 &lt; 글. 같은 종류끼리는 값으로 견준다. 견주기({@link #compare})와
     * 달리 어떤 두 값도 순서가 있어 정렬이 늘 같은 결과를 낸다. 두 값 모두 null 이 아니어야 한다.
     */
    public static int ordered(Object a, Object b) {
        int ka = kindOf(a);
        int kb = kindOf(b);
        if (ka != kb) return Integer.compare(ka, kb);
        return switch (ka) {
            case 0 -> number(a).compareTo(number(b));
            case 1 -> ((LocalDate) a).compareTo((LocalDate) b);
            case 2 -> Boolean.compare((Boolean) a, (Boolean) b);
            default -> text(a).compareTo(text(b));
        };
    }

    private static int kindOf(Object v) {
        if (v instanceof BigDecimal || v instanceof String && number(v) != null) return 0;
        if (v instanceof LocalDate) return 1;
        if (v instanceof Boolean) return 2;
        return 3;
    }

    /** 값을 계산에 쓸 수로 — 수로 읽히지 않으면 평가할 수 없다. */
    public static BigDecimal numberOf(Object v) {
        return toNumber(v);
    }

    /** {@link #scalar} 가 낸 값을 레코드에 둘 JSON 으로. */
    public static JsonNode nodeOf(Object v) {
        return node(v);
    }

    /** 나눗셈과 같은 유효숫자·반올림으로 나눈 몫. */
    public static BigDecimal quotient(BigDecimal sum, BigDecimal count) {
        return sum.divide(count, QUOTIENT);
    }

    /**
     * 조건을 AND 로 나눈 조각 가운데 {@code A = B} 꼴이고, 한쪽이 읽는 경로가 모두 {@code left.} 로, 다른 쪽이 모두 {@code right.} 로
     * 시작하는 것의 양쪽 식 — {@code [left 쪽, right 쪽]}. 조인이 짝을 찾는 후보를 줄이는 데 쓰고, 조건 전체는 후보마다 다시 평가한다.
     */
    public List<RecordExpression[]> equalities(String left, String right) {
        List<RecordExpression[]> out = new ArrayList<>();
        collectEqualities(tree, left + ".", right + ".", out);
        return out;
    }

    private void collectEqualities(Expression e, String left, String right, List<RecordExpression[]> out) {
        if (e instanceof Paren p) {
            collectEqualities(operand(p, "this"), left, right, out);
        } else if (e instanceof And a) {
            collectEqualities(a.left(), left, right, out);
            collectEqualities(a.right(), left, right, out);
        } else if (e instanceof EQ eq) {
            Checked l = new Checked();
            Checked r = new Checked();
            check(eq.left(), l);
            check(eq.right(), r);
            RecordExpression a = new RecordExpression(text, eq.left(), l, List.of());
            RecordExpression b = new RecordExpression(text, eq.right(), r, List.of());
            if (startsAll(l.paths, left) && startsAll(r.paths, right)) {
                out.add(new RecordExpression[]{a, b});
            } else if (startsAll(l.paths, right) && startsAll(r.paths, left)) {
                out.add(new RecordExpression[]{b, a});
            }
        }
    }

    private static boolean startsAll(Set<String> paths, String prefix) {
        return !paths.isEmpty() && paths.stream().allMatch(p -> p.startsWith(prefix));
    }

    /** 같은 짝으로 모아도 되는 글 — 수로 읽히는 글은 수로, 그 밖은 글로. 서로 같은 두 값은 늘 같은 글이다(반대는 아니라 다시 견준다). */
    public static String bucket(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal d) return "N" + d.stripTrailingZeros().toPlainString();
        if (v instanceof String s) {
            BigDecimal d = number(s);
            return d != null ? "N" + d.stripTrailingZeros().toPlainString() : "S" + s.strip();
        }
        return "S" + v;
    }

    /** 행 조건이 참인가 — 거짓과 NULL 은 싣지 않는다. */
    public boolean holds(JsonNode record, boolean blankAsNull) {
        return Boolean.TRUE.equals(truth(eval(tree, record, new Read(blankAsNull, null))));
    }

    // ===== 저장 때 — 고른 연산만 받는다 =====

    private static final Set<String> TEXT_TYPES = Set.of("TEXT", "VARCHAR", "CHAR");
    private static final Set<String> INTEGER_TYPES = Set.of("INT", "SMALLINT", "BIGINT");
    private static final Set<String> EXTRACT_FIELDS = Set.of("YEAR", "QUARTER", "MONTH", "DAY", "DOW", "ISODOW");

    private static void check(Expression e, Checked c) {
        String path = path(e);
        if (path != null) {
            c.paths.add(path);
        } else if (e instanceof Literal l) {
            if (!l.isString()) number(l);
        } else if (e instanceof Null || e instanceof BooleanLiteral) {
            return;
        } else if (e instanceof Paren || e instanceof Not || e instanceof Upper || e instanceof Lower
                || e instanceof Neg || e instanceof Length) {
            check(operand(e, "this"), c);
        } else if (e instanceof DPipe || e instanceof EQ || e instanceof NEQ || e instanceof GT || e instanceof GTE
                || e instanceof LT || e instanceof LTE || e instanceof And || e instanceof Or || e instanceof Add
                || e instanceof Sub || e instanceof Mul || e instanceof Div) {
            check(((Binary) e).left(), c);
            check(((Binary) e).right(), c);
        } else if (e instanceof Is is) {
            if (!(is.right() instanceof Null)) throw unsupported("IS NULL·IS NOT NULL 밖의 IS");
            check(is.left(), c);
        } else if (e instanceof In in) {
            if (in.node("query") != null || in.list("expressions").isEmpty()) throw unsupported("값 목록이 아닌 IN");
            check(in.node("this"), c);
            for (Expression x : in.list("expressions")) check(x, c);
        } else if (e instanceof Case k) {
            if (k.node("this") != null) check(k.node("this"), c);
            for (Expression branch : k.list("ifs")) {
                check(branch.node("this"), c);
                check(branch.node("true"), c);
            }
            if (k.node("default") != null) check(k.node("default"), c);
        } else if (e instanceof Coalesce k) {
            for (Expression x : coalesceArgs(k)) check(x, c);
        } else if (e instanceof Trim t) {
            if (t.args().entrySet().stream().anyMatch(a -> !"this".equals(a.getKey()) && a.getValue() != null)) {
                throw unsupported("TRIM 의 위치·글자 지정");
            }
            check(operand(t, "this"), c);
        } else if (e instanceof Substring s) {
            check(operand(s, "this"), c);
            check(operand(s, "start"), c);
            if (s.node("length") != null) check(s.node("length"), c);
        } else if (e instanceof Round r) {
            check(operand(r, "this"), c);
            if (r.node("decimals") != null) check(r.node("decimals"), c);
        } else if (e instanceof Cast || e instanceof TryCast) {
            checkType(e.node("to"));
            check(operand(e, "this"), c);
        } else if (e instanceof Extract x) {
            if (!(x.node("this") instanceof Var field) || !EXTRACT_FIELDS.contains(String.valueOf(field.arg("this")))) {
                throw unsupported("EXTRACT 의 YEAR·QUARTER·MONTH·DAY·DOW·ISODOW 밖의 항목");
            }
            check(operand(x, "expression"), c);
        } else if (e instanceof Anonymous a) {
            checkFunction(a, c);
        } else {
            throw unsupported(e.kind());
        }
    }

    private static void checkFunction(Anonymous a, Checked c) {
        String name = nameOf(a);
        List<Expression> args = a.arguments();
        switch (name) {
            case "NULLIF" -> arity(name, args, 2, 2);
            case "REPLACE" -> arity(name, args, 3, 3);
            case "STRPOS" -> arity(name, args, 2, 2);
            case "MD5", "SHA256", "PLAIN", "NFKC" -> arity(name, args, 1, 1);
            case OCCURRENCE -> {
                if (args.isEmpty()) throw unsupported("인자 없는 OCCURRENCE");
                for (Expression x : args) {
                    if (x.findAll(Anonymous.class).stream().anyMatch(n -> isCall(n, OCCURRENCE))) {
                        throw unsupported("OCCURRENCE 안의 OCCURRENCE");
                    }
                }
            }
            case "REGEXP_EXTRACT" -> {
                arity(name, args, 2, 3);
                Pattern pattern = regex(args.get(1), 0);
                int group = 0;
                if (args.size() == 3) {
                    if (!(args.get(2) instanceof Literal g) || g.isString() || !g.value().matches("\\d{1,3}")) {
                        throw unsupported("REGEXP_EXTRACT 의 그룹 번호가 수로 쓴 0 이상의 정수가 아님");
                    }
                    group = Integer.parseInt(g.value());
                    if (group > pattern.matcher("").groupCount()) throw unsupported("패턴에 없는 그룹 번호");
                }
                c.compiled.put(a, new RegexGroup(pattern, group));
            }
            case "REGEXP_REPLACE" -> {
                arity(name, args, 3, 4);
                boolean all = false;
                int flags = 0;
                if (args.size() == 4) {
                    String given = literal(args.get(3), "REGEXP_REPLACE 의 옵션");
                    for (char f : given.toCharArray()) {
                        if (f == 'g') all = true;
                        else if (f == 'i') flags |= Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
                        else throw unsupported("REGEXP_REPLACE 의 g·i 밖의 옵션");
                    }
                }
                Pattern pattern = regex(args.get(1), flags);
                String replacement = literal(args.get(2), "REGEXP_REPLACE 의 바꿀 글");
                checkReplacement(replacement, pattern.matcher("").groupCount());
                c.compiled.put(a, new RegexReplace(pattern, replacement, all));
            }
            case "TO_DATE", "TRY_TO_DATE", "TO_CHAR" -> {
                arity(name, args, 2, 2);
                c.compiled.put(a, dateFormat(literal(args.get(1), name + " 의 패턴"), name.equals("TO_CHAR")));
            }
            default -> throw unsupported("함수 " + name);
        }
        // 패턴·옵션처럼 글로 써야 하는 자리는 위에서 봤다 — 나머지 인자가 식이다.
        for (int i = 0; i < args.size(); i++) {
            if (!literalSlot(name, i)) check(args.get(i), c);
        }
    }

    private static boolean literalSlot(String name, int index) {
        return switch (name) {
            case "REGEXP_EXTRACT" -> index >= 1;
            case "REGEXP_REPLACE" -> index >= 1;
            case "TO_DATE", "TRY_TO_DATE", "TO_CHAR" -> index == 1;
            default -> false;
        };
    }

    private static String nameOf(Anonymous a) {
        return a.arg("this") instanceof String name ? name.toUpperCase(Locale.ROOT) : "";
    }

    private static void arity(String name, List<Expression> args, int min, int max) {
        if (args.size() < min || args.size() > max) {
            throw unsupported(min == max ? "인자가 " + min + "개가 아닌 " + name : "인자 수가 맞지 않는 " + name);
        }
    }

    private static Expression operand(Expression e, String key) {
        Expression x = e.node(key);
        if (x == null) throw unsupported("인자가 모자란 " + e.kind());
        return x;
    }

    private static String literal(Expression e, String what) {
        if (!(e instanceof Literal l) || !l.isString()) throw unsupported(what + " 가 식에 쓴 글이 아님");
        return l.value();
    }

    private static Pattern regex(Expression e, int flags) {
        String pattern = literal(e, "정규식");
        try {
            return Pattern.compile(pattern, flags);
        } catch (PatternSyntaxException ex) {
            throw unsupported("읽을 수 없는 정규식");
        }
    }

    // $n 은 그룹, \$ 는 글자 $ — 패턴에 없는 그룹이나 짝 없는 $·\ 는 레코드마다 터지지 않게 저장 때 거른다.
    private static void checkReplacement(String replacement, int groups) {
        for (int i = 0; i < replacement.length(); i++) {
            char ch = replacement.charAt(i);
            if (ch == '\\') {
                if (++i >= replacement.length()) throw unsupported("끝이 \\ 인 바꿀 글");
            } else if (ch == '$') {
                if (i + 1 >= replacement.length() || !Character.isDigit(replacement.charAt(i + 1))
                        || replacement.charAt(i + 1) > '9') {
                    throw unsupported("그룹 번호가 아닌 $ (글자 $ 는 \\$)");
                }
                if (replacement.charAt(i + 1) - '0' > groups) throw unsupported("패턴에 없는 그룹 번호");
                i++;
            }
        }
    }

    private static DateFormat dateFormat(String pattern, boolean writing) {
        boolean reduced = false;
        for (String run : letterRuns(pattern)) {
            char letter = run.charAt(0);
            if (letter == 'Y' || letter == 'D') {
                throw unsupported("날짜 패턴의 " + letter + " (해는 yyyy, 날은 dd — 다른 SQL 의 YYYY·DD 와 뜻이 다릅니다)");
            }
            if ((letter == 'y' || letter == 'u') && run.length() == 2) reduced = true;
        }
        DateTimeFormatter formatter;
        try {
            formatter = RecordTransformer.strict(pattern, Locale.ENGLISH);
            if (writing) formatter.format(LocalDate.of(2000, 1, 2));
        } catch (IllegalArgumentException | UnsupportedTemporalTypeException ex) {
            throw unsupported(writing ? "날짜만 쓰는 패턴이 아님" : "읽을 수 없는 날짜 패턴");
        }
        return new DateFormat(formatter, reduced);
    }

    // 따옴표 밖의 같은 글자 묶음 — yyyy, MM, dd.
    private static List<String> letterRuns(String pattern) {
        List<String> runs = new ArrayList<>();
        boolean quoted = false;
        for (int i = 0; i < pattern.length(); i++) {
            char ch = pattern.charAt(i);
            if (ch == '\'') {
                quoted = !quoted;
            } else if (!quoted && ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z'))) {
                int end = i;
                while (end + 1 < pattern.length() && pattern.charAt(end + 1) == ch) end++;
                runs.add(pattern.substring(i, end + 1));
                i = end;
            }
        }
        return runs;
    }

    private static void checkType(Expression to) {
        if (!(to instanceof DataType type)) throw unsupported("CAST 의 타입");
        String name = String.valueOf(type.arg("this"));
        List<Expression> params = type.list("expressions");
        if ("DECIMAL".equals(name)) {
            if (params.size() > 2) throw unsupported("자릿수가 셋 이상인 DECIMAL");
            int[] ps = decimalParams(params);
            if (params.size() >= 1 && (ps[0] < 1 || ps[1] < 0 || ps[1] > ps[0])) throw unsupported("DECIMAL 의 자릿수");
        } else if (!params.isEmpty()) {
            throw unsupported("길이를 쓴 " + name + " (길이는 칸이 정한다)");
        } else if (!TEXT_TYPES.contains(name) && !INTEGER_TYPES.contains(name) && !"DATE".equals(name)) {
            throw unsupported("타입 " + name);
        }
    }

    // [precision, scale] — 자릿수를 안 쓴 DECIMAL 은 [0, 0].
    private static int[] decimalParams(List<Expression> params) {
        int[] out = new int[2];
        for (int i = 0; i < params.size(); i++) {
            Expression p = params.get(i).node("this");
            if (!(p instanceof Literal l) || l.isString() || !l.value().matches("\\d{1,3}")) {
                throw unsupported("수가 아닌 DECIMAL 자릿수");
            }
            out[i] = Integer.parseInt(l.value());
        }
        return out;
    }

    private static void number(Literal l) {
        try {
            new BigDecimal(l.value());
        } catch (NumberFormatException e) {
            throw unsupported("수가 아닌 수 " + l.value());
        }
    }

    private static Invalid unsupported(String what) {
        return new Invalid("지원하지 않는 식입니다(" + what + ") — 경로·글·수·NULL, ||, + - * /, CASE, COALESCE, NULLIF, 비교(= <> < <= > >=), "
                + "IN (값 목록), IS [NOT] NULL, AND·OR·NOT, 글 함수(TRIM, UPPER, LOWER, LENGTH, SUBSTRING, STRPOS, REPLACE, "
                + "REGEXP_EXTRACT, REGEXP_REPLACE, NFKC), CAST·TRY_CAST(TEXT·VARCHAR·INTEGER·SMALLINT·BIGINT·DECIMAL·DATE), 날짜 함수(TO_DATE, "
                + "TRY_TO_DATE, TO_CHAR, EXTRACT), ROUND, PLAIN, MD5, SHA256, OCCURRENCE 만 씁니다");
    }

    // 경로 참조면 그 점 경로, 아니면 null. 따옴표로 묶은 이름은 점이 든 채로 한 조각이다 — 배열 자리(topics.0.value)를 이렇게 쓴다.
    private static String path(Expression e) {
        if (e instanceof Column c) {
            if (c.identifier() == null) return null;
            List<String> parts = new ArrayList<>();
            for (String key : List.of("catalog", "db", "table")) {
                if (c.node(key) instanceof Identifier id) parts.add(id.name());
            }
            parts.add(c.identifier().name());
            return String.join(".", parts);
        }
        if (e instanceof Dot d && d.right() instanceof Identifier id) {
            String left = path(d.left());
            return left == null ? null : left + "." + id.name();
        }
        return null;
    }

    private static boolean isCall(Anonymous a, String name) {
        return a.arg("this") instanceof String called && name.equals(called.toUpperCase(Locale.ROOT));
    }

    private static List<Expression> coalesceArgs(Coalesce c) {
        List<Expression> out = new ArrayList<>();
        if (c.node("this") != null) out.add(c.node("this"));
        out.addAll(c.list("expressions"));
        return out;
    }

    // ===== 실행 때 — 값은 null·String·BigDecimal·Boolean 이다 =====

    private Object eval(Expression e, JsonNode record, Read rd) {
        String path = path(e);
        if (path != null) return read(record, path, rd);
        if (e instanceof Literal l) return l.isString() ? l.value() : new BigDecimal(l.value());
        if (e instanceof Null) return null;
        if (e instanceof BooleanLiteral) return Boolean.TRUE.equals(e.arg("this"));
        if (e instanceof Paren) return eval(e.node("this"), record, rd);
        if (e instanceof Neg) {
            Object v = eval(e.node("this"), record, rd);
            return v == null ? null : toNumber(v).negate();
        }
        if (e instanceof Add || e instanceof Sub || e instanceof Mul || e instanceof Div) {
            return arithmetic((Binary) e, record, rd);
        }
        if (e instanceof DPipe d) {
            Object l = eval(d.left(), record, rd);
            Object r = eval(d.right(), record, rd);
            return l == null || r == null ? null : text(l) + text(r);
        }
        if (e instanceof EQ b) return compare(b, record, rd, c -> c == 0);
        if (e instanceof NEQ b) return compare(b, record, rd, c -> c != 0);
        if (e instanceof GT b) return compare(b, record, rd, c -> c > 0);
        if (e instanceof GTE b) return compare(b, record, rd, c -> c >= 0);
        if (e instanceof LT b) return compare(b, record, rd, c -> c < 0);
        if (e instanceof LTE b) return compare(b, record, rd, c -> c <= 0);
        if (e instanceof And b) {
            Boolean l = truth(eval(b.left(), record, rd));
            if (Boolean.FALSE.equals(l)) return false;
            Boolean r = truth(eval(b.right(), record, rd));
            return Boolean.FALSE.equals(r) ? Boolean.FALSE : l == null || r == null ? null : Boolean.TRUE;
        }
        if (e instanceof Or b) {
            Boolean l = truth(eval(b.left(), record, rd));
            if (Boolean.TRUE.equals(l)) return true;
            Boolean r = truth(eval(b.right(), record, rd));
            return Boolean.TRUE.equals(r) ? Boolean.TRUE : l == null || r == null ? null : Boolean.FALSE;
        }
        if (e instanceof Not) {
            Boolean v = truth(eval(e.node("this"), record, rd));
            return v == null ? null : !v;
        }
        if (e instanceof Is is) return eval(is.left(), record, rd) == null;
        if (e instanceof In in) {
            Object v = eval(in.node("this"), record, rd);
            if (v == null) return null;
            boolean sawNull = false;
            for (Expression x : in.list("expressions")) {
                Object o = eval(x, record, rd);
                Integer order = o == null ? null : order(v, o);
                if (order == null) sawNull = true;
                else if (order == 0) return true;
            }
            return sawNull ? null : Boolean.FALSE;
        }
        if (e instanceof Case c) return caseOf(c, record, rd);
        if (e instanceof Coalesce c) {
            for (Expression x : coalesceArgs(c)) {
                Object v = eval(x, record, rd);
                if (v != null) return v;
            }
            return null;
        }
        if (e instanceof Trim || e instanceof Upper || e instanceof Lower) {
            Object v = eval(e.node("this"), record, rd);
            if (v == null) return null;
            if (e instanceof Trim) return text(v).strip();
            return e instanceof Upper ? text(v).toUpperCase(Locale.ROOT) : text(v).toLowerCase(Locale.ROOT);
        }
        if (e instanceof Length) {
            Object v = eval(e.node("this"), record, rd);
            return v == null ? null : BigDecimal.valueOf(text(v).codePointCount(0, text(v).length()));
        }
        if (e instanceof Substring s) return substring(s, record, rd);
        if (e instanceof Round r) return round(r, record, rd);
        if (e instanceof Cast || e instanceof TryCast) {
            Object v = eval(e.node("this"), record, rd);
            return v == null ? null : cast(v, (DataType) e.node("to"), e instanceof TryCast);
        }
        if (e instanceof Extract x) {
            Object v = eval(x.node("expression"), record, rd);
            return v == null ? null : extract(String.valueOf(x.node("this").arg("this")), toDate(v));
        }
        if (e instanceof Anonymous a) return function(a, record, rd);
        throw new IllegalStateException("저장 검사를 지난 식에 " + e.kind());
    }

    private Object function(Anonymous a, JsonNode record, Read rd) {
        List<Expression> args = a.arguments();
        String name = nameOf(a);
        Object[] v = new Object[args.size()];
        if (name.equals(OCCURRENCE)) {
            Integer n = rd.occurrences == null ? null : rd.occurrences.numbers.get(a);
            if (n == null) throw new IllegalStateException("순번을 세지 않은 레코드에서 OCCURRENCE 를 평가했습니다");
            return new BigDecimal(n);
        }
        for (int i = 0; i < v.length; i++) v[i] = literalSlot(name, i) ? "" : eval(args.get(i), record, rd);
        if (name.equals("NULLIF")) {
            return v[0] != null && v[1] != null && Integer.valueOf(0).equals(order(v[0], v[1])) ? null : v[0];
        }
        if (v[0] == null) return null;
        switch (name) {
            case "REPLACE", "STRPOS" -> {
                if (v[1] == null || (v.length > 2 && v[2] == null)) return null;
                String x = text(v[0]);
                String part = text(v[1]);
                if (name.equals("STRPOS")) {
                    int at = x.indexOf(part);
                    return BigDecimal.valueOf(at < 0 ? 0 : x.codePointCount(0, at) + 1);
                }
                return part.isEmpty() ? x : x.replace(part, text(v[2]));
            }
            case "REGEXP_EXTRACT" -> {
                RegexGroup g = (RegexGroup) compiled.get(a);
                Matcher m = g.pattern().matcher(text(v[0]));
                return m.find() ? m.group(g.group()) : null;
            }
            case "REGEXP_REPLACE" -> {
                RegexReplace r = (RegexReplace) compiled.get(a);
                Matcher m = r.pattern().matcher(text(v[0]));
                return r.all() ? m.replaceAll(r.replacement()) : m.replaceFirst(r.replacement());
            }
            case "TO_DATE", "TRY_TO_DATE" -> {
                DateFormat f = (DateFormat) compiled.get(a);
                try {
                    LocalDate d = LocalDate.from(f.formatter().parse(text(v[0]).strip()));
                    return f.reducedYear() && d.getYear() >= 2050 ? d.minusYears(100) : d;
                } catch (DateTimeException ex) {
                    if (name.equals("TRY_TO_DATE")) return null;
                    throw new Unevaluable("날짜 패턴에 맞지 않는 값을 TO_DATE 로 읽었습니다");
                }
            }
            case "TO_CHAR" -> {
                return ((DateFormat) compiled.get(a)).formatter().format(toDate(v[0]));
            }
            case "NFKC" -> {
                return Normalizer.normalize(text(v[0]), Normalizer.Form.NFKC);
            }
            case "MD5" -> {
                return digest("MD5", text(v[0]));
            }
            case "SHA256" -> {
                return digest("SHA-256", text(v[0]));
            }
            case "PLAIN" -> {
                BigDecimal n = number(v[0]);
                if (n == null) throw new Unevaluable("PLAIN 이 읽는 값이 수가 아닙니다");
                return n.stripTrailingZeros().toPlainString();
            }
            default -> throw new IllegalStateException("저장 검사를 지난 식에 함수 " + name);
        }
    }

    private Object substring(Substring s, JsonNode record, Read rd) {
        Object v = eval(s.node("this"), record, rd);
        Object from = eval(s.node("start"), record, rd);
        Object length = s.node("length") == null ? BigDecimal.ZERO : eval(s.node("length"), record, rd);
        if (v == null || from == null || length == null) return null;
        String x = text(v);
        int n = x.codePointCount(0, x.length());
        long start = whole(from);
        long end = s.node("length") == null ? n + 1L : start + whole(length);
        if (s.node("length") != null && whole(length) < 0) throw new Unevaluable("SUBSTRING 의 길이가 음수입니다");
        long lo = Math.max(start, 1);
        long hi = Math.min(end, n + 1L);
        if (hi <= lo) return "";
        return x.substring(x.offsetByCodePoints(0, (int) lo - 1), x.offsetByCodePoints(0, (int) hi - 1));
    }

    private Object round(Round r, JsonNode record, Read rd) {
        Object v = eval(r.node("this"), record, rd);
        Object digits = r.node("decimals") == null ? BigDecimal.ZERO : eval(r.node("decimals"), record, rd);
        if (v == null || digits == null) return null;
        long n = whole(digits);
        if (Math.abs(n) > MAX_DIGITS) throw new Unevaluable("ROUND 의 자릿수가 너무 큽니다");
        return plain(toNumber(v).setScale((int) n, RoundingMode.HALF_UP));
    }

    private Object arithmetic(Binary b, JsonNode record, Read rd) {
        Object l = eval(b.left(), record, rd);
        Object r = eval(b.right(), record, rd);
        if (l == null || r == null) return null;
        if (l instanceof LocalDate || r instanceof LocalDate) return dateArithmetic(b, l, r);
        BigDecimal x = toNumber(l);
        BigDecimal y = toNumber(r);
        if (b instanceof Add) return x.add(y);
        if (b instanceof Sub) return x.subtract(y);
        if (b instanceof Mul) return x.multiply(y);
        if (y.signum() == 0) throw new Unevaluable("0 으로 나눴습니다");
        return x.divide(y, QUOTIENT);
    }

    // 날짜 ± 일수는 날짜, 날짜 − 날짜는 날 수. 그 밖의 섞임은 뜻을 짐작하지 않는다.
    private static Object dateArithmetic(Binary b, Object l, Object r) {
        try {
            if (b instanceof Add && l instanceof LocalDate d && !(r instanceof LocalDate)) return d.plusDays(whole(r));
            if (b instanceof Add && r instanceof LocalDate d && !(l instanceof LocalDate)) return d.plusDays(whole(l));
            if (b instanceof Sub && l instanceof LocalDate a && r instanceof LocalDate c) {
                return BigDecimal.valueOf(ChronoUnit.DAYS.between(c, a));
            }
            if (b instanceof Sub && l instanceof LocalDate d) return d.minusDays(whole(r));
        } catch (DateTimeException ex) {
            throw new Unevaluable("날짜 계산이 날짜의 범위를 벗어났습니다");
        }
        throw new Unevaluable("날짜에 쓸 수 없는 계산입니다");
    }

    private static Object cast(Object v, DataType type, boolean safe) {
        String name = String.valueOf(type.arg("this"));
        try {
            if (TEXT_TYPES.contains(name)) return text(v);
            if ("DATE".equals(name)) return toDate(v);
            BigDecimal d = toNumber(v);
            if ("DECIMAL".equals(name)) {
                List<Expression> params = type.list("expressions");
                if (params.isEmpty()) return d;
                int[] ps = decimalParams(params);
                BigDecimal scaled = d.setScale(ps[1], RoundingMode.HALF_UP);
                if (scaled.precision() - scaled.scale() > ps[0] - ps[1]) throw new Unevaluable("자릿수를 넘는 값을 DECIMAL 로 바꿨습니다");
                return scaled;
            }
            BigDecimal whole = d.setScale(0, RoundingMode.HALF_UP);
            switch (name) {
                case "SMALLINT" -> whole.shortValueExact();
                case "INT" -> whole.intValueExact();
                default -> whole.longValueExact();
            }
            return whole;
        } catch (Unevaluable | ArithmeticException | DateTimeException ex) {
            if (safe) return null;
            if (ex instanceof Unevaluable u) throw u;
            throw new Unevaluable("값을 " + name + " 로 바꿀 수 없습니다");
        }
    }

    private static Object extract(String field, LocalDate d) {
        int value = switch (field) {
            case "YEAR" -> d.getYear();
            case "QUARTER" -> (d.getMonthValue() - 1) / 3 + 1;
            case "MONTH" -> d.getMonthValue();
            case "DAY" -> d.getDayOfMonth();
            case "ISODOW" -> d.getDayOfWeek().getValue();
            default -> d.getDayOfWeek().getValue() % 7;
        };
        return BigDecimal.valueOf(value);
    }

    // 글을 UTF-8 로 풀어 낸 소문자 16진 — 어느 JVM·dialect 에서나 같다.
    private static String digest(String algorithm, String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(algorithm, e);
        }
    }

    private Object caseOf(Case c, JsonNode record, Read rd) {
        Expression operandNode = c.node("this");
        Object operand = operandNode == null ? null : eval(operandNode, record, rd);
        for (Expression branch : c.list("ifs")) {
            boolean hit;
            if (operandNode == null) {
                hit = Boolean.TRUE.equals(truth(eval(branch.node("this"), record, rd)));
            } else {
                Object when = eval(branch.node("this"), record, rd);
                hit = operand != null && when != null && Integer.valueOf(0).equals(order(operand, when));
            }
            if (hit) return eval(branch.node("true"), record, rd);
        }
        return c.node("default") == null ? null : eval(c.node("default"), record, rd);
    }

    private interface Holds {
        boolean of(int comparison);
    }

    private Boolean compare(Binary b, JsonNode record, Read rd, Holds holds) {
        Object l = eval(b.left(), record, rd);
        Object r = eval(b.right(), record, rd);
        Integer order = l == null || r == null ? null : order(l, r);
        return order == null ? null : holds.of(order);
    }

    // 한쪽이 수면 다른 쪽도 수로 읽어 견준다 — 숫자를 글로 보내는 원천에서 '10' > 9 가 글 차례로 거짓이 되지 않게. 수로 읽히지 않는
    // 글과 수는 견줄 수 없어 null(모름)이다: 글 차례로 견주면 'n/a' > 9 가 참이 된다.
    private static Integer order(Object l, Object r) {
        if (l instanceof LocalDate || r instanceof LocalDate) {
            LocalDate a = dateOrNull(l);
            LocalDate b = dateOrNull(r);
            return a == null || b == null ? null : Integer.signum(a.compareTo(b));
        }
        if (l instanceof BigDecimal || r instanceof BigDecimal) {
            BigDecimal a = number(l);
            BigDecimal b = number(r);
            return a == null || b == null ? null : a.compareTo(b);
        }
        return text(l).compareTo(text(r));
    }

    private static BigDecimal number(Object v) {
        if (v instanceof BigDecimal d) return d;
        if (!(v instanceof String s)) return null;
        try {
            return new BigDecimal(s.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // 날짜와 견주는 글은 ISO 날짜로 읽고, 읽히지 않으면 모름(NULL)이다.
    private static LocalDate dateOrNull(Object v) {
        if (v instanceof LocalDate d) return d;
        if (!(v instanceof String s)) return null;
        try {
            return LocalDate.parse(s.strip());
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static LocalDate toDate(Object v) {
        LocalDate d = dateOrNull(v);
        if (d == null) throw new Unevaluable("날짜가 아닌 값을 날짜로 읽었습니다");
        return d;
    }

    // 계산·함수 인자의 수 — 수로 읽히지 않는 글은 NULL 로 두지 않고 평가할 수 없다고 한다.
    private static BigDecimal toNumber(Object v) {
        BigDecimal d = number(v);
        if (d == null) throw new Unevaluable("수가 아닌 값을 계산에 썼습니다");
        return d;
    }

    private static long whole(Object v) {
        try {
            return toNumber(v).longValueExact();
        } catch (ArithmeticException e) {
            throw new Unevaluable("정수가 아닌 값을 위치·길이·자릿수·일수에 썼습니다");
        }
    }

    // 자리가 음수인 수(1.2E+3)는 글로 쓰면 지수가 나온다.
    private static BigDecimal plain(BigDecimal d) {
        return d.scale() < 0 ? d.setScale(0) : d;
    }

    private static Boolean truth(Object v) {
        if (v == null) return null;
        if (v instanceof Boolean b) return b;
        throw new Unevaluable("참·거짓이 아닌 값을 조건으로 썼습니다");
    }

    private static Object read(JsonNode record, String path, Read rd) {
        JsonNode v = RecordTransformer.at(record, path);
        if (v == null || v.isNull()) return null;
        if (v.isContainerNode()) throw new Unevaluable("'" + path + "' 이(가) 값 하나가 아니라 객체나 배열입니다");
        if (v.isNumber()) return v.isIntegralNumber() ? new BigDecimal(v.bigIntegerValue()) : v.decimalValue();
        if (v.isBoolean()) return v.booleanValue();
        String s = v.asText();
        return rd.blankAsNull() && s.isBlank() ? null : s;
    }

    private static String text(Object v) {
        return v instanceof BigDecimal d ? d.toPlainString() : String.valueOf(v);
    }

    private static JsonNode node(Object v) {
        if (v == null) return NullNode.getInstance();
        if (v instanceof BigDecimal d) return DecimalNode.valueOf(plain(d));
        if (v instanceof Boolean b) return BooleanNode.valueOf(b);
        if (v instanceof LocalDate d) return TextNode.valueOf(d.toString());
        return TextNode.valueOf((String) v);
    }

    /** 한 Stream 이 한 번 싣는 안의 OCCURRENCE 순번 — 호출 자리마다 같은 내용을 센다. 한 Stream 의 한 번 싣기마다 새로 만든다. */
    public static final class Occurrences {
        private final Map<Anonymous, Map<String, Integer>> seen = new IdentityHashMap<>();
        private final Map<Anonymous, Integer> numbers = new IdentityHashMap<>();
    }

    private record Read(boolean blankAsNull, Occurrences occurrences) {
    }

    /** 저장이 거르는 식 — 사유는 저장 거부 문장에 그대로 붙는다. */
    public static final class Invalid extends IllegalArgumentException {
        Invalid(String reason) {
            super(reason);
        }
    }

    /** 한 레코드에서 평가할 수 없는 식 — 그 레코드는 격리된다. 사유에 값을 담지 않는다. */
    public static final class Unevaluable extends IllegalArgumentException {
        Unevaluable(String reason) {
            super(reason);
        }
    }
}
