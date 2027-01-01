package com.daquv.quvi.service.workspace.shell;

/**
 * agent 의 실수(없는 파일, 지원하지 않는 옵션, 문법 오류 …). message 는 명령 이름 없이 쓰고, 해석기가 앞에 이름을 붙여
 * 출력에 적는다. 실행은 다음 명령으로 이어진다.
 */
public class ShellError extends RuntimeException {

    private final int status;

    public ShellError(String message) {
        this(message, 1);
    }

    public ShellError(String message, int status) {
        super(message, null, false, false);
        this.status = status;
    }

    /** 잘못 쓴 옵션·인자 — GNU 처럼 종료 코드 2. */
    public static ShellError usage(String message) {
        return new ShellError(message, 2);
    }

    public int status() {
        return status;
    }
}
