package com.daquv.quviagent.sandbox;

import java.io.IOException;

/** 이 대화의 샌드박스를 지금 쓸 수 없다. 메시지는 모델에게 가므로 호스트의 경로·docker 의 말을 싣지 않는다. */
public class SandboxUnavailableException extends IOException {

    public SandboxUnavailableException(String message) {
        super(message);
    }

    public SandboxUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
