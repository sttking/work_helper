package com.daquv.quviagent.adapter.claude;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * Claude 어댑터의 설정. 어댑터를 켜는 설정이 아니다 — 켜는 조건은 {@code Capabilities}·{@code ServerCapabilities} 의 것이다.
 *
 * @param sidecarCommand 사이드카를 띄우는 명령 — 표준입출력으로 wire 를 말하는 프로세스. 사람의 말·신원은 인자에 싣지 않는다
 * @param stateDir       사이드카의 소켓 파일과 로그가 놓이는 디렉토리. 소유자만 드나든다
 * @param workDir        Claude 의 작업 디렉토리. null 이면 사이드카의 것
 * @param model          항상 이름을 댄다. null 이면 계정 플랜의 기본 모델({@code default})
 * @param effort         null 이면 Claude 의 기본값
 * @param passEnv        사이드카에 넘기는 이 프로세스의 환경변수 이름 — 이 목록 밖의 값은 넘기지 않는다
 */
public record ClaudeSettings(List<String> sidecarCommand, Path stateDir, Path workDir, String model, String effort,
                             Duration requestTimeout, Duration openTimeout, List<String> passEnv) {

    public static final List<String> DEFAULT_PASS_ENV = List.of("PATH", "HOME", "LANG", "LC_ALL", "TZ", "TMPDIR",
            "HTTPS_PROXY", "HTTP_PROXY", "NO_PROXY", "https_proxy", "http_proxy", "no_proxy", "NODE_EXTRA_CA_CERTS",
            "SSL_CERT_FILE", "QUVI_CLAUDE_BIN");

    public ClaudeSettings {
        sidecarCommand = sidecarCommand == null ? List.of("node", "sidecar/claude/dist/attach.js")
                : List.copyOf(sidecarCommand);
        stateDir = stateDir == null ? Path.of(System.getProperty("java.io.tmpdir"), "quring-agent-sidecar") : stateDir;
        requestTimeout = requestTimeout == null ? Duration.ofSeconds(30) : requestTimeout;
        openTimeout = openTimeout == null ? Duration.ofSeconds(60) : openTimeout;
        passEnv = passEnv == null ? DEFAULT_PASS_ENV : List.copyOf(passEnv);
    }

    public static final ClaudeSettings DEFAULT = new ClaudeSettings(null, null, null, null, null, null, null, null);

    public ClaudeSettings withModel(String model) {
        return new ClaudeSettings(sidecarCommand, stateDir, workDir, model, effort, requestTimeout, openTimeout, passEnv);
    }

    public ClaudeSettings withEffort(String effort) {
        return new ClaudeSettings(sidecarCommand, stateDir, workDir, model, effort, requestTimeout, openTimeout, passEnv);
    }

    public ClaudeSettings withSidecarCommand(List<String> command) {
        return new ClaudeSettings(command, stateDir, workDir, model, effort, requestTimeout, openTimeout, passEnv);
    }

    public ClaudeSettings withWorkDir(Path dir) {
        return new ClaudeSettings(sidecarCommand, stateDir, dir, model, effort, requestTimeout, openTimeout, passEnv);
    }

    public ClaudeSettings withStateDir(Path dir) {
        return new ClaudeSettings(sidecarCommand, dir, workDir, model, effort, requestTimeout, openTimeout, passEnv);
    }
}
