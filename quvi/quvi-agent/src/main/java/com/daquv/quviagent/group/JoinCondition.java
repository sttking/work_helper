package com.daquv.quviagent.group;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * quring group 의 가입 조건 판정 — quvi-data 의 Assignment Condition 과 같은 문법·같은 판정이다({@code AccessDenial} 의 {@code isTrue}·
 * {@code rejectionOf} 를 옮겼다). 조건은 Request Attribute 만 보고 컬럼을 쓸 수 없으며, 쓸 수 있는 것은 {@code =}·{@code <>}·
 * {@code IN}·{@code NOT}·{@code AND}·{@code OR} 와 괄호뿐이다.
 *
 * <p>판정은 2치다 — 참이 아니면(거짓·못 읽음·속성 없음) 구성원이 아니다. 안에서는 3치로 읽어, {@code 참 OR 모름} 은 참이고
 * {@code 거짓 AND 모름} 은 거짓이다. 한 속성이 값을 여럿 가지면 그 사람이 그 값을 모두 가진 것이라, 하나라도 겹치면 같다.
 *
 * <p>quvi-data 와 다른 점: quvi-data 는 조건을 자기 SQL 파서(sqlast)로 읽는다. quring 은 그 파서를 갖지 않아, 받는 문법만 읽는 작은 파서를
 * 둔다 — 받는 모양과 판정은 같고, quvi-data 의 판정 시험을 옮겨 와 같은 답을 내는지 본다.
 */
public final class JoinCondition {

    /** placeholder 이름의 문법 — quvi-data 의 {@code RequestAttributes.NAME} 과 같다. */
    static final String NAME = "[\\p{L}\\p{Nd}_.:\\-]+";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*(" + NAME + ")\\s*\\}\\}");
    private static final Set<String> KEYWORDS = Set.of("AND", "OR", "NOT", "IN");

    private JoinCondition() {
    }

    /** 표기 차이만 흡수한다 — 글자·숫자만 남기고 소문자로. quvi-data 의 {@code RequestAttributes.normalize} 와 같다. */
    public static String normalize(String name) {
        if (name == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                out.append(Character.toLowerCase(c));
            }
        }
        return out.toString();
    }

    /**
     * 이 조건을 가입 조건으로 둘 수 있는가 — 못 두는 이유 한 문장, 둘 수 있으면 null.
     *
     * @param condition 비어 있지 않아야 한다 — 빈 조건(조건 없음)은 부르는 쪽이 먼저 거른다
     */
    public static String rejectionOf(String condition) {
        String text = condition == null ? "" : condition.strip();
        if (!PLACEHOLDER.matcher(text).find()) {
            return "a join condition reads at least one Request Attribute ({{name}}); one that reads none holds"
                    + " for everyone alike";
        }
        List<Token> tokens;
        try {
            tokens = tokenize(text);
        } catch (IllegalArgumentException e) {
            return "the join condition cannot be read";
        }
        for (Token t : tokens) {
            if (t.kind == Kind.WORD && !KEYWORDS.contains(t.upper())) {
                return isSqlWord(t.upper()) ? unsupported()
                        : "a join condition cannot use columns; it reads only Request Attributes";
            }
        }
        try {
            Parser parser = new Parser(tokens);
            Node node = parser.expression();
            parser.end();
            if (!(node instanceof Predicate)) {
                return "the join condition is not a predicate";
            }
        } catch (IllegalArgumentException e) {
            return unsupported();
        }
        return null;
    }

    private static String unsupported() {
        return "the join condition has a shape that cannot be judged; only =, <>, IN, NOT, AND, OR and parentheses"
                + " can be used";
    }

    /**
     * 조건 하나의 판정 — 참이 아닌 모든 경우(거짓·못 읽음·속성 없음)가 거짓이다.
     *
     * @param attributes {@link #normalize} 로 접은 이름 → 값 목록. 없는 이름은 실려 오지 않은 것이고, 빈 목록은 값이 하나도 없는 것이다
     */
    public static boolean isTrue(String condition, Map<String, List<String>> attributes) {
        if (condition == null || condition.isBlank()) {
            return false;
        }
        try {
            Parser parser = new Parser(tokenize(condition));
            Node node = parser.expression();
            parser.end();
            if (!(node instanceof Predicate predicate)) {
                return false;
            }
            return Boolean.TRUE.equals(predicate.judge(attributes));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    // ===== 읽기 =====

    private enum Kind { STRING, NUMBER, PLACEHOLDER, WORD, LPAREN, RPAREN, COMMA, EQ, NEQ, OTHER }

    private record Token(Kind kind, String text) {
        String upper() {
            return text.toUpperCase(Locale.ROOT);
        }
    }

    private static List<Token> tokenize(String text) {
        List<Token> out = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '{' && text.startsWith("{{", i)) {
                Matcher m = PLACEHOLDER.matcher(text);
                if (!m.find(i) || m.start() != i) {
                    throw new IllegalArgumentException("placeholder");
                }
                out.add(new Token(Kind.PLACEHOLDER, m.group(1)));
                i = m.end();
            } else if (c == '\'') {
                StringBuilder value = new StringBuilder();
                int j = i + 1;
                while (true) {
                    if (j >= text.length()) {
                        throw new IllegalArgumentException("unterminated string");
                    }
                    char d = text.charAt(j);
                    if (d == '\'') {
                        if (j + 1 < text.length() && text.charAt(j + 1) == '\'') {
                            value.append('\'');
                            j += 2;
                            continue;
                        }
                        break;
                    }
                    value.append(d);
                    j++;
                }
                out.add(new Token(Kind.STRING, value.toString()));
                i = j + 1;
            } else if (Character.isDigit(c) || c == '-' && i + 1 < text.length() && Character.isDigit(text.charAt(i + 1))) {
                int j = i + 1;
                while (j < text.length() && (Character.isDigit(text.charAt(j)) || text.charAt(j) == '.')) {
                    j++;
                }
                out.add(new Token(Kind.NUMBER, text.substring(i, j)));
                i = j;
            } else if (Character.isLetter(c) || c == '_' || c == '"') {
                int j = i + 1;
                if (c == '"') {
                    j = text.indexOf('"', i + 1);
                    if (j < 0) {
                        throw new IllegalArgumentException("unterminated identifier");
                    }
                    j++;
                } else {
                    while (j < text.length() && (Character.isLetterOrDigit(text.charAt(j)) || text.charAt(j) == '_'
                            || text.charAt(j) == '.')) {
                        j++;
                    }
                }
                out.add(new Token(Kind.WORD, text.substring(i, j)));
                i = j;
            } else if (c == '(') {
                out.add(new Token(Kind.LPAREN, "("));
                i++;
            } else if (c == ')') {
                out.add(new Token(Kind.RPAREN, ")"));
                i++;
            } else if (c == ',') {
                out.add(new Token(Kind.COMMA, ","));
                i++;
            } else if (c == '=') {
                out.add(new Token(Kind.EQ, "="));
                i++;
            } else if (text.startsWith("<>", i) || text.startsWith("!=", i)) {
                out.add(new Token(Kind.NEQ, "<>"));
                i += 2;
            } else {
                out.add(new Token(Kind.OTHER, String.valueOf(c)));
                i++;
            }
        }
        return out;
    }

    // 이 낱말이 쓰이면 컬럼이 아니라 받지 않는 연산이다 — 거절 문구가 갈린다.
    private static boolean isSqlWord(String upper) {
        return Set.of("LIKE", "ILIKE", "IS", "NULL", "BETWEEN", "TRUE", "FALSE", "EXISTS", "SELECT", "CASE", "WHEN",
                "THEN", "ELSE", "END", "ANY", "ALL", "SOME").contains(upper);
    }

    private sealed interface Node permits Predicate, Value {
    }

    private sealed interface Predicate extends Node permits And, Or, Not, Eq, In {
        /** null = 모름(값이 안 왔다). */
        Boolean judge(Map<String, List<String>> attributes);
    }

    private sealed interface Value extends Node permits Literal, Attribute {
        /** null = 실려 오지 않았다. */
        List<String> values(Map<String, List<String>> attributes);
    }

    private record Literal(String value) implements Value {
        @Override
        public List<String> values(Map<String, List<String>> attributes) {
            return List.of(value);
        }
    }

    private record Attribute(String name) implements Value {
        @Override
        public List<String> values(Map<String, List<String>> attributes) {
            return attributes.get(normalize(name));
        }
    }

    private record And(Predicate left, Predicate right) implements Predicate {
        @Override
        public Boolean judge(Map<String, List<String>> attributes) {
            Boolean l = left.judge(attributes);
            if (Boolean.FALSE.equals(l)) {
                return false;
            }
            Boolean r = right.judge(attributes);
            if (Boolean.FALSE.equals(r)) {
                return false;
            }
            return l == null || r == null ? null : true;
        }
    }

    private record Or(Predicate left, Predicate right) implements Predicate {
        @Override
        public Boolean judge(Map<String, List<String>> attributes) {
            Boolean l = left.judge(attributes);
            if (Boolean.TRUE.equals(l)) {
                return true;
            }
            Boolean r = right.judge(attributes);
            if (Boolean.TRUE.equals(r)) {
                return true;
            }
            return l == null || r == null ? null : false;
        }
    }

    private record Not(Predicate operand) implements Predicate {
        @Override
        public Boolean judge(Map<String, List<String>> attributes) {
            Boolean v = operand.judge(attributes);
            return v == null ? null : !v;
        }
    }

    private record Eq(Value left, Value right, boolean negated) implements Predicate {
        @Override
        public Boolean judge(Map<String, List<String>> attributes) {
            List<String> l = left.values(attributes);
            List<String> r = right.values(attributes);
            if (l == null || r == null) {
                return null;
            }
            boolean equal = intersects(l, new LinkedHashSet<>(r));
            return negated != equal;
        }
    }

    private record In(Value left, List<Value> elements) implements Predicate {
        @Override
        public Boolean judge(Map<String, List<String>> attributes) {
            List<String> l = left.values(attributes);
            if (l == null) {
                return null;
            }
            Set<String> right = new LinkedHashSet<>();
            for (Value element : elements) {
                List<String> v = element.values(attributes);
                if (v == null) {
                    return null;
                }
                right.addAll(v);
            }
            return intersects(l, right);
        }
    }

    private static boolean intersects(List<String> left, Set<String> right) {
        for (String value : left) {
            if (right.contains(value)) {
                return true;
            }
        }
        return false;
    }

    /** {@code or := and (OR and)*}, {@code and := not (AND not)*}, {@code not := NOT not | primary}. */
    private static final class Parser {

        private final List<Token> tokens;
        private int at;

        Parser(List<Token> tokens) {
            this.tokens = tokens;
        }

        Node expression() {
            Node left = and();
            while (word("OR")) {
                left = new Or(predicate(left), predicate(and()));
            }
            return left;
        }

        private Node and() {
            Node left = not();
            while (word("AND")) {
                left = new And(predicate(left), predicate(not()));
            }
            return left;
        }

        private Node not() {
            if (word("NOT")) {
                return new Not(predicate(not()));
            }
            return comparison();
        }

        private Node comparison() {
            Node left = primary();
            if (!(left instanceof Value value)) {
                return left;
            }
            Token next = peek();
            if (next == null) {
                return left;
            }
            if (next.kind == Kind.EQ || next.kind == Kind.NEQ) {
                at++;
                return new Eq(value, value(primary()), next.kind == Kind.NEQ);
            }
            boolean negated = false;
            if (next.kind == Kind.WORD && "NOT".equals(next.upper())) {
                at++;
                negated = true;
            }
            if (!word("IN")) {
                if (negated) {
                    throw new IllegalArgumentException("NOT without IN");
                }
                return left;
            }
            expect(Kind.LPAREN);
            List<Value> elements = new ArrayList<>();
            do {
                elements.add(value(primary()));
            } while (accept(Kind.COMMA));
            expect(Kind.RPAREN);
            In in = new In(value, elements);
            return negated ? new Not(in) : in;
        }

        private Node primary() {
            Token t = next();
            switch (t.kind) {
                case STRING, NUMBER -> {
                    return new Literal(t.text);
                }
                case PLACEHOLDER -> {
                    return new Attribute(t.text);
                }
                case LPAREN -> {
                    Node inner = expression();
                    expect(Kind.RPAREN);
                    return inner;
                }
                default -> throw new IllegalArgumentException("unexpected " + t.kind);
            }
        }

        void end() {
            if (at != tokens.size()) {
                throw new IllegalArgumentException("trailing tokens");
            }
        }

        private static Predicate predicate(Node node) {
            if (node instanceof Predicate p) {
                return p;
            }
            throw new IllegalArgumentException("not a predicate");
        }

        private static Value value(Node node) {
            if (node instanceof Value v) {
                return v;
            }
            throw new IllegalArgumentException("not a value");
        }

        private boolean word(String keyword) {
            Token t = peek();
            if (t != null && t.kind == Kind.WORD && keyword.equals(t.upper())) {
                at++;
                return true;
            }
            return false;
        }

        private boolean accept(Kind kind) {
            Token t = peek();
            if (t != null && t.kind == kind) {
                at++;
                return true;
            }
            return false;
        }

        private void expect(Kind kind) {
            if (!accept(kind)) {
                throw new IllegalArgumentException("expected " + kind);
            }
        }

        private Token peek() {
            return at < tokens.size() ? tokens.get(at) : null;
        }

        private Token next() {
            if (at >= tokens.size()) {
                throw new IllegalArgumentException("unexpected end");
            }
            return tokens.get(at++);
        }
    }
}
