package com.daquv.quvi.service.sql;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;

/** 관문이 한 번의 조회로 함께 읽을 수 없는 DB Source 의 table 이 섞였다며 거부한 문장 — 나눌 수 없었던 까닭을 덧붙이는 호출자가 가른다. */
public class CrossSourceRejectedException extends BusinessException {

    public CrossSourceRejectedException(String reason) {
        super(ExceptionMessage.INVALID_INPUT, reason);
    }
}
