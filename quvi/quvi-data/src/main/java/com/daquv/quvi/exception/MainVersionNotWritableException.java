package com.daquv.quvi.exception;

import lombok.Getter;

/**
 * active main 을 겨눈 쓰기의 거절. 오류 응답이 {@link #CODE} 와 그 main 의 좌표를 싣는다 — 받은 화면은 그 Universe 에
 * Branch 를 판 뒤 같은 쓰기를 Branch 로 다시 보낸다. 무엇이 version 쓰기인지 화면이 짐작하지 않게 판정은 여기 한 곳이다.
 */
@Getter
public class MainVersionNotWritableException extends BusinessException {

    /** wire 의 {@code code} — web_quvi 와 화면이 이 글자로 가른다. 바꾸면 두 곳이 같이 바뀌어야 한다. */
    public static final String CODE = "MAIN_VERSION_NOT_WRITABLE";

    private final Long universeId;
    private final Long versionId;

    public MainVersionNotWritableException(Long universeId, Long versionId) {
        super(ExceptionMessage.MAIN_VERSION_NOT_WRITABLE);
        this.universeId = universeId;
        this.versionId = versionId;
    }
}
