package com.daquv.quviagent.workspace.shell;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** 파일·디렉터리를 다루는 내장 명령 — ls, find, cat, mkdir, cp, mv, rm, touch, pwd, basename, dirname, tee. */
final class FileCommands {

    private static final DateTimeFormatter LONG_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());

    private FileCommands() {}

    static void register(Map<String, ShellCommand> commands) {
        commands.put("ls", FileCommands::ls);
        commands.put("find", FileCommands::find);
        commands.put("cat", FileCommands::cat);
        commands.put("mkdir", FileCommands::mkdir);
        commands.put("cp", FileCommands::cp);
        commands.put("mv", FileCommands::mv);
        commands.put("rm", FileCommands::rm);
        commands.put("touch", FileCommands::touch);
        commands.put("pwd", io -> {
            io.stdout().println(io.cwd().isEmpty() ? "." : io.cwd());
            return 0;
        });
        commands.put("basename", FileCommands::basename);
        commands.put("dirname", FileCommands::dirname);
        commands.put("tee", FileCommands::tee);
    }

    private static boolean isDir(ShellFs fs, String path) {
        return path.isEmpty() || fs.isDirectory(path);
    }

    private static boolean exists(ShellFs fs, String path) {
        return path.isEmpty() || fs.exists(path);
    }

    // ── ls ──────────────────────────────────────────────

    private record Entry(String name, String path, boolean dir) {}

    private static final class Ls {
        final ShellIo io;
        final ShellOpts o;
        boolean firstBlock = true;

        Ls(ShellIo io, ShellOpts o) {
            this.io = io;
            this.o = o;
        }

        void sort(List<Entry> entries) throws IOException {
            Comparator<Entry> order = Comparator.comparing(Entry::name);
            if (o.has('t')) {
                List<Instant> times = new ArrayList<>();
                for (Entry e : entries) times.add(modified(io, e.path));
                sortBy(entries, times, true);
            } else if (o.has('S')) {
                List<Long> sizes = new ArrayList<>();
                for (Entry e : entries) sizes.add(e.dir ? 0L : io.fs().size(e.path));
                sortBy(entries, sizes, true);
            } else {
                entries.sort(order);
            }
            if (o.has('r')) Collections.reverse(entries);
        }

        private static Instant modified(ShellIo io, String path) {
            try {
                return path.isEmpty() ? Instant.EPOCH : io.fs().modified(path);
            } catch (IOException e) {
                return Instant.EPOCH;
            }
        }

        <T extends Comparable<T>> void sortBy(List<Entry> entries, List<T> keys, boolean descending) {
            List<Integer> idx = new ArrayList<>();
            for (int i = 0; i < entries.size(); i++) idx.add(i);
            idx.sort((a, b) -> {
                int c = keys.get(a).compareTo(keys.get(b));
                if (descending) c = -c;
                return c != 0 ? c : entries.get(a).name.compareTo(entries.get(b).name);
            });
            List<Entry> sorted = new ArrayList<>();
            for (int i : idx) sorted.add(entries.get(i));
            entries.clear();
            entries.addAll(sorted);
        }

        void print(List<Entry> entries) throws IOException {
            boolean classify = o.has('F') || o.has('p');
            if (!o.has('l')) {
                for (Entry e : entries) io.stdout().println(e.name + (classify && e.dir ? "/" : ""));
                return;
            }
            List<String> sizes = new ArrayList<>();
            int width = 1;
            for (Entry e : entries) {
                String size = e.dir ? "-" : o.has('h') ? human(io.fs().size(e.path)) : String.valueOf(io.fs().size(e.path));
                sizes.add(size);
                width = Math.max(width, size.length());
            }
            for (int i = 0; i < entries.size(); i++) {
                io.tick();
                Entry e = entries.get(i);
                String time = time(io, e.path);
                io.stdout().println((e.dir ? "drwxr-xr-x" : "-rw-r--r--") + " " + " ".repeat(width - sizes.get(i).length())
                        + sizes.get(i) + " " + time + " " + e.name + (classify && e.dir ? "/" : ""));
            }
        }

        // 디렉터리의 시각을 주지 않는 작업 공간도 있다 — 목록 전체를 실패시키지 않는다.
        private static String time(ShellIo io, String path) {
            try {
                return path.isEmpty() ? "-" : LONG_TIME.format(io.fs().modified(path));
            } catch (IOException e) {
                return "-";
            }
        }

        void listDir(String shown, String path, boolean header) throws IOException {
            if (!firstBlock) io.stdout().print("\n");
            firstBlock = false;
            if (header) io.stdout().println(shown + ":");
            List<Entry> entries = new ArrayList<>();
            if (o.has('a')) {
                entries.add(new Entry(".", path, true));
                entries.add(new Entry("..", ShellPaths.parent(path), true));
            }
            for (String child : io.fs().children(path)) {
                io.tick();
                if (child.startsWith(".") && !o.has('a') && !o.has('A')) continue;
                String p = ShellPaths.join(path, child);
                entries.add(new Entry(child, p, io.fs().isDirectory(p)));
            }
            sort(entries);
            print(entries);
            if (o.has('R')) {
                for (Entry e : entries) {
                    if (e.dir && !e.name.equals(".") && !e.name.equals("..")) {
                        listDir(ShellPaths.joinDisplay(shown, e.name), e.path, true);
                    }
                }
            }
        }
    }

    private static int ls(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "laA1RhdFptSr", "", "color?", "all>a", "almost-all>A", "recursive>R",
                "human-readable>h", "directory>d", "classify>F", "reverse>r");
        List<String> ops = o.operands().isEmpty() ? List.of(".") : o.operands();
        Ls ls = new Ls(io, o);
        int status = 0;
        List<Entry> files = new ArrayList<>();
        List<Entry> dirs = new ArrayList<>();
        for (String op : ops) {
            String path;
            try {
                path = io.resolve(op);
            } catch (ShellError e) {
                io.error("cannot access " + e.getMessage());
                status = 2;
                continue;
            }
            if (!exists(io.fs(), path)) {
                io.error("cannot access '" + op + "': No such file or directory");
                status = 2;
                continue;
            }
            Entry e = new Entry(op, path, isDir(io.fs(), path));
            (e.dir && !o.has('d') ? dirs : files).add(e);
        }
        if (!files.isEmpty()) {
            ls.sort(files);
            ls.print(files);
            ls.firstBlock = false;
        }
        boolean header = ops.size() > 1 || o.has('R');
        for (Entry d : dirs) ls.listDir(d.name, d.path, header);
        return status;
    }

    static String human(long bytes) {
        if (bytes < 1024) return String.valueOf(bytes);
        String units = "KMGTPE";
        double v = bytes;
        int u = -1;
        while (v >= 1024 && u < units.length() - 1) {
            v /= 1024;
            u++;
        }
        if (v < 10) {
            double up = Math.ceil(v * 10) / 10;
            if (up < 10) return String.format(Locale.ROOT, "%.1f%c", up, units.charAt(u));
        }
        return (long) Math.ceil(v) + String.valueOf(units.charAt(u));
    }

    // ── find ────────────────────────────────────────────

    private interface Test {
        boolean test(String shown, String path, boolean dir) throws IOException;
    }

    private static int find(ShellIo io) throws IOException {
        List<String> args = io.args();
        List<String> paths = new ArrayList<>();
        int i = 0;
        while (i < args.size() && !(args.get(i).startsWith("-") && args.get(i).length() > 1)
                && !args.get(i).equals("!") && !args.get(i).equals("(")) {
            paths.add(args.get(i++));
        }
        if (paths.isEmpty()) paths.add(".");
        List<Test> tests = new ArrayList<>();
        int[] depth = {Integer.MAX_VALUE, 0};
        boolean negate = false;
        for (; i < args.size(); i++) {
            String a = args.get(i);
            if (a.equals("!") || a.equals("-not")) {
                negate = !negate;
                continue;
            }
            if (a.equals("-print") || a.equals("-a") || a.equals("-and")) continue;
            if (a.equals("-o") || a.equals("-or")) {
                throw ShellError.usage("-o is not supported here — run find once per condition");
            }
            if (a.equals("(") || a.equals(")")) throw ShellError.usage("parentheses are not supported here");
            if (a.equals("-exec") || a.equals("-execdir") || a.equals("-ok") || a.equals("-delete")) {
                throw ShellError.usage(a + " is not supported here — print the paths and act on them with other "
                        + "commands, e.g. for f in $(find . -name '*.tmp'); do rm \"$f\"; done");
            }
            if (!List.of("-name", "-iname", "-path", "-ipath", "-type", "-maxdepth", "-mindepth", "-newer").contains(a)) {
                if (a.startsWith("-")) {
                    throw ShellError.usage(a + " is not supported here — supported: -name -iname -path -ipath -type "
                            + "-maxdepth -mindepth -newer -not");
                }
                throw ShellError.usage("unexpected argument '" + a + "' — paths come before the expression");
            }
            if (i + 1 >= args.size()) throw ShellError.usage("missing argument to " + a);
            String v = args.get(++i);
            Test t;
            switch (a) {
                case "-name", "-iname" -> {
                    Pattern p = ShellGlob.compile(v, null, true, a.equals("-iname"));
                    t = (shown, path, dir) -> ShellGlob.matches(p, ShellPaths.baseName(stripSlashes(shown)),
                            io.budget());
                }
                case "-path", "-ipath" -> {
                    Pattern p = ShellGlob.compile(v, null, true, a.equals("-ipath"));
                    t = (shown, path, dir) -> ShellGlob.matches(p, shown, io.budget());
                }
                case "-type" -> {
                    if (!v.equals("f") && !v.equals("d")) {
                        throw ShellError.usage("-type " + v + " is not supported here — only f and d");
                    }
                    boolean wantDir = v.equals("d");
                    t = (shown, path, dir) -> dir == wantDir;
                }
                case "-newer" -> {
                    String ref = io.resolve(v);
                    if (!exists(io.fs(), ref)) throw new ShellError("'" + v + "': No such file or directory");
                    Instant time = io.fs().modified(ref);
                    t = (shown, path, dir) -> !path.isEmpty() && io.fs().modified(path).isAfter(time);
                }
                default -> {
                    long d = ShellOpts.number(a, v);
                    if (d < 0) throw ShellError.usage(a + " needs a non-negative number");
                    depth[a.equals("-maxdepth") ? 0 : 1] = (int) Math.min(Integer.MAX_VALUE, d);
                    negate = false;
                    continue;
                }
            }
            boolean neg = negate;
            tests.add(neg ? (shown, path, dir) -> !t.test(shown, path, dir) : t);
            negate = false;
        }
        int status = 0;
        for (String p : paths) {
            String path;
            try {
                path = io.resolve(p);
            } catch (ShellError e) {
                io.error(e.getMessage());
                status = 1;
                continue;
            }
            if (!exists(io.fs(), path)) {
                io.error("'" + p + "': No such file or directory");
                status = 1;
                continue;
            }
            walk(io, tests, depth[0], depth[1], p, path, 0);
        }
        return status;
    }

    private static void walk(ShellIo io, List<Test> tests, int maxDepth, int minDepth, String shown, String path,
                             int depth) throws IOException {
        io.tick();
        boolean dir = isDir(io.fs(), path);
        if (depth >= minDepth) {
            boolean ok = true;
            for (Test t : tests) {
                if (!t.test(shown, path, dir)) {
                    ok = false;
                    break;
                }
            }
            if (ok) io.stdout().println(shown);
        }
        if (dir && depth < maxDepth) {
            for (String child : io.fs().children(path)) {
                walk(io, tests, maxDepth, minDepth, ShellPaths.joinDisplay(shown, child), ShellPaths.join(path, child),
                        depth + 1);
            }
        }
    }

    private static String stripSlashes(String s) {
        int end = s.length();
        while (end > 1 && s.charAt(end - 1) == '/') end--;
        return s.substring(0, end);
    }

    // ── cat ─────────────────────────────────────────────

    private static int cat(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "n", "");
        List<String> ops = o.operands().isEmpty() ? List.of("-") : o.operands();
        int status = 0;
        long lineNo = 0;
        for (String op : ops) {
            String text;
            try {
                text = io.readText(op);
            } catch (ShellError e) {
                io.error(e.getMessage());
                status = 1;
                continue;
            }
            if (!o.has('n')) {
                io.stdout().print(text);
                continue;
            }
            ShellText.Lines lines = ShellText.lines(text);
            for (int i = 0; i < lines.lines().size(); i++) {
                io.tick();
                boolean last = i == lines.lines().size() - 1 && !lines.newlineAtEnd();
                io.stdout().print(String.format(Locale.ROOT, "%6d\t", ++lineNo) + lines.lines().get(i) + (last ? "" : "\n"));
            }
        }
        return status;
    }

    // ── mkdir · cp · mv · rm · touch ────────────────────

    private static int mkdir(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "p", "");
        if (o.operands().isEmpty()) throw ShellError.usage("missing operand");
        int status = 0;
        for (String op : o.operands()) {
            try {
                String path = io.resolve(op);
                if (exists(io.fs(), path)) {
                    if (o.has('p') && isDir(io.fs(), path)) continue;
                    throw new ShellError("cannot create directory '" + op + "': File exists");
                }
                String parent = ShellPaths.parent(path);
                if (!o.has('p') && !isDir(io.fs(), parent)) {
                    throw new ShellError("cannot create directory '" + op + "': No such file or directory");
                }
                for (String up = parent; !up.isEmpty(); up = ShellPaths.parent(up)) {
                    if (io.fs().exists(up) && !io.fs().isDirectory(up)) {
                        throw new ShellError("cannot create directory '" + op + "': Not a directory");
                    }
                }
                io.fs().mkdirs(path);
            } catch (ShellError e) {
                io.error(e.getMessage());
                status = 1;
            } catch (ShellFsException e) {
                io.error("cannot create directory '" + op + "': " + e.getMessage());
                status = 1;
            }
        }
        return status;
    }

    /** cp·mv 의 공통 — 마지막 피연산자가 있는 디렉터리면 그 안으로, 아니면 그 이름으로. */
    private interface Transfer {
        void apply(String src, String srcPath, String dest, String target) throws IOException;
    }

    private static int transfer(ShellIo io, List<String> ops, Transfer action) throws IOException {
        if (ops.size() < 2) throw ShellError.usage(ops.isEmpty() ? "missing file operand" : "missing destination file operand after '" + ops.get(0) + "'");
        String dest = ops.get(ops.size() - 1);
        String destPath = io.resolve(dest);
        boolean destIsDir = isDir(io.fs(), destPath);
        if (ops.size() > 2 && !destIsDir) throw new ShellError("target '" + dest + "' is not a directory");
        int status = 0;
        for (String src : ops.subList(0, ops.size() - 1)) {
            io.tick();
            try {
                String srcPath = io.resolve(src);
                if (srcPath.isEmpty()) throw new ShellError("'" + src + "' is the workspace root");
                if (!io.fs().exists(srcPath)) throw new ShellError("cannot stat '" + src + "': No such file or directory");
                String target = destIsDir ? ShellPaths.join(destPath, ShellPaths.baseName(srcPath)) : destPath;
                if (target.equals(srcPath)) throw new ShellError("'" + src + "' and '" + dest + "' are the same file");
                action.apply(src, srcPath, dest, target);
            } catch (ShellError e) {
                io.error(e.getMessage());
                status = 1;
            } catch (ShellFsException e) {
                io.error("'" + src + "': " + e.getMessage());
                status = 1;
            }
        }
        return status;
    }

    private static int cp(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "rRf", "");
        boolean recursive = o.has('r') || o.has('R');
        return transfer(io, o.operands(), (src, srcPath, dest, target) -> {
            boolean srcDir = io.fs().isDirectory(srcPath);
            if (srcDir && !recursive) throw new ShellError("-r not specified; omitting directory '" + src + "'");
            if (srcDir && ShellPaths.within(target, srcPath)) {
                throw new ShellError("cannot copy a directory, '" + src + "', into itself, '" + dest + "'");
            }
            if (!srcDir && io.fs().isDirectory(target)) {
                throw new ShellError("cannot overwrite directory '" + dest + "' with non-directory");
            }
            if (srcDir && io.fs().exists(target) && !io.fs().isDirectory(target)) {
                throw new ShellError("cannot overwrite non-directory '" + dest + "' with directory '" + src + "'");
            }
            copy(io, srcPath, target);
        });
    }

    private static void copy(ShellIo io, String from, String to) throws IOException {
        io.tick();
        if (io.fs().isDirectory(from)) {
            io.fs().mkdirs(to);
            for (String child : io.fs().children(from)) copy(io, ShellPaths.join(from, child), ShellPaths.join(to, child));
        } else {
            io.fs().write(to, io.readBytes(from, from));
        }
    }

    private static int mv(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "fn", "");
        return transfer(io, o.operands(), (src, srcPath, dest, target) -> {
            boolean srcDir = io.fs().isDirectory(srcPath);
            if (srcDir && ShellPaths.within(target, srcPath)) {
                throw new ShellError("cannot move '" + src + "' to a subdirectory of itself, '" + dest + "'");
            }
            if (io.fs().exists(target)) {
                if (o.has('n')) return;
                boolean targetDir = io.fs().isDirectory(target);
                if (targetDir && !srcDir) throw new ShellError("cannot overwrite directory '" + dest + "' with non-directory");
                if (!targetDir && srcDir) {
                    throw new ShellError("cannot overwrite non-directory '" + dest + "' with directory '" + src + "'");
                }
                if (targetDir && !io.fs().children(target).isEmpty()) {
                    throw new ShellError("cannot move '" + src + "' to '" + dest + "': Directory not empty");
                }
                // 파일은 먼저 지우지 않는다 — 덮어쓰기로 보여야 앞 판이 남는다.
                if (targetDir) io.fs().delete(target);
            }
            io.fs().move(srcPath, target);
        });
    }

    private static int rm(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "rRfd", "");
        boolean force = o.has('f');
        boolean recursive = o.has('r') || o.has('R');
        if (o.operands().isEmpty()) {
            if (force) return 0;
            throw ShellError.usage("missing operand");
        }
        int status = 0;
        for (String op : o.operands()) {
            String base = ShellPaths.baseName(stripSlashes(op));
            if (base.equals(".") || base.equals("..")) {
                io.error("refusing to remove '.' or '..' directory: skipping '" + op + "'");
                status = 1;
                continue;
            }
            try {
                String path = io.resolve(op);
                if (path.isEmpty()) throw new ShellError("refusing to remove the workspace root: skipping '" + op + "'");
                if (!io.fs().exists(path)) {
                    if (!force) throw new ShellError("cannot remove '" + op + "': No such file or directory");
                    continue;
                }
                if (io.fs().isDirectory(path)) {
                    if (recursive) {
                        removeTree(io, path);
                    } else if (o.has('d')) {
                        if (!io.fs().children(path).isEmpty()) {
                            throw new ShellError("cannot remove '" + op + "': Directory not empty");
                        }
                        io.fs().delete(path);
                    } else {
                        throw new ShellError("cannot remove '" + op + "': Is a directory");
                    }
                } else {
                    io.fs().delete(path);
                }
            } catch (ShellError e) {
                io.error(e.getMessage());
                status = 1;
            } catch (ShellFsException e) {
                io.error("cannot remove '" + op + "': " + e.getMessage());
                status = 1;
            }
        }
        return status;
    }

    private static void removeTree(ShellIo io, String path) throws IOException {
        for (String child : io.fs().children(path)) {
            io.tick();
            String p = ShellPaths.join(path, child);
            if (io.fs().isDirectory(p)) {
                removeTree(io, p);
            } else {
                io.fs().delete(p);
            }
        }
        io.fs().delete(path);
    }

    private static int touch(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "c", "");
        if (o.operands().isEmpty()) throw ShellError.usage("missing file operand");
        int status = 0;
        for (String op : o.operands()) {
            try {
                String path = io.resolve(op);
                if (isDir(io.fs(), path)) continue;
                if (io.fs().exists(path)) {
                    // 시각을 바꾸는 길이 ShellFs 에 없어 같은 바이트를 다시 쓴다.
                    io.fs().write(path, io.readBytes(op, path));
                } else if (!o.has('c')) {
                    if (!isDir(io.fs(), ShellPaths.parent(path))) {
                        throw new ShellError("cannot touch '" + op + "': No such file or directory");
                    }
                    io.fs().write(path, new byte[0]);
                }
            } catch (ShellError e) {
                io.error(e.getMessage());
                status = 1;
            } catch (ShellFsException e) {
                io.error("cannot touch '" + op + "': " + e.getMessage());
                status = 1;
            }
        }
        return status;
    }

    // ── basename · dirname · tee ────────────────────────

    private static int basename(ShellIo io) {
        ShellOpts o = ShellOpts.parse(io.args(), "a", "s");
        List<String> ops = o.operands();
        if (ops.isEmpty()) throw ShellError.usage("missing operand");
        String suffix = o.value('s');
        List<String> names = ops;
        if (!o.has('a') && suffix == null) {
            if (ops.size() > 2) throw ShellError.usage("extra operand '" + ops.get(2) + "'");
            names = ops.subList(0, 1);
            if (ops.size() == 2) suffix = ops.get(1);
        }
        for (String name : names) {
            String s = stripSlashes(name);
            if (!s.equals("/")) s = ShellPaths.baseName(s);
            if (suffix != null && s.endsWith(suffix) && !s.equals(suffix)) s = s.substring(0, s.length() - suffix.length());
            io.stdout().println(s);
        }
        return 0;
    }

    private static int dirname(ShellIo io) {
        ShellOpts o = ShellOpts.parse(io.args(), "", "");
        if (o.operands().isEmpty()) throw ShellError.usage("missing operand");
        for (String name : o.operands()) {
            String s = stripSlashes(name);
            int slash = s.lastIndexOf('/');
            if (slash < 0) {
                io.stdout().println(".");
                continue;
            }
            String dir = stripSlashes(s.substring(0, slash));
            io.stdout().println(dir.isEmpty() ? "/" : dir);
        }
        return 0;
    }

    private static int tee(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "a", "");
        int status = 0;
        for (String op : o.operands()) {
            try {
                String path = io.resolve(op);
                if (isDir(io.fs(), path)) throw new ShellError(op + ": Is a directory");
                String text = io.stdin();
                if (o.has('a') && io.fs().exists(path)) text = io.decode(io.readBytes(op, path)) + text;
                io.write(path, text);
            } catch (ShellError e) {
                io.error(e.getMessage());
                status = 1;
            } catch (ShellFsException e) {
                io.error(op + ": " + e.getMessage());
                status = 1;
            }
        }
        io.stdout().print(io.stdin());
        return status;
    }
}
