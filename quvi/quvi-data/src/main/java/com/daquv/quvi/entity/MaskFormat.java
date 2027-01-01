package com.daquv.quvi.entity;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.core.JsonProcessingException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 가릴 때 남기는 모양 — 목록에 있는 방식 하나이거나, 자리·정규식으로 직접 적은 규칙이다. 기본은 {@link #FULL}.
 *
 * <p>부분 Masking 은 <b>남긴 조각만큼 값을 흘린다</b>. 그래서 형식은 "읽기 좋으라고" 고르는 것이 아니라
 * "그 조각이 새도 되는가" 로 고른다 — 판단은 운영자 몫이라 컬럼마다 따로 둔다.
 *
 * <p>저장·전달 형태는 {@link #token()} 한 문자열이다: 목록의 방식을 그대로 쓰면 이름({@code CARD}), 아니면 JSON.
 * 결과와 함께 굳혀 두는 판정(column plan)도 이 문자열을 적는다 — 읽는 자리는 SL 을 다시 보지 않고 같은 규칙으로 가린다.
 *
 * <p>규칙이 값에 맞지 않아 한 글자도 가리지 못하면 원본 대신 전부 가린다. 자릿수가 모자란 값·형식이 다른 값이
 * 조용히 원본으로 나가는 것보다, 과하게 가려진 값이 눈에 띄는 쪽이 낫다.
 */
public final class MaskFormat {

    /** 하이픈·공백처럼 글자도 숫자도 아닌 문자를 어떻게 다루는가. */
    public enum Separators {
        /** 자릿수에서 빼고 원래 자리에 그대로 둔다. */
        KEEP,
        /** 지운다 — 세지도 내보내지도 않는다. */
        STRIP,
        /** 한 글자로 센다. */
        COUNT
    }

    public enum PositionMode { MIDDLE, END, START }

    /** 남길 글자 수보다 값이 짧을 때. */
    public enum WhenShort {
        FULL,
        /** 뒤에서부터 줄여 남긴다 — 적어도 한 글자는 가린다. */
        SHRINK
    }

    private static final String FULL_MASK = "***";
    private static final int REGEX_MASK_CHAR = '*';
    // 저장 칸이 VARCHAR(4000) 이고 DBMS 에 따라 byte 로 센다 — 한글 패턴이 든 정규식은 글자 수보다 byte 가 먼저 찬다.
    public static final int MAX_TOKEN_BYTES = 4000;
    private static final int MAX_STEPS = 10;
    private static final int MAX_PATTERN_LENGTH = 500;
    private static final int MAX_COUNT = 1000;
    // 운영자가 적은 정규식이 결과의 모든 셀을 지난다 — java.util.regex 에는 시간 제한이 없어서 파국적 역추적
    // 하나가 결과 전체를 세운다. 글자 읽기 횟수로 끊고, 끊기면 그 값은 전부 가린다.
    private static final long REGEX_READ_BUDGET = 200_000L;
    private static final String PROBE = "0123456789-abcXYZ 가나다";

    private static final int PARSED_CACHE_SIZE = 256;
    private static final Map<String, MaskFormat> PARSED = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, MaskFormat> eldest) {
                    return size() > PARSED_CACHE_SIZE;
                }
            });

    public static final MaskFormat FULL = preset("FULL", new Full());
    // 이 둘은 규칙이 되기 전부터 저장돼 있던 이름이다 — 서식 문자를 한 글자로 세던 그때 결과를 지킨다. KEEP 으로 바꾸면
    // 업그레이드만으로 이메일의 '@'·'.' 자리와 도메인 길이가 드러나고 옛 판정도 다르게 그려진다.
    public static final MaskFormat HEAD_TAIL = preset("HEAD_TAIL",
            new Position(PositionMode.MIDDLE, 1, 1, 0, Separators.COUNT, 0, WhenShort.FULL, '*'));
    public static final MaskFormat LAST4 = preset("LAST4",
            new Position(PositionMode.MIDDLE, 0, 4, 0, Separators.COUNT, 0, WhenShort.FULL, '*'));
    // 아래 넷은 한 고객사가 요청한 함수(secMaskName·secMaskByLen·secMaskCdNo·secMaskNumber)와 같은 결과를 내도록 맞췄다.
    // 원래 함수가 그대로 두거나 예외로 멈추는 짧은 값은 여기서는 가린다.
    public static final MaskFormat NAME = preset("NAME",
            new Position(PositionMode.MIDDLE, 1, 1, 0, Separators.STRIP, 0, WhenShort.SHRINK, '*'));
    public static final MaskFormat ACNO = preset("ACNO",
            new Position(PositionMode.END, 0, 0, 5, Separators.STRIP, 10, WhenShort.FULL, '*'));
    public static final MaskFormat CARD = preset("CARD",
            new Position(PositionMode.MIDDLE, 6, 4, 0, Separators.KEEP, 0, WhenShort.FULL, '*'));
    // 글자 위치로 가리는 원래 함수와 같게 하려고 하이픈을 한 글자로 센다 — 형식이 다르면 가려지는 자리가 달라진다.
    public static final MaskFormat PHONE = preset("PHONE", new Regex(List.of(
            new Step("^(.{5})..(..)..", "$1**$2**"),
            new Step("^(.{4})..(..)..$", "$1**$2**")), Separators.COUNT));

    public static final List<MaskFormat> PRESETS =
            List.of(FULL, HEAD_TAIL, LAST4, NAME, ACNO, CARD, PHONE);

    private final String presetId;
    private final Rule rule;
    private final String token;

    private MaskFormat(String presetId, Rule rule, String token) {
        this.presetId = presetId;
        this.rule = rule;
        this.token = token;
    }

    private static MaskFormat preset(String id, Rule rule) {
        return new MaskFormat(id, rule, id);
    }

    /** 저장된 형태 → 값. null·빈 문자열·읽지 못하는 형태는 {@link #FULL} 이다(모르면 더 가린다). */
    @JsonCreator
    public static MaskFormat of(String token) {
        if (token == null || token.isBlank()) {
            return FULL;
        }
        // 저장된 판정은 page 마다 다시 읽힌다 — 정규식 규칙을 매번 컴파일하지 않게 읽은 것을 둔다.
        MaskFormat cached = PARSED.get(token);
        if (cached != null) {
            return cached;
        }
        MaskFormat format;
        try {
            format = parse(token);
        } catch (IllegalArgumentException e) {
            format = FULL;
        }
        PARSED.put(token, format);
        return format;
    }

    /**
     * 저장할 형태를 검사해 읽는다 — 운영자가 적은 규칙을 받는 자리가 쓴다. 틀리면 이유를 담아 던진다:
     * 조용히 {@link #FULL} 로 접으면 오타가 "전부 가림" 으로 저장된다.
     */
    public static MaskFormat parse(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Masking format is empty.");
        }
        String trimmed = token.strip();
        if (!trimmed.startsWith("{")) {
            MaskFormat preset = presetOf(trimmed);
            if (preset == null) {
                throw new IllegalArgumentException("Unknown masking format: " + trimmed);
            }
            return preset;
        }
        Map<String, Object> spec;
        try {
            spec = JsonMappers.DEFAULT.readValue(trimmed, Map.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Masking format is not valid JSON.");
        }
        return fromSpec(spec);
    }

    /** 화면이 보낸 규칙(JSON 객체를 읽은 맵) → 값. {@link #parse} 와 같은 검사를 거친다. */
    public static MaskFormat fromSpec(Map<String, ?> spec) {
        if (spec == null) {
            throw new IllegalArgumentException("Masking format is empty.");
        }
        Object presetName = spec.get("preset");
        if (presetName != null) {
            MaskFormat preset = presetOf(String.valueOf(presetName));
            if (preset == null) {
                throw new IllegalArgumentException("Unknown masking format: " + presetName);
            }
            Object separators = spec.get("separators");
            return separators == null ? preset : preset.withSeparators(enumOf(Separators.class, separators, "separators"));
        }
        String type = String.valueOf(spec.get("type")).toUpperCase(Locale.ROOT);
        Rule rule = switch (type) {
            case "FULL" -> new Full();
            case "POSITION" -> Position.read(spec);
            case "REGEX" -> Regex.read(spec);
            default -> throw new IllegalArgumentException("Masking format type must be POSITION or REGEX.");
        };
        return custom(rule);
    }

    private static MaskFormat custom(Rule rule) {
        if (rule instanceof Full) {
            return FULL;
        }
        String token = write(rule.spec());
        if (token.getBytes(StandardCharsets.UTF_8).length > MAX_TOKEN_BYTES) {
            throw new IllegalArgumentException("Masking format is longer than " + MAX_TOKEN_BYTES + " bytes.");
        }
        return new MaskFormat(null, rule, token);
    }

    private static MaskFormat presetOf(String name) {
        String key = name.strip().toUpperCase(Locale.ROOT);
        for (MaskFormat p : PRESETS) {
            if (p.presetId.equals(key)) {
                return p;
            }
        }
        return null;
    }

    /**
     * 같은 방식에 하이픈·공백 처리만 바꾼 값. 목록의 방식에 그 방식의 기본값을 주면 목록의 방식 그대로다 —
     * 저장된 형태가 이름 하나로 남아 diff 가 조용하다.
     */
    public MaskFormat withSeparators(Separators separators) {
        if (separators == null || rule instanceof Full || separators == rule.separators()) {
            return this;
        }
        Rule changed = rule.withSeparators(separators);
        if (presetId == null) {
            return custom(changed);
        }
        Map<String, Object> override = new LinkedHashMap<>();
        override.put("preset", presetId);
        override.put("separators", separators.name());
        return new MaskFormat(presetId, changed, write(override));
    }

    @JsonValue
    public String token() {
        return token;
    }

    /** 목록의 방식이면 그 이름(하이픈·공백 처리를 바꿨어도), 직접 적은 규칙이면 null. */
    public String presetId() {
        return presetId;
    }

    /** 규칙 자체를 JSON 객체 모양으로 — 목록의 방식을 "고쳐 쓰기" 할 때 화면이 이걸 채워 연다. */
    public Map<String, Object> spec() {
        return rule.spec();
    }

    /** 값 하나를 가린다. null 은 null, 빈 문자열은 빈 문자열이다 — 없는 값은 가릴 것도 없다. */
    public String apply(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        // 결과의 모든 칸을 지나는 자리라 미리보기용 조각 목록을 만들지 않는다.
        if (rule instanceof Full) {
            return FULL_MASK;
        }
        List<Cell> cells = cellsOf(value);
        if (cells == null || cells.stream().noneMatch(Cell::masked)) {
            return FULL_MASK;
        }
        StringBuilder text = new StringBuilder(cells.size());
        for (Cell c : cells) {
            text.appendCodePoint(c.codePoint());
        }
        return text.toString();
    }

    /** {@link #apply} 와 같은 결과에 어느 글자를 가렸는지를 붙인다 — 미리보기가 쓴다. */
    public Applied applyDetailed(String value) {
        if (value == null || value.isEmpty()) {
            return new Applied(value == null ? "" : value, List.of(), false);
        }
        if (rule instanceof Full) {
            return Applied.fullMask(false);
        }
        List<Cell> cells = cellsOf(value);
        if (cells == null) {
            return Applied.fullMask(false);
        }
        if (cells.stream().noneMatch(Cell::masked)) {
            return Applied.fullMask(true);
        }
        return Applied.of(cells);
    }

    /** null 이면 규칙이 "전부 가림" 으로 정했다. 규칙이 멈췄으면 가린 글자가 없는 빈 목록이다. */
    private List<Cell> cellsOf(String value) {
        try {
            return rule.apply(value);
        } catch (RuntimeException | StackOverflowError e) {
            // 정규식 예산 초과·잘못된 그룹 참조·깊은 재귀 — 그 칸 하나만 가리지 못한 것으로 보고 결과 전체는 잇는다.
            return List.of();
        }
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof MaskFormat other && token.equals(other.token));
    }

    @Override
    public int hashCode() {
        return token.hashCode();
    }

    @Override
    public String toString() {
        return token;
    }

    /** 가린 결과. {@code fellBack} 은 규칙이 값에 맞지 않아 전부 가렸다는 뜻이다. */
    public record Applied(String text, List<Segment> segments, boolean fellBack) {

        static Applied fullMask(boolean fellBack) {
            return new Applied(FULL_MASK, List.of(new Segment(FULL_MASK, true)), fellBack);
        }

        static Applied of(List<Cell> cells) {
            StringBuilder text = new StringBuilder();
            List<Segment> segments = new ArrayList<>();
            StringBuilder run = new StringBuilder();
            Boolean runMasked = null;
            for (Cell c : cells) {
                text.appendCodePoint(c.codePoint());
                if (runMasked != null && runMasked != c.masked()) {
                    segments.add(new Segment(run.toString(), runMasked));
                    run.setLength(0);
                }
                run.appendCodePoint(c.codePoint());
                runMasked = c.masked();
            }
            if (runMasked != null) {
                segments.add(new Segment(run.toString(), runMasked));
            }
            return new Applied(text.toString(), Collections.unmodifiableList(segments), false);
        }
    }

    public record Segment(String text, boolean masked) {
    }

    record Cell(int codePoint, boolean masked, boolean separator) {
    }

    record Step(String find, String replace) {
    }

    private sealed interface Rule permits Full, Position, Regex {

        /** null 이면 규칙이 "전부 가림" 으로 정한 것이다(짧은 값 등). */
        List<Cell> apply(String value);

        Separators separators();

        Rule withSeparators(Separators separators);

        Map<String, Object> spec();
    }

    private record Full() implements Rule {

        @Override
        public List<Cell> apply(String value) {
            return null;
        }

        @Override
        public Separators separators() {
            return Separators.COUNT;
        }

        @Override
        public Rule withSeparators(Separators separators) {
            return this;
        }

        @Override
        public Map<String, Object> spec() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "FULL");
            return m;
        }
    }

    private record Position(PositionMode mode, int head, int tail, int count, Separators separators,
                            int minLength, WhenShort whenShort, int maskChar) implements Rule {

        static Position read(Map<String, ?> spec) {
            PositionMode mode = enumOf(PositionMode.class, spec.get("mode"), "mode");
            int head = intOf(spec.get("head"), "head", 0);
            int tail = intOf(spec.get("tail"), "tail", 0);
            int count = intOf(spec.get("count"), "count", 0);
            if (mode != PositionMode.MIDDLE && count < 1) {
                throw new IllegalArgumentException("count must be at least 1.");
            }
            Separators separators = spec.get("separators") == null
                    ? Separators.KEEP : enumOf(Separators.class, spec.get("separators"), "separators");
            int minLength = intOf(spec.get("minLength"), "minLength", 0);
            WhenShort whenShort = spec.get("whenShort") == null
                    ? WhenShort.FULL : enumOf(WhenShort.class, spec.get("whenShort"), "whenShort");
            int maskChar = maskCharOf(spec.get("maskChar"));
            return new Position(mode, head, tail, mode == PositionMode.MIDDLE ? 0 : count,
                    separators, minLength, whenShort, maskChar);
        }

        @Override
        public List<Cell> apply(String value) {
            List<Cell> cells = new ArrayList<>();
            value.codePoints().forEach(cp -> {
                boolean sep = !Character.isLetterOrDigit(cp);
                if (sep && separators == Separators.STRIP) {
                    return;
                }
                cells.add(new Cell(cp, false, sep && separators == Separators.KEEP));
            });
            List<Integer> counted = new ArrayList<>();
            for (int i = 0; i < cells.size(); i++) {
                if (!cells.get(i).separator()) {
                    counted.add(i);
                }
            }
            int n = counted.size();
            if (n == 0) {
                return cells;
            }
            if (minLength > 0 && n < minLength) {
                return null;
            }
            int from;
            int to;
            switch (mode) {
                case MIDDLE -> {
                    int h = head;
                    int t = tail;
                    if (h + t >= n) {
                        if (whenShort == WhenShort.FULL) {
                            return null;
                        }
                        while (h + t >= n && t > 0) t--;
                        while (h + t >= n && h > 0) h--;
                    }
                    from = h;
                    to = n - t;
                }
                case END -> {
                    if (count >= n && whenShort == WhenShort.FULL) {
                        return null;
                    }
                    from = n - Math.min(count, n);
                    to = n;
                }
                default -> {
                    if (count >= n && whenShort == WhenShort.FULL) {
                        return null;
                    }
                    from = 0;
                    to = Math.min(count, n);
                }
            }
            for (int k = from; k < to; k++) {
                int idx = counted.get(k);
                cells.set(idx, new Cell(maskChar, true, false));
            }
            return cells;
        }

        @Override
        public Rule withSeparators(Separators separators) {
            return new Position(mode, head, tail, count, separators, minLength, whenShort, maskChar);
        }

        @Override
        public Map<String, Object> spec() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "POSITION");
            m.put("mode", mode.name());
            m.put("head", head);
            m.put("tail", tail);
            m.put("count", count);
            m.put("separators", separators.name());
            m.put("minLength", minLength);
            m.put("whenShort", whenShort.name());
            m.put("maskChar", new String(Character.toChars(maskChar)));
            return m;
        }
    }

    private record Regex(List<Step> steps, Separators separators, List<Pattern> patterns) implements Rule {

        Regex(List<Step> steps, Separators separators) {
            this(List.copyOf(steps), separators, compile(steps));
        }

        static Regex read(Map<String, ?> spec) {
            if (!(spec.get("steps") instanceof List<?> raw) || raw.isEmpty()) {
                throw new IllegalArgumentException("Regular expression format needs at least one step.");
            }
            if (raw.size() > MAX_STEPS) {
                throw new IllegalArgumentException("Regular expression format allows up to " + MAX_STEPS + " steps.");
            }
            List<Step> steps = new ArrayList<>();
            for (int i = 0; i < raw.size(); i++) {
                if (!(raw.get(i) instanceof Map<?, ?> step)) {
                    throw new IllegalArgumentException("Step " + (i + 1) + " is not an object.");
                }
                String find = step.get("find") == null ? "" : String.valueOf(step.get("find"));
                String replace = step.get("replace") == null ? "" : String.valueOf(step.get("replace"));
                if (find.isEmpty()) {
                    throw new IllegalArgumentException("Step " + (i + 1) + ": the pattern is empty.");
                }
                if (find.length() > MAX_PATTERN_LENGTH || replace.length() > MAX_PATTERN_LENGTH) {
                    throw new IllegalArgumentException("Step " + (i + 1) + " is longer than "
                            + MAX_PATTERN_LENGTH + " characters.");
                }
                steps.add(new Step(find, replace));
            }
            Separators separators = spec.get("separators") == null
                    ? Separators.KEEP : enumOf(Separators.class, spec.get("separators"), "separators");
            Regex regex = new Regex(steps, separators);
            // 바꿀 값의 그룹 참조($3 등)는 컴파일이 아니라 치환할 때 틀린다 — 저장 전에 한 번 돌려 본다.
            for (int i = 0; i < steps.size(); i++) {
                try {
                    regex.patterns.get(i).matcher(PROBE).replaceAll(steps.get(i).replace());
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException("Step " + (i + 1) + ": " + e.getMessage());
                }
            }
            return regex;
        }

        private static List<Pattern> compile(List<Step> steps) {
            List<Pattern> out = new ArrayList<>(steps.size());
            for (int i = 0; i < steps.size(); i++) {
                try {
                    out.add(Pattern.compile(steps.get(i).find(), Pattern.UNICODE_CHARACTER_CLASS));
                } catch (PatternSyntaxException e) {
                    throw new IllegalArgumentException("Step " + (i + 1) + ": " + e.getDescription());
                }
            }
            return List.copyOf(out);
        }

        @Override
        public List<Cell> apply(String value) {
            int[] cps = value.codePoints().toArray();
            List<int[]> seps = new ArrayList<>();
            StringBuilder body = new StringBuilder();
            for (int i = 0; i < cps.length; i++) {
                if (separators != Separators.COUNT && !Character.isLetterOrDigit(cps[i])) {
                    seps.add(new int[]{i, cps[i]});
                } else {
                    body.appendCodePoint(cps[i]);
                }
            }
            int before = body.codePointCount(0, body.length());
            String text = body.toString();
            long[] budget = {REGEX_READ_BUDGET};
            for (int i = 0; i < patterns.size(); i++) {
                Matcher m = patterns.get(i).matcher(new BudgetedText(text, budget));
                text = m.replaceAll(steps.get(i).replace());
            }
            // 원래 값에 있던 '*' 는 가린 글자가 아니다 — '*' 가 늘지 않았으면 정규식이 아무것도 가리지 못한 것이다.
            boolean masked = count(text, REGEX_MASK_CHAR) > count(body, REGEX_MASK_CHAR);
            List<Cell> cells = new ArrayList<>();
            text.codePoints().forEach(cp -> cells.add(new Cell(cp, masked && cp == REGEX_MASK_CHAR, false)));
            // 정규식이 길이를 바꾸면 하이픈을 되돌려 놓을 자리를 알 수 없다 — 뺀 채로 내보낸다.
            if (separators == Separators.KEEP && cells.size() == before) {
                for (int[] sep : seps) {
                    cells.add(sep[0], new Cell(sep[1], false, true));
                }
            }
            return cells;
        }

        private static long count(CharSequence text, int codePoint) {
            return text.codePoints().filter(cp -> cp == codePoint).count();
        }

        @Override
        public Rule withSeparators(Separators separators) {
            return new Regex(steps, separators, patterns);
        }

        @Override
        public Map<String, Object> spec() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "REGEX");
            List<Map<String, String>> list = new ArrayList<>();
            for (Step s : steps) {
                Map<String, String> step = new LinkedHashMap<>();
                step.put("find", s.find());
                step.put("replace", s.replace());
                list.add(step);
            }
            m.put("steps", list);
            m.put("separators", separators.name());
            return m;
        }
    }

    /** 글자를 읽을 때마다 예산을 깎는다 — 바닥나면 던져서 그 값의 정규식을 멈춘다. */
    private static final class BudgetedText implements CharSequence {

        private final String text;
        private final long[] budget;

        BudgetedText(String text, long[] budget) {
            this.text = text;
            this.budget = budget;
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public char charAt(int index) {
            if (--budget[0] < 0) {
                throw new IllegalStateException("Masking regular expression took too long.");
            }
            return text.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new BudgetedText(text.substring(start, end), budget);
        }

        @Override
        public String toString() {
            return text;
        }
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, Object raw, String field) {
        if (raw == null) {
            throw new IllegalArgumentException(field + " is required.");
        }
        try {
            return Enum.valueOf(type, String.valueOf(raw).strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(field + " has an unknown value: " + raw);
        }
    }

    private static int intOf(Object raw, String field, int fallback) {
        if (raw == null || String.valueOf(raw).isBlank()) {
            return fallback;
        }
        int v;
        try {
            v = raw instanceof Number n ? n.intValue() : Integer.parseInt(String.valueOf(raw).strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(field + " must be a number.");
        }
        if (v < 0 || v > MAX_COUNT) {
            throw new IllegalArgumentException(field + " must be between 0 and " + MAX_COUNT + ".");
        }
        return v;
    }

    private static int maskCharOf(Object raw) {
        String s = raw == null ? "*" : String.valueOf(raw);
        if (s.codePointCount(0, s.length()) != 1 || Character.isWhitespace(s.codePointAt(0))) {
            throw new IllegalArgumentException("maskChar must be a single visible character.");
        }
        return s.codePointAt(0);
    }

    private static String write(Map<String, Object> spec) {
        try {
            return JsonMappers.DEFAULT.writeValueAsString(spec);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
