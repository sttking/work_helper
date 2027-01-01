package com.daquv.quviagent.ops.log;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 에이전트는 bash 처럼 명령을 쓰지만, <b>JVM 이 "리눅스 역할"</b> 을 하며 직접 해석한다 —
 * 셸/프로세스/파일을 일절 거치지 않는다. in-memory 로그 라인({@code List<String>}, oldest→newest)에
 * 대해서만 동작하므로 어떤 연산을 허용하든 환경·네트워크·파일에 닿을 길이 없다 — 안전은 연산 목록이 아니라 이
 * 구조에서 나온다. 목록은 에이전트가 로그를 읽을 때 습관으로 쓰는 만큼 넓히고, 없는 것은 거절하면서 있는 것을 알린다.
 *
 * <p>파이프 {@code |} 로 체인한다: {@code cat}·{@code head}·{@code tail}·{@code tac}·{@code grep}·{@code sed}·
 * {@code sort}·{@code uniq}·{@code cut}·{@code wc}. 한 번의 실행은 시간 상한({@link LogDeadline})을 넘지 못한다.
 */
public final class LogCommandInterpreter {

    /** N 생략 시 head/tail 기본 (bash 와 동일). */
    private static final int DEFAULT_HEAD_TAIL = 10;
    /** command 자체가 빈 경우의 기본 view. */
    private static final int DEFAULT_VIEW = 500;
    private static final Duration DEFAULT_BUDGET = Duration.ofSeconds(3);
    private static final String AVAILABLE = "cat, head, tail, tac, grep, sed, sort, uniq, cut, wc — chained with | "
            + "(no files, redirection, variables or substitution: the input is the log source's lines)";
    private static final Pattern NUMBER = Pattern.compile("^\\s*([-+]?\\d+(?:\\.\\d+)?)");

    private LogCommandInterpreter() {}

    /**
     * @throws IllegalArgumentException 미지원 명령/플래그/문법, 시간 상한 초과
     * @throws PatternSyntaxException 정규식 오류
     */
    public static List<String> run(List<String> input, String command) {
        return run(input, command, DEFAULT_BUDGET);
    }

    static List<String> run(List<String> input, String command, Duration budget) {
        if (command == null || command.isBlank()) {
            return lastLines(input, DEFAULT_VIEW);
        }
        LogDeadline deadline = new LogDeadline(budget);
        List<String> lines = input;
        for (List<String> stage : parseStages(command)) {
            if (stage.isEmpty()) {
                throw new IllegalArgumentException("empty pipeline stage");
            }
            lines = applyStage(lines, stage, deadline);
        }
        return lines;
    }

    private static List<String> applyStage(List<String> lines, List<String> tokens, LogDeadline deadline) {
        String cmd = tokens.get(0);
        List<String> args = tokens.subList(1, tokens.size());
        return switch (cmd) {
            case "cat" -> cat(lines, args);
            case "head" -> head(lines, args);
            case "tail" -> tail(lines, args);
            case "tac" -> tac(lines, args);
            case "grep" -> LogGrep.run(lines, args, deadline);
            case "sed" -> LogSed.run(lines, args, deadline);
            case "sort" -> sort(lines, args);
            case "uniq" -> uniq(lines, args);
            case "cut" -> cut(lines, args);
            case "wc" -> wc(lines, args);
            default -> throw new IllegalArgumentException("command not allowed: '" + cmd + "' — available: " + AVAILABLE);
        };
    }

    // ── 줄 고르기 ──

    private static List<String> cat(List<String> lines, List<String> args) {
        LogOptions o = LogOptions.parse("cat", args, "n", "", Map.of("number", 'n'), false);
        if (o.operands().stream().anyMatch(a -> !a.equals("-"))) {
            throw new IllegalArgumentException("cat: the input is the log source, so file operands are not supported");
        }
        if (!o.has('n')) {
            return lines;
        }
        List<String> out = new ArrayList<>(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            out.add(String.format("%6d\t%s", i + 1, lines.get(i)));
        }
        return out;
    }

    private static List<String> head(List<String> lines, List<String> args) {
        String n = countArg("head", args);
        if (n.startsWith("-")) {
            return new ArrayList<>(lines.subList(0, Math.max(0, lines.size() - parseInt(n.substring(1)))));
        }
        return new ArrayList<>(lines.subList(0, Math.min(parseInt(n), lines.size())));
    }

    private static List<String> tail(List<String> lines, List<String> args) {
        String n = countArg("tail", args);
        if (n.startsWith("+")) {
            int from = Math.max(1, parseInt(n.substring(1)));
            return new ArrayList<>(lines.subList(Math.min(from - 1, lines.size()), lines.size()));
        }
        return lastLines(lines, Math.abs(parseInt(n)));
    }

    private static List<String> lastLines(List<String> lines, int n) {
        return new ArrayList<>(lines.subList(Math.max(0, lines.size() - n), lines.size()));
    }

    private static List<String> tac(List<String> lines, List<String> args) {
        LogOptions.parse("tac", args, "", "", Map.of(), false);
        List<String> out = new ArrayList<>(lines);
        Collections.reverse(out);
        return out;
    }

    /** {@code -n N}, {@code -nN}, {@code -N}, bare {@code N} 와 부호가 붙은 {@code -n +N}·{@code -n -N}. */
    private static String countArg(String command, List<String> args) {
        LogOptions o = LogOptions.parse(command, args, "", "n", Map.of("lines", 'n'), true);
        if (o.value('n') != null) {
            return o.value('n').trim();
        }
        if (o.value(LogOptions.NUMBER) != null) {
            return o.value(LogOptions.NUMBER);
        }
        if (o.operands().size() == 1 && o.operands().get(0).matches("[-+]?\\d+")) {
            return o.operands().get(0);
        }
        if (!o.operands().isEmpty()) {
            throw new IllegalArgumentException(command + ": the input is the log source, so file operands are not "
                    + "supported");
        }
        return String.valueOf(DEFAULT_HEAD_TAIL);
    }

    // ── 정렬·집계 ──

    private static List<String> sort(List<String> lines, List<String> args) {
        LogOptions o = LogOptions.parse("sort", args, "rnufb", "kt", Map.of("reverse", 'r', "numeric-sort", 'n',
                "unique", 'u', "ignore-case", 'f', "key", 'k', "field-separator", 't'), false);
        rejectOperands("sort", o);
        int[] key = o.value('k') == null ? null : sortKey(o.value('k'));
        String separator = o.value('t');
        Comparator<String> byKey = Comparator.comparing(line -> sortKeyText(line, key, separator),
                o.has('n') ? numeric() : text(o.has('f')));
        Comparator<String> comparator = o.has('u') ? byKey : byKey.thenComparing(text(false));
        if (o.has('r')) {
            comparator = comparator.reversed();
        }
        List<String> sorted = new ArrayList<>(lines);
        sorted.sort(comparator);
        if (!o.has('u')) {
            return sorted;
        }
        List<String> out = new ArrayList<>();
        for (String line : sorted) {
            if (out.isEmpty() || comparator.compare(out.get(out.size() - 1), line) != 0) {
                out.add(line);
            }
        }
        return out;
    }

    private static Comparator<String> text(boolean ignoreCase) {
        return ignoreCase ? String.CASE_INSENSITIVE_ORDER : Comparator.naturalOrder();
    }

    /** 숫자로 읽히는 앞부분의 값, 읽히지 않으면 0 (GNU sort -n 과 같다). */
    private static Comparator<String> numeric() {
        return Comparator.comparingDouble(s -> {
            Matcher m = NUMBER.matcher(s);
            return m.find() ? Double.parseDouble(m.group(1)) : 0.0;
        });
    }

    /** {@code F} 또는 {@code F,G} — 1부터 센 필드. 끝을 생략하면 줄 끝까지. */
    private static int[] sortKey(String spec) {
        String[] parts = spec.split(",", -1);
        try {
            int from = Integer.parseInt(parts[0].replaceAll("[a-zA-Z]+$", ""));
            int to = parts.length > 1 && !parts[1].isEmpty()
                    ? Integer.parseInt(parts[1].replaceAll("[a-zA-Z]+$", "")) : Integer.MAX_VALUE;
            if (from < 1 || to < from) {
                throw new NumberFormatException();
            }
            return new int[] {from, to};
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("sort: -k takes F or F,G with fields counted from 1 (got '" + spec + "')");
        }
    }

    private static String sortKeyText(String line, int[] key, String separator) {
        if (key == null) {
            return line;
        }
        String[] fields = separator == null ? line.trim().split("\\s+", -1)
                : line.split(Pattern.quote(separator), -1);
        StringBuilder sb = new StringBuilder();
        for (int i = key[0] - 1; i < fields.length && i < key[1]; i++) {
            sb.append(sb.length() == 0 ? "" : separator == null ? " " : separator).append(fields[i]);
        }
        return sb.toString();
    }

    private static List<String> uniq(List<String> lines, List<String> args) {
        LogOptions o = LogOptions.parse("uniq", args, "cdui", "", Map.of("count", 'c', "repeated", 'd',
                "unique", 'u', "ignore-case", 'i'), false);
        rejectOperands("uniq", o);
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < lines.size()) {
            int j = i + 1;
            while (j < lines.size() && same(lines.get(i), lines.get(j), o.has('i'))) {
                j++;
            }
            int run = j - i;
            if (!(o.has('d') && run < 2) && !(o.has('u') && run > 1)) {
                out.add(o.has('c') ? String.format("%7d %s", run, lines.get(i)) : lines.get(i));
            }
            i = j;
        }
        return out;
    }

    private static boolean same(String a, String b, boolean ignoreCase) {
        return ignoreCase ? a.equalsIgnoreCase(b) : a.equals(b);
    }

    private static List<String> wc(List<String> lines, List<String> args) {
        LogOptions o = LogOptions.parse("wc", args, "lwcm", "", Map.of("lines", 'l', "words", 'w', "bytes", 'c',
                "chars", 'm'), false);
        rejectOperands("wc", o);
        boolean any = o.has('l') || o.has('w') || o.has('c') || o.has('m');
        List<String> counts = new ArrayList<>();
        if (!any || o.has('l')) {
            counts.add(String.valueOf(lines.size()));
        }
        if (!any || o.has('w')) {
            counts.add(String.valueOf(lines.stream().mapToLong(s -> s.isBlank() ? 0 : s.trim().split("\\s+").length).sum()));
        }
        if (o.has('m')) {
            counts.add(String.valueOf(lines.stream().mapToLong(s -> s.codePointCount(0, s.length()) + 1).sum()));
        }
        if (!any || o.has('c')) {
            counts.add(String.valueOf(lines.stream().mapToLong(s -> s.getBytes(StandardCharsets.UTF_8).length + 1).sum()));
        }
        return List.of(String.join(" ", counts));
    }

    // ── 필드 자르기 ──

    private static List<String> cut(List<String> lines, List<String> args) {
        LogOptions o = LogOptions.parse("cut", args, "s", "dfc", Map.of("delimiter", 'd', "fields", 'f',
                "characters", 'c', "only-delimited", 's'), false);
        rejectOperands("cut", o);
        if ((o.value('f') == null) == (o.value('c') == null)) {
            throw new IllegalArgumentException("cut: give exactly one of -f LIST (with -d DELIM) or -c LIST");
        }
        boolean byField = o.value('f') != null;
        List<int[]> ranges = cutRanges(byField ? o.value('f') : o.value('c'));
        String delimiter = o.value('d') == null ? "\t" : o.value('d');
        if (delimiter.codePointCount(0, delimiter.length()) != 1) {
            throw new IllegalArgumentException("cut: -d takes a single character (got '" + delimiter + "')");
        }
        List<String> out = new ArrayList<>();
        for (String line : lines) {
            if (!byField) {
                out.add(pick(line.codePoints().mapToObj(cp -> new String(Character.toChars(cp))).toArray(String[]::new),
                        ranges, ""));
            } else if (!line.contains(delimiter)) {
                if (!o.has('s')) {
                    out.add(line);
                }
            } else {
                out.add(pick(line.split(Pattern.quote(delimiter), -1), ranges, delimiter));
            }
        }
        return out;
    }

    private static String pick(String[] items, List<int[]> ranges, String joiner) {
        List<String> picked = new ArrayList<>();
        for (int i = 0; i < items.length; i++) {
            for (int[] r : ranges) {
                if (i + 1 >= r[0] && i + 1 <= r[1]) {
                    picked.add(items[i]);
                    break;
                }
            }
        }
        return String.join(joiner, picked);
    }

    /** {@code N}, {@code N-M}, {@code N-}, {@code -M} 을 쉼표로 이은 목록. */
    private static List<int[]> cutRanges(String spec) {
        List<int[]> ranges = new ArrayList<>();
        try {
            for (String part : spec.split(",")) {
                int dash = part.indexOf('-');
                if (dash < 0) {
                    int n = Integer.parseInt(part);
                    ranges.add(new int[] {n, n});
                } else {
                    int from = dash == 0 ? 1 : Integer.parseInt(part.substring(0, dash));
                    int to = dash == part.length() - 1 ? Integer.MAX_VALUE : Integer.parseInt(part.substring(dash + 1));
                    ranges.add(new int[] {from, to});
                }
            }
            if (ranges.isEmpty() || ranges.stream().anyMatch(r -> r[0] < 1 || r[1] < r[0])) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("cut: LIST is N, N-M, N- or -M joined by commas, counted from 1 "
                    + "(got '" + spec + "')");
        }
        return ranges;
    }

    private static void rejectOperands(String command, LogOptions o) {
        if (!o.operands().isEmpty()) {
            throw new IllegalArgumentException(command + ": the input is the log source, so file operands are not "
                    + "supported");
        }
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("expected a number, got: " + s);
        }
    }

    /** 따옴표('|")를 존중하며 파이프(|)로 stage 분할 + 공백 토큰화. */
    private static List<List<String>> parseStages(String command) {
        List<List<String>> stages = new ArrayList<>();
        List<String> tokens = new ArrayList<>();
        StringBuilder cur = null;
        char quote = 0;
        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                } else {
                    cur.append(c);
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
                if (cur == null) {
                    cur = new StringBuilder();
                }
            } else if (c == '|') {
                if (cur != null) {
                    tokens.add(cur.toString());
                    cur = null;
                }
                stages.add(tokens);
                tokens = new ArrayList<>();
            } else if (Character.isWhitespace(c)) {
                if (cur != null) {
                    tokens.add(cur.toString());
                    cur = null;
                }
            } else {
                if (cur == null) {
                    cur = new StringBuilder();
                }
                cur.append(c);
            }
        }
        if (cur != null) {
            tokens.add(cur.toString());
        }
        stages.add(tokens);
        return stages;
    }
}
