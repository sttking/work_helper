package com.daquv.quviagent.apps;

/** 앱 하나를 받지 못하는 이유 — 메시지는 한 줄이고 가져오기 로그와 API 오류 메시지에 그대로 나간다. 고객 데이터를 담지 않는다. */
public class AppRejectedException extends RuntimeException {

    AppRejectedException(String reason) {
        super(reason);
    }
}
