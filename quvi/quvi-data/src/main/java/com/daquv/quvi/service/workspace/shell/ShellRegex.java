package com.daquv.quvi.service.workspace.shell;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * POSIX BRE·ERE(GNU 확장 포함) → java.util.regex. BRE 에서는 {@code \( \) \{ \} \| \+ \?} 가 특수 문자이고 맨
 * {@code ( ) { } | + ?} 는 글자 그대로, ERE 는 그 반대다. {@code \d \w \s \b} 는 Java 뜻 그대로 둔다 — GNU 는 {@code \d} 를
 * {@code d} 로 읽지만 agent 는 숫자를 뜻하고 쓴다.
 *
 * <p>함정: Java 는 수량자 뒤의 {@code +}·{@code ?} 를 소유·게으른 수량자로 읽는다. POSIX 에서 {@code a*?} 는 {@code (a*)?} 라
 * 겹친 수량자는 앞 원자를 {@code (?:…)} 로 싸서 넘긴다.
 */
final class ShellRegex {

    static final int FLAGS = Pattern.UNIX_LINES | Pattern.UNICODE_CHARACTER_CLASS;

    private static final String SPECIAL = "\\^$.|?*+()[]{}";

    private ShellRegex() {}

    static Pattern compile(String javaRegex, boolean ignoreCase) {
        try {
            return Pattern.compile(javaRegex, FLAGS | (ignoreCase ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0));
        } catch (PatternSyntaxException e) {
            throw ShellError.usage("invalid regular expression: " + e.getDescription());
        }
    }

    static String quote(String literal) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < literal.length(); i++) quote(out, literal.charAt(i));
        return out.toString();
    }

    static void quote(StringBuilder out, char c) {
        if (SPECIAL.indexOf(c) >= 0) out.append('\\');
        out.append(c);
    }

    static String translate(String re, boolean extended) {
        return new Translator(re, extended).run();
    }

    private static final class Translator {
        private final String re;
        private final boolean ere;
        private final int n;
        private final StringBuilder out = new StringBuilder();
        private final Deque<Integer> groups = new ArrayDeque<>();
        private int atom = -1;
        private boolean quantified;
        private boolean start = true;

        Translator(String re, boolean ere) {
            this.re = re;
            this.ere = ere;
            this.n = re.length();
        }

        String run() {
            int i = 0;
            while (i < n) {
                char c = re.charAt(i);
                boolean wasStart = start;
                start = false;
                if (c == '[') {
                    StringBuilder cls = new StringBuilder();
                    int end = bracket(re, i, cls, false);
                    if (end < 0) throw ShellError.usage("invalid regular expression: unterminated [");
                    emitAtom(cls.toString());
                    i = end;
                    continue;
                }
                if (c == '\\') {
                    if (i + 1 >= n) throw ShellError.usage("invalid regular expression: trailing backslash");
                    i = escape(re.charAt(i + 1), i + 2, wasStart);
                    continue;
                }
                i++;
                if (ere) {
                    switch (c) {
                        case '(' -> groupOpen();
                        case ')' -> groupClose();
                        case '|' -> alternate();
                        case '{' -> i = interval(i, '}', 1);
                        case '*', '+', '?' -> quantifier(String.valueOf(c));
                        case '^', '$' -> anchor(String.valueOf(c));
                        case '.' -> emitAtom(".");
                        default -> literal(c, i);
                    }
                } else {
                    switch (c) {
                        case '*' -> quantifier("*");
                        case '^' -> {
                            if (wasStart) {
                                anchor("^");
                                start = true;
                            } else {
                                emitAtom("\\^");
                            }
                        }
                        case '$' -> {
                            if (i == n || re.startsWith("\\)", i) || re.startsWith("\\|", i)) {
                                anchor("$");
                            } else {
                                emitAtom("\\$");
                            }
                        }
                        case '.' -> emitAtom(".");
                        default -> literal(c, i);
                    }
                }
                i = skipLowSurrogate(c, i);
            }
            return out.toString();
        }

        // 서로게이트 쌍은 literal() 이 함께 내보냈다.
        private int skipLowSurrogate(char c, int i) {
            return Character.isHighSurrogate(c) && i < n && Character.isLowSurrogate(re.charAt(i)) ? i + 1 : i;
        }

        private void literal(char c, int next) {
            if (Character.isHighSurrogate(c) && next < n && Character.isLowSurrogate(re.charAt(next))) {
                emitAtom(String.valueOf(c) + re.charAt(next));
                return;
            }
            StringBuilder s = new StringBuilder();
            quote(s, c);
            emitAtom(s.toString());
        }

        /** @return 다음에 읽을 위치 */
        private int escape(char d, int next, boolean wasStart) {
            if (!ere) {
                switch (d) {
                    case '(' -> {
                        groupOpen();
                        return next;
                    }
                    case ')' -> {
                        groupClose();
                        return next;
                    }
                    case '|' -> {
                        alternate();
                        return next;
                    }
                    case '{' -> {
                        return interval(next, '}', 2);
                    }
                    case '+', '?' -> {
                        quantifier(String.valueOf(d));
                        return next;
                    }
                    default -> {
                    }
                }
            }
            if (d >= '1' && d <= '9') {
                emitAtom("\\" + d);
            } else if ("wWsSdD".indexOf(d) >= 0) {
                emitAtom("\\" + d);
            } else if (d == 'b' || d == 'B') {
                anchor("\\" + d);
            } else if (d == '<') {
                anchor("\\b(?=\\w)");
            } else if (d == '>') {
                anchor("\\b(?<=\\w)");
            } else if (d == '`') {
                anchor("\\A");
            } else if (d == '\'') {
                anchor("\\z");
            } else if (d == 'n') {
                emitAtom("\\n");
            } else if (d == 't') {
                emitAtom("\\t");
            } else {
                StringBuilder s = new StringBuilder();
                quote(s, d);
                emitAtom(s.toString());
            }
            return next;
        }

        /**
         * {@code {n}}, {@code {n,}}, {@code {n,m}}, {@code {,m}}. ERE 에서 꼴이 틀리면 글자 {@code {} 로 둔다(GNU 와 같다).
         *
         * @param from     여는 괄호 다음 위치
         * @param closeLen 닫는 꼴의 길이 — ERE {@code }} 는 1, BRE {@code \}} 는 2
         */
        private int interval(int from, char close, int closeLen) {
            int end = closeLen == 1 ? re.indexOf(close, from) : re.indexOf("\\" + close, from);
            String body = end < 0 ? null : re.substring(from, end);
            if (body == null || !body.matches("\\d+(,\\d*)?|,\\d+") || atom < 0) {
                if (ere) {
                    emitAtom("\\{");
                    return from;
                }
                throw ShellError.usage("invalid regular expression: bad \\{…\\} interval");
            }
            quantifier("{" + (body.startsWith(",") ? "0" + body : body) + "}");
            return end + closeLen;
        }

        private void emitAtom(String text) {
            atom = out.length();
            out.append(text);
            quantified = false;
        }

        private void quantifier(String q) {
            if (atom < 0) {
                // 원자 없는 수량자(맨 앞, ( 나 | 바로 뒤)는 글자다.
                StringBuilder s = new StringBuilder();
                for (char c : q.toCharArray()) quote(s, c);
                emitAtom(s.toString());
                return;
            }
            if (quantified) {
                out.insert(atom, "(?:");
                out.append(')');
            }
            out.append(q);
            quantified = true;
        }

        private void anchor(String text) {
            out.append(text);
            atom = -1;
            quantified = false;
        }

        private void groupOpen() {
            groups.push(out.length());
            out.append('(');
            atom = -1;
            quantified = false;
            start = true;
        }

        private void groupClose() {
            if (groups.isEmpty()) {
                if (ere) {
                    emitAtom("\\)");
                    return;
                }
                throw ShellError.usage("invalid regular expression: unmatched \\)");
            }
            out.append(')');
            atom = groups.pop();
            quantified = false;
        }

        private void alternate() {
            out.append('|');
            atom = -1;
            quantified = false;
            start = true;
        }
    }

    /**
     * POSIX 대괄호 식 {@code [...]} 하나를 Java 문자 class 로 옮긴다. 안의 역슬래시는 POSIX 대로 글자다(glob 에서는 escape).
     *
     * @param i {@code [} 의 위치
     * @return 닫는 {@code ]} 다음 위치, 닫히지 않았으면 -1
     */
    static int bracket(String s, int i, StringBuilder out, boolean glob) {
        int n = s.length();
        int j = i + 1;
        boolean negate = false;
        if (j < n && (s.charAt(j) == '^' || (glob && s.charAt(j) == '!'))) {
            negate = true;
            j++;
        }
        StringBuilder cls = new StringBuilder();
        boolean first = true;
        while (j < n) {
            char c = s.charAt(j);
            if (c == ']' && !first) {
                out.append('[').append(negate ? "^" : "").append(cls).append(']');
                return j + 1;
            }
            first = false;
            if (c == '[' && j + 1 < n && s.charAt(j + 1) == ':') {
                int close = s.indexOf(":]", j + 2);
                if (close < 0) return -1;
                cls.append(posixClass(s.substring(j + 2, close)));
                j = close + 2;
                continue;
            }
            if (c == '[' && j + 1 < n && (s.charAt(j + 1) == '=' || s.charAt(j + 1) == '.')) {
                throw ShellError.usage("[" + s.charAt(j + 1) + "…" + s.charAt(j + 1) + "] in brackets is not supported here");
            }
            int lo = s.codePointAt(j);
            if (glob && c == '\\' && j + 1 < n) {
                j++;
                lo = s.codePointAt(j);
            }
            j += Character.charCount(lo);
            if (j + 1 < n && s.charAt(j) == '-' && s.charAt(j + 1) != ']') {
                int hi = s.codePointAt(j + 1);
                j += 1 + Character.charCount(hi);
                if (hi < lo) throw ShellError.usage("invalid range end in [" + new String(Character.toChars(lo)) + "-"
                        + new String(Character.toChars(hi)) + "]");
                classChar(cls, lo);
                cls.append('-');
                classChar(cls, hi);
            } else {
                classChar(cls, lo);
            }
        }
        return -1;
    }

    private static void classChar(StringBuilder cls, int cp) {
        if (cp < 128 && "\\[]^-&".indexOf(cp) >= 0) cls.append('\\');
        cls.appendCodePoint(cp);
    }

    private static String posixClass(String name) {
        return switch (name) {
            case "alpha" -> "\\p{IsAlphabetic}";
            case "digit" -> "0-9";
            case "alnum" -> "\\p{IsAlphabetic}0-9";
            case "upper" -> "\\p{IsUppercase}";
            case "lower" -> "\\p{IsLowercase}";
            case "space" -> "\\s";
            case "blank" -> " \\t";
            case "punct" -> "!-/:-@\\[-`{-~";
            case "cntrl" -> "\\x00-\\x1f\\x7f";
            case "xdigit" -> "0-9A-Fa-f";
            case "print" -> "\\x20-\\x7e\\x{a0}-\\x{10ffff}";
            case "graph" -> "\\x21-\\x7e\\x{a1}-\\x{10ffff}";
            default -> throw ShellError.usage("invalid character class [:" + name + ":]");
        };
    }
}
