package com.daquv.quviagent.sandbox;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * {@code docker} 실행 파일을 부른다. 도커 클라이언트의 환경은 접속에 필요한 것만 이어받는다 — 이 JVM 의 나머지 환경(키·토큰)은
 * 클라이언트에도 컨테이너에도 가지 않는다.
 */
public final class CliDocker implements Docker {

    // 클라이언트가 데몬을 찾는 데 쓰는 것. 이름이 이 목록에 없으면 이어받지 않는다.
    private static final List<String> CLIENT_ENV = List.of("PATH", "HOME", "DOCKER_HOST", "DOCKER_CONFIG",
            "DOCKER_CONTEXT", "DOCKER_TLS_VERIFY", "DOCKER_CERT_PATH", "XDG_RUNTIME_DIR");

    private static final int STDERR_CHARS = 64 * 1024;

    private final String binary;
    private final DockerConnection connection;

    public CliDocker(String binary) {
        this(binary, DockerConnection.local());
    }

    public CliDocker(String binary, DockerConnection connection) {
        this.binary = binary;
        this.connection = connection;
    }

    /** 도커 클라이언트 프로세스의 환경 — 접속에 필요한 것만 이어받고, 설정이 말한 연결이 이긴다. */
    @Override
    public Map<String, String> clientEnv() {
        Map<String, String> env = new LinkedHashMap<>();
        for (String name : CLIENT_ENV) {
            String value = System.getenv(name);
            if (value != null) {
                env.put(name, value);
            }
        }
        env.putAll(connection.env());
        return env;
    }


    @Override
    public DockerResult run(List<String> args, Duration timeout) throws IOException {
        return call(args, null, timeout, 64 * 1024, true);
    }

    @Override
    public DockerResult exec(List<String> args, String stdin, Duration timeout, int maxOutputChars)
            throws IOException {
        return call(args, stdin, timeout, maxOutputChars, false);
    }

    private DockerResult call(List<String> args, String stdin, Duration timeout, int maxOutputChars, boolean mergeErrors)
            throws IOException {
        Process process = start(args, mergeErrors);
        Thread writer = new Thread(() -> feed(process, stdin), "docker-stdin");
        writer.setDaemon(true);
        writer.start();

        StringBuilder out = new StringBuilder();
        long[] total = {0};
        Thread reader = new Thread(() -> drain(process.getInputStream(), out, total, maxOutputChars), "docker-stdout");
        reader.setDaemon(true);
        reader.start();
        // 섞어 부르면 이 스트림은 처음부터 비어 있다.
        StringBuilder err = new StringBuilder();
        Thread errReader = new Thread(() -> drain(process.getErrorStream(), err, new long[1], STDERR_CHARS), "docker-stderr");
        errReader.setDaemon(true);
        errReader.start();
        try {
            boolean done;
            if (timeout == null || timeout.isZero() || timeout.isNegative()) {
                process.waitFor();
                done = true;
            } else {
                done = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            }
            if (!done) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
            reader.join(5_000);
            errReader.join(5_000);
            String errors;
            synchronized (err) {
                errors = connection.scrub(err.toString());
            }
            synchronized (out) {
                return new DockerResult(done ? process.exitValue() : -1, connection.scrub(out.toString()), total[0],
                        !done, errors);
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while waiting for docker", e);
        }
    }

    @Override
    public DockerResult stream(List<String> args, InputStream stdin, OutputStream stdout, Duration timeout)
            throws IOException {
        Process process = start(args, false);
        AtomicReference<IOException> failure = new AtomicReference<>();
        Thread writer = new Thread(() -> {
            try (OutputStream in = process.getOutputStream()) {
                stdin.transferTo(in);
            } catch (IOException e) {
                // 프로세스가 입력을 다 읽기 전에 끝났다 — 결과는 종료 코드와 표준오류가 말한다.
            }
        }, "docker-stdin");
        writer.setDaemon(true);
        writer.start();

        StringBuilder err = new StringBuilder();
        long[] errTotal = {0};
        Thread errReader = new Thread(() -> drain(process.getErrorStream(), err, errTotal, STDERR_CHARS), "docker-stderr");
        errReader.setDaemon(true);
        errReader.start();
        Thread outReader = new Thread(() -> {
            try (InputStream out = process.getInputStream()) {
                out.transferTo(stdout);
            } catch (IOException e) {
                // 받는 쪽이 거절했다(한도) — 프로세스를 끝내고 호출자에게 알린다.
                failure.set(e);
                process.destroyForcibly();
            }
        }, "docker-stdout");
        outReader.setDaemon(true);
        outReader.start();
        try {
            boolean done = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!done) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
            outReader.join(5_000);
            errReader.join(5_000);
            if (failure.get() != null) {
                throw failure.get();
            }
            synchronized (err) {
                return new DockerResult(done ? process.exitValue() : -1, connection.scrub(err.toString()), errTotal[0],
                        !done);
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while waiting for docker", e);
        }
    }

    private Process start(List<String> args, boolean mergeErrors) throws IOException {
        List<String> command = new ArrayList<>();
        command.add(binary);
        command.addAll(args);
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().clear();
        builder.environment().putAll(clientEnv());
        builder.redirectErrorStream(mergeErrors);
        try {
            return builder.start();
        } catch (IOException e) {
            // 실행 파일의 경로가 글에 실려 나가지 않게 — 원인은 로그가 아니라 호출자의 판단이다.
            throw new IOException("the docker client could not be started", e);
        }
    }

    private static void feed(Process process, String stdin) {
        try (OutputStream in = process.getOutputStream()) {
            if (stdin != null) {
                in.write(stdin.getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            // 프로세스가 입력을 다 읽기 전에 끝났다 — 결과는 종료 코드와 출력이 말한다.
        }
    }

    private static void drain(InputStream stream, StringBuilder out, long[] total, int max) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            char[] buffer = new char[8192];
            for (int n = reader.read(buffer); n >= 0; n = reader.read(buffer)) {
                synchronized (out) {
                    int room = max - out.length();
                    if (room > 0) {
                        out.append(buffer, 0, Math.min(n, room));
                    }
                    total[0] += n;
                }
            }
        } catch (IOException e) {
            // 프로세스가 끝났다.
        }
    }
}
