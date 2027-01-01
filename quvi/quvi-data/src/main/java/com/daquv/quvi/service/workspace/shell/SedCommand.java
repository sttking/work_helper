package com.daquv.quvi.service.workspace.shell;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * sed — 한 줄씩 pattern space 에 싣고 명령을 돈다. 지원: s y p d q Q a i c = n {…}, 주소 N $ /re/ \%re% first~step,
 * 범위 N,M /a/,/b/ N,+K 0,/re/, {@code !}. hold space·분기 명령은 이름을 적어 거절한다.
 *
 * <p>GNU 처럼 마지막 줄에 줄바꿈이 없으면 그 줄을 찍을 때도 붙이지 않는다 — {@code sed -i} 가 파일 끝을 바꾸지 않게.
 */
final class SedCommand implements ShellCommand {

    private enum Flow { NEXT, DELETE, QUIT, QUIT_SILENT }

    private static final class Addr {
        char type;
        long n;
        long step;
        Pattern re;
    }

    private static final class Cmd {
        Addr a1;
        Addr a2;
        boolean negate;
        char name;
        List<Cmd> block;
        Pattern re;
        boolean reEmpty;
        List<Object> repl;
        boolean global;
        long occurrence = 1;
        boolean print;
        String text;
        int exitCode;
        int[] yFrom;
        int[] yTo;
        boolean active;
        long end;
    }

    @Override
    public int run(ShellIo io) throws IOException {
        List<String> args = new ArrayList<>();
        boolean inPlace = false;
        String suffix = "";
        boolean dashes = false;
        for (String a : io.args()) {
            if (dashes || !a.startsWith("-") || a.length() < 2) {
                if (a.equals("--")) dashes = true;
                args.add(a);
                continue;
            }
            if (a.startsWith("--in-place")) {
                inPlace = true;
                int eq = a.indexOf('=');
                if (eq > 0) suffix = a.substring(eq + 1);
                continue;
            }
            if (!a.startsWith("--")) {
                // -i 뒤에 붙은 글자는 백업 접미사다(GNU) — -ie 는 "e" 접미사, -e 옵션이 아니다.
                int i = 1;
                while (i < a.length() && "ef".indexOf(a.charAt(i)) < 0 && a.charAt(i) != 'i') i++;
                if (i < a.length() && a.charAt(i) == 'i') {
                    inPlace = true;
                    suffix = a.substring(i + 1);
                    a = a.substring(0, i);
                    if (a.equals("-")) continue;
                }
            }
            args.add(a);
        }
        if (suffix.contains("*") || suffix.contains("/")) throw ShellError.usage("-i suffix '" + suffix + "' is not supported here");
        ShellOpts o = ShellOpts.parse(args, "nErs", "ef", "quiet>n", "silent>n", "regexp-extended>E", "expression>e",
                "file>f", "separate>s");
        List<String> operands = new ArrayList<>(o.operands());
        StringBuilder script = new StringBuilder();
        for (String e : o.values("e")) script.append(script.length() > 0 ? "\n" : "").append(e);
        for (String f : o.values("f")) script.append(script.length() > 0 ? "\n" : "").append(io.readText(f));
        if (!o.has('e') && !o.has('f')) {
            if (operands.isEmpty()) throw ShellError.usage("no script given — sed SCRIPT [FILE...]");
            script.append(operands.remove(0));
        }
        boolean ere = o.has('E') || o.has('r');
        List<Cmd> cmds = new Parser(script.toString(), ere).parse();
        Run run = new Run(io, cmds, o.has('n'));
        int status = 0;
        if (inPlace) {
            if (operands.isEmpty()) throw ShellError.usage("no input files for -i");
            for (String f : operands) {
                String path;
                String text;
                byte[] original;
                try {
                    path = io.resolve(f);
                    original = io.readBytes(f, path);
                    if (ShellText.binary(original)) throw new ShellError(f + ": binary file — not edited");
                    text = io.decode(original);
                } catch (ShellError e) {
                    io.error("can't read " + e.getMessage());
                    status = 2;
                    continue;
                }
                ShellSink.Buffer buffer = new ShellSink.Buffer(io.budget());
                run.out = new ShellWriter(buffer);
                ShellText.Lines lines = ShellText.lines(text);
                run.process(lines.lines(), !lines.newlineAtEnd());
                if (!suffix.isEmpty()) io.fs().write(path + suffix, original);
                io.write(path, buffer.text());
                if (run.quit) break;
            }
            return run.quit ? run.exitCode : status;
        }
        run.out = io.stdout();
        List<String> ops = operands.isEmpty() ? List.of("-") : operands;
        List<String> all = new ArrayList<>();
        boolean lastNoNewline = false;
        for (String f : ops) {
            String text;
            try {
                text = io.readText(f);
            } catch (ShellError e) {
                io.error("can't read " + e.getMessage());
                status = 2;
                continue;
            }
            ShellText.Lines lines = ShellText.lines(text);
            if (o.has('s')) {
                run.process(lines.lines(), !lines.newlineAtEnd());
                if (run.quit) break;
            } else {
                all.addAll(lines.lines());
                if (!lines.lines().isEmpty()) lastNoNewline = !lines.newlineAtEnd();
            }
        }
        if (!o.has('s')) run.process(all, lastNoNewline);
        return run.quit ? run.exitCode : status;
    }

    // ── 실행 ─────────────────────────────────────────────

    private static final class Run {
        final ShellIo io;
        final List<Cmd> cmds;
        final boolean quiet;
        ShellWriter out;
        List<String> lines;
        boolean lastNoNewline;
        int idx;
        long lineNo;
        String ps;
        final List<String> appendQueue = new ArrayList<>();
        boolean missingNewline;
        boolean quit;
        int exitCode;
        Pattern lastRe;

        Run(ShellIo io, List<Cmd> cmds, boolean quiet) {
            this.io = io;
            this.cmds = cmds;
            this.quiet = quiet;
        }

        void process(List<String> input, boolean noNewlineAtEnd) {
            lines = input;
            lastNoNewline = noNewlineAtEnd;
            lineNo = 0;
            missingNewline = false;
            reset(cmds);
            for (idx = 0; idx < lines.size() && !quit; idx++) {
                io.tick();
                lineNo++;
                ps = lines.get(idx);
                appendQueue.clear();
                Flow f = exec(cmds);
                if (f != Flow.DELETE && f != Flow.QUIT_SILENT && !quiet) emit(ps, lastLineWithoutNewline());
                flushAppends();
                if (f == Flow.QUIT || f == Flow.QUIT_SILENT) quit = true;
            }
        }

        private void reset(List<Cmd> list) {
            for (Cmd c : list) {
                c.active = false;
                if (c.block != null) reset(c.block);
            }
        }

        private boolean isLast() {
            return idx == lines.size() - 1;
        }

        private boolean lastLineWithoutNewline() {
            return isLast() && lastNoNewline;
        }

        private void flushAppends() {
            for (String a : appendQueue) emit(a, false);
            appendQueue.clear();
        }

        void emit(String text, boolean noNewline) {
            if (missingNewline) {
                out.print("\n");
                missingNewline = false;
            }
            out.print(text);
            if (noNewline) {
                missingNewline = true;
            } else {
                out.print("\n");
            }
        }

        private Flow exec(List<Cmd> list) {
            for (Cmd c : list) {
                if (!selected(c)) continue;
                switch (c.name) {
                    case '{' -> {
                        Flow f = exec(c.block);
                        if (f != Flow.NEXT) return f;
                    }
                    case 's' -> substitute(c);
                    case 'y' -> transliterate(c);
                    case 'p' -> emit(ps, lastLineWithoutNewline());
                    case 'd' -> {
                        return Flow.DELETE;
                    }
                    case '=' -> emit(String.valueOf(lineNo), false);
                    case 'q' -> {
                        exitCode = c.exitCode;
                        return Flow.QUIT;
                    }
                    case 'Q' -> {
                        exitCode = c.exitCode;
                        return Flow.QUIT_SILENT;
                    }
                    case 'a' -> appendQueue.add(c.text);
                    case 'i' -> emit(c.text, false);
                    case 'c' -> {
                        if (c.a2 == null || c.negate || !c.active) emit(c.text, false);
                        return Flow.DELETE;
                    }
                    case 'n' -> {
                        if (idx + 1 >= lines.size()) return Flow.QUIT;
                        if (!quiet) emit(ps, false);
                        flushAppends();
                        io.tick();
                        idx++;
                        lineNo++;
                        ps = lines.get(idx);
                    }
                    default -> throw new IllegalStateException("unparsed sed command " + c.name);
                }
            }
            return Flow.NEXT;
        }

        private boolean selected(Cmd c) {
            boolean r;
            if (c.a1 == null) {
                r = true;
            } else if (c.a2 == null) {
                r = match(c.a1);
            } else {
                r = range(c);
            }
            return r != c.negate;
        }

        private boolean range(Cmd c) {
            if (!c.active) {
                if (c.a1.type == '0') {
                    if (lineNo != 1) return false;
                    c.active = true;
                    if (match(c.a2)) c.active = false;
                    return true;
                }
                if (!match(c.a1)) return false;
                c.active = true;
                switch (c.a2.type) {
                    case 'L' -> {
                        if (c.a2.n <= lineNo) c.active = false;
                    }
                    case '+' -> {
                        c.end = lineNo + c.a2.n;
                        if (c.a2.n == 0) c.active = false;
                    }
                    case '$' -> {
                        if (isLast()) c.active = false;
                    }
                    default -> {
                    }
                }
                return true;
            }
            switch (c.a2.type) {
                case 'L' -> {
                    if (lineNo >= c.a2.n) c.active = false;
                }
                case '+' -> {
                    if (lineNo >= c.end) c.active = false;
                }
                case '$' -> {
                    if (isLast()) c.active = false;
                }
                default -> {
                    if (match(c.a2)) c.active = false;
                }
            }
            return true;
        }

        private boolean match(Addr a) {
            return switch (a.type) {
                case 'L' -> lineNo == a.n;
                case '$' -> isLast();
                case '~' -> a.step <= 0 ? lineNo == a.n : lineNo >= a.n && (lineNo - a.n) % a.step == 0;
                case 'R' -> regex(a.re).matcher(io.budget().guard(ps)).find();
                default -> false;
            };
        }

        private Pattern regex(Pattern p) {
            if (p == null) {
                if (lastRe == null) throw new ShellError("no previous regular expression");
                return lastRe;
            }
            lastRe = p;
            return p;
        }

        private void substitute(Cmd c) {
            Pattern re = regex(c.re);
            Matcher m = re.matcher(io.budget().guard(ps));
            StringBuilder sb = new StringBuilder();
            int last = 0;
            long count = 0;
            int prevEnd = -1;
            boolean did = false;
            while (m.find()) {
                // GNU 처럼 바로 앞 매치에 붙은 빈 매치는 세지 않는다 — s/a*/x/g 가 baaac 를 xbxcx 로.
                if (m.start() == m.end() && m.start() == prevEnd) continue;
                prevEnd = m.end();
                count++;
                if (count < c.occurrence) continue;
                sb.append(ps, last, m.start());
                replacement(sb, m, c.repl);
                last = m.end();
                did = true;
                if (!c.global) break;
            }
            if (!did) return;
            sb.append(ps, last, ps.length());
            io.budget().checkStream(sb.length());
            ps = sb.toString();
            if (c.print) emit(ps, lastLineWithoutNewline());
        }

        private static void replacement(StringBuilder sb, Matcher m, List<Object> tokens) {
            char mode = 0;
            char once = 0;
            for (Object t : tokens) {
                if (t instanceof Character op) {
                    if (op == 'U' || op == 'L') mode = op;
                    if (op == 'E') {
                        mode = 0;
                        once = 0;
                    }
                    if (op == 'u' || op == 'l') once = op;
                    continue;
                }
                String piece;
                if (t instanceof Integer g) {
                    piece = m.group(g) == null ? "" : m.group(g);
                } else {
                    piece = (String) t;
                }
                if (mode == 'U') piece = piece.toUpperCase(Locale.ROOT);
                if (mode == 'L') piece = piece.toLowerCase(Locale.ROOT);
                if (once != 0 && !piece.isEmpty()) {
                    int cp = piece.codePointAt(0);
                    int to = once == 'u' ? Character.toUpperCase(cp) : Character.toLowerCase(cp);
                    piece = new String(Character.toChars(to)) + piece.substring(Character.charCount(cp));
                    once = 0;
                }
                sb.append(piece);
            }
        }

        private void transliterate(Cmd c) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < ps.length(); ) {
                int cp = ps.codePointAt(i);
                i += Character.charCount(cp);
                int mapped = cp;
                for (int k = 0; k < c.yFrom.length; k++) {
                    if (c.yFrom[k] == cp) {
                        mapped = c.yTo[k];
                        break;
                    }
                }
                sb.appendCodePoint(mapped);
            }
            ps = sb.toString();
        }
    }

    // ── 스크립트 해석 ─────────────────────────────────────

    private static final class Parser {
        private final String s;
        private final int n;
        private final boolean ere;
        private int p;

        Parser(String s, boolean ere) {
            this.s = s;
            this.n = s.length();
            this.ere = ere;
        }

        List<Cmd> parse() {
            return block(false);
        }

        private ShellError error(String message) {
            return ShellError.usage(message + " (at char " + Math.min(p + 1, n) + " of the script)");
        }

        private void spaces() {
            while (p < n && (s.charAt(p) == ' ' || s.charAt(p) == '\t')) p++;
        }

        private List<Cmd> block(boolean inBrace) {
            List<Cmd> cmds = new ArrayList<>();
            while (true) {
                while (p < n && (Character.isWhitespace(s.charAt(p)) || s.charAt(p) == ';')) p++;
                if (p >= n) {
                    if (inBrace) throw error("unmatched {");
                    return cmds;
                }
                char c = s.charAt(p);
                if (c == '}') {
                    if (!inBrace) throw error("unexpected }");
                    p++;
                    return cmds;
                }
                if (c == '#') {
                    while (p < n && s.charAt(p) != '\n') p++;
                    continue;
                }
                Cmd cmd = new Cmd();
                cmd.a1 = address(false);
                if (cmd.a1 != null) {
                    spaces();
                    if (p < n && s.charAt(p) == ',') {
                        p++;
                        spaces();
                        cmd.a2 = address(true);
                        if (cmd.a2 == null) throw error("unexpected ,");
                    }
                }
                if (cmd.a1 != null && cmd.a1.type == '0' && (cmd.a2 == null || cmd.a2.type != 'R')) {
                    throw error("invalid usage of line address 0");
                }
                spaces();
                if (p < n && s.charAt(p) == '!') {
                    cmd.negate = true;
                    p++;
                    spaces();
                }
                if (p >= n) throw error("missing command");
                cmd.name = s.charAt(p++);
                switch (cmd.name) {
                    case '{' -> {
                        cmd.block = block(true);
                        cmds.add(cmd);
                        continue;
                    }
                    case 'a', 'i', 'c' -> {
                        cmd.text = text();
                        cmds.add(cmd);
                        continue;
                    }
                    case 's' -> substitution(cmd);
                    case 'y' -> transliteration(cmd);
                    case 'p', 'd', '=', 'n' -> {
                    }
                    case 'q', 'Q' -> {
                        spaces();
                        int start = p;
                        while (p < n && Character.isDigit(s.charAt(p))) p++;
                        if (p > start) cmd.exitCode = Integer.parseInt(s.substring(start, Math.min(p, start + 3))) & 0xFF;
                    }
                    case ':', 'b', 't', 'T' -> throw error("branches and labels (: b t T) are not supported here");
                    case 'N', 'D', 'P', 'h', 'H', 'g', 'G', 'x' -> throw error(
                            "the hold space and multi-line commands (N D P h H g G x) are not supported here");
                    case 'l', 'w', 'W', 'r', 'R', 'e', 'F', 'z', 'v' -> throw error("the " + cmd.name + " command is not supported here");
                    default -> throw error("unknown command: '" + cmd.name + "'");
                }
                spaces();
                if (p < n) {
                    char e = s.charAt(p);
                    if (e == ';' || e == '\n') {
                        p++;
                    } else if (e != '}' && e != '#') {
                        throw error("extra characters after command");
                    }
                }
                cmds.add(cmd);
            }
        }

        private Addr address(boolean second) {
            if (p >= n) return null;
            char c = s.charAt(p);
            Addr a = new Addr();
            if (Character.isDigit(c)) {
                a.n = number();
                a.type = a.n == 0 && !second ? '0' : 'L';
                if (p < n && s.charAt(p) == '~') {
                    if (second) throw error("addr,~N is not supported here");
                    p++;
                    a.step = number();
                    a.type = '~';
                }
                return a;
            }
            if (c == '$') {
                p++;
                a.type = '$';
                return a;
            }
            if (second && c == '+') {
                p++;
                a.n = number();
                a.type = '+';
                return a;
            }
            if (c == '/' || c == '\\') {
                if (c == '\\') p++;
                if (p >= n) throw error("unterminated address regex");
                char delim = s.charAt(p++);
                String re = until(delim, true, "unterminated address regex");
                boolean ignoreCase = false;
                while (p < n && (s.charAt(p) == 'I' || s.charAt(p) == 'M')) {
                    if (s.charAt(p) == 'M') throw error("the M regex flag is not supported here");
                    ignoreCase = true;
                    p++;
                }
                a.type = 'R';
                a.re = re.isEmpty() ? null : ShellRegex.compile(ShellRegex.translate(re, ere), ignoreCase);
                return a;
            }
            return null;
        }

        private long number() {
            int start = p;
            while (p < n && Character.isDigit(s.charAt(p))) p++;
            if (p == start) throw error("expected a number");
            try {
                return Long.parseLong(s.substring(start, p));
            } catch (NumberFormatException e) {
                throw error("number too large");
            }
        }

        /** 구분자까지 읽는다. 정규식이면 {@code \구분자} 를 그 글자로, 아니면 역슬래시를 남긴 채 돌려준다. */
        private String until(char delim, boolean regex, String unterminated) {
            StringBuilder out = new StringBuilder();
            while (true) {
                if (p >= n) throw error(unterminated);
                char c = s.charAt(p);
                if (c == delim) {
                    p++;
                    return out.toString();
                }
                if (c == '\n' && regex) throw error(unterminated);
                if (c == '\\' && p + 1 < n) {
                    char d = s.charAt(p + 1);
                    p += 2;
                    if (d == delim) {
                        out.append(regex ? literalDelimiter(d) : String.valueOf(d));
                    } else if (d == '\n') {
                        out.append(regex ? "\\n" : "\n");
                    } else {
                        out.append('\\').append(d);
                    }
                    continue;
                }
                out.append(c);
                p++;
            }
        }

        // 이스케이프한 구분자는 글자 그대로여야 한다 — 그 글자가 정규식에서 특수하면 특수성을 지운 꼴로.
        private String literalDelimiter(char d) {
            if ("(){}|+?".indexOf(d) >= 0) return ere ? "\\" + d : String.valueOf(d);
            if (".*[]^$".indexOf(d) >= 0) return "\\" + d;
            return String.valueOf(d);
        }

        private void substitution(Cmd cmd) {
            if (p >= n || s.charAt(p) == '\n' || s.charAt(p) == '\\') throw error("unterminated `s' command");
            char delim = s.charAt(p++);
            String re = until(delim, true, "unterminated `s' command");
            String repl = until(delim, false, "unterminated `s' command");
            boolean ignoreCase = false;
            while (p < n) {
                char f = s.charAt(p);
                if (f == 'g') {
                    cmd.global = true;
                } else if (f == 'p') {
                    cmd.print = true;
                } else if (f == 'i' || f == 'I') {
                    ignoreCase = true;
                } else if (Character.isDigit(f)) {
                    cmd.occurrence = number();
                    if (cmd.occurrence == 0) throw error("number option to `s' command may not be zero");
                    continue;
                } else if (f == 'w' || f == 'e' || f == 'm' || f == 'M') {
                    throw error("the s///" + f + " flag is not supported here");
                } else {
                    break;
                }
                p++;
            }
            cmd.reEmpty = re.isEmpty();
            cmd.re = re.isEmpty() ? null : ShellRegex.compile(ShellRegex.translate(re, ere), ignoreCase);
            cmd.repl = replacementTokens(repl);
            int groups = cmd.re == null ? 9 : cmd.re.matcher("").groupCount();
            for (Object t : cmd.repl) {
                if (t instanceof Integer g && g > groups) throw error("invalid reference \\" + g + " on `s' command's RHS");
            }
        }

        private List<Object> replacementTokens(String repl) {
            List<Object> tokens = new ArrayList<>();
            StringBuilder lit = new StringBuilder();
            for (int i = 0; i < repl.length(); i++) {
                char c = repl.charAt(i);
                Object special = null;
                if (c == '&') {
                    special = 0;
                } else if (c == '\\' && i + 1 < repl.length()) {
                    char d = repl.charAt(++i);
                    if (Character.isDigit(d)) {
                        special = d - '0';
                    } else if ("ULEul".indexOf(d) >= 0) {
                        special = d;
                    } else {
                        lit.append(switch (d) {
                            case 'n' -> '\n';
                            case 't' -> '\t';
                            case 'r' -> '\r';
                            default -> d;
                        });
                    }
                } else {
                    lit.append(c);
                }
                if (special != null) {
                    if (lit.length() > 0) tokens.add(lit.toString());
                    lit.setLength(0);
                    tokens.add(special);
                }
            }
            if (lit.length() > 0) tokens.add(lit.toString());
            return tokens;
        }

        private void transliteration(Cmd cmd) {
            if (p >= n) throw error("unterminated `y' command");
            char delim = s.charAt(p++);
            int[] from = unescape(until(delim, false, "unterminated `y' command"));
            int[] to = unescape(until(delim, false, "unterminated `y' command"));
            if (from.length != to.length) throw error("strings for `y' command are different lengths");
            cmd.yFrom = from;
            cmd.yTo = to;
        }

        private static int[] unescape(String text) {
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '\\' && i + 1 < text.length()) {
                    char d = text.charAt(++i);
                    out.append(d == 'n' ? '\n' : d == 't' ? '\t' : d);
                } else {
                    out.append(c);
                }
            }
            return out.toString().codePoints().toArray();
        }

        /** a·i·c 의 글 — 한 줄 꼴({@code a text})과 고전 꼴({@code a\} 다음 줄), 줄 끝 {@code \} 로 잇기. */
        private String text() {
            spaces();
            if (p < n && s.charAt(p) == '\\') {
                p++;
                if (p < n && s.charAt(p) == '\n') p++;
                spaces();
            }
            StringBuilder out = new StringBuilder();
            while (p < n) {
                char c = s.charAt(p);
                if (c == '\\' && p + 1 < n) {
                    out.append(s.charAt(p + 1));
                    p += 2;
                    continue;
                }
                if (c == '\n') {
                    p++;
                    break;
                }
                out.append(c);
                p++;
            }
            return out.toString();
        }
    }
}
