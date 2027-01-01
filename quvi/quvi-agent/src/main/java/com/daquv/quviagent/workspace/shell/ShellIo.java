package com.daquv.quviagent.workspace.shell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import com.daquv.quviagent.workspace.shell.CsvText;

/**
 * 명령 하나가 받는 것 — 인자, stdin, stdout·stderr, 작업 공간. 파일은 {@link #resolve} 를 지난 경로로만 연다
 * (그래야 작업 공간 밖이 막힌다). 긴 반복에서는 {@link #tick} 을 부른다.
 */
public final class ShellIo {

    /** 파일 이름 대신 쓰는 stdin 의 표시 이름. */
    public static final String STDIN_NAME = "(standard input)";

    private final String name;
    private final List<String> args;
    private final String stdin;
    private final ShellWriter stdout;
    private final ShellWriter stderr;
    private final ShellFs fs;
    private final String cwd;
    private final ShellBudget budget;

    ShellIo(String name, List<String> args, String stdin, ShellWriter stdout, ShellWriter stderr, ShellFs fs,
            String cwd, ShellBudget budget) {
        this.name = name;
        this.args = List.copyOf(args);
        this.stdin = stdin;
        this.stdout = stdout;
        this.stderr = stderr;
        this.fs = fs;
        this.cwd = cwd;
        this.budget = budget;
    }

    public String name() {
        return name;
    }

    /** 명령 이름을 뺀 인자 — glob·따옴표가 풀린 뒤. */
    public List<String> args() {
        return args;
    }

    public String stdin() {
        return stdin;
    }

    public ShellWriter stdout() {
        return stdout;
    }

    public ShellWriter stderr() {
        return stderr;
    }

    public ShellFs fs() {
        return fs;
    }

    /** 지금 디렉터리, 정규 경로({@code ""} = 뿌리). */
    public String cwd() {
        return cwd;
    }

    /**
     * agent 가 쓴 경로 → {@link ShellFs} 에 넘길 정규 경로.
     *
     * @throws ShellError 절대 경로, 작업 공간 밖({@code ..}), 역슬래시
     */
    public String resolve(String path) {
        return ShellPaths.resolve(cwd, path);
    }

    /** @throws ShellError 시간 한도를 넘었으면 — 실제로는 run 을 멈추는 예외 */
    public void tick() {
        budget.tick();
    }

    /** stderr 에 {@code 이름: message} 한 줄. */
    public void error(String message) {
        stderr.println(name + ": " + message);
    }

    /**
     * 글 파일 하나({@code -} 는 stdin)를 글로 읽는다.
     *
     * @throws ShellError 없는 파일, 디렉터리, 바이너리(NUL 바이트)
     */
    public String readText(String operand) throws IOException {
        if (operand.equals("-")) return stdin;
        return readTextFile(fs, budget, operand, resolve(operand));
    }

    static String readTextFile(ShellFs fs, ShellBudget budget, String operand, String path) throws IOException {
        byte[] bytes = readBytes(fs, budget, operand, path);
        if (ShellText.binary(bytes)) {
            throw new ShellError(operand + ": binary file — not shown (this shell reads text files only)");
        }
        return decode(budget, bytes);
    }

    byte[] readBytes(String operand, String path) throws IOException {
        return readBytes(fs, budget, operand, path);
    }

    /** 있는 파일의 바이트. 스트림 한도를 넘으면 읽기 전에 run 을 멈춘다. */
    static byte[] readBytes(ShellFs fs, ShellBudget budget, String operand, String path) throws IOException {
        if (!fs.exists(path)) throw new ShellError(operand + ": No such file or directory");
        if (fs.isDirectory(path)) throw new ShellError(operand + ": Is a directory");
        // 바이트 수 ≥ 글자 수 / 4 라 이보다 크면 풀어 보지 않아도 넘는다 — 큰 파일을 힙에 올리기 전에 끊는다.
        long size = fs.size(path);
        if (size > budget.limits().maxStreamChars() * 4) throw budget.tooLarge(size);
        budget.tick();
        return fs.read(path);
    }

    String decode(byte[] bytes) throws IOException {
        return decode(budget, bytes);
    }

    static String decode(ShellBudget budget, byte[] bytes) throws IOException {
        String text = CsvText.decode(bytes);
        budget.checkStream(text.length());
        return text;
    }

    void write(String path, String text) throws IOException {
        fs.write(path, text.getBytes(StandardCharsets.UTF_8));
    }

    ShellBudget budget() {
        return budget;
    }
}
