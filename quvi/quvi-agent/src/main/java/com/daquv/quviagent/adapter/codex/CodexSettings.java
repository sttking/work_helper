package com.daquv.quviagent.adapter.codex;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * Codex 어댑터의 설정. 어댑터를 켜는 설정이 아니다 — 켜는 조건은 {@code Capabilities}·{@code ServerCapabilities} 의 것이다.
 *
 * @param command app-server 를 띄우는 명령 — 표준입출력으로 JSON-RPC 를 말한다. 사람의 말·신원은 인자에 싣지 않는다
 * @param workDir Codex 의 작업 디렉토리. null 이면 프로세스의 것
 * @param model   null 이면 Codex 의 기본 모델
 * @param effort  null 이면 Codex 의 기본값
 * @param passEnv app-server 에 넘기는 이 프로세스의 환경변수 이름 — 이 목록 밖의 값은 넘기지 않는다
 * @param ownTools 벽 안에서 Codex 가 자기 도구(셸·파일·서브에이전트)로 일한다 — 켜진 thread 는 릴레이와 함께 그것을 쥔다. 벽 밖의 어댑터는 끈다
 */
public record CodexSettings(List<String> command, Path workDir, String model, String effort, Duration requestTimeout,
                            Duration openTimeout, List<String> passEnv, boolean ownTools) {

    public CodexSettings(List<String> command, Path workDir, String model, String effort, Duration requestTimeout,
                         Duration openTimeout, List<String> passEnv) {
        this(command, workDir, model, effort, requestTimeout, openTimeout, passEnv, false);
    }

    public static final List<String> DEFAULT_PASS_ENV = List.of("PATH", "HOME", "LANG", "LC_ALL", "TZ", "TMPDIR",
            "HTTPS_PROXY", "HTTP_PROXY", "NO_PROXY", "https_proxy", "http_proxy", "no_proxy", "NODE_EXTRA_CA_CERTS",
            "SSL_CERT_FILE");

    public CodexSettings {
        command = command == null ? List.of("codex", "app-server") : List.copyOf(command);
        requestTimeout = requestTimeout == null ? Duration.ofSeconds(30) : requestTimeout;
        openTimeout = openTimeout == null ? Duration.ofSeconds(60) : openTimeout;
        passEnv = passEnv == null ? DEFAULT_PASS_ENV : List.copyOf(passEnv);
    }

    /** 벽 안의 설정 — 명령은 오케스트레이터의 이미지에 있는 {@code codex app-server} 다. */
    public CodexSettings inWall() {
        return new CodexSettings(command, Path.of("/work"), model, effort, requestTimeout, openTimeout, passEnv, true);
    }

    public static final CodexSettings DEFAULT = new CodexSettings(null, null, null, null, null, null, null);

    public CodexSettings withCommand(List<String> command) {
        return new CodexSettings(command, workDir, model, effort, requestTimeout, openTimeout, passEnv, ownTools);
    }

    public CodexSettings withModel(String model) {
        return new CodexSettings(command, workDir, model, effort, requestTimeout, openTimeout, passEnv, ownTools);
    }

    public CodexSettings withEffort(String effort) {
        return new CodexSettings(command, workDir, model, effort, requestTimeout, openTimeout, passEnv, ownTools);
    }

    public CodexSettings withWorkDir(Path workDir) {
        return new CodexSettings(command, workDir, model, effort, requestTimeout, openTimeout, passEnv, ownTools);
    }
}
