package com.daquv.quvi.service.workspace.shell;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IllegalFormatException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 글을 다루는 내장 명령 — head, tail, wc, sort, uniq, cut, tr, echo, printf, nl, rev, seq, true, false.
 *
 * <p>{@code -c} 는 바이트가 아니라 글자(코드 포인트)를 센다 — 풀어 낸 글 위에서 돌고, 여러 바이트 글자를 가르면
 * {@code head -c}·{@code tail -c +N} 으로 이어 읽는 조각이 깨진다. {@code wc -c} 만 파일의 바이트 수다.
 */
final class TextCommands {

    private TextCommands() {}

    static void register(Map<String, ShellCommand> commands) {
        commands.put("head", io -> headTail(io, true));
        commands.put("tail", io -> headTail(io, false));
        commands.put("wc", TextCommands::wc);
        commands.put("sort", TextCommands::sort);
        commands.put("uniq", TextCommands::uniq);
        commands.put("cut", TextCommands::cut);
        commands.put("tr", TextCommands::tr);
        commands.put("echo", TextCommands::echo);
        commands.put("printf", TextCommands::printf);
        commands.put("nl", TextCommands::nl);
        commands.put("rev", TextCommands::rev);
        commands.put("seq", TextCommands::seq);
        commands.put("true", io -> 0);
        commands.put("false", io -> 1);
    }

    interface InputFn {
        void accept(String shown, String text) throws IOException;
    }

    /** 피연산자가 없으면 stdin. 읽지 못한 파일은 적고 넘어간다. */
    static int eachInput(ShellIo io, List<String> operands, InputFn fn) throws IOException {
        List<String> ops = operands.isEmpty() ? List.of("-") : operands;
        int status = 0;
        for (String op : ops) {
            String text;
            try {
                text = io.readText(op);
            } catch (ShellError e) {
                io.error(e.getMessage());
                status = 1;
                continue;
            }
            fn.accept(op, text);
        }
        return status;
    }

    static String joinInputs(ShellIo io, List<String> operands) throws IOException {
        StringBuilder all = new StringBuilder();
        int status = eachInput(io, operands, (shown, text) -> {
            all.append(text);
            if (!text.isEmpty() && !text.endsWith("\n")) all.append('\n');
            io.budget().checkStream(all.length());
        });
        if (status != 0) throw new ShellError("could not read every input", status);
        return all.toString();
    }

    // ── head · tail ─────────────────────────────────────

    private static int headTail(ShellIo io, boolean head) throws IOException {
        List<String> args = new ArrayList<>();
        String previous = "";
        for (String a : io.args()) {
            // head -5 = head -n 5. 단 -n 의 값으로 온 -5 는 그대로 둔다(head -n -5).
            boolean value = previous.matches("-[qv]*[nc]");
            previous = a;
            if (!value && a.matches("-\\d+")) {
                args.add("-n");
                args.add(a.substring(1));
            } else {
                args.add(a);
            }
        }
        ShellOpts o = ShellOpts.parse(args, "qv", "nc");
        boolean chars = o.has('c');
        String spec = chars ? o.value('c') : o.has('n') ? o.value('n') : "10";
        String option = chars ? "-c" : "-n";
        boolean plus = spec.startsWith("+");
        boolean minus = spec.startsWith("-");
        if (head && plus) throw ShellError.usage("head " + option + " +N is not supported — use tail " + option + " +N");
        long k = ShellOpts.number(option, plus || minus ? spec.substring(1) : spec);
        if (k < 0) throw ShellError.usage("invalid number for " + option + ": '" + spec + "'");
        boolean fromStart = plus;
        boolean allBut = head && minus;
        List<String> ops = o.operands().isEmpty() ? List.of("-") : o.operands();
        boolean headers = o.has('v') || (ops.size() > 1 && !o.has('q'));
        boolean[] first = {true};
        return eachInput(io, o.operands(), (shown, text) -> {
            if (headers) {
                io.stdout().print((first[0] ? "" : "\n") + "==> " + (shown.equals("-") ? "standard input" : shown) + " <==\n");
            }
            first[0] = false;
            int start = 0;
            int end = text.length();
            if (chars) {
                long cps = text.codePointCount(0, text.length());
                if (head) {
                    end = ShellText.codePointOffset(text, allBut ? Math.max(0, cps - k) : k);
                } else {
                    start = ShellText.codePointOffset(text, fromStart ? Math.max(0, k - 1) : Math.max(0, cps - k));
                }
            } else {
                int[] starts = ShellText.lineStarts(text);
                int lines = starts.length;
                if (head) {
                    long keep = allBut ? lines - k : k;
                    end = keep <= 0 ? 0 : keep < lines ? starts[(int) keep] : text.length();
                } else if (fromStart) {
                    start = k <= 1 ? 0 : k - 1 < lines ? starts[(int) (k - 1)] : text.length();
                } else {
                    start = k == 0 ? text.length() : k >= lines ? 0 : starts[(int) (lines - k)];
                }
            }
            io.stdout().print(text.substring(start, end));
        });
    }

    // ── wc ──────────────────────────────────────────────

    private static int wc(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "lcmw", "");
        boolean any = o.has('l') || o.has('c') || o.has('m') || o.has('w');
        boolean lines = !any || o.has('l');
        boolean words = !any || o.has('w');
        boolean chars = o.has('m');
        boolean bytes = !any || o.has('c');
        List<String> ops = o.operands().isEmpty() ? List.of("-") : o.operands();
        List<long[]> rows = new ArrayList<>();
        List<String> names = new ArrayList<>();
        int status = 0;
        for (String op : ops) {
            String text;
            long size;
            try {
                if (op.equals("-")) {
                    text = io.stdin();
                    size = text.getBytes(StandardCharsets.UTF_8).length;
                } else {
                    String path = io.resolve(op);
                    byte[] raw = io.readBytes(op, path);
                    size = raw.length;
                    text = ShellText.binary(raw) ? new String(raw, StandardCharsets.ISO_8859_1) : io.decode(raw);
                }
            } catch (ShellError e) {
                io.error(e.getMessage());
                status = 1;
                continue;
            }
            long nl = 0;
            long w = 0;
            boolean inWord = false;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '\n') nl++;
                boolean space = Character.isWhitespace(c) || Character.isSpaceChar(c);
                if (!space && !inWord) w++;
                inWord = !space;
            }
            rows.add(new long[] {nl, w, text.codePointCount(0, text.length()), size});
            names.add(op.equals("-") ? null : op);
        }
        if (rows.size() > 1) {
            long[] total = new long[4];
            for (long[] r : rows) for (int i = 0; i < 4; i++) total[i] += r[i];
            rows.add(total);
            names.add("total");
        }
        boolean[] show = {lines, words, chars, bytes};
        int shown = 0;
        int width = 1;
        for (boolean s : show) if (s) shown++;
        for (long[] r : rows) for (int i = 0; i < 4; i++) if (show[i]) width = Math.max(width, String.valueOf(r[i]).length());
        // 값 하나만 찍을 때는 GNU 처럼 채우지 않는다(wc -l f → "42 f").
        if (shown == 1 && rows.size() == 1) width = 0;
        for (int k = 0; k < rows.size(); k++) {
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                if (!show[i]) continue;
                if (line.length() > 0) line.append(' ');
                String v = String.valueOf(rows.get(k)[i]);
                line.append(" ".repeat(Math.max(0, width - v.length()))).append(v);
            }
            if (names.get(k) != null) line.append(' ').append(names.get(k));
            io.stdout().println(line.toString());
        }
        return status;
    }

    // ── sort ────────────────────────────────────────────

    private record SortKey(int f1, int c1, int f2, int c2, boolean numeric, boolean reverse, boolean fold, boolean blanks) {}

    private static final Pattern KEY = Pattern.compile("(\\d+)(?:\\.(\\d+))?([a-zA-Z]*)(?:,(\\d+)(?:\\.(\\d+))?([a-zA-Z]*))?");
    private static final Pattern NUMBER = Pattern.compile("^[ \\t]*(-?(?:\\d+(?:\\.\\d*)?|\\.\\d+))");

    private static int sort(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "nrufbs", "kto");
        boolean numeric = o.has('n');
        boolean reverse = o.has('r');
        boolean fold = o.has('f');
        boolean blanks = o.has('b');
        Character sep = null;
        if (o.has('t')) {
            String t = o.value('t');
            if (t.equals("\\t")) t = "\t";
            if (t.length() != 1) throw ShellError.usage("the separator for -t must be one character: '" + t + "'");
            sep = t.charAt(0);
        }
        List<SortKey> keys = new ArrayList<>();
        for (String k : o.values("k")) {
            Matcher m = KEY.matcher(k);
            if (!m.matches()) throw ShellError.usage("invalid key -k " + k + " — use FIELD[.CHAR][,FIELD[.CHAR]], like -k2,2n");
            String flags = (m.group(3) == null ? "" : m.group(3)) + (m.group(6) == null ? "" : m.group(6));
            for (char c : flags.toCharArray()) {
                if ("nrfb".indexOf(c) < 0) throw ShellError.usage("key option '" + c + "' is not supported here — supported: b f n r");
            }
            boolean own = !flags.isEmpty();
            int f1 = Integer.parseInt(m.group(1));
            if (f1 < 1) throw ShellError.usage("fields are numbered from 1: -k " + k);
            keys.add(new SortKey(f1, m.group(2) == null ? 1 : Integer.parseInt(m.group(2)),
                    m.group(4) == null ? 0 : Integer.parseInt(m.group(4)), m.group(5) == null ? 0 : Integer.parseInt(m.group(5)),
                    own ? flags.indexOf('n') >= 0 : numeric, own ? flags.indexOf('r') >= 0 : reverse,
                    own ? flags.indexOf('f') >= 0 : fold, own ? flags.indexOf('b') >= 0 : blanks));
        }
        boolean lastResort = !o.has('u') && !o.has('s');
        if (keys.isEmpty()) keys.add(new SortKey(1, 1, 0, 0, numeric, reverse, fold, blanks));
        if (keys.size() == 1 && o.values("k").isEmpty()) {
            // 키가 줄 전체면 마지막 비교도 같은 비교다.
            lastResort = lastResort && (numeric || fold);
        }
        String text = joinInputs(io, o.operands());
        List<String> lines = ShellText.lines(text).lines();
        Character separator = sep;
        boolean resort = lastResort;
        Comparator<String> byKeys = (a, b) -> {
            io.tick();
            for (SortKey key : keys) {
                String ka = keyText(a, key, separator);
                String kb = keyText(b, key, separator);
                int c = key.numeric ? compareNumbers(ka, kb) : key.fold ? String.CASE_INSENSITIVE_ORDER.compare(ka, kb)
                        : compareCodePoints(ka, kb);
                if (c != 0) return key.reverse ? -c : c;
            }
            return 0;
        };
        Comparator<String> full = (a, b) -> {
            int c = byKeys.compare(a, b);
            if (c != 0 || !resort) return c;
            c = compareCodePoints(a, b);
            return reverse ? -c : c;
        };
        List<String> sorted = new ArrayList<>(lines);
        sorted.sort(full);
        StringBuilder out = new StringBuilder();
        String prev = null;
        for (String line : sorted) {
            if (o.has('u') && prev != null && byKeys.compare(prev, line) == 0) continue;
            out.append(line).append('\n');
            prev = line;
        }
        if (o.has('o')) {
            String path = io.resolve(o.value('o'));
            io.write(path, out.toString());
        } else {
            io.stdout().print(out.toString());
        }
        return 0;
    }

    private static String keyText(String line, SortKey key, Character sep) {
        if (key.f1 == 1 && key.c1 == 1 && key.f2 == 0 && !key.blanks) return line;
        List<int[]> fields = new ArrayList<>();
        int n = line.length();
        if (sep != null) {
            int s = 0;
            while (true) {
                int e = line.indexOf(sep, s);
                if (e < 0) {
                    fields.add(new int[] {s, n});
                    break;
                }
                fields.add(new int[] {s, e});
                s = e + 1;
            }
        } else {
            int s = 0;
            while (s < n) {
                int i = s;
                while (i < n && isBlank(line.charAt(i))) i++;
                while (i < n && !isBlank(line.charAt(i))) i++;
                fields.add(new int[] {s, i});
                s = i;
            }
        }
        int start;
        if (key.f1 > fields.size()) {
            start = n;
        } else {
            int[] f = fields.get(key.f1 - 1);
            int s = f[0];
            if (key.blanks) while (s < f[1] && isBlank(line.charAt(s))) s++;
            start = Math.min(f[1], s + key.c1 - 1);
        }
        int end;
        if (key.f2 == 0) {
            end = n;
        } else if (key.f2 > fields.size()) {
            end = n;
        } else {
            int[] f = fields.get(key.f2 - 1);
            if (key.c2 == 0) {
                end = f[1];
            } else {
                int s = f[0];
                if (key.blanks) while (s < f[1] && isBlank(line.charAt(s))) s++;
                end = Math.min(f[1], s + key.c2);
            }
        }
        return end <= start ? "" : line.substring(start, end);
    }

    private static boolean isBlank(char c) {
        return c == ' ' || c == '\t';
    }

    private static int compareNumbers(String a, String b) {
        return number(a).compareTo(number(b));
    }

    private static BigDecimal number(String s) {
        Matcher m = NUMBER.matcher(s);
        if (!m.find()) return BigDecimal.ZERO;
        String v = m.group(1);
        if (v.endsWith(".")) v = v.substring(0, v.length() - 1);
        if (v.startsWith("-.")) v = "-0" + v.substring(1);
        else if (v.startsWith(".")) v = "0" + v;
        return new BigDecimal(v);
    }

    static int compareCodePoints(String a, String b) {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            int ca = a.codePointAt(i);
            int cb = b.codePointAt(j);
            if (ca != cb) return Integer.compare(ca, cb);
            i += Character.charCount(ca);
            j += Character.charCount(cb);
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    // ── uniq ────────────────────────────────────────────

    private static int uniq(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "cdui", "");
        if (o.operands().size() > 1) throw ShellError.usage("an output file operand is not supported here — use > FILE");
        String text = joinInputs(io, o.operands());
        List<String> lines = ShellText.lines(text).lines();
        int i = 0;
        while (i < lines.size()) {
            io.tick();
            int j = i + 1;
            while (j < lines.size() && (o.has('i') ? lines.get(j).equalsIgnoreCase(lines.get(i)) : lines.get(j).equals(lines.get(i)))) j++;
            int count = j - i;
            boolean print = (!o.has('d') || count > 1) && (!o.has('u') || count == 1);
            if (print) {
                io.stdout().println(o.has('c') ? String.format(Locale.ROOT, "%7d %s", count, lines.get(i)) : lines.get(i));
            }
            i = j;
        }
        return 0;
    }

    // ── cut ─────────────────────────────────────────────

    private static int cut(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "s", "dfc", "output-delimiter=");
        if (o.has('f') == o.has('c')) throw ShellError.usage("give exactly one of -f LIST or -c LIST");
        List<long[]> ranges = ranges(o.has('f') ? o.value('f') : o.value('c'));
        String delim = o.has('d') ? o.value('d') : "\t";
        if (delim.length() != 1) throw ShellError.usage("the delimiter must be a single character");
        String outDelim = o.has("output-delimiter") ? o.value("output-delimiter") : delim;
        return eachInput(io, o.operands(), (shown, text) -> {
            ShellText.Lines lines = ShellText.lines(text);
            StringBuilder out = new StringBuilder();
            for (String line : lines.lines()) {
                io.tick();
                if (o.has('c')) {
                    int pos = 1;
                    for (int i = 0; i < line.length(); pos++) {
                        int cp = line.codePointAt(i);
                        if (selected(ranges, pos)) out.appendCodePoint(cp);
                        i += Character.charCount(cp);
                    }
                    out.append('\n');
                    continue;
                }
                if (!line.contains(delim)) {
                    if (!o.has('s')) out.append(line).append('\n');
                    continue;
                }
                String[] fields = line.split(Pattern.quote(delim), -1);
                boolean firstField = true;
                for (int i = 0; i < fields.length; i++) {
                    if (!selected(ranges, i + 1)) continue;
                    if (!firstField) out.append(outDelim);
                    out.append(fields[i]);
                    firstField = false;
                }
                out.append('\n');
            }
            io.stdout().print(out.toString());
        });
    }

    private static List<long[]> ranges(String list) {
        List<long[]> ranges = new ArrayList<>();
        for (String part : list.split(",")) {
            Matcher m = Pattern.compile("(\\d*)(-?)(\\d*)").matcher(part.trim());
            if (part.isBlank() || !m.matches() || (m.group(1).isEmpty() && m.group(3).isEmpty())) {
                throw ShellError.usage("invalid list '" + list + "' — use N, N-M, N- or -M separated by commas");
            }
            long lo = m.group(1).isEmpty() ? 1 : Long.parseLong(m.group(1));
            long hi = m.group(2).isEmpty() ? lo : m.group(3).isEmpty() ? Long.MAX_VALUE : Long.parseLong(m.group(3));
            if (lo < 1) throw ShellError.usage("fields and characters are numbered from 1");
            if (hi < lo) throw ShellError.usage("invalid decreasing range in '" + list + "'");
            ranges.add(new long[] {lo, hi});
        }
        return ranges;
    }

    private static boolean selected(List<long[]> ranges, long pos) {
        for (long[] r : ranges) if (pos >= r[0] && pos <= r[1]) return true;
        return false;
    }

    // ── tr ──────────────────────────────────────────────

    private static int tr(ShellIo io) {
        ShellOpts o = ShellOpts.parse(io.args(), "dscC", "");
        List<String> ops = o.operands();
        boolean delete = o.has('d');
        boolean squeeze = o.has('s');
        boolean complement = o.has('c') || o.has('C');
        if (ops.isEmpty() || ops.size() > 2) throw ShellError.usage("give one or two sets, like tr a-z A-Z");
        if (!delete && !squeeze && ops.size() < 2) throw ShellError.usage("missing the second set");
        if (delete && !squeeze && ops.size() > 1) throw ShellError.usage("only one set with -d (two with -ds)");
        List<Integer> set1 = trSet(ops.get(0));
        List<Integer> set2 = ops.size() > 1 ? trSet(ops.get(1)) : List.of();
        String in = io.stdin();
        StringBuilder out = new StringBuilder();
        int lastOut = -1;
        for (int i = 0; i < in.length(); ) {
            int cp = in.codePointAt(i);
            i += Character.charCount(cp);
            boolean in1 = set1.contains(cp) != complement;
            int mapped = cp;
            if (delete) {
                if (in1) continue;
            } else if (ops.size() > 1 && in1) {
                if (set2.isEmpty()) throw ShellError.usage("the second set is empty");
                int idx = complement ? set2.size() - 1 : set1.indexOf(cp);
                mapped = set2.get(Math.min(idx, set2.size() - 1));
            }
            List<Integer> squeezeSet = delete || ops.size() > 1 ? set2 : set1;
            boolean squeezable = squeeze && (delete || ops.size() > 1 ? squeezeSet.contains(mapped)
                    : squeezeSet.contains(mapped) != complement);
            if (squeezable && mapped == lastOut) continue;
            out.appendCodePoint(mapped);
            lastOut = mapped;
        }
        io.stdout().print(out.toString());
        return 0;
    }

    private static List<Integer> trSet(String spec) {
        List<Integer> chars = new ArrayList<>();
        int i = 0;
        int n = spec.length();
        while (i < n) {
            if (spec.startsWith("[:", i)) {
                int close = spec.indexOf(":]", i + 2);
                if (close > 0) {
                    String name = spec.substring(i + 2, close);
                    String members = switch (name) {
                        case "upper" -> range('A', 'Z');
                        case "lower" -> range('a', 'z');
                        case "digit" -> range('0', '9');
                        case "alpha" -> range('A', 'Z') + range('a', 'z');
                        case "alnum" -> range('0', '9') + range('A', 'Z') + range('a', 'z');
                        case "space" -> " \t\n\r\f\u000b";
                        case "blank" -> " \t";
                        case "punct" -> "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~";
                        case "xdigit" -> range('0', '9') + range('A', 'F') + range('a', 'f');
                        case "cntrl" -> range('\u0000', '\u001f') + "\u007f";
                        default -> throw ShellError.usage("invalid character class [:" + name + ":]");
                    };
                    members.chars().forEach(chars::add);
                    i = close + 2;
                    continue;
                }
            }
            if (spec.startsWith("[=", i) || (spec.charAt(i) == '[' && spec.indexOf("*", i) > 0 && spec.indexOf(']', i) > spec.indexOf('*', i))) {
                throw ShellError.usage("[c*n] and [=c=] in tr sets are not supported here");
            }
            int[] c = trChar(spec, i);
            i = c[1];
            if (i + 1 < n && spec.charAt(i) == '-') {
                int[] hi = trChar(spec, i + 1);
                if (hi[0] < c[0]) throw ShellError.usage("range ends before it starts in '" + spec + "'");
                for (int x = c[0]; x <= hi[0]; x++) chars.add(x);
                i = hi[1];
            } else {
                chars.add(c[0]);
            }
        }
        return chars;
    }

    /** @return {코드 포인트, 다음 위치} */
    private static int[] trChar(String s, int i) {
        if (s.charAt(i) != '\\' || i + 1 >= s.length()) {
            int cp = s.codePointAt(i);
            return new int[] {cp, i + Character.charCount(cp)};
        }
        char d = s.charAt(i + 1);
        if (d >= '0' && d <= '7') {
            int end = i + 1;
            while (end < s.length() && end < i + 4 && s.charAt(end) >= '0' && s.charAt(end) <= '7') end++;
            return new int[] {Integer.parseInt(s.substring(i + 1, end), 8), end};
        }
        int c = switch (d) {
            case 'n' -> '\n';
            case 't' -> '\t';
            case 'r' -> '\r';
            case 'f' -> '\f';
            case 'v' -> 0x0b;
            case 'a' -> 0x07;
            case 'b' -> '\b';
            default -> d;
        };
        return new int[] {c, i + 2};
    }

    private static String range(char lo, char hi) {
        StringBuilder s = new StringBuilder();
        for (char c = lo; c <= hi; c++) s.append(c);
        return s.toString();
    }

    // ── echo · printf ───────────────────────────────────

    private static int echo(ShellIo io) {
        List<String> args = io.args();
        boolean newline = true;
        boolean escapes = false;
        int i = 0;
        while (i < args.size() && args.get(i).matches("-[neE]+")) {
            for (char c : args.get(i).substring(1).toCharArray()) {
                if (c == 'n') newline = false;
                if (c == 'e') escapes = true;
                if (c == 'E') escapes = false;
            }
            i++;
        }
        String text = String.join(" ", args.subList(i, args.size()));
        if (escapes) {
            StringBuilder out = new StringBuilder();
            if (escapes(text, out, true)) newline = false;
            text = out.toString();
        }
        io.stdout().print(newline ? text + "\n" : text);
        return 0;
    }

    /**
     * {@code \n \t \\ …} 를 푼다.
     *
     * @param echo echo -e 는 {@code \0NNN} 이 8진, printf 는 {@code \NNN}
     * @return {@code \c} 를 만나 출력을 멈춰야 하면 true
     */
    static boolean escapes(String s, StringBuilder out, boolean echo) {
        int n = s.length();
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= n) {
                out.append(c);
                continue;
            }
            char d = s.charAt(++i);
            switch (d) {
                case 'n' -> out.append('\n');
                case 't' -> out.append('\t');
                case 'r' -> out.append('\r');
                case 'a' -> out.append('\u0007');
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'v' -> out.append('\u000b');
                case 'e' -> out.append('\u001b');
                case '\\' -> out.append('\\');
                case '"' -> out.append(echo ? "\\\"" : "\"");
                case 'c' -> {
                    return true;
                }
                case 'x' -> {
                    int end = i + 1;
                    while (end < n && end < i + 3 && Character.digit(s.charAt(end), 16) >= 0) end++;
                    if (end == i + 1) {
                        out.append("\\x");
                    } else {
                        out.append((char) Integer.parseInt(s.substring(i + 1, end), 16));
                        i = end - 1;
                    }
                }
                default -> {
                    if (d >= '0' && d <= '7') {
                        int from = echo && d == '0' ? i + 1 : i;
                        if (echo && d != '0') {
                            out.append('\\').append(d);
                            continue;
                        }
                        int end = from;
                        while (end < n && end < from + 3 && s.charAt(end) >= '0' && s.charAt(end) <= '7') end++;
                        out.append(end == from ? '\0' : (char) Integer.parseInt(s.substring(from, end), 8));
                        i = end - 1;
                    } else {
                        out.append('\\').append(d);
                    }
                }
            }
        }
        return false;
    }

    private static final Pattern CONVERSION = Pattern.compile("%([-+ #0]*)(\\d+|\\*)?(?:\\.(\\d*|\\*))?([a-zA-Z%])");

    private static int printf(ShellIo io) {
        List<String> args = io.args();
        if (args.isEmpty()) throw ShellError.usage("missing format, like printf '%s\\n' text");
        String format = args.get(0);
        List<String> values = args.subList(1, args.size());
        int[] next = {0};
        int[] status = {0};
        StringBuilder out = new StringBuilder();
        do {
            int before = next[0];
            if (render(io, format, values, next, out, status)) break;
            if (next[0] == before) break;
            io.tick();
        } while (next[0] < values.size());
        io.stdout().print(out.toString());
        return status[0];
    }

    /** @return {@code \c} 로 멈췄으면 true */
    private static boolean render(ShellIo io, String format, List<String> values, int[] next, StringBuilder out,
                                  int[] status) {
        int i = 0;
        int n = format.length();
        while (i < n) {
            char c = format.charAt(i);
            if (c == '\\') {
                int end = i + 2;
                if (i + 1 < n && (format.charAt(i + 1) == 'x' || (format.charAt(i + 1) >= '0' && format.charAt(i + 1) <= '7'))) {
                    while (end < n && end < i + 4 && Character.digit(format.charAt(end), 16) >= 0) end++;
                }
                if (escapes(format.substring(i, Math.min(n, end)), out, false)) return true;
                i = Math.min(n, end);
                continue;
            }
            if (c != '%') {
                out.append(c);
                i++;
                continue;
            }
            Matcher m = CONVERSION.matcher(format);
            if (!m.find(i) || m.start() != i) throw ShellError.usage("invalid format at '" + format.substring(i) + "'");
            i = m.end();
            char conv = m.group(4).charAt(0);
            if (conv == '%') {
                out.append('%');
                continue;
            }
            if ("*".equals(m.group(2)) || "*".equals(m.group(3))) throw ShellError.usage("* widths are not supported here");
            String flags = m.group(1);
            String width = m.group(2) == null ? "" : m.group(2);
            String precision = m.group(3) == null ? "" : "." + (m.group(3).isEmpty() ? "0" : m.group(3));
            String arg = next[0] < values.size() ? values.get(next[0]++) : null;
            try {
                switch (conv) {
                    case 's' -> out.append(String.format(Locale.ROOT, "%" + keep(flags, "-") + width + precision + "s",
                            arg == null ? "" : arg));
                    case 'b' -> {
                        StringBuilder b = new StringBuilder();
                        boolean stop = escapes(arg == null ? "" : arg, b, true);
                        out.append(String.format(Locale.ROOT, "%" + keep(flags, "-") + width + "s", b));
                        if (stop) return true;
                    }
                    case 'c' -> out.append(String.format(Locale.ROOT, "%" + keep(flags, "-") + width + "s",
                            arg == null || arg.isEmpty() ? "" : new String(Character.toChars(arg.codePointAt(0)))));
                    case 'd', 'i', 'u' -> out.append(String.format(Locale.ROOT, "%" + keep(flags, "-+ 0") + width + "d",
                            integer(io, arg, status)));
                    case 'x', 'X', 'o' -> out.append(String.format(Locale.ROOT, "%" + keep(flags, "-#0") + width + conv,
                            integer(io, arg, status)));
                    case 'f', 'F', 'e', 'E', 'g', 'G' -> out.append(String.format(Locale.ROOT,
                            "%" + keep(flags, "-+ 0#") + width + precision + Character.toLowerCase(conv) ,
                            decimal(io, arg, status)));
                    default -> throw ShellError.usage("%" + conv + " is not supported here — supported: %s %d %i %f %e %g %x %o %c %b %%");
                }
            } catch (IllegalFormatException e) {
                throw ShellError.usage("invalid format '" + m.group() + "'");
            }
        }
        return false;
    }

    private static String keep(String flags, String allowed) {
        StringBuilder s = new StringBuilder();
        for (char c : flags.toCharArray()) if (allowed.indexOf(c) >= 0 && s.indexOf(String.valueOf(c)) < 0) s.append(c);
        // Java 는 - 와 0 을 함께 받지 않는다 — 왼쪽 맞춤이면 0 채움은 뜻이 없다.
        if (s.indexOf("-") >= 0) {
            int zero = s.indexOf("0");
            if (zero >= 0) s.deleteCharAt(zero);
        }
        return s.toString();
    }

    private static long integer(ShellIo io, String arg, int[] status) {
        if (arg == null || arg.isBlank()) return 0;
        String s = arg.trim();
        if ((s.startsWith("'") || s.startsWith("\"")) && s.length() > 1) return s.codePointAt(1);
        try {
            if (s.startsWith("0x") || s.startsWith("0X")) return Long.parseLong(s.substring(2), 16);
            return Long.parseLong(s.startsWith("+") ? s.substring(1) : s);
        } catch (NumberFormatException e) {
            io.error("'" + arg + "': invalid number");
            status[0] = 1;
            return 0;
        }
    }

    private static double decimal(ShellIo io, String arg, int[] status) {
        if (arg == null || arg.isBlank()) return 0;
        try {
            return Double.parseDouble(arg.trim());
        } catch (NumberFormatException e) {
            io.error("'" + arg + "': invalid number");
            status[0] = 1;
            return 0;
        }
    }

    // ── nl · rev · seq ──────────────────────────────────

    private static int nl(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "", "bws");
        String mode = o.has('b') ? o.value('b') : "t";
        if (!mode.equals("a") && !mode.equals("t") && !mode.equals("n")) {
            throw ShellError.usage("-b " + mode + " is not supported here — use a, t or n");
        }
        int width = o.has('w') ? (int) ShellOpts.number("-w", o.value('w')) : 6;
        String sep = o.has('s') ? o.value('s') : "\t";
        long[] no = {0};
        return eachInput(io, o.operands(), (shown, text) -> {
            for (String line : ShellText.lines(text).lines()) {
                io.tick();
                boolean number = mode.equals("a") || (mode.equals("t") && !line.isEmpty());
                if (number) {
                    String v = String.valueOf(++no[0]);
                    io.stdout().println(" ".repeat(Math.max(0, width - v.length())) + v + sep + line);
                } else {
                    io.stdout().println(" ".repeat(width + sep.length()) + line);
                }
            }
        });
    }

    private static int rev(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "", "");
        return eachInput(io, o.operands(), (shown, text) -> {
            ShellText.Lines lines = ShellText.lines(text);
            for (int i = 0; i < lines.lines().size(); i++) {
                io.tick();
                boolean last = i == lines.lines().size() - 1 && !lines.newlineAtEnd();
                String r = new StringBuilder(lines.lines().get(i)).reverse().toString();
                io.stdout().print(last ? r : r + "\n");
            }
        });
    }

    private static int seq(ShellIo io) {
        String sep = "\n";
        boolean equalWidth = false;
        List<String> nums = new ArrayList<>();
        List<String> args = io.args();
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            if (a.equals("-s")) {
                if (i + 1 >= args.size()) throw ShellError.usage("option -s needs a value");
                sep = args.get(++i);
            } else if (a.startsWith("-s")) {
                sep = a.substring(2);
            } else if (a.equals("-w")) {
                equalWidth = true;
            } else if (a.startsWith("-") && !a.matches("-[\\d.]+")) {
                throw ShellError.usage("option " + a + " is not supported here — supported: -s -w");
            } else {
                nums.add(a);
            }
        }
        if (nums.isEmpty() || nums.size() > 3) throw ShellError.usage("give LAST, FIRST LAST or FIRST INCREMENT LAST");
        BigDecimal first = nums.size() > 1 ? decimalArg(nums.get(0)) : BigDecimal.ONE;
        BigDecimal step = nums.size() == 3 ? decimalArg(nums.get(1)) : BigDecimal.ONE;
        BigDecimal last = decimalArg(nums.get(nums.size() - 1));
        if (step.signum() == 0) throw ShellError.usage("the increment cannot be zero");
        int scale = Math.max(Math.max(first.scale(), step.scale()), 0);
        int width = 0;
        if (equalWidth) {
            width = Math.max(first.setScale(scale).toPlainString().length(), last.setScale(scale, RoundingMode.DOWN).toPlainString().length());
        }
        StringBuilder out = new StringBuilder();
        boolean any = false;
        for (BigDecimal v = first; step.signum() > 0 ? v.compareTo(last) <= 0 : v.compareTo(last) >= 0; v = v.add(step)) {
            io.tick();
            String s = v.setScale(scale).toPlainString();
            if (equalWidth && s.length() < width) {
                boolean neg = s.startsWith("-");
                s = (neg ? "-" : "") + "0".repeat(width - s.length()) + (neg ? s.substring(1) : s);
            }
            if (any) out.append(sep);
            out.append(s);
            any = true;
            if (out.length() > 8192) {
                io.stdout().print(out.toString());
                out.setLength(0);
            }
        }
        if (any) out.append('\n');
        io.stdout().print(out.toString());
        return 0;
    }

    private static BigDecimal decimalArg(String s) {
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            throw ShellError.usage("invalid number '" + s + "'");
        }
    }
}
