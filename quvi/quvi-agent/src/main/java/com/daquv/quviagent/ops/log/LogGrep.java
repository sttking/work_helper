package com.daquv.quviagent.ops.log;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** {@code grep} — 입력은 항상 로그 source 의 줄이라 파일 operand 는 없다. */
final class LogGrep {

    private static final String SWITCHES = "ivEFGPwxconhHasI";
    private static final String WITH_VALUE = "ABCme";
    private static final Map<String, Character> LONG_NAMES = Map.ofEntries(
            Map.entry("ignore-case", 'i'), Map.entry("invert-match", 'v'), Map.entry("extended-regexp", 'E'),
            Map.entry("fixed-strings", 'F'), Map.entry("perl-regexp", 'P'), Map.entry("word-regexp", 'w'),
            Map.entry("line-regexp", 'x'), Map.entry("count", 'c'), Map.entry("only-matching", 'o'),
            Map.entry("line-number", 'n'), Map.entry("after-context", 'A'), Map.entry("before-context", 'B'),
            Map.entry("context", 'C'), Map.entry("max-count", 'm'), Map.entry("regexp", 'e'),
            Map.entry("text", 'a'));
    private static final Map<String, String> POSIX_CLASSES = Map.of(
            "[:alpha:]", "\\p{Alpha}", "[:digit:]", "\\p{Digit}", "[:alnum:]", "\\p{Alnum}",
            "[:upper:]", "\\p{Upper}", "[:lower:]", "\\p{Lower}", "[:space:]", "\\s",
            "[:punct:]", "\\p{Punct}", "[:xdigit:]", "\\p{XDigit}", "[:blank:]", " \\t");
    private static final String WORD_CHAR = "[\\p{L}\\p{N}_]";

    private LogGrep() {}

    static List<String> run(List<String> lines, List<String> rawArgs, LogDeadline deadline) {
        // --color 는 출력 장식이라 줄 목록에는 뜻이 없다 — 습관으로 붙는 것을 거절하지 않는다.
        List<String> args = rawArgs.stream().filter(a -> !a.equals("--color") && !a.startsWith("--color=")).toList();
        LogOptions o = LogOptions.parse("grep", args, SWITCHES, WITH_VALUE, LONG_NAMES, true);

        List<String> patterns = new ArrayList<>(o.all('e'));
        if (patterns.isEmpty()) {
            if (o.operands().isEmpty()) {
                throw new IllegalArgumentException("grep requires a PATTERN");
            }
            // 따옴표 없이 쓴 공백 포함 패턴을 받아 주던 동작을 유지한다.
            patterns.add(String.join(" ", o.operands()));
        } else if (!o.operands().isEmpty()) {
            throw new IllegalArgumentException("grep: the input is the log source, so file operands are not supported");
        }
        Pattern pattern = compile(patterns, o);
        boolean invert = o.has('v');

        int max = o.value('m') == null ? 0 : count("-m", o.value('m'));
        int number = o.value(LogOptions.NUMBER) == null ? 0 : count("-NUM", o.value(LogOptions.NUMBER));
        int after = Math.max(o.value('A') == null ? 0 : count("-A", o.value('A')), Math.max(number,
                o.value('C') == null ? 0 : count("-C", o.value('C'))));
        int before = Math.max(o.value('B') == null ? 0 : count("-B", o.value('B')), Math.max(number,
                o.value('C') == null ? 0 : count("-C", o.value('C'))));

        List<Integer> hits = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            deadline.check();
            boolean found = pattern.matcher(deadline.guard(lines.get(i))).find();
            if (found != invert) {
                hits.add(i);
                if (max > 0 && hits.size() >= max) {
                    break;
                }
            }
        }

        if (o.has('c')) {
            return List.of(String.valueOf(hits.size()));
        }
        if (o.has('o')) {
            return onlyMatching(lines, hits, pattern, invert, o.has('n'), deadline);
        }
        return withContext(lines, hits, before, after, o.has('n'));
    }

    private static List<String> onlyMatching(List<String> lines, List<Integer> hits, Pattern pattern, boolean invert,
            boolean numbered, LogDeadline deadline) {
        List<String> out = new ArrayList<>();
        if (invert) {
            return out;
        }
        for (int i : hits) {
            Matcher m = pattern.matcher(deadline.guard(lines.get(i)));
            while (m.find()) {
                if (m.end() > m.start()) {
                    out.add((numbered ? (i + 1) + ":" : "") + m.group());
                }
            }
        }
        return out;
    }

    /** GNU grep 처럼 떨어진 묶음 사이에 {@code --} 를 넣고, 번호 뒤 구분자는 일치 줄 {@code :}, 문맥 줄 {@code -} 이다. */
    private static List<String> withContext(List<String> lines, List<Integer> hits, int before, int after,
            boolean numbered) {
        boolean context = before > 0 || after > 0;
        Set<Integer> hitSet = new HashSet<>(hits);
        List<String> out = new ArrayList<>();
        int emitted = -1;
        for (int h : hits) {
            int from = Math.max(0, h - before);
            int to = Math.min(lines.size() - 1, h + after);
            if (context && emitted >= 0 && from > emitted + 1) {
                out.add("--");
            }
            for (int k = Math.max(from, emitted + 1); k <= to; k++) {
                out.add((numbered ? (k + 1) + (hitSet.contains(k) ? ":" : "-") : "") + lines.get(k));
            }
            emitted = Math.max(emitted, to);
        }
        return out;
    }

    private static Pattern compile(List<String> patterns, LogOptions o) {
        List<String> parts = patterns.stream()
                .map(p -> o.has('F') ? Pattern.quote(p) : toJavaRegex(p, o.has('E') || o.has('P')))
                .toList();
        String joined = parts.size() == 1 ? parts.get(0)
                : parts.stream().map(p -> "(?:" + p + ")").collect(Collectors.joining("|"));
        if (o.has('x')) {
            joined = "^(?:" + joined + ")$";
        } else if (o.has('w')) {
            joined = "(?<!" + WORD_CHAR + ")(?:" + joined + ")(?!" + WORD_CHAR + ")";
        }
        return Pattern.compile(joined, o.has('i') ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0);
    }

    /**
     * 패턴은 Java 정규식이다. 에이전트가 습관으로 쓰는 두 가지만 옮긴다 — {@code -E} 없이 쓴 {@code \|}(GNU 기본 정규식의
     * 교대)와 {@code [[:digit:]]} 같은 POSIX 문자 클래스. 그 밖에는 손대지 않는다.
     */
    private static String toJavaRegex(String pattern, boolean extended) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\\' && i + 1 < pattern.length()) {
                char next = pattern.charAt(++i);
                if (next == '|' && !extended) {
                    sb.append('|');
                } else {
                    sb.append(c).append(next);
                }
            } else {
                sb.append(c);
            }
        }
        String out = sb.toString();
        for (Map.Entry<String, String> e : POSIX_CLASSES.entrySet()) {
            out = out.replace(e.getKey(), e.getValue());
        }
        return out;
    }

    private static int count(String option, String value) {
        try {
            int n = Integer.parseInt(value.trim());
            if (n < 0) {
                throw new NumberFormatException();
            }
            return n;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("grep: " + option + " takes a non-negative number (got '" + value + "')");
        }
    }
}
