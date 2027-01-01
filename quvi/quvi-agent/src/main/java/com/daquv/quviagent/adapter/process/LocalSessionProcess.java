package com.daquv.quviagent.adapter.process;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import lombok.extern.slf4j.Slf4j;

/**
 * 이 머신의 프로세스. 컨테이너·docker 를 쓰지 않는다 — 샌드박스 단계 1 은 같은 인터페이스로 다른 구현을 더한다.
 *
 * <p>계약: 프로세스 환경은 {@link ProcessSpec#env()} 뿐이다. 프로세스가 표준입력을 닫으면 끝나는 것은 아니다 — 세션을 쥔 쪽이 따로
 * 살아 있을 수 있어서, 이 클래스는 통로만 끊는다.
 */
@Slf4j
public final class LocalSessionProcess implements SessionProcess {

    private static final int KEPT_ERRORS = 20;
    private static final Duration STDERR_WAIT = Duration.ofMillis(500);

    private final Process process;
    private final BufferedReader out;
    private final BufferedWriter in;
    private final Thread err;
    // 마지막 몇 줄만 — 지키는 것은 이 객체의 락이 아니라 자기 자신이다.
    private final Deque<String> lastErrors = new ArrayDeque<>();

    private LocalSessionProcess(Process process) {
        this.process = process;
        this.out = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        this.in = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
        this.err = new Thread(this::drainStderr, "session-process-stderr");
        err.setDaemon(true);
        err.start();
    }

    public static SessionProcessLauncher launcher() {
        return LocalSessionProcess::start;
    }

    public static LocalSessionProcess start(ProcessSpec spec) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(spec.command());
        builder.environment().clear();
        builder.environment().putAll(spec.env());
        if (spec.workDir() != null) {
            builder.directory(spec.workDir().toFile());
        }
        return new LocalSessionProcess(builder.start());
    }

    @Override
    public synchronized void writeLine(String line) throws IOException {
        in.write(line);
        in.write('\n');
        in.flush();
    }

    @Override
    public String readLine() throws IOException {
        try {
            return out.readLine();
        } catch (IOException e) {
            // 끝난(또는 끝낸) 프로세스의 스트림은 닫혀 있다 — 읽을 것이 더 없다는 뜻이다.
            if (!process.isAlive()) {
                return null;
            }
            throw e;
        }
    }

    @Override
    public boolean waitForExit(Duration timeout) throws InterruptedException {
        return process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public void destroy() {
        process.destroyForcibly();
    }

    @Override
    public Optional<ProcessEnd> end() {
        if (process.isAlive()) {
            return Optional.empty();
        }
        try {
            // 끝난 뒤에도 표준오류의 끝은 아직 읽는 중일 수 있다. 자식이 물려받아 쥐고 있으면 닫히지 않으므로 잠깐만 기다린다.
            err.join(STDERR_WAIT.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (lastErrors) {
            return Optional.of(new ProcessEnd(process.exitValue(), List.copyOf(lastErrors)));
        }
    }

    // 무엇이 실려 있을지 모르는 글이다 — debug 로만 남기고, 끝난 까닭으로 적을 때는 ProcessEnd 가 가린다.
    private void drainStderr() {
        try (BufferedReader err = new BufferedReader(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
            for (String line = err.readLine(); line != null; line = err.readLine()) {
                log.debug("session process: {}", line);
                synchronized (lastErrors) {
                    if (lastErrors.size() == KEPT_ERRORS) {
                        lastErrors.removeFirst();
                    }
                    lastErrors.addLast(line);
                }
            }
        } catch (IOException e) {
            // 프로세스가 끝났다.
        }
    }
}
