package com.daquv.quviagent.adapter.process;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 띄울 프로세스 하나.
 *
 * <p>계약: {@code env} 가 프로세스 환경의 전부다 — 시작하는 쪽의 환경은 이어받지 않는다. 사람의 신원·토큰은 인자에도 환경에도
 * 싣지 않는다.
 *
 * @param workDir 작업 디렉토리. null 이면 시작하는 쪽의 것
 */
public record ProcessSpec(List<String> command, Map<String, String> env, Path workDir) {

    public ProcessSpec {
        if (command == null || command.isEmpty()) {
            throw new IllegalArgumentException("command 가 필요하다");
        }
        command = List.copyOf(command);
        env = env == null ? Map.of() : Map.copyOf(env);
    }

    /** 환경의 값은 로그에 나가지 않게 한다 — 이름만 보인다. */
    @Override
    public String toString() {
        return "ProcessSpec[command=" + command + ", env=" + env.keySet() + ", workDir=" + workDir + "]";
    }
}
