package com.daquv.quvi.service.workspace.shell;

/** 한도를 넘은 run 을 통째로 멈춘다 — 다음 명령으로 넘어가지 않는다(반복문이 같은 한도를 N 번 치지 않게). */
final class ShellLimitException extends RuntimeException {

    private final int status;

    ShellLimitException(String message, int status) {
        super(message, null, false, false);
        this.status = status;
    }

    int status() {
        return status;
    }
}
