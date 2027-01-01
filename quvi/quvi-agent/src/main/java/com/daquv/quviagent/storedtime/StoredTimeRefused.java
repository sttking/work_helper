package com.daquv.quviagent.storedtime;

/** 저장된 시각을 옮기지 않았다 — 아무것도 바뀌지 않았고, 글이 까닭과 할 일을 말한다. */
public class StoredTimeRefused extends RuntimeException {

    StoredTimeRefused(String message) {
        super(message);
    }

    StoredTimeRefused(String message, Throwable cause) {
        super(message, cause);
    }
}
