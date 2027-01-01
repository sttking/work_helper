package com.daquv.quviagent.workspace;

/** 서버의 디스크에 남겨 둘 공간이 모자라 파일을 받지 않는다 — 글이 그대로 사람에게 간다. */
public final class NoRoomException extends IllegalArgumentException {

    NoRoomException() {
        super("The server's storage does not have enough free space for this file. Try again later, or ask your "
                + "administrator to free up space.");
    }
}
