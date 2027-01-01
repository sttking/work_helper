package com.daquv.quvi.service.workspace.shell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * grep — GNU 의 출력 꼴(파일 이름·줄 번호 접두, {@code --} 로 가른 문맥, 바이너리 파일 한 줄)을 따른다. 패턴은 모두
 * {@link ShellBudget#guard} 를 지난 글에 맞춰 역추적 폭주가 run 예산에서 끊긴다.
 */
final class GrepCommand implements ShellCommand {

    private static final String FLAGS = "nclLoivwxFEGrRhHsq";
    private static final String VALUED = "eABCmf";

    private ShellIo io;
    private ShellOpts o;
    private List<Pattern> patterns;
    private boolean withName;
    private boolean printedGroup;
    private boolean found;
    private boolean error;

    @Override
    public int run(ShellIo shellIo) throws IOException {
        GrepCommand g = new GrepCommand();
        g.io = shellIo;
        return g.grep();
    }

    private int grep() throws IOException {
        try {
            o = ShellOpts.parse(io.args(), FLAGS, VALUED, "include=", "exclude=", "exclude-dir=", "color?", "colour?",
                    "ignore-case>i", "line-number>n", "count>c", "files-with-matches>l", "files-without-match>L",
                    "only-matching>o", "invert-match>v", "word-regexp>w", "line-regexp>x", "fixed-strings>F",
                    "extended-regexp>E", "recursive>r", "no-filename>h", "with-filename>H", "quiet>q", "silent>q",
                    "max-count>m", "context>C", "after-context>A", "before-context>B", "regexp>e");
        } catch (ShellError e) {
            if (e.getMessage().startsWith("option -P ")) {
                throw ShellError.usage("-P (Perl regex) is not supported here — use -E; \\d \\w \\s \\b work in it");
            }
            throw e;
        }
        List<String> operands = new ArrayList<>(o.operands());
        List<String> sources = new ArrayList<>(o.values("e"));
        for (String f : o.values("f")) sources.addAll(ShellText.lines(io.readText(f)).lines());
        if (!o.has('e') && !o.has('f')) {
            if (operands.isEmpty()) throw ShellError.usage("no pattern given — grep PATTERN [FILE...]");
            sources.add(operands.remove(0));
        }
        patterns = compile(sources);
        boolean recursive = o.has('r') || o.has('R');
        boolean implicit = operands.isEmpty();
        if (implicit) operands.add(recursive ? "." : "-");
        boolean anyDirWalk = false;
        List<String[]> files = new ArrayList<>();
        for (String op : operands) {
            if (op.equals("-")) {
                files.add(new String[] {"-", null});
                continue;
            }
            String path;
            try {
                path = io.resolve(op);
            } catch (ShellError e) {
                fail(e.getMessage());
                continue;
            }
            boolean dir = path.isEmpty() || io.fs().isDirectory(path);
            if (!dir) {
                if (!io.fs().exists(path)) {
                    fail(op + ": No such file or directory");
                } else if (included(ShellPaths.baseName(path))) {
                    files.add(new String[] {op, path});
                }
                continue;
            }
            if (!recursive) {
                fail(op + ": Is a directory");
                continue;
            }
            anyDirWalk = true;
            walk(implicit ? "" : op, path, files);
        }
        withName = o.has('H') || (!o.has('h') && (operands.size() > 1 || anyDirWalk));
        for (String[] f : files) {
            if (search(f[0], f[1]) && o.has('q')) return 0;
        }
        if (error && !(o.has('q') && found)) return 2;
        return found ? 0 : 1;
    }

    private void fail(String message) {
        if (!o.has('s')) io.error(message);
        error = true;
    }

    private boolean included(String name) {
        for (String g : o.values("exclude")) if (ShellGlob.matches(g, name, io.budget())) return false;
        List<String> include = o.values("include");
        if (include.isEmpty()) return true;
        for (String g : include) if (ShellGlob.matches(g, name, io.budget())) return true;
        return false;
    }

    private void walk(String shown, String path, List<String[]> files) throws IOException {
        for (String child : io.fs().children(path)) {
            io.tick();
            String p = ShellPaths.join(path, child);
            String s = ShellPaths.joinDisplay(shown, child);
            if (io.fs().isDirectory(p)) {
                boolean excluded = false;
                for (String g : o.values("exclude-dir")) excluded |= ShellGlob.matches(g, child, io.budget());
                if (!excluded) walk(s, p, files);
            } else if (included(child)) {
                files.add(new String[] {s, p});
            }
        }
    }

    private List<Pattern> compile(List<String> sources) {
        List<Pattern> out = new ArrayList<>();
        boolean ere = o.has('E');
        for (String source : sources) {
            for (String one : source.split("\n", -1)) {
                String re = o.has('F') ? Pattern.quote(one) : ShellRegex.translate(one, ere);
                if (o.has('x')) {
                    re = "^(?:" + re + ")$";
                } else if (o.has('w')) {
                    re = "(?<![\\w])(?:" + re + ")(?![\\w])";
                }
                out.add(ShellRegex.compile(re, o.has('i')));
            }
        }
        return out;
    }

    /** @return 이 파일에서 고른 줄이 있었는지 */
    private boolean search(String shown, String path) throws IOException {
        String name = shown.equals("-") ? ShellIo.STDIN_NAME : shown;
        String text;
        boolean binary = false;
        if (path == null) {
            text = io.stdin();
        } else {
            byte[] bytes;
            try {
                bytes = io.readBytes(shown, path);
            } catch (ShellError e) {
                fail(e.getMessage());
                return false;
            }
            binary = ShellText.binary(bytes);
            text = binary ? new String(bytes, StandardCharsets.ISO_8859_1) : io.decode(bytes);
        }
        boolean quietLines = o.has('q') || o.has('l') || o.has('L') || o.has('c') || binary;
        long max = o.has('m') ? ShellOpts.number("-m", o.value('m')) : Long.MAX_VALUE;
        int after = context('A');
        int before = context('B');
        boolean invert = o.has('v');
        List<String> lines = ShellText.lines(text).lines();
        long count = 0;
        int lastPrinted = -1;
        int pendingAfter = 0;
        for (int i = 0; i < lines.size(); i++) {
            io.tick();
            if (count >= max && pendingAfter == 0) break;
            String line = lines.get(i);
            boolean selected = count < max && matches(line) != invert;
            if (selected) {
                count++;
                if (quietLines) {
                    if (o.has('q') || o.has('l') || o.has('L') || binary) break;
                    continue;
                }
                int from = Math.max(lastPrinted + 1, i - before);
                separator(lastPrinted, from, after + before > 0);
                for (int k = from; k < i; k++) emit(name, k, lines.get(k), '-');
                if (o.has('o')) {
                    if (!invert) emitMatches(name, i, line);
                } else {
                    emit(name, i, line, ':');
                }
                lastPrinted = i;
                pendingAfter = after;
            } else if (pendingAfter > 0 && !quietLines) {
                emit(name, i, line, '-');
                lastPrinted = i;
                pendingAfter--;
            }
        }
        if (count > 0) found = true;
        if (o.has('q')) return count > 0;
        if (o.has('c')) {
            io.stdout().println((withName ? name + ":" : "") + count);
        } else if (o.has('l')) {
            if (count > 0) io.stdout().println(name);
        } else if (o.has('L')) {
            if (count == 0) {
                io.stdout().println(name);
                found = true;
            }
        } else if (binary && count > 0) {
            io.stdout().println("Binary file " + name + " matches");
        }
        return count > 0;
    }

    private int context(char c) {
        String v = o.has(c) ? o.value(c) : o.has('C') ? o.value('C') : "0";
        long n = ShellOpts.number("-" + c, v);
        if (n < 0) throw ShellError.usage("invalid context length: " + v);
        return (int) Math.min(n, Integer.MAX_VALUE);
    }

    private void separator(int lastPrinted, int from, boolean context) {
        if (!context) return;
        if (printedGroup && (lastPrinted < 0 || from > lastPrinted + 1)) io.stdout().println("--");
        printedGroup = true;
    }

    private boolean matches(String line) {
        CharSequence guarded = io.budget().guard(line);
        for (Pattern p : patterns) {
            if (p.matcher(guarded).find()) return true;
        }
        return false;
    }

    private void emit(String name, int index, String line, char sep) {
        StringBuilder s = new StringBuilder();
        if (withName) s.append(name).append(sep);
        if (o.has('n')) s.append(index + 1).append(sep);
        io.stdout().println(s.append(line).toString());
    }

    /** -o — 왼쪽부터, 같은 자리면 가장 긴 것, 겹치지 않게. 빈 매치는 찍지 않는다. */
    private void emitMatches(String name, int index, String line) {
        CharSequence guarded = io.budget().guard(line);
        List<Matcher> matchers = new ArrayList<>();
        for (Pattern p : patterns) matchers.add(p.matcher(guarded));
        int pos = 0;
        while (pos <= line.length()) {
            int bestStart = -1;
            int bestEnd = -1;
            for (Matcher m : matchers) {
                if (m.find(pos) && (bestStart < 0 || m.start() < bestStart || (m.start() == bestStart && m.end() > bestEnd))) {
                    bestStart = m.start();
                    bestEnd = m.end();
                }
            }
            if (bestStart < 0) return;
            if (bestEnd == bestStart) {
                pos = bestStart + 1;
                continue;
            }
            emit(name, index, line.substring(bestStart, bestEnd), ':');
            pos = bestEnd;
        }
    }
}
