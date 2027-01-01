package com.daquv.quvi.service.workspace.shell;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.daquv.quvi.service.workspace.shell.ShellAst.AndOr;
import com.daquv.quvi.service.workspace.shell.ShellAst.Command;
import com.daquv.quvi.service.workspace.shell.ShellAst.ForLoop;
import com.daquv.quvi.service.workspace.shell.ShellAst.Group;
import com.daquv.quvi.service.workspace.shell.ShellAst.Heredoc;
import com.daquv.quvi.service.workspace.shell.ShellAst.Lit;
import com.daquv.quvi.service.workspace.shell.ShellAst.Part;
import com.daquv.quvi.service.workspace.shell.ShellAst.Pipeline;
import com.daquv.quvi.service.workspace.shell.ShellAst.Redirect;
import com.daquv.quvi.service.workspace.shell.ShellAst.Script;
import com.daquv.quvi.service.workspace.shell.ShellAst.Simple;
import com.daquv.quvi.service.workspace.shell.ShellAst.Sub;
import com.daquv.quvi.service.workspace.shell.ShellAst.Var;
import com.daquv.quvi.service.workspace.shell.ShellAst.Word;

/**
 * bash 부분집합의 글자 단위 재귀 하강 파서. 지원하지 않는 구문(while·if·case·변수 대입·백그라운드 …)은 그 이름을 적은
 * 문법 오류로 거절한다 — 비슷하게 돌다 틀리는 것보다 agent 가 다른 길을 찾는 편이 낫다.
 */
final class ShellParser {

    private static final int MAX_DEPTH = 64;

    private enum Type { WORD, OP, REDIR, NEWLINE, EOF }

    private record Token(Type type, String op, Word word, int fd) {}

    private static final Token EOF_TOKEN = new Token(Type.EOF, null, null, 0);
    private static final Token NEWLINE_TOKEN = new Token(Type.NEWLINE, null, null, 0);

    private final String src;
    private final int n;
    private final int depth;
    private int pos;
    private int nesting;
    private Token peeked;
    private final List<Heredoc> pending = new ArrayList<>();

    private ShellParser(String src, int depth) {
        this.src = src;
        this.n = src.length();
        this.depth = depth;
    }

    static Script parse(String src) {
        return parse(src, 0);
    }

    private static Script parse(String src, int depth) {
        if (depth > MAX_DEPTH) throw syntax("commands are nested too deeply");
        ShellParser p = new ShellParser(src, depth);
        Script script = p.parseList(Set.of(), false);
        Token t = p.peek();
        if (t.type != Type.EOF) throw syntax("unexpected " + describe(t));
        return script;
    }

    static ShellError syntax(String message) {
        return new ShellError("syntax error: " + message, 2);
    }

    // ── 문법 ─────────────────────────────────────────────

    private Script parseList(Set<String> stops, boolean closeParen) {
        List<AndOr> items = new ArrayList<>();
        while (true) {
            skipNewlines();
            Token t = peek();
            if (t.type == Type.EOF) break;
            if (closeParen && isOp(t, ")")) break;
            if (t.type == Type.WORD && t.word.plain() != null && stops.contains(t.word.plain())) break;
            items.add(parseAndOr());
            t = peek();
            if (isOp(t, ";") || t.type == Type.NEWLINE) {
                next();
                continue;
            }
            if (isOp(t, "&")) {
                throw syntax("background jobs (&) are not supported here — commands run one after another");
            }
            if (isOp(t, ";;")) throw syntax("case statements are not supported here");
            break;
        }
        return new Script(items);
    }

    private AndOr parseAndOr() {
        List<Pipeline> pipelines = new ArrayList<>();
        List<String> ops = new ArrayList<>();
        pipelines.add(parsePipeline());
        while (isOp(peek(), "&&") || isOp(peek(), "||")) {
            ops.add(next().op);
            skipNewlines();
            pipelines.add(parsePipeline());
        }
        return new AndOr(pipelines, ops);
    }

    private Pipeline parsePipeline() {
        boolean negated = false;
        if (isWord(peek(), "!")) {
            next();
            negated = true;
        }
        List<Command> commands = new ArrayList<>();
        commands.add(parseCommand());
        while (isOp(peek(), "|") || isOp(peek(), "|&")) {
            if (next().op.equals("|&")) {
                commands.get(commands.size() - 1).redirects()
                        .add(new Redirect(2, ">&", new Word(List.of(new Lit("1", false))), null));
            }
            skipNewlines();
            commands.add(parseCommand());
        }
        return new Pipeline(commands, negated);
    }

    private Command parseCommand() {
        if (++nesting > MAX_DEPTH) throw syntax("commands are nested too deeply");
        try {
            Token t = peek();
            if (isOp(t, "(")) {
                next();
                if (isOp(peek(), "(")) throw syntax("arithmetic ((…)) is not supported here");
                Script body = parseList(Set.of(), true);
                expectOp(")");
                if (body.items().isEmpty()) throw syntax("empty ( )");
                return new Group(body, true, trailingRedirects());
            }
            if (isWord(t, "{")) {
                next();
                Script body = parseList(Set.of("}"), false);
                expectWord("}");
                if (body.items().isEmpty()) throw syntax("empty { }");
                return new Group(body, false, trailingRedirects());
            }
            if (isWord(t, "for")) return parseFor();
            return parseSimple();
        } finally {
            nesting--;
        }
    }

    private Command parseFor() {
        next();
        Token nameToken = next();
        if (isOp(nameToken, "(")) throw syntax("for ((…)) loops are not supported here — use for NAME in WORDS");
        String name = nameToken.type == Type.WORD ? nameToken.word.plain() : null;
        if (name == null || !isName(name)) throw syntax("for needs a variable name, like for f in *.txt");
        skipNewlines();
        if (!isWord(peek(), "in")) throw syntax("for without 'in WORDS' is not supported here");
        next();
        List<Word> items = new ArrayList<>();
        while (peek().type == Type.WORD) items.add(next().word);
        Token end = next();
        if (!isOp(end, ";") && end.type != Type.NEWLINE) {
            throw syntax("unexpected " + describe(end) + " in the for list — end it with ; do");
        }
        skipNewlines();
        expectWord("do");
        Script body = parseList(Set.of("done"), false);
        expectWord("done");
        if (body.items().isEmpty()) throw syntax("empty for loop body");
        return new ForLoop(name, items, body, trailingRedirects());
    }

    private Command parseSimple() {
        List<Word> words = new ArrayList<>();
        List<Redirect> redirects = new ArrayList<>();
        while (true) {
            Token t = peek();
            if (t.type == Type.WORD) {
                if (words.isEmpty()) checkCommandWord(t.word);
                words.add(next().word);
            } else if (t.type == Type.REDIR) {
                redirects.add(parseRedirect(next()));
            } else {
                break;
            }
        }
        if (words.isEmpty() && redirects.isEmpty()) throw syntax("unexpected " + describe(peek()));
        return new Simple(words, redirects);
    }

    private List<Redirect> trailingRedirects() {
        List<Redirect> redirects = new ArrayList<>();
        while (peek().type == Type.REDIR) redirects.add(parseRedirect(next()));
        return redirects;
    }

    private Redirect parseRedirect(Token r) {
        Token target = next();
        if (target.type != Type.WORD) throw syntax("expected a file name after " + r.op + ", found " + describe(target));
        if (r.op.equals("<<") || r.op.equals("<<-")) {
            StringBuilder delimiter = new StringBuilder();
            for (Part part : target.word.parts()) {
                if (!(part instanceof Lit lit)) throw syntax("a here-document delimiter must be plain text");
                delimiter.append(lit.text());
            }
            Heredoc heredoc = new Heredoc(delimiter.toString(), r.op.equals("<<-"));
            pending.add(heredoc);
            return new Redirect(0, "<<", null, heredoc);
        }
        return new Redirect(r.fd, r.op, target.word, null);
    }

    private static void checkCommandWord(Word word) {
        String plain = word.plain();
        String head = word.parts().get(0) instanceof Lit lit && !lit.quoted() ? lit.text() : "";
        int eq = head.indexOf('=');
        if (eq > 0 && isName(head.substring(0, head.charAt(eq - 1) == '+' ? eq - 1 : eq))) {
            throw syntax("variables are not supported here (" + head.substring(0, eq)
                    + "=…) — the only variable is a for loop's");
        }
        if (plain == null) return;
        switch (plain) {
            case "while", "until" -> throw syntax(plain + " loops are not supported here — use a for loop over a list");
            case "if", "then", "elif", "else", "fi" -> throw syntax("if statements are not supported here — use && and ||");
            case "case", "esac" -> throw syntax("case statements are not supported here");
            case "function" -> throw syntax("functions are not supported here");
            case "select" -> throw syntax("select is not supported here");
            case "[[", "]]" -> throw syntax("[[ … ]] tests are not supported here");
            case "do", "done", "}", "in" -> throw syntax("unexpected '" + plain + "'");
            default -> {
            }
        }
    }

    // ── 토큰 ─────────────────────────────────────────────

    private Token peek() {
        if (peeked == null) peeked = lex();
        return peeked;
    }

    private Token next() {
        Token t = peek();
        peeked = null;
        return t;
    }

    private void skipNewlines() {
        while (peek().type == Type.NEWLINE) next();
    }

    private void expectOp(String op) {
        Token t = next();
        if (!isOp(t, op)) throw syntax("expected '" + op + "' but found " + describe(t));
    }

    private void expectWord(String word) {
        Token t = next();
        if (!isWord(t, word)) throw syntax("expected '" + word + "' but found " + describe(t));
    }

    private static boolean isOp(Token t, String op) {
        return t.type == Type.OP && t.op.equals(op);
    }

    private static boolean isWord(Token t, String word) {
        return t.type == Type.WORD && word.equals(t.word.plain());
    }

    private static String describe(Token t) {
        return switch (t.type) {
            case EOF -> "the end of the script";
            case NEWLINE -> "a newline";
            case OP, REDIR -> "'" + t.op + "'";
            case WORD -> t.word.plain() != null ? "'" + t.word.plain() + "'" : "a word";
        };
    }

    private Token lex() {
        while (true) {
            if (pos >= n) {
                if (!pending.isEmpty()) throw missingHeredoc(pending.get(0), false);
                return EOF_TOKEN;
            }
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t') {
                pos++;
            } else if (c == '\\' && pos + 1 < n && src.charAt(pos + 1) == '\n') {
                pos += 2;
            } else if (c == '\r' && pos + 1 < n && src.charAt(pos + 1) == '\n') {
                pos++;
            } else if (c == '#') {
                while (pos < n && src.charAt(pos) != '\n') pos++;
            } else {
                break;
            }
        }
        char c = src.charAt(pos);
        if (c == '\n') {
            pos++;
            readHeredocs();
            return NEWLINE_TOKEN;
        }
        if (c >= '0' && c <= '9') {
            int j = pos;
            while (j < n && Character.isDigit(src.charAt(j))) j++;
            if (j < n && (src.charAt(j) == '>' || src.charAt(j) == '<')) {
                int fd = j - pos > 2 ? 99 : Integer.parseInt(src.substring(pos, j));
                if (fd > 2) throw syntax("file descriptor " + src.substring(pos, j) + " is not supported here — only 0, 1 and 2");
                pos = j;
                return redirect(fd);
            }
        }
        switch (c) {
            case '&':
                if (src.startsWith("&&", pos)) return op("&&");
                if (src.startsWith("&>>", pos)) {
                    pos += 3;
                    return new Token(Type.REDIR, ">>", null, Redirect.BOTH);
                }
                if (src.startsWith("&>", pos)) {
                    pos += 2;
                    return new Token(Type.REDIR, ">", null, Redirect.BOTH);
                }
                return op("&");
            case '|':
                if (src.startsWith("||", pos)) return op("||");
                if (src.startsWith("|&", pos)) return op("|&");
                return op("|");
            case ';':
                return src.startsWith(";;", pos) ? op(";;") : op(";");
            case '(':
                return op("(");
            case ')':
                return op(")");
            case '<', '>':
                return redirect(-1);
            default:
                return new Token(Type.WORD, null, lexWord(), 0);
        }
    }

    private Token op(String op) {
        pos += op.length();
        return new Token(Type.OP, op, null, 0);
    }

    private Token redirect(int fd) {
        if (src.charAt(pos) == '<') {
            int in = fd < 0 ? 0 : fd;
            if (src.startsWith("<<<", pos)) return redir("<<<", 3, in);
            if (src.startsWith("<<-", pos)) return redir("<<-", 3, in);
            if (src.startsWith("<<", pos)) return redir("<<", 2, in);
            if (src.startsWith("<(", pos)) throw syntax("process substitution <(…) is not supported here");
            if (src.startsWith("<&", pos) || src.startsWith("<>", pos)) {
                throw syntax(src.substring(pos, pos + 2) + " is not supported here");
            }
            return redir("<", 1, in);
        }
        int out = fd < 0 ? 1 : fd;
        if (src.startsWith(">(", pos)) throw syntax("process substitution >(…) is not supported here");
        if (src.startsWith(">>", pos)) return redir(">>", 2, out);
        if (src.startsWith(">&", pos)) return redir(">&", 2, out);
        if (src.startsWith(">|", pos)) return redir(">", 2, out);
        return redir(">", 1, out);
    }

    private Token redir(String op, int length, int fd) {
        pos += length;
        return new Token(Type.REDIR, op, null, fd);
    }

    private void readHeredocs() {
        for (Heredoc h : pending) {
            StringBuilder body = new StringBuilder();
            boolean spaced = false;
            while (true) {
                if (pos >= n) throw missingHeredoc(h, spaced);
                int eol = src.indexOf('\n', pos);
                if (eol < 0) eol = n;
                String line = src.substring(pos, eol);
                pos = Math.min(n, eol + 1);
                if (h.stripTabs) line = line.replaceFirst("^\t+", "");
                String bare = line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
                if (bare.equals(h.delimiter)) break;
                if (bare.strip().equals(h.delimiter)) spaced = true;
                body.append(line).append('\n');
            }
            h.body = body.toString();
        }
        pending.clear();
    }

    private static ShellError missingHeredoc(Heredoc h, boolean spaced) {
        return syntax("here-document <<" + h.delimiter + " has no closing line '" + h.delimiter + "'"
                + (spaced ? " — a line had " + h.delimiter + " with spaces around it; the closing line must be exactly "
                + h.delimiter : ""));
    }

    // ── 낱말 ─────────────────────────────────────────────

    private final class Parts {
        final List<Part> parts = new ArrayList<>();
        final StringBuilder lit = new StringBuilder();
        boolean open;
        boolean quoted;

        void lit(String text, boolean q) {
            if (open && quoted != q) flush();
            if (!open) {
                open = true;
                quoted = q;
            }
            lit.append(text);
        }

        void lit(char c, boolean q) {
            lit(String.valueOf(c), q);
        }

        void part(Part p) {
            flush();
            parts.add(p);
        }

        void flush() {
            if (open) {
                parts.add(new Lit(lit.toString(), quoted));
                lit.setLength(0);
                open = false;
            }
        }
    }

    private Word lexWord() {
        Parts b = new Parts();
        while (pos < n) {
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\n' || c == ';' || c == '&' || c == '|' || c == '(' || c == ')'
                    || c == '<' || c == '>' || (c == '\r' && pos + 1 < n && src.charAt(pos + 1) == '\n')) {
                break;
            }
            switch (c) {
                case '\\' -> {
                    if (pos + 1 >= n) {
                        b.lit('\\', false);
                        pos++;
                    } else if (src.charAt(pos + 1) == '\n') {
                        pos += 2;
                    } else {
                        b.lit(src.charAt(pos + 1), true);
                        pos += 2;
                    }
                }
                case '\'' -> {
                    int close = src.indexOf('\'', pos + 1);
                    if (close < 0) throw syntax("unterminated single quote");
                    b.lit(src.substring(pos + 1, close), true);
                    pos = close + 1;
                }
                case '"' -> doubleQuoted(b);
                case '$' -> dollar(b, false);
                case '`' -> backtick(b, false);
                default -> {
                    b.lit(c, false);
                    pos++;
                }
            }
        }
        b.flush();
        return new Word(b.parts);
    }

    private void doubleQuoted(Parts b) {
        pos++;
        b.lit("", true);
        while (true) {
            if (pos >= n) throw syntax("unterminated double quote");
            char c = src.charAt(pos);
            if (c == '"') {
                pos++;
                return;
            }
            if (c == '\\' && pos + 1 < n) {
                char d = src.charAt(pos + 1);
                if (d == '$' || d == '`' || d == '"' || d == '\\') {
                    b.lit(d, true);
                    pos += 2;
                } else if (d == '\n') {
                    pos += 2;
                } else {
                    b.lit('\\', true);
                    pos++;
                }
            } else if (c == '$') {
                dollar(b, true);
            } else if (c == '`') {
                backtick(b, true);
            } else {
                b.lit(c, true);
                pos++;
            }
        }
    }

    private void dollar(Parts b, boolean quoted) {
        if (pos + 1 >= n) {
            b.lit('$', quoted);
            pos++;
            return;
        }
        char d = src.charAt(pos + 1);
        if (d == '(') {
            if (pos + 2 < n && src.charAt(pos + 2) == '(') throw syntax("arithmetic $((…)) is not supported here");
            int close = matchParen(pos + 2);
            String inner = src.substring(pos + 2, close);
            pos = close + 1;
            b.part(new Sub(parse(inner, depth + 1), quoted));
        } else if (d == '{') {
            int close = src.indexOf('}', pos + 2);
            if (close < 0) throw syntax("unterminated ${");
            String name = src.substring(pos + 2, close);
            if (!isName(name)) {
                // 설정 placeholder 꼴(달러·중괄호)을 문자열에 두면 ConfigBindingPolicyTest 가 설정 키로 읽는다.
                throw syntax("variable '" + name + "' is not supported here — only a for loop variable expands");
            }
            pos = close + 1;
            b.part(new Var(name, quoted));
        } else if (d == '\'' && !quoted) {
            ansiC(b);
        } else if (d == '"' && !quoted) {
            pos++;
        } else if (nameStart(d)) {
            int end = pos + 1;
            while (end < n && nameChar(src.charAt(end))) end++;
            b.part(new Var(src.substring(pos + 1, end), quoted));
            pos = end;
        } else if (d == '?') {
            b.part(new Var("?", quoted));
            pos += 2;
        } else if ("#@*$!-0123456789".indexOf(d) >= 0) {
            throw syntax("$" + d + " is not supported here — there are no script arguments; the only variable is a for loop's");
        } else {
            b.lit('$', quoted);
            pos++;
        }
    }

    private void backtick(Parts b, boolean quoted) {
        pos++;
        StringBuilder inner = new StringBuilder();
        while (pos < n) {
            char c = src.charAt(pos);
            if (c == '\\' && pos + 1 < n && "$`\\".indexOf(src.charAt(pos + 1)) >= 0) {
                inner.append(src.charAt(pos + 1));
                pos += 2;
            } else if (c == '`') {
                pos++;
                b.part(new Sub(parse(inner.toString(), depth + 1), quoted));
                return;
            } else {
                inner.append(c);
                pos++;
            }
        }
        throw syntax("unterminated `");
    }

    private void ansiC(Parts b) {
        pos += 2;
        StringBuilder s = new StringBuilder();
        while (pos < n) {
            char c = src.charAt(pos);
            if (c == '\'') {
                pos++;
                b.lit(s.toString(), true);
                return;
            }
            if (c != '\\' || pos + 1 >= n) {
                s.append(c);
                pos++;
                continue;
            }
            char d = src.charAt(pos + 1);
            pos += 2;
            switch (d) {
                case 'n' -> s.append('\n');
                case 't' -> s.append('\t');
                case 'r' -> s.append('\r');
                case 'a' -> s.append('\u0007');
                case 'b' -> s.append('\b');
                case 'e', 'E' -> s.append('\u001b');
                case 'f' -> s.append('\f');
                case 'v' -> s.append('\u000b');
                case '\\', '\'', '"', '?' -> s.append(d);
                case 'x' -> {
                    int end = pos;
                    while (end < n && end < pos + 2 && Character.digit(src.charAt(end), 16) >= 0) end++;
                    if (end == pos) {
                        s.append("\\x");
                    } else {
                        s.append((char) Integer.parseInt(src.substring(pos, end), 16));
                        pos = end;
                    }
                }
                default -> {
                    if (d >= '0' && d <= '7') {
                        int end = pos;
                        while (end < n && end < pos + 2 && src.charAt(end) >= '0' && src.charAt(end) <= '7') end++;
                        s.append((char) Integer.parseInt(d + src.substring(pos, end), 8));
                        pos = end;
                    } else {
                        s.append('\\').append(d);
                    }
                }
            }
        }
        throw syntax("unterminated $'");
    }

    /** {@code start} 는 {@code $(} 바로 다음. 짝이 되는 {@code )} 의 위치. */
    private int matchParen(int start) {
        int level = 1;
        int i = start;
        while (i < n) {
            char c = src.charAt(i);
            if (c == '\\') {
                i += 2;
            } else if (c == '\'') {
                int close = src.indexOf('\'', i + 1);
                if (close < 0) throw syntax("unterminated single quote");
                i = close + 1;
            } else if (c == '"') {
                i = skipDoubleQuoted(i + 1);
            } else if (c == '`') {
                int close = src.indexOf('`', i + 1);
                if (close < 0) throw syntax("unterminated `");
                i = close + 1;
            } else {
                if (c == '(') level++;
                if (c == ')' && --level == 0) return i;
                i++;
            }
        }
        throw syntax("unterminated $(");
    }

    private int skipDoubleQuoted(int i) {
        while (i < n) {
            char c = src.charAt(i);
            if (c == '\\') {
                i += 2;
            } else if (c == '"') {
                return i + 1;
            } else if (c == '$' && i + 1 < n && src.charAt(i + 1) == '(') {
                i = matchParen(i + 2) + 1;
            } else {
                i++;
            }
        }
        throw syntax("unterminated double quote");
    }

    static boolean isName(String s) {
        if (s.isEmpty() || !nameStart(s.charAt(0))) return false;
        for (int i = 1; i < s.length(); i++) {
            if (!nameChar(s.charAt(i))) return false;
        }
        return true;
    }

    private static boolean nameStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
    }

    private static boolean nameChar(char c) {
        return nameStart(c) || (c >= '0' && c <= '9');
    }
}
