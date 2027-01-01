package com.daquv.quvi.service.sql;

import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;

/**
 * Execute as subject 가 켜진 DB Source 에서 실행 주체로 전환하지 못해 문장을 보내지 않았다. 같은
 * {@link ExceptionMessage#SQL_EXECUTION_FAILED} 로 나가는 DB 의 문장 거절과 타입으로 가른다 — 문장 거절로 읽으면 agent 가
 * 멀쩡한 SQL 을 고쳐 다시 보낸다.
 */
public class ExecuteAsRefusedException extends RefusedBeforeExecutionException {

    public ExecuteAsRefusedException(String detail) {
        super(ExceptionMessage.SQL_EXECUTION_FAILED, detail);
    }

    public ExecuteAsRefusedException(String detail, Throwable cause) {
        super(ExceptionMessage.SQL_EXECUTION_FAILED, detail, cause);
    }
}
