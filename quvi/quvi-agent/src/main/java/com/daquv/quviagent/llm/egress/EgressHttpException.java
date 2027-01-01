package com.daquv.quviagent.llm.egress;

import java.io.IOException;

/**
 * egress 2xx-체크 경로({@link EgressHttpClient#getJson}/{@code postJson}/{@code postForm})의 비-2xx 응답을
 * <b>status code 를 실어</b> 던진다. {@link IOException} 하위라 기존 {@code catch(IOException)} 호출자는
 * 그대로 동작하고(메시지 포맷도 보존), 상태 분기가 필요한 호출자(예: 외부 원천 소멸 404 판정)만
 * {@link #statusCode()} 를 본다. 상태코드 기반 분기를 쓰는 호출자를 위한 것이다.
 */
public class EgressHttpException extends IOException {

    private final int statusCode;
    private final String body;

    public EgressHttpException(int statusCode, String message) {
        this(statusCode, message, null);
    }

    public EgressHttpException(int statusCode, String message, String body) {
        super(message);
        this.statusCode = statusCode;
        this.body = body;
    }

    /** 비-2xx HTTP status code. */
    public int statusCode() {
        return statusCode;
    }

    /** 응답 본문 그대로 — 없으면 null. 메시지에는 앞부분만 들므로 본문을 따지는 호출자는 이것을 본다. */
    public String body() {
        return body;
    }
}
