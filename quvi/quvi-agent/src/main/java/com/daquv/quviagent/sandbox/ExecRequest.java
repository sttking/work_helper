package com.daquv.quviagent.sandbox;

import java.util.Map;

import com.daquv.quviagent.workspace.shell.ShellCommand;
import com.daquv.quviagent.workspace.shell.ShellLimits;

/**
 * @param userId         작업 공간을 연 사람(대화 소유자)
 * @param limits         해석기는 전부 쓴다. 프로세스 단계는 출력 글자 수와 시간만 쓴다 — 나머지는 컨테이너의 자원 한도가 한다
 * @param commands       해석기가 이 호출에만 더하는 명령(그림을 보이는 {@code view}). 프로세스 단계는 쓰지 않는다 — 컨테이너 안의
 *                       셸은 JVM 의 명령을 부를 수 없다
 */
public record ExecRequest(String userId, String sessionId, String script, ShellLimits limits,
                          Map<String, ShellCommand> commands) {

    public ExecRequest {
        if (userId == null || sessionId == null || limits == null) {
            throw new IllegalArgumentException("userId·sessionId·limits 가 필요하다");
        }
        script = script == null ? "" : script;
        commands = commands == null ? Map.of() : Map.copyOf(commands);
    }

    public ExecRequest(String userId, String sessionId, String script, ShellLimits limits) {
        this(userId, sessionId, script, limits, null);
    }
}
