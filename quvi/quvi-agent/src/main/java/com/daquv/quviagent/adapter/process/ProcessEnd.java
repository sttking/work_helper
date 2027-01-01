package com.daquv.quviagent.adapter.process;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quviagent.ops.log.LogSecretMasker;

/**
 * 끝난 프로세스가 남긴 것 — 종료 코드와 표준오류의 마지막 줄들.
 *
 * <p>함정: {@code stderr} 에는 대화의 글이나 비밀값이 섞일 수 있다(app-server 는 자기 로그를 여기에 쓴다). 로그에는
 * {@link #describe} 만 적는다.
 */
public record ProcessEnd(int exitCode, List<String> stderr) {

    /** 통로의 저쪽(사이드카의 attach.ts)이 끝난 까닭을 적는 줄의 머리 — 대화의 글을 싣지 않는다는 약속이다. */
    static final String TOLD = "[session-channel] ";

    // 신호로 끝난 프로세스의 코드는 128 + 신호다 — docker exec 도 컨테이너 안의 것을 그렇게 옮긴다.
    private static final Map<Integer, String> SIGNALS = Map.of(129, "SIGHUP", 130, "SIGINT", 131, "SIGQUIT", 134, "SIGABRT",
            135, "SIGBUS", 137, "SIGKILL", 139, "SIGSEGV", 143, "SIGTERM");
    private static final int LINE_MAX = 300;

    private static final Pattern DOCKER = Pattern.compile(
            "^(?:Error response from daemon: |Error: No such container|OCI runtime exec failed|error during connect: |Cannot connect to the Docker daemon).*");
    // 아래 셋은 뒤에 오는 글이 무엇일지 몰라 앞부분만 남긴다.
    private static final Pattern RUST_PANIC = Pattern.compile("^thread '[^']*' (?:\\(\\d+\\) )?panicked at (?:[\\w./-]+:\\d+:\\d+)?");
    private static final Pattern RUST_LOG = Pattern.compile("^\\S*\\d{2}:\\d{2}:\\d{2}\\S*\\s+(?:ERROR|WARN)\\s+\\w+(?:::\\w+)*");
    private static final Pattern NODE_ERROR = Pattern.compile("^(?:Uncaught )?(?:\\w*Error)(?: \\[\\w+])?(?=:|$)");

    public ProcessEnd {
        stderr = List.copyOf(stderr);
    }

    /**
     * 왜 끝났는지 로그에 적을 한 줄. 프로세스가 끝나기를 {@code wait} 까지 기다린다 — 표준출력은 프로세스보다 먼저 닫힌다.
     */
    public static String describe(SessionProcess process, Duration wait) {
        try {
            process.waitForExit(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        Optional<ProcessEnd> end = process.end();
        return end.map(ProcessEnd::describe).orElse("exit=unknown (its output closed before it ended)");
    }

    /** 종료 코드·신호와, 누가 쓴 어떤 글인지 아는 표준오류 줄. 나머지 줄은 수만 센다. */
    public String describe() {
        List<String> known = new ArrayList<>();
        for (String line : stderr) {
            known(line).ifPresent(known::add);
        }
        int left = stderr.size() - known.size();
        String signal = SIGNALS.get(exitCode);
        return "exit=" + exitCode + (signal == null ? "" : " (" + signal + ")")
                + " stderr=" + known + (left == 0 ? "" : " and " + left + " lines not shown");
    }

    private static Optional<String> known(String line) {
        String text = null;
        if (line.startsWith(TOLD)) {
            text = line.substring(TOLD.length());
        } else if (DOCKER.matcher(line).matches()) {
            text = line;
        } else {
            for (Pattern head : List.of(RUST_PANIC, RUST_LOG, NODE_ERROR)) {
                Matcher m = head.matcher(line);
                if (m.find()) {
                    text = m.group().strip();
                    break;
                }
            }
        }
        return Optional.ofNullable(text).map(LogSecretMasker::mask)
                .map(t -> t.length() <= LINE_MAX ? t : t.substring(0, LINE_MAX) + "…");
    }
}
