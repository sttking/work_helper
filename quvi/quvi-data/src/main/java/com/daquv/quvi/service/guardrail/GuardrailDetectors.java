package com.daquv.quvi.service.guardrail;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Command;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 내장 탐지기 — 문자열 하나에서 걸린 자리를 찾는다. 바깥 서비스를 부르지 않아 에어갭에서도 같게 돈다.
 *
 * <p>패턴이라 같은 뜻을 달리 쓴 글은 지나간다 — 프롬프트 인젝션은 그래서 여기가 아니라 Prefill Judge 만 판별한다.
 * 운영자 정규식은 입력이 적대적일 수 있어 {@link #REGEX_BUDGET_MILLIS} 안에 못 끝나면 그 패턴은 걸리지 않은 것으로 보되, 끝나지 못했다는 사실은 호출자에게 알린다.
 */
final class GuardrailDetectors {

    record Finding(int start, int end, String kind) {}

    static final long REGEX_BUDGET_MILLIS = 50;
    static final int MAX_SCAN_CHARS = 200_000;
    /** {@code unfinished} 로 알리는 값 중 정규식이 아닌 것 — 글이 상한을 넘어 뒤쪽을 보지 않았다는 뜻이다. */
    static final String SCAN_CAP = "scan-cap";
    static final int MAX_PATTERN_LENGTH = 200;
    static final int MAX_LABEL_LENGTH = 30;
    // 저장 때의 검사는 시간이 아니라 글자를 읽은 횟수로 끊는다 — 시간으로 재면 바쁜 서버(동시에 도는 테스트, GC)에서 평범한
    // 패턴도 거절된다. 선형 패턴은 시험 입력 하나에 길이의 몇 배(만 단위)를 읽고, 중첩 반복·앞뒤 .* 는 길이의 제곱(천만 단위)을
    // 읽어 그 사이에 둔다.
    static final long PROBE_BUDGET_READS = 1_000_000;
    // 미리보기가 창 뒤로 개인정보를 더 찾아보는 길이 — 패턴 한 번의 매칭이 가장 길 때(구분자 낀 카드번호 37자)보다 넉넉히.
    private static final int PII_REACH = 64;
    // 검사는 값마다 돈다 — 결과 수천 칸에 규칙 패턴을 매번 컴파일하지 않게 정규식 원문으로 붙잡아 둔다. 규칙을 고치면 옛 패턴이
    // 남으므로, 차면 비우고 지금 쓰는 패턴부터 다시 채운다.
    static final int MAX_CACHED_PATTERNS = 1024;
    private static final Map<String, Pattern> DENY_CACHE = new ConcurrentHashMap<>();

    private static final Pattern LABEL = Pattern.compile("[\\p{L}\\p{N}_ -]{1," + MAX_LABEL_LENGTH + "}");
    private static final Set<String> RESERVED_KINDS = Set.of("SIZE", "INJECTION", "HIDDEN", "RRN", "PHONE", "CARD", "SQL");
    // JDK 17 의 중첩 반복은 지수가 아니라 다항으로 늘어, 짧은 입력으로는 드러나지 않는다 — 3천 자 안팎부터 느려진다.
    private static final List<String> PROBES = List.of("a".repeat(3000) + "!", "1".repeat(3000) + "x", " ".repeat(3000) + "x",
            "ab".repeat(1500) + "!");

    private static final Pattern RRN = Pattern.compile("(?<!\\d)(\\d{2})(\\d{2})(\\d{2})[-\\s]?([1-8])\\d{6}(?!\\d)");
    private static final Pattern PHONE = Pattern.compile(
            "(?<!\\d)(?:01[016789][-.\\s]?\\d{3,4}[-.\\s]?\\d{4}|0(?:2|[3-6]\\d)[-.\\s]?\\d{3,4}[-.\\s]?\\d{4})(?!\\d)");
    private static final Pattern CARD = Pattern.compile("(?<![\\d-])(?:\\d[ -]?){12,18}\\d(?![\\d-])");

    // 입력 시점에는 DB Source 가 정해져 있지 않다 — 흔한 방언 몇 개를 차례로 읽어 하나라도 문장으로 읽으면 SQL 로 본다.
    private static final List<Dialect> SQL_DIALECTS = List.of(Dialect.of("postgres"), Dialect.of("tsql"), Dialect.of("mysql"),
            Dialect.of("oracle"));

    private static final Pattern HIDDEN = Pattern.compile(
            "[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\uFEFF]|[\\uDB40][\\uDC00-\\uDC7F]|<!--.*?-->|[A-Za-z0-9+/]{80,}={0,2}",
            Pattern.DOTALL);

    private GuardrailDetectors() {}

    static List<Finding> scan(GuardrailRule rule, String text) {
        return scan(rule, text, pattern -> { });
    }

    /**
     * @param unfinished 시간 안에 끝나지 않아 검사하지 못한 패턴(정규식 원문)과, 상한을 넘어 뒤쪽을 보지 않은 일({@link #SCAN_CAP})을
     *                   받는다 — 비워 두면 조용히 지나간다
     */
    static List<Finding> scan(GuardrailRule rule, String text, Consumer<String> unfinished) {
        // Prefill Judge 는 글이 아니라 모델 서버가 읽은 프롬프트를 잰다(PromptJudge) — 글 검사에서는 아무것도 잡지 않는다.
        if (text == null || text.isEmpty() || rule.detector() == GuardrailRule.Detector.PREFILL_JUDGE) return List.of();
        if (rule.detector() == GuardrailRule.Detector.SIZE) {
            int limit = rule.limit() == null ? 0 : rule.limit();
            return text.length() > limit ? List.of(new Finding(limit, text.length(), "SIZE")) : List.of();
        }
        // 뒤쪽까지 훑으면 수천 행 결과 하나가 필터 값어치보다 비싸다 — 대신 못 본 사실을 알린다.
        if (text.length() > MAX_SCAN_CHARS) unfinished.accept(SCAN_CAP);
        String body = text.length() > MAX_SCAN_CHARS ? text.substring(0, MAX_SCAN_CHARS) : text;
        List<Finding> found = switch (rule.detector()) {
            case PII -> pii(rule.kinds(), body);
            case HIDDEN_CONTENT -> byPatterns(List.of(HIDDEN), body, "HIDDEN", unfinished);
            case DENY_PATTERN -> deny(rule.patterns(), rule.label(), body, unfinished);
            case SQL_STATEMENT -> sqlStatement(body);
            case SIZE, RATE, PREFILL_JUDGE -> List.of();
        };
        return merge(found);
    }

    /** 규칙을 저장하기 전에 정규식이 컴파일되는지 본다. */
    static void checkPattern(String regex) {
        if (regex == null || regex.isBlank() || regex.length() > MAX_PATTERN_LENGTH) {
            throw new IllegalArgumentException("정규식은 1~" + MAX_PATTERN_LENGTH + "자여야 합니다");
        }
        Pattern compiled;
        try {
            compiled = operatorPattern(regex);
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException("정규식이 올바르지 않습니다: " + e.getDescription());
        }
        // 글자 없이 맞는 패턴은 값마다 모든 자리에서 걸린다 — Block 이면 모든 호출을 막고 Mask 면 글자 사이마다 표시를 끼운다.
        String emptyMatch = "이 정규식은 글자 없이도 맞아(\\d*, (010)?, \\b 처럼 전부 생략되는 패턴) 모든 값에 걸립니다. 한 글자 이상에 맞게 고쳐 주세요";
        if (compiled.matcher("").find()) throw new IllegalArgumentException(emptyMatch);
        // 긴 입력에서 시간이 폭발하는 패턴(중첩 반복 등)은 실제 호출에서 시간 초과로 빠지므로 저장 때 거른다.
        for (String probe : PROBES) {
            try {
                Matcher m = compiled.matcher(new ReadCounted(probe, new long[] {PROBE_BUDGET_READS}));
                while (m.find()) {
                    if (m.end() == m.start()) throw new IllegalArgumentException(emptyMatch);
                }
            } catch (BudgetExceeded e) {
                throw new IllegalArgumentException("이 정규식은 입력이 길어지면 검사 시간이 너무 길어집니다(중첩 반복, 앞뒤 .* 등). 단순하게 고쳐 주세요");
            }
        }
    }

    /** 가려진 자리에 붙는 이름 — 비우면 null(DENY 로 나간다). 내장 탐지기가 쓰는 이름은 겹치지 않게 막는다. */
    static String checkLabel(String label) {
        if (label == null || label.isBlank()) return null;
        String trimmed = label.trim();
        if (!LABEL.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("라벨은 글자·숫자·밑줄·공백·하이픈으로 " + MAX_LABEL_LENGTH + "자까지입니다");
        }
        if (RESERVED_KINDS.contains(trimmed.toUpperCase(Locale.ROOT))) {
            throw new IllegalArgumentException("내장 탐지기가 쓰는 이름이라 라벨로 쓸 수 없습니다: " + trimmed);
        }
        return trimmed;
    }

    /** 걸린 자리를 {@code [masked:KIND]} 로 바꾼다. SIZE 는 가리지 않고 상한에서 자른다. */
    static String mask(String text, List<Finding> findings) {
        StringBuilder out = new StringBuilder(text);
        List<Finding> desc = findings.stream().sorted(Comparator.comparingInt(Finding::start).reversed()).toList();
        for (Finding f : desc) {
            out.replace(f.start(), f.end(), marker(f));
        }
        return out.toString();
    }

    static String marker(Finding f) {
        return "SIZE".equals(f.kind()) ? "" : "[masked:" + f.kind() + "]";
    }

    /**
     * 이벤트에 남기는 미리보기 — 첫 자리 앞뒤 일부만 싣고, 개인정보·숨은 내용·운영자 패턴이 걸린 자리는 가린다.
     * 가드레일 기록이 원본을 들고 있으면 같은 문제를 하나 더 만드는 것이라, 주변에 섞인 개인정보도 다시 가린다.
     *
     * @param findings 같은 규칙이 이 문자열에서 찾은 자리 전부({@link #scan} 결과, 비어 있지 않다) — 창 안의 두 번째 자리도 가려야 한다
     */
    static String preview(String text, List<Finding> findings, int radius) {
        Finding first = findings.get(0);
        if ("SIZE".equals(first.kind())) {
            return "length " + text.length() + " > limit " + first.start();
        }
        int from = Math.max(0, first.start() - radius);
        int to = Math.min(text.length(), first.end() + radius);
        // 가릴 자리는 창을 자르기 전에 문자열 전체에서 찾는다 — 창 끝에 걸려 잘린 주민번호 뒷자리는 잘린 뒤엔 패턴에 맞지 않는다.
        // 개인정보 탐지는 창 뒤 PII_REACH 자까지만 본다: 그 앞의 매칭은 잘림의 영향을 받지 않고, 긴 본문 전체를 돌지 않는다.
        List<Finding> hidden = new ArrayList<>(pii(null, text.substring(0, Math.min(text.length(), to + PII_REACH))));
        hidden.addAll(findings);
        List<Finding> spans = merge(hidden);
        StringBuilder out = new StringBuilder(from > 0 ? "…" : "");
        appendMasked(out, text, spans, from, to);
        return out.append(to < text.length() ? "…" : "").toString();
    }

    /** [from, to) 를 싣되 가릴 자리에 조금이라도 걸치면 그 자리 전체를 표시로 바꾼다 — 창 끝에서 잘린 일부가 원문으로 남지 않게. */
    private static void appendMasked(StringBuilder out, String text, List<Finding> spans, int from, int to) {
        int at = from;
        for (Finding s : spans) {
            if (s.end() <= at || s.start() >= to) continue;
            if (s.start() > at) out.append(text, at, s.start());
            out.append("[masked:").append(s.kind()).append(']');
            at = s.end();
        }
        if (at < to) out.append(text, at, to);
    }

    private static List<Finding> byPatterns(List<Pattern> patterns, String text, String kind, Consumer<String> unfinished) {
        List<Finding> out = new ArrayList<>();
        for (Pattern p : patterns) {
            Matcher m = p.matcher(new Bounded(text));
            List<Finding> found = new ArrayList<>();
            try {
                // 빈 매칭은 버린다 — 저장 때 거르기 전에 저장된 운영자 정규식이 모든 값을 Block·Mask 하지 않게.
                while (m.find()) {
                    if (m.end() > m.start()) found.add(new Finding(m.start(), m.end(), kind));
                }
            } catch (BudgetExceeded e) {
                // 시간 안에 못 끝난 패턴은 걸리지 않은 것으로 본다 — 호출이 정규식 하나에 묶이지 않게. 다만 알린다.
                // 끊기기 전에 찾은 자리도 버린다: 남기면 끝나지 못한 패턴이 Block·Mask 한다.
                unfinished.accept(p.pattern());
                continue;
            }
            out.addAll(found);
        }
        return out;
    }

    private static Pattern operatorPattern(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private static Pattern cachedOperatorPattern(String regex) {
        Pattern cached = DENY_CACHE.get(regex);
        if (cached != null) return cached;
        if (DENY_CACHE.size() >= MAX_CACHED_PATTERNS) DENY_CACHE.clear();
        return DENY_CACHE.computeIfAbsent(regex, GuardrailDetectors::operatorPattern);
    }

    private static List<Finding> deny(List<String> patterns, String label, String text, Consumer<String> unfinished) {
        if (patterns == null) return List.of();
        List<Pattern> compiled = new ArrayList<>();
        for (String regex : patterns) {
            try {
                compiled.add(cachedOperatorPattern(regex));
            } catch (PatternSyntaxException e) {
                // 저장 때 걸렀다 — 옛 문서에 남은 것이면 건너뛴다.
            }
        }
        return byPatterns(compiled, text, label == null || label.isBlank() ? "DENY" : label, unfinished);
    }

    /** 앞뒤 공백을 뺀 입력 전체가 완결된 SQL 문장(여럿이어도 된다)으로 읽힐 때만 그 범위 하나. 조각·섞인 글은 걸리지 않는다. */
    private static List<Finding> sqlStatement(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && Character.isWhitespace(text.charAt(start))) start++;
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) end--;
        if (start == end) return List.of();
        String sql = text.substring(start, end);
        for (Dialect dialect : SQL_DIALECTS) {
            if (readsAsStatements(sql, dialect)) return List.of(new Finding(start, end, "SQL"));
        }
        return List.of();
    }

    // 파서는 읽지 못한 문장을 Command 로, 문장 뒤에 남은 토막을 unread 로 들고 던지지 않는다 — 둘 다 없어야 완결이다.
    private static boolean readsAsStatements(String sql, Dialect dialect) {
        List<Expression> statements;
        try {
            statements = SqlAst.parseStatements(sql, dialect);
        } catch (RuntimeException e) {
            return false;
        }
        if (statements.isEmpty()) return false;
        for (Expression statement : statements) {
            if (statement instanceof Command || statement.node("unread") != null) return false;
        }
        return true;
    }

    private static List<Finding> pii(List<String> kinds, String text) {
        boolean all = kinds == null || kinds.isEmpty();
        List<Finding> out = new ArrayList<>();
        if (all || kinds.contains("RRN")) {
            Matcher m = RRN.matcher(text);
            while (m.find()) {
                int month = Integer.parseInt(m.group(2));
                int day = Integer.parseInt(m.group(3));
                if (month >= 1 && month <= 12 && day >= 1 && day <= 31) out.add(new Finding(m.start(), m.end(), "RRN"));
            }
        }
        if (all || kinds.contains("PHONE")) {
            Matcher m = PHONE.matcher(text);
            while (m.find()) out.add(new Finding(m.start(), m.end(), "PHONE"));
        }
        if (all || kinds.contains("CARD")) {
            Matcher m = CARD.matcher(text);
            while (m.find()) {
                if (luhn(m.group().replaceAll("[ -]", ""))) out.add(new Finding(m.start(), m.end(), "CARD"));
            }
        }
        return out;
    }

    private static boolean luhn(String digits) {
        if (digits.length() < 13 || digits.length() > 19) return false;
        int sum = 0;
        boolean dbl = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (dbl) {
                d *= 2;
                if (d > 9) d -= 9;
            }
            sum += d;
            dbl = !dbl;
        }
        return sum % 10 == 0;
    }

    /** 겹치거나 맞닿은 자리를 하나로 — 같은 글자를 두 번 가리지 않는다. 종류는 먼저 시작한 쪽을 따른다. */
    private static List<Finding> merge(List<Finding> found) {
        List<Finding> sorted = found.stream().sorted(Comparator.comparingInt(Finding::start)
                .thenComparing(Comparator.comparingInt(Finding::end).reversed())).toList();
        List<Finding> out = new ArrayList<>();
        for (Finding f : sorted) {
            Finding last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && f.start() < last.end()) {
                if (f.end() > last.end()) out.set(out.size() - 1, new Finding(last.start(), f.end(), last.kind()));
            } else {
                out.add(f);
            }
        }
        return out;
    }

    private static final class BudgetExceeded extends RuntimeException {
        BudgetExceeded() {
            super(null, null, false, false);
        }
    }

    /** 정규식이 글자를 읽은 횟수를 센다 — 남은 횟수는 잘라 낸 조각과 함께 쓴다. */
    private static final class ReadCounted implements CharSequence {
        private final CharSequence inner;
        private final long[] remaining;

        ReadCounted(CharSequence inner, long[] remaining) {
            this.inner = inner;
            this.remaining = remaining;
        }

        @Override
        public int length() {
            return inner.length();
        }

        @Override
        public char charAt(int index) {
            if (--remaining[0] < 0) throw new BudgetExceeded();
            return inner.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new ReadCounted(inner.subSequence(start, end), remaining);
        }

        @Override
        public String toString() {
            return inner.toString();
        }
    }

    /** 정규식이 글자를 읽을 때마다 시간을 본다 — 파국적 backtracking 을 끊는 유일한 길이다. */
    private static final class Bounded implements CharSequence {
        private final CharSequence inner;
        private final long budgetMillis;
        private final long deadline;

        Bounded(CharSequence inner) {
            this(inner, REGEX_BUDGET_MILLIS);
        }

        Bounded(CharSequence inner, long budgetMillis) {
            this.inner = inner;
            this.budgetMillis = budgetMillis;
            this.deadline = System.nanoTime() + budgetMillis * 1_000_000;
        }

        @Override
        public int length() {
            return inner.length();
        }

        @Override
        public char charAt(int index) {
            if (System.nanoTime() > deadline) throw new BudgetExceeded();
            return inner.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new Bounded(inner.subSequence(start, end), budgetMillis);
        }

        @Override
        public String toString() {
            return inner.toString();
        }
    }
}
