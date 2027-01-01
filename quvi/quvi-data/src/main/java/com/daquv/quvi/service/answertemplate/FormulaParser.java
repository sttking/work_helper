package com.daquv.quvi.service.answertemplate;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 템플릿 구멍 안의 글자 → {@link Formula}. 재귀 하강.
 *
 * <p><b>문법에 없는 것은 전부 여기서 떨어진다</b> — 평가기가 아니라 파서가 경계다. 그래서
 * {@code df.groupby(...)}·{@code [x for x in ...]}·{@code {'a': 1}} 은 데이터를 보기도 전에 거절되고,
 * 실패는 한 곳({@link AnswerTemplateRenderer})에서 문구가 된다.
 *
 * <p>결합순위는 파이썬을 따른다 — 단항 마이너스가 거듭제곱보다 <b>느슨하고</b>({@code -2**2 == -4}),
 * 거듭제곱은 오른쪽 결합이다.
 */
final class FormulaParser {

    private static final Map<String, Formula.Aggregation> AGGREGATIONS = Map.of(
            "sum", Formula.Aggregation.SUM,
            "mean", Formula.Aggregation.MEAN,
            "count", Formula.Aggregation.COUNT,
            "tolist", Formula.Aggregation.TO_LIST,
            "to_list", Formula.Aggregation.TO_LIST);

    private static final Set<String> BUILTINS = Set.of(
            "len", "round", "abs", "int", "float", "str", "min", "max", "sum", "sorted");

    private static final Set<String> KEYWORDS = Set.of("if", "else", "and", "or", "not");

    // 표를 내는 pandas 연산 이름 — 문법에 없는 이유를 "문법 오류"가 아니라 "행 연산은 SQL 에서" 로 알려 준다.
    private static final Set<String> FRAME_METHODS = Set.of(
            "query", "loc", "where", "filter", "isin", "groupby", "sort_values", "sort_index", "head", "tail",
            "nlargest", "nsmallest", "drop", "drop_duplicates", "unique", "nunique", "merge", "pivot", "agg",
            "aggregate", "apply", "map", "idxmax", "idxmin");

    // 재귀 하강과 평가기의 재귀가 스택을 넘기면 StackOverflowError 라 구멍의 문제로 접히지 않고 요청이 깨진다.
    // 괄호·단항·not·거듭제곱이 겹친 깊이는 MAX_DEPTH 가, 왼쪽으로 길게 이어진 a+a+…·x[0][0]… 의 트리 깊이는
    // MAX_TOKENS 가 막는다. 한 구멍의 식은 수십 토큰이면 넉넉하다.
    private static final int MAX_DEPTH = 64;
    private static final int MAX_TOKENS = 500;

    private final List<Token> tokens;
    private final String source;
    private int cursor;
    private int depth;

    private FormulaParser(String source) {
        this.source = source;
        this.tokens = tokenize(source);
    }

    static Formula parse(String expression) {
        FormulaParser parser = new FormulaParser(expression);
        Formula formula = parser.ternary();
        parser.expect(Token.Kind.END, null);
        return formula;
    }

    // ── 문법 ────────────────────────────────────────────────────────────────

    private Formula ternary() {
        return nested(this::conditional);
    }

    private Formula conditional() {
        Formula whenTrue = disjunction();
        if (!accept(Token.Kind.NAME, "if")) {
            return whenTrue;
        }
        Formula test = disjunction();
        expect(Token.Kind.NAME, "else");
        return new Formula.Conditional(test, whenTrue, ternary());
    }

    private Formula disjunction() {
        Formula first = conjunction();
        if (!matches(Token.Kind.NAME, "or")) {
            return first;
        }
        List<Formula> operands = new ArrayList<>(List.of(first));
        while (accept(Token.Kind.NAME, "or")) {
            operands.add(conjunction());
        }
        return new Formula.Logical(false, operands);
    }

    private Formula conjunction() {
        Formula first = negation();
        if (!matches(Token.Kind.NAME, "and")) {
            return first;
        }
        List<Formula> operands = new ArrayList<>(List.of(first));
        while (accept(Token.Kind.NAME, "and")) {
            operands.add(negation());
        }
        return new Formula.Logical(true, operands);
    }

    private Formula negation() {
        return accept(Token.Kind.NAME, "not") ? new Formula.Not(nested(this::negation)) : comparison();
    }

    private Formula comparison() {
        Formula first = sum();
        Formula.CompareOperator operator = compareOperator();
        if (operator == null) {
            return first;
        }
        List<Formula> operands = new ArrayList<>(List.of(first));
        List<Formula.CompareOperator> operators = new ArrayList<>();
        while (operator != null) {
            operators.add(operator);
            operands.add(sum());
            operator = compareOperator();
        }
        return new Formula.Comparison(operands, operators);
    }

    private Formula.CompareOperator compareOperator() {
        if (accept(Token.Kind.OPERATOR, "==")) {
            return Formula.CompareOperator.EQUAL;
        }
        if (accept(Token.Kind.OPERATOR, "!=")) {
            return Formula.CompareOperator.NOT_EQUAL;
        }
        if (accept(Token.Kind.OPERATOR, "<=")) {
            return Formula.CompareOperator.LESS_OR_EQUAL;
        }
        if (accept(Token.Kind.OPERATOR, ">=")) {
            return Formula.CompareOperator.GREATER_OR_EQUAL;
        }
        if (accept(Token.Kind.OPERATOR, "<")) {
            return Formula.CompareOperator.LESS;
        }
        return accept(Token.Kind.OPERATOR, ">") ? Formula.CompareOperator.GREATER : null;
    }

    private Formula sum() {
        Formula left = product();
        while (true) {
            if (accept(Token.Kind.OPERATOR, "+")) {
                left = new Formula.Binary(Formula.BinaryOperator.ADD, left, requireGrouped(left, product()));
            } else if (accept(Token.Kind.OPERATOR, "-")) {
                left = new Formula.Binary(Formula.BinaryOperator.SUBTRACT, left, requireGrouped(left, product()));
            } else {
                return left;
            }
        }
    }

    // a - b / a * 100 과 a - b / b * 100 은 어떤 데이터에서도 비율이 아니다 — 금액에서 비율을 뺀 수가 "4626.9%" 로 조용히
    // 문장에 실린다. 나눈 값의 분모가 앞 항이나 자기 분자와 같은 식이면 차이를 묶으려던 것이라 채우지 않는다.
    private Formula requireGrouped(Formula left, Formula right) {
        Formula ratio = withoutFactor(right);
        if (ratio instanceof Formula.Binary division && division.operator() == Formula.BinaryOperator.DIVIDE
                && !(division.right() instanceof Formula.Literal)
                && (division.right().equals(left) || division.right().equals(withoutFactor(division.left())))) {
            throw new TemplateEvalException(TemplateRule.MISSING_PARENTHESES,
                    "the division is done before the + or -, so this is not a share or a rate of change: " + source);
        }
        return right;
    }

    /** {@code x * 100} · {@code 100 * x} → {@code x}. */
    private static Formula withoutFactor(Formula formula) {
        Formula core = formula;
        while (core instanceof Formula.Binary product && product.operator() == Formula.BinaryOperator.MULTIPLY) {
            if (product.right() instanceof Formula.Literal) {
                core = product.left();
            } else if (product.left() instanceof Formula.Literal) {
                core = product.right();
            } else {
                return core;
            }
        }
        return core;
    }

    private Formula product() {
        Formula left = unary();
        while (true) {
            if (accept(Token.Kind.OPERATOR, "*")) {
                left = new Formula.Binary(Formula.BinaryOperator.MULTIPLY, left, unary());
            } else if (accept(Token.Kind.OPERATOR, "//")) {
                left = new Formula.Binary(Formula.BinaryOperator.FLOOR_DIVIDE, left, unary());
            } else if (accept(Token.Kind.OPERATOR, "/")) {
                left = new Formula.Binary(Formula.BinaryOperator.DIVIDE, left, unary());
            } else if (accept(Token.Kind.OPERATOR, "%")) {
                left = new Formula.Binary(Formula.BinaryOperator.MODULO, left, unary());
            } else {
                return left;
            }
        }
    }

    private Formula unary() {
        if (accept(Token.Kind.OPERATOR, "-")) {
            return new Formula.Negate(nested(this::unary));
        }
        if (accept(Token.Kind.OPERATOR, "+")) {
            return nested(this::unary);
        }
        return power();
    }

    private Formula power() {
        Formula base = postfix();
        return accept(Token.Kind.OPERATOR, "**")
                ? new Formula.Binary(Formula.BinaryOperator.POWER, base, nested(this::unary)) : base;
    }

    private Formula nested(Supplier<Formula> rule) {
        if (++depth > MAX_DEPTH) {
            throw fail("the expression is nested too deeply (over " + MAX_DEPTH + " levels): " + source);
        }
        Formula formula = rule.get();
        depth--;
        return formula;
    }

    private Formula postfix() {
        Formula base = primary();
        while (true) {
            if (accept(Token.Kind.OPERATOR, "[")) {
                Formula index = ternary();
                expect(Token.Kind.OPERATOR, "]");
                base = subscript(base, index);
            } else if (accept(Token.Kind.OPERATOR, ".")) {
                base = attribute(base);
            } else if (matches(Token.Kind.OPERATOR, "(")) {
                base = call(base);
            } else {
                return base;
            }
        }
    }

    private Formula subscript(Formula base, Formula index) {
        // 문자열 첨자는 컬럼 이름, 그 밖은 위치다 — df[<불리언 표현식>] 같은 필터는 위치가 아니라 표를 낸다.
        if (index instanceof Formula.Comparison || index instanceof Formula.Logical || index instanceof Formula.Not) {
            throw new TemplateEvalException(TemplateRule.FRAME_OPERATION,
                    "a condition inside [ ] filters rows, and a hole cannot filter rows: " + source);
        }
        return index instanceof Formula.Literal literal && literal.value() instanceof String key
                ? new Formula.Column(base, key) : new Formula.Element(base, index);
    }

    private Formula attribute(Formula base) {
        Token name = expect(Token.Kind.NAME, null);
        if ("iloc".equals(name.text())) {
            expect(Token.Kind.OPERATOR, "[");
            Formula index = ternary();
            expect(Token.Kind.OPERATOR, "]");
            return new Formula.Element(base, index);
        }
        Formula.Aggregation aggregation = AGGREGATIONS.get(name.text());
        if (aggregation == null) {
            throw new TemplateEvalException(FRAME_METHODS.contains(name.text()) ? TemplateRule.FRAME_OPERATION : TemplateRule.SYNTAX,
                    "'." + name.text() + "' is not available in a hole");
        }
        expect(Token.Kind.OPERATOR, "(");
        expect(Token.Kind.OPERATOR, ")");
        return new Formula.Aggregate(aggregation, base);
    }

    private Formula call(Formula base) {
        if (!(base instanceof Formula.Name name) || !BUILTINS.contains(name.id())) {
            throw fail("only the listed functions can be called: " + source);
        }
        expect(Token.Kind.OPERATOR, "(");
        List<Formula> arguments = new ArrayList<>();
        if (!matches(Token.Kind.OPERATOR, ")")) {
            arguments.add(ternary());
            while (accept(Token.Kind.OPERATOR, ",")) {
                arguments.add(ternary());
            }
        }
        expect(Token.Kind.OPERATOR, ")");
        return new Formula.Call(name.id(), arguments);
    }

    private Formula primary() {
        Token token = peek();
        if (token.kind() == Token.Kind.NUMBER || token.kind() == Token.Kind.STRING) {
            cursor++;
            return new Formula.Literal(token.value());
        }
        if (token.kind() == Token.Kind.NAME) {
            if (KEYWORDS.contains(token.text())) {
                throw fail("'" + token.text() + "' cannot appear here: " + source);
            }
            cursor++;
            return switch (token.text()) {
                case "True" -> new Formula.Literal(Boolean.TRUE);
                case "False" -> new Formula.Literal(Boolean.FALSE);
                case "None" -> new Formula.Literal(null);
                default -> new Formula.Name(token.text());
            };
        }
        if (accept(Token.Kind.OPERATOR, "(")) {
            Formula inner = ternary();
            expect(Token.Kind.OPERATOR, ")");
            return inner;
        }
        throw fail("cannot read the expression: " + source);
    }

    // ── 토큰 ────────────────────────────────────────────────────────────────

    private record Token(Kind kind, String text, Object value) {
        enum Kind { NUMBER, STRING, NAME, OPERATOR, END }
    }

    private static final String[] OPERATORS = {
            "**", "//", "==", "!=", "<=", ">=",
            "+", "-", "*", "/", "%", "<", ">", "(", ")", "[", "]", ",", "."};

    private static List<Token> tokenize(String source) {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        while (i < source.length()) {
            if (tokens.size() >= MAX_TOKENS) {
                throw new TemplateEvalException(TemplateRule.SYNTAX,
                        "the expression is too long (over " + MAX_TOKENS + " tokens) — compute part of it in the SQL");
            }
            char c = source.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '\'' || c == '"') {
                int end = readString(source, i);
                tokens.add(new Token(Token.Kind.STRING, source.substring(i, end),
                        unescape(source.substring(i + 1, end - 1))));
                i = end;
            } else if (Character.isDigit(c)) {
                int end = readNumber(source, i);
                String text = source.substring(i, end);
                tokens.add(new Token(Token.Kind.NUMBER, text, number(text)));
                i = end;
            } else if (Character.isJavaIdentifierStart(c)) {
                int end = i;
                while (end < source.length() && Character.isJavaIdentifierPart(source.charAt(end))) {
                    end++;
                }
                tokens.add(new Token(Token.Kind.NAME, source.substring(i, end), null));
                i = end;
            } else {
                String operator = operatorAt(source, i);
                if (operator == null) {
                    throw new TemplateEvalException(c == ':' ? TemplateRule.SLICE_OR_LAMBDA : TemplateRule.SYNTAX,
                            "the character '" + c + "' is not accepted in a hole: " + source);
                }
                tokens.add(new Token(Token.Kind.OPERATOR, operator, null));
                i += operator.length();
            }
        }
        tokens.add(new Token(Token.Kind.END, "", null));
        return tokens;
    }

    private static String operatorAt(String source, int start) {
        for (String candidate : OPERATORS) {
            if (source.startsWith(candidate, start)) {
                return candidate;
            }
        }
        return null;
    }

    private static int readString(String source, int start) {
        char quote = source.charAt(start);
        int i = start + 1;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == quote) {
                return i + 1;
            }
            i++;
        }
        throw new TemplateEvalException(TemplateRule.SYNTAX, "a quote is never closed: " + source);
    }

    private static int readNumber(String source, int start) {
        int i = start;
        boolean exponent = false;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (Character.isDigit(c) || c == '_') {
                i++;
            } else if (c == '.' && !exponent && (i + 1 >= source.length()
                    || Character.isDigit(source.charAt(i + 1)))) {
                i++;
            } else if ((c == 'e' || c == 'E') && !exponent && exponentDigitsAt(source, i + 1)) {
                exponent = true;
                i += source.charAt(i + 1) == '+' || source.charAt(i + 1) == '-' ? 2 : 1;
            } else {
                break;
            }
        }
        return i;
    }

    // 지수 부호 뒤에 숫자가 없으면 지수가 아니다 — 1e+ 를 한 리터럴로 읽으면 BigDecimal 이 거절한다.
    private static boolean exponentDigitsAt(String source, int index) {
        if (index < source.length() && (source.charAt(index) == '+' || source.charAt(index) == '-')) {
            index++;
        }
        return index < source.length() && Character.isDigit(source.charAt(index));
    }

    /** 십진 리터럴은 정확한 값으로 읽는다 — {@code 1.1} 이 이진 근사로 벌어지지 않게. */
    private static Object number(String text) {
        String cleaned = text.replace("_", "");
        // 글자를 수로 읽는 비용이 길이의 제곱이라, 상한 안에 들 수 없는 길이는 읽기 전에 거절한다.
        if (cleaned.length() > 2 * ValueArithmetic.MAX_DIGITS) {
            throw ValueArithmetic.tooLarge();
        }
        boolean fractional = cleaned.indexOf('.') >= 0
                || cleaned.toLowerCase(Locale.ROOT).indexOf('e') >= 0;
        try {
            return fractional ? ValueArithmetic.requireSentenceSize(new BigDecimal(cleaned))
                    : (Object) ValueArithmetic.requireSentenceSize(new BigInteger(cleaned));
        } catch (NumberFormatException e) {
            throw new TemplateEvalException(TemplateRule.SYNTAX, "cannot read the number: " + text);
        }
    }

    /**
     * 프롬프트가 백슬래시를 두 번 쓰라고 지시하므로({@code \\n}) 이스케이프 해석이 필요하다.
     */
    private static String unescape(String raw) {
        if (raw.indexOf('\\') < 0) {
            return raw;
        }
        StringBuilder text = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c != '\\' || i + 1 >= raw.length()) {
                text.append(c);
                continue;
            }
            char next = raw.charAt(++i);
            switch (next) {
                case 'n' -> text.append('\n');
                case 't' -> text.append('\t');
                case 'r' -> text.append('\r');
                default -> text.append(next);
            }
        }
        return text.toString();
    }

    // ── 커서 ────────────────────────────────────────────────────────────────

    private Token peek() {
        return tokens.get(cursor);
    }

    private boolean matches(Token.Kind kind, String text) {
        Token token = peek();
        return token.kind() == kind && (text == null || text.equals(token.text()));
    }

    private boolean accept(Token.Kind kind, String text) {
        if (!matches(kind, text)) {
            return false;
        }
        cursor++;
        return true;
    }

    private Token expect(Token.Kind kind, String text) {
        if (!matches(kind, text)) {
            throw fail("expected '" + (text != null ? text : kind) + "': " + source);
        }
        return tokens.get(cursor++);
    }

    private TemplateEvalException fail(String message) {
        return new TemplateEvalException(TemplateRule.SYNTAX, message);
    }
}
