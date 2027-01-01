package com.daquv.quvi.exception;

import lombok.Getter;

/** 행마다 사유가 있는 거절 — {@code data} 가 오류 응답의 data 로 나가 화면이 행별 사유를 그린다. */
@Getter
public class RejectedRowsException extends BusinessException {

    private final transient Object data;

    public RejectedRowsException(ExceptionMessage exceptionMessage, Object data) {
        super(exceptionMessage);
        this.data = data;
    }

    public RejectedRowsException(ExceptionMessage exceptionMessage, String detail, Object data) {
        super(exceptionMessage, detail);
        this.data = data;
    }
}
