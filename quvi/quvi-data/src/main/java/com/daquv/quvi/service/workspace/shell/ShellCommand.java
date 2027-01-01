package com.daquv.quvi.service.workspace.shell;

import java.io.IOException;

/**
 * shell 명령 하나. 돌려준 값이 종료 코드다. agent 의 실수는 {@link ShellError} 로 던지거나 {@link ShellIo#error} 로 적고
 * 0 이 아닌 값을 돌려준다.
 */
@FunctionalInterface
public interface ShellCommand {

    int run(ShellIo io) throws IOException;
}
