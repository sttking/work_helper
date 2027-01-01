package com.daquv.quviagent.workspace.shell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.daquv.quviagent.workspace.shell.ShellAst.AndOr;
import com.daquv.quviagent.workspace.shell.ShellAst.Command;
import com.daquv.quviagent.workspace.shell.ShellAst.ForLoop;
import com.daquv.quviagent.workspace.shell.ShellAst.Group;
import com.daquv.quviagent.workspace.shell.ShellAst.Lit;
import com.daquv.quviagent.workspace.shell.ShellAst.Part;
import com.daquv.quviagent.workspace.shell.ShellAst.Pipeline;
import com.daquv.quviagent.workspace.shell.ShellAst.Redirect;
import com.daquv.quviagent.workspace.shell.ShellAst.Script;
import com.daquv.quviagent.workspace.shell.ShellAst.Simple;
import com.daquv.quviagent.workspace.shell.ShellAst.Sub;
import com.daquv.quviagent.workspace.shell.ShellAst.Var;
import com.daquv.quviagent.workspace.shell.ShellAst.Word;

/**
 * 구문 나무를 한 run 동안 실행한다. 파이프는 앞 명령의 출력을 다 모은 뒤 다음 명령에 넘긴다(프로세스가 없으니 동시 실행도
 * 없다) — 그래서 버퍼마다 스트림 한도를 건다. 한 run 에 하나, 한 스레드.
 */
final class ShellInterpreter {

    private static final Logger log = LoggerFactory.getLogger(ShellInterpreter.class);

    static final int MAX_LOOP_ITEMS = 1000;

    private final ShellFs fs;
    private final ShellBudget budget;
    private final Map<String, ShellCommand> commands;
    private final ShellSink terminal;
    private String cwd = "";
    private Map<String, String> vars = new HashMap<>();
    private int last;

    private record Streams(String stdin, ShellSink out, ShellSink err) {}

    /** {@code exit N} — 가장 가까운 subshell 또는 run 까지 빠져나간다. */
    private static final class Exit extends RuntimeException {
        final int status;

        Exit(int status) {
            super(null, null, false, false);
            this.status = status;
        }
    }

    ShellInterpreter(ShellFs fs, ShellBudget budget, Map<String, ShellCommand> commands, ShellSink terminal) {
        this.fs = fs;
        this.budget = budget;
        this.commands = commands;
        this.terminal = terminal;
    }

    int run(Script script) {
        try {
            return execScript(script, new Streams("", terminal, terminal));
        } catch (Exit e) {
            return e.status;
        }
    }

    private int execScript(Script script, Streams io) {
        int status = 0;
        for (AndOr item : script.items()) status = execAndOr(item, io);
        return status;
    }

    private int execAndOr(AndOr item, Streams io) {
        int status = execPipeline(item.pipelines().get(0), io);
        for (int i = 0; i < item.ops().size(); i++) {
            boolean and = item.ops().get(i).equals("&&");
            if (and == (status == 0)) status = execPipeline(item.pipelines().get(i + 1), io);
        }
        return status;
    }

    private int execPipeline(Pipeline p, Streams io) {
        int status;
        List<Command> cmds = p.commands();
        if (cmds.size() == 1) {
            status = execCommand(cmds.get(0), io);
        } else {
            // 파이프의 각 단계는 bash 에서 subshell 이다 — 안의 cd 가 밖으로 나오지 않는다.
            String savedCwd = cwd;
            String input = io.stdin();
            status = 0;
            for (int i = 0; i < cmds.size(); i++) {
                boolean lastStage = i == cmds.size() - 1;
                ShellSink.Buffer pipe = lastStage ? null : new ShellSink.Buffer(budget);
                status = execCommand(cmds.get(i), new Streams(input, lastStage ? io.out() : pipe, io.err()));
                if (!lastStage) input = pipe.text();
            }
            cwd = savedCwd;
        }
        if (p.negated()) status = status == 0 ? 1 : 0;
        last = status;
        return status;
    }

    private int execCommand(Command c, Streams io) {
        budget.tick();
        List<ShellSink.FileTarget> files = new ArrayList<>();
        Streams s;
        List<String> argv = null;
        try {
            if (c instanceof Simple simple) argv = expandWords(simple.words(), io);
            s = redirect(c.redirects(), io, files);
        } catch (ShellError e) {
            io.err().write("bash: " + e.getMessage() + "\n");
            return e.status();
        } catch (IOException e) {
            io.err().write("bash: " + fsMessage(e) + "\n");
            return 1;
        }
        int status;
        if (c instanceof Simple) {
            status = argv.isEmpty() ? 0 : invoke(argv.get(0), argv.subList(1, argv.size()), s);
        } else if (c instanceof Group g) {
            status = execGroup(g, s);
        } else {
            status = execFor((ForLoop) c, io, s);
        }
        int flushed = flush(files, io.err());
        return flushed != 0 ? flushed : status;
    }

    private int execGroup(Group g, Streams s) {
        if (!g.subshell()) return execScript(g.body(), s);
        String savedCwd = cwd;
        Map<String, String> savedVars = vars;
        vars = new HashMap<>(vars);
        try {
            return execScript(g.body(), s);
        } catch (Exit e) {
            return e.status;
        } finally {
            cwd = savedCwd;
            vars = savedVars;
        }
    }

    private int execFor(ForLoop loop, Streams outer, Streams s) {
        List<String> items;
        try {
            items = expandWords(loop.items(), outer);
        } catch (ShellError e) {
            outer.err().write("bash: " + e.getMessage() + "\n");
            return e.status();
        } catch (IOException e) {
            outer.err().write("bash: " + fsMessage(e) + "\n");
            return 1;
        }
        if (items.size() > MAX_LOOP_ITEMS) {
            outer.err().write("bash: for loop over " + items.size() + " items — the limit is " + MAX_LOOP_ITEMS
                    + "; narrow the list\n");
            return 1;
        }
        int status = 0;
        for (String item : items) {
            budget.tick();
            vars.put(loop.variable(), item);
            status = execScript(loop.body(), s);
        }
        return status;
    }

    private int invoke(String name, List<String> args, Streams s) {
        ShellWriter err = new ShellWriter(s.err());
        if (name.equals("cd")) return cd(args, err);
        if (name.equals("exit")) {
            int code = last;
            if (!args.isEmpty()) {
                try {
                    code = Integer.parseInt(args.get(0)) & 0xFF;
                } catch (NumberFormatException e) {
                    err.println("bash: exit: " + args.get(0) + ": numeric argument required");
                    code = 2;
                }
            }
            throw new Exit(code);
        }
        ShellCommand command = commands.get(name);
        if (command == null) {
            if (name.contains("/")) {
                err.println("bash: " + name + ": running files is not supported here — available: " + available());
                return 126;
            }
            err.println("bash: " + name + ": command not found — available: " + available());
            return 127;
        }
        ShellIo io = new ShellIo(name, args, s.stdin(), new ShellWriter(s.out()), err, fs, cwd, budget);
        try {
            return command.run(io);
        } catch (ShellError e) {
            io.error(e.getMessage());
            return e.status();
        } catch (ShellLimitException e) {
            throw new ShellLimitException(name + ": " + e.getMessage(), e.status());
        } catch (ShellFsException e) {
            io.error(e.getMessage());
            return 1;
        } catch (IOException e) {
            log.warn("shell command {} failed", name, e);
            io.error("file operation failed");
            return 1;
        } catch (StackOverflowError e) {
            io.error("pattern or input too complex for this shell — simplify it");
            return 2;
        }
    }

    private String available() {
        TreeSet<String> names = new TreeSet<>(commands.keySet());
        names.add("cd");
        names.add("exit");
        return String.join(" ", names);
    }

    private int cd(List<String> args, ShellWriter err) {
        if (args.size() > 1) {
            err.println("bash: cd: too many arguments");
            return 1;
        }
        try {
            String target = args.isEmpty() ? "" : ShellPaths.resolve(cwd, args.get(0));
            if (!target.isEmpty() && !fs.isDirectory(target)) {
                err.println("bash: cd: " + args.get(0) + (fs.exists(target) ? ": Not a directory" : ": No such file or directory"));
                return 1;
            }
            cwd = target;
            return 0;
        } catch (ShellError e) {
            err.println("bash: cd: " + e.getMessage());
            return 1;
        }
    }

    // ── 리다이렉트 ───────────────────────────────────────

    private Streams redirect(List<Redirect> redirects, Streams base, List<ShellSink.FileTarget> files)
            throws IOException {
        String stdin = base.stdin();
        ShellSink out = base.out();
        ShellSink err = base.err();
        for (Redirect r : redirects) {
            switch (r.op()) {
                case "<<" -> {
                    stdin = r.heredoc().body;
                    budget.checkStream(stdin.length());
                }
                case "<<<" -> stdin = expandOne(r.target(), base) + "\n";
                case "<" -> {
                    String target = expandOne(r.target(), base);
                    stdin = target.equals(ShellPaths.DEV_NULL) ? ""
                            : ShellIo.readTextFile(fs, budget, target, ShellPaths.resolve(cwd, target));
                }
                case ">", ">>" -> {
                    ShellSink sink = fileSink(expandOne(r.target(), base), r.op().equals(">>"), files);
                    if (r.fd() == 1 || r.fd() == Redirect.BOTH) out = sink;
                    if (r.fd() == 2 || r.fd() == Redirect.BOTH) err = sink;
                    if (r.fd() == 0) throw new ShellError("cannot write to standard input");
                }
                case ">&" -> {
                    String target = expandOne(r.target(), base);
                    if (target.equals("1") || target.equals("2")) {
                        ShellSink to = target.equals("1") ? out : err;
                        if (r.fd() == 1) out = to;
                        if (r.fd() == 2) err = to;
                    } else if (target.equals("-")) {
                        if (r.fd() == 1) out = ShellSink.NULL;
                        if (r.fd() == 2) err = ShellSink.NULL;
                    } else if (r.fd() == 1) {
                        out = fileSink(target, false, files);
                        err = out;
                    } else {
                        throw new ShellError(target + ": ambiguous redirect");
                    }
                }
                default -> throw new ShellError(r.op() + " is not supported here");
            }
        }
        return new Streams(stdin, out, err);
    }

    private ShellSink fileSink(String target, boolean append, List<ShellSink.FileTarget> files) {
        if (target.equals(ShellPaths.DEV_NULL)) return ShellSink.NULL;
        String path = ShellPaths.resolve(cwd, target);
        if (path.isEmpty() || fs.isDirectory(path)) throw new ShellError(target + ": Is a directory");
        for (ShellSink.FileTarget f : files) {
            if (f.path.equals(path)) return f;
        }
        ShellSink.FileTarget f = new ShellSink.FileTarget(budget, path, append);
        files.add(f);
        return f;
    }

    private int flush(List<ShellSink.FileTarget> files, ShellSink err) {
        int status = 0;
        for (ShellSink.FileTarget f : files) {
            try {
                byte[] bytes = f.text().getBytes(StandardCharsets.UTF_8);
                if (f.append && fs.exists(f.path)) {
                    byte[] prev = ShellIo.readBytes(fs, budget, f.path, f.path);
                    byte[] joined = new byte[prev.length + bytes.length];
                    System.arraycopy(prev, 0, joined, 0, prev.length);
                    System.arraycopy(bytes, 0, joined, prev.length, bytes.length);
                    bytes = joined;
                }
                fs.write(f.path, bytes);
            } catch (ShellError e) {
                err.write("bash: " + e.getMessage() + "\n");
                status = 1;
            } catch (IOException e) {
                err.write("bash: " + f.path + ": " + fsMessage(e) + "\n");
                status = 1;
            }
        }
        return status;
    }

    private static String fsMessage(IOException e) {
        if (e instanceof ShellFsException) return e.getMessage();
        log.warn("shell file operation failed", e);
        return "file operation failed";
    }

    // ── 낱말 펼치기 ──────────────────────────────────────

    private static final class Field {
        final StringBuilder text = new StringBuilder();
        final BitSet active = new BitSet();
        boolean quoted;

        void append(String s, boolean globbable) {
            if (globbable) active.set(text.length(), text.length() + s.length());
            text.append(s);
        }

        boolean present() {
            return quoted || text.length() > 0;
        }

        boolean[] mask() {
            boolean[] m = new boolean[text.length()];
            for (int i = 0; i < m.length; i++) m[i] = active.get(i);
            return m;
        }
    }

    private List<String> expandWords(List<Word> words, Streams io) throws IOException {
        List<String> out = new ArrayList<>();
        for (Word w : words) {
            for (Field f : fields(w, io, true)) {
                String text = f.text.toString();
                boolean[] mask = f.mask();
                if (ShellGlob.hasMeta(text, mask)) {
                    List<String> matches = ShellGlob.expand(fs, cwd, text, mask, budget);
                    if (!matches.isEmpty()) {
                        out.addAll(matches);
                        continue;
                    }
                }
                out.add(text);
            }
        }
        return out;
    }

    private String expandOne(Word w, Streams io) {
        List<Field> fields = fields(w, io, false);
        if (fields.size() != 1) throw new ShellError("ambiguous redirect");
        return fields.get(0).text.toString();
    }

    private List<Field> fields(Word w, Streams io, boolean split) {
        List<Field> fields = new ArrayList<>();
        Field cur = new Field();
        for (Part p : w.parts()) {
            if (p instanceof Lit lit) {
                cur.append(lit.text(), !lit.quoted());
                if (lit.quoted()) cur.quoted = true;
                continue;
            }
            String value = p instanceof Var v ? variable(v.name()) : capture(((Sub) p).script(), io);
            if (p.quoted() || !split) {
                cur.append(value, false);
                cur.quoted = true;
                continue;
            }
            // 따옴표 없는 펼침은 공백에서 낱말이 갈린다(bash 의 IFS 기본값).
            int i = 0;
            int n = value.length();
            while (i < n) {
                if (blank(value.charAt(i))) {
                    if (cur.present()) {
                        fields.add(cur);
                        cur = new Field();
                    }
                    while (i < n && blank(value.charAt(i))) i++;
                } else {
                    int j = i;
                    while (j < n && !blank(value.charAt(j))) j++;
                    cur.append(value.substring(i, j), true);
                    i = j;
                }
            }
        }
        if (cur.present()) fields.add(cur);
        return fields;
    }

    private static boolean blank(char c) {
        return c == ' ' || c == '\t' || c == '\n';
    }

    private String variable(String name) {
        if (name.equals("?")) return String.valueOf(last);
        String value = vars.get(name);
        if (value == null) {
            throw new ShellError("$" + name + " is not set — the only variables here are for loop variables");
        }
        return value;
    }

    private String capture(Script script, Streams io) {
        ShellSink.Buffer buffer = new ShellSink.Buffer(budget);
        String savedCwd = cwd;
        Map<String, String> savedVars = vars;
        vars = new HashMap<>(vars);
        try {
            last = execScript(script, new Streams("", buffer, io.err()));
        } catch (Exit e) {
            last = e.status;
        } finally {
            cwd = savedCwd;
            vars = savedVars;
        }
        String text = buffer.text();
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '\n') end--;
        return text.substring(0, end);
    }
}
