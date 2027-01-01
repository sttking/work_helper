package com.daquv.quvi.exception;

/**
 * 결과가 DB Source 의 결과 행 상한을 넘었다 — 결과 전체를 거절한다. 문장을 고치면 되는 거절이라 4xx 이고, DB 가 문장을 거부한
 * 것({@link StatementRefusedException})이 아니다.
 */
public class ResultRowCapExceededException extends BusinessException {

    private final long cap;

    public ResultRowCapExceededException(long cap) {
        super(ExceptionMessage.INVALID_INPUT, "This DB Source refuses a result of more than " + cap
                + " rows (result row cap), so no row of it was returned. Narrow the result with conditions or "
                + "aggregate it in the SQL, then run it again.");
        this.cap = cap;
    }

    public long cap() {
        return cap;
    }
}
