package com.daquv.quvi.exception;

/**
 * DB 가 문장 자체를 거부했다(문법·미존재 컬럼·타입) — 같은 {@link ExceptionMessage#SQL_EXECUTION_FAILED} 로 나가는 실행 전
 * 거절(실행 주체 전환·중지·Query Guard)과 가른다. 제품이 짠 문장의 경로는 이것만 서버 사건으로 바꾸고 나머지 거절은 그대로 낸다.
 */
public class StatementRefusedException extends BusinessException {

    public StatementRefusedException(String detail, Throwable cause) {
        super(ExceptionMessage.SQL_EXECUTION_FAILED, detail, cause);
    }
}
