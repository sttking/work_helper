package com.daquv.quviagent.workspace.fileextract;

/** extractor가 다루지 않는 확장자. 호출 전에 걸러지는 게 정상이라 여기 도달하면 배선 오류다. */
public class UnsupportedFormatException extends RuntimeException {

    public UnsupportedFormatException(String message) {
        super(message);
    }
}
