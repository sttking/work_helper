package com.daquv.quvi.service.sql.guardrule;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.text.similarity.LevenshteinDistance;

/**
 * Guard Rule 의 조건 한 줄 — {@code 판정 대상 [이름, …] [without 절] [비교 N]}. 예: {@code count hint PARALLEL <= 2},
 * {@code forbid table TMP_* without where}. 어휘 밖의 낱말이나 맞지 않는 조합은 읽히지 않는다 — 저장 시 거절의 바탕이다.
 *
 * <p>이름은 대문자로 두고 {@code *} 는 아무 글자열이다. 점이 든 이름({@code SCOTT.ORDERS})은 테이블에만 쓰고, 스키마까지 쓴
 * 테이블 이름과 견준다.
 */
public record GuardRuleCondition(GuardRuleAssertion assertion, GuardRuleTarget target, List<String> names,
                                 Clause without, Comparison comparison, Integer limit) {

    /** {@code without} 뒤에 오는 절 — 노드 자신이나 그 노드가 든 query block 이 그 절을 갖지 않았는가를 본다. */
    public enum Clause {
        WHERE("where"),
        // 쉼표 조인은 조인 조건을 query block 의 WHERE 에 둔다 — 블록에 WHERE 가 있으면 조인 조건이 있는 것으로 본다.
        ON("on", "using", "where"),
        GROUP("group"),
        HAVING("having"),
        ORDER("order"),
        LIMIT("limit", "fetch");

        private final List<String> keys;

        Clause(String... keys) {
            this.keys = List.of(keys);
        }

        List<String> keys() {
            return keys;
        }

        public String word() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Clause ofWord(String word) {
            for (Clause clause : values()) {
                if (clause.word().equalsIgnoreCase(word)) {
                    return clause;
                }
            }
            return null;
        }
    }

    public enum Comparison {
        AT_MOST("<=", "at most"),
        BELOW("<", "fewer than"),
        EXACTLY("=", "exactly"),
        AT_LEAST(">=", "at least"),
        ABOVE(">", "more than");

        private final String symbol;
        private final String phrase;

        Comparison(String symbol, String phrase) {
            this.symbol = symbol;
            this.phrase = phrase;
        }

        public String symbol() {
            return symbol;
        }

        String phrase(long limit) {
            return phrase + " " + limit;
        }

        boolean holds(long value, long limit) {
            return switch (this) {
                case AT_MOST -> value <= limit;
                case BELOW -> value < limit;
                case EXACTLY -> value == limit;
                case AT_LEAST -> value >= limit;
                case ABOVE -> value > limit;
            };
        }

        static Comparison ofSymbol(String symbol) {
            for (Comparison comparison : values()) {
                if (comparison.symbol.equals(symbol)) {
                    return comparison;
                }
            }
            return null;
        }
    }

    /** 조건이 읽히지 않은 까닭의 갈래 — 화면이 이것과 {@link Unreadable#args()} 로 자기 언어의 문장을 그린다. */
    public enum Problem {
        EMPTY, UNREADABLE_TEXT, ENDS_EARLY, NOT_AN_ASSERTION, NOT_A_TARGET, TAKES_NO_NAME, SCHEMA_NOT_TABLE,
        NAME_MISSING, NOT_A_CLAUSE, NOT_A_COMPARISON, NOT_A_NUMBER, TOO_LARGE, TAKES_NO_COMPARISON, UNEXPECTED,
        ARG_NEEDS_ARGUMENTS, ARG_NEEDS_NAME
    }

    /** 조건이 끝나 버린 자리에 왔어야 할 것 — {@link Problem#ENDS_EARLY} 의 {@code expected}. */
    public enum Slot {
        ASSERTION("an assertion"),
        TARGET("a target"),
        CLAUSE("a clause after `without`"),
        COMPARISON("a comparison such as `<= 2`"),
        NUMBER("a whole number");

        private final String phrase;

        Slot(String phrase) {
            this.phrase = phrase;
        }
    }

    /**
     * 읽히지 않은 조건. message 는 영어 한 문장이다 — operator tool·저장 거절·로그가 그대로 싣는다. 화면은 {@link #problem()} 과
     * {@link #args()}({@code word}·{@code assertion}·{@code target}·{@code expected}·{@code choices} 중 그 갈래에 든 것)로 그린다.
     * 어휘 밖의 낱말이면 한두 글자 틀린 가장 가까운 낱말 {@code suggestion} 도 든다 — 없으면 그 key 가 없다.
     */
    public static final class Unreadable extends IllegalArgumentException {
        private final Problem problem;
        private final transient Map<String, Object> args;

        Unreadable(Problem problem, String message, Map<String, Object> args) {
            super(message);
            this.problem = problem;
            this.args = args;
        }

        public Problem problem() {
            return problem;
        }

        public Map<String, Object> args() {
            return args;
        }
    }

    // 낱말 · 숫자 · 비교 기호 · 쉼표. 이름은 한글 같은 비 ASCII 글자로도 쓰고, 스키마 점과 glob 별표가 든다.
    private static final Pattern TOKEN = Pattern.compile("\\s*(?:([\\p{L}_$#*][\\p{L}\\p{N}_$#*.]*)|(\\d+)|(<=|>=|<|>|=)|(,))");
    private static final String WITHOUT = "without";
    private static final LevenshteinDistance DISTANCE = LevenshteinDistance.getDefaultInstance();

    /** 규칙 글을 읽는다. 읽지 못하면 무엇이 어디서 틀렸는지를 담은 {@link Unreadable}. */
    public static GuardRuleCondition parse(String text) {
        if (text == null || text.isBlank()) {
            throw unreadable(Problem.EMPTY, "the rule is empty; write it as `<assertion> <target> [names] "
                    + "[without <clause>] [<comparison> <N>]`, e.g. `count hint PARALLEL <= 2`.");
        }
        List<String> tokens = tokenize(text.strip());
        Reader in = new Reader(tokens);

        String first = in.next(Slot.ASSERTION);
        GuardRuleAssertion assertion = GuardRuleAssertion.ofWord(first);
        if (assertion == null) {
            throw outsideVocabulary(Problem.NOT_AN_ASSERTION, "`" + first + "` is not an assertion; start with one of "
                    + words(GuardRuleAssertion.values()) + ".", first, GuardRuleAssertion.values());
        }
        String second = in.next(Slot.TARGET);
        GuardRuleTarget target = GuardRuleTarget.ofWord(second);
        if (target == null) {
            throw outsideVocabulary(Problem.NOT_A_TARGET, "`" + second + "` is not a target; use one of "
                    + words(GuardRuleTarget.values()) + ".", second, GuardRuleTarget.values());
        }

        List<String> names = new ArrayList<>();
        while (in.hasNext() && isName(in.peek())) {
            if (!target.namable()) {
                throw unreadable(Problem.TAKES_NO_NAME, "a " + target.word() + " has no name to filter by; remove `"
                        + in.peek() + "`.", "word", in.peek(), "target", target.word());
            }
            String name = in.take();
            if (name.contains(".") && target != GuardRuleTarget.TABLE) {
                throw unreadable(Problem.SCHEMA_NOT_TABLE, "only a table name takes a schema; remove the `.` from `"
                        + name + "`.", "word", name);
            }
            names.add(name.toUpperCase(Locale.ROOT));
            if (!in.hasNext() || !in.peek().equals(",")) {
                break;
            }
            in.take();
            if (!in.hasNext() || !isName(in.peek())) {
                throw unreadable(Problem.NAME_MISSING, "a name is missing after `,`.");
            }
        }

        Clause without = null;
        if (in.hasNext() && in.peek().equalsIgnoreCase(WITHOUT)) {
            in.take();
            String word = in.next(Slot.CLAUSE);
            without = Clause.ofWord(word);
            if (without == null) {
                throw outsideVocabulary(Problem.NOT_A_CLAUSE, "`" + word + "` is not a clause; after `without` use one of "
                        + words(Clause.values()) + ".", word, Clause.values());
            }
        }

        Comparison comparison = null;
        Integer limit = null;
        if (assertion.takesLimit()) {
            String symbol = in.next(Slot.COMPARISON);
            comparison = Comparison.ofSymbol(symbol);
            if (comparison == null) {
                throw unreadable(Problem.NOT_A_COMPARISON, "`" + symbol + "` is not a comparison; `" + assertion.word()
                        + "` needs one of <=, <, =, >=, > and a whole number.", "word", symbol, "assertion", assertion.word(),
                        "choices", Arrays.stream(Comparison.values()).map(Comparison::symbol).toList());
            }
            String number = in.next(Slot.NUMBER, "a whole number after `" + symbol + "`");
            if (!number.chars().allMatch(Character::isDigit)) {
                throw unreadable(Problem.NOT_A_NUMBER, "`" + number + "` is not a whole number.", "word", number);
            }
            try {
                limit = Integer.valueOf(number);
            } catch (NumberFormatException tooLarge) {
                throw unreadable(Problem.TOO_LARGE, "`" + number + "` is too large.", "word", number);
            }
        }
        if (in.hasNext()) {
            String rest = in.peek();
            if (!assertion.takesLimit() && Comparison.ofSymbol(rest) != null) {
                throw unreadable(Problem.TAKES_NO_COMPARISON, "`" + assertion.word() + "` takes no comparison; remove `"
                        + rest + "` and what follows, or use `count`.", "word", rest, "assertion", assertion.word());
            }
            throw unreadable(Problem.UNEXPECTED, "`" + rest + "` is not expected here.", "word", rest);
        }

        if (assertion == GuardRuleAssertion.ARG) {
            if (!target.hasArguments()) {
                throw unreadable(Problem.ARG_NEEDS_ARGUMENTS,
                        "`arg` reads a numeric argument, which only a hint or a function has.");
            }
            if (names.isEmpty()) {
                throw unreadable(Problem.ARG_NEEDS_NAME, "`arg` needs the name of the " + target.word()
                        + " whose argument it bounds, e.g. `arg hint PARALLEL <= 2`.", "target", target.word());
            }
        }
        return new GuardRuleCondition(assertion, target, List.copyOf(names), without, comparison, limit);
    }

    /** 같은 조건이면 같은 글 — 저장과 화면이 이것을 쓴다. */
    public String text() {
        StringBuilder out = new StringBuilder(assertion.word()).append(' ').append(target.word());
        if (!names.isEmpty()) {
            out.append(' ').append(String.join(", ", names));
        }
        if (without != null) {
            out.append(' ').append(WITHOUT).append(' ').append(without.word());
        }
        if (comparison != null) {
            out.append(' ').append(comparison.symbol()).append(' ').append(limit);
        }
        return out.toString();
    }

    /** {@code qualifiedName} 은 한정자까지 붙인 이름 — 점이 든 이름이 이것과 견준다. 한정자가 없으면 {@code name} 과 같다. */
    boolean matchesName(String name, String qualifiedName) {
        if (names.isEmpty()) {
            return true;
        }
        if (name == null) {
            return false;
        }
        for (String pattern : names) {
            String against = pattern.contains(".") ? trailing(qualifiedName, pattern) : name;
            if (glob(pattern).matcher(against.toUpperCase(Locale.ROOT)).matches()) {
                return true;
            }
        }
        return false;
    }

    // 점 든 이름은 한정자의 뒤쪽 같은 수의 마디와 견준다 — 이름 치환이 database 를 앞에 붙여 `MYDB.SCOTT.ORDERS` 로
    // 쓴 테이블에도 `SCOTT.ORDERS` 가 걸려야 한다. 통째로 견주면 그런 배포에서 규칙이 조용히 아무것도 막지 않는다.
    private static String trailing(String qualifiedName, String pattern) {
        int parts = pattern.split("\\.", -1).length;
        int at = qualifiedName.length();
        for (int i = 0; i < parts && at >= 0; i++) {
            at = qualifiedName.lastIndexOf('.', at - 1);
        }
        return qualifiedName.substring(at + 1);
    }

    private static Pattern glob(String pattern) {
        StringBuilder regex = new StringBuilder();
        for (String part : pattern.split("\\*", -1)) {
            if (!regex.isEmpty()) {
                regex.append(".*");
            }
            regex.append(Pattern.quote(part));
        }
        return Pattern.compile(regex.toString());
    }

    private static boolean isName(String token) {
        char first = token.charAt(0);
        boolean word = Character.isLetter(first) || first == '_' || first == '$' || first == '#' || first == '*';
        return word && !token.equalsIgnoreCase(WITHOUT);
    }

    private static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        Matcher m = TOKEN.matcher(text);
        int at = 0;
        while (at < text.length()) {
            if (!m.find(at) || m.start() != at) {
                String rest = text.substring(at).strip();
                throw unreadable(Problem.UNREADABLE_TEXT, "cannot read `" + rest + "`.", "word", rest);
            }
            for (int g = 1; g <= 4; g++) {
                if (m.group(g) != null) {
                    tokens.add(m.group(g));
                }
            }
            at = m.end();
            while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
                at++;
            }
        }
        return tokens;
    }

    private static String words(Enum<?>[] values) {
        return String.join(", ", choices(values));
    }

    private static List<String> choices(Enum<?>[] values) {
        List<String> out = new ArrayList<>();
        for (Enum<?> value : values) {
            out.add(value.name().toLowerCase(Locale.ROOT));
        }
        return out;
    }

    // keyValues 는 이름과 값이 번갈아 선다.
    private static Unreadable unreadable(Problem problem, String message, Object... keyValues) {
        Map<String, Object> args = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            args.put((String) keyValues[i], keyValues[i + 1]);
        }
        return new Unreadable(problem, message, args);
    }

    private static Unreadable outsideVocabulary(Problem problem, String message, String word, Enum<?>[] vocabulary) {
        List<String> choices = choices(vocabulary);
        String near = nearest(word, choices);
        return near == null ? unreadable(problem, message, "word", word, "choices", choices)
                : unreadable(problem, message, "word", word, "choices", choices, "suggestion", near);
    }

    // 한두 글자를 잘못 친 낱말만 — 짧은 낱말에서 거리 2 를 허용하면 아무 낱말이나 권한다.
    private static String nearest(String word, List<String> choices) {
        String typed = word.toLowerCase(Locale.ROOT);
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (String choice : choices) {
            int distance = DISTANCE.apply(typed, choice);
            if (distance < bestDistance) {
                best = choice;
                bestDistance = distance;
            }
        }
        return bestDistance <= 2 && bestDistance < typed.length() / 2.0 + 1 ? best : null;
    }

    private static final class Reader {
        private final List<String> tokens;
        private int at;

        Reader(List<String> tokens) {
            this.tokens = tokens;
        }

        boolean hasNext() {
            return at < tokens.size();
        }

        String peek() {
            return tokens.get(at);
        }

        String take() {
            return tokens.get(at++);
        }

        String next(Slot expected) {
            return next(expected, expected.phrase);
        }

        String next(Slot expected, String phrase) {
            if (!hasNext()) {
                throw unreadable(Problem.ENDS_EARLY, "the rule ends where " + phrase + " is expected.",
                        "expected", expected.name());
            }
            return tokens.get(at++);
        }
    }
}
