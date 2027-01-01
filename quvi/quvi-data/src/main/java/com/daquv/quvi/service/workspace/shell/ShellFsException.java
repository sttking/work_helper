package com.daquv.quvi.service.workspace.shell;

import java.io.IOException;

/** {@link ShellFs} 의 거절 — message 가 agent 에게 그대로 보인다. 호스트 경로를 싣지 않는다. */
public class ShellFsException extends IOException {

    public ShellFsException(String message) {
        super(message);
    }
}
