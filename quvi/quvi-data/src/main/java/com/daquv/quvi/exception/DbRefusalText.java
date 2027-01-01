package com.daquv.quvi.exception;

import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;

import java.sql.SQLException;
import java.util.StringJoiner;

/**
 * DB(DB Proxy 가 실어 온 것 포함)가 문장을 거부한 원문은 문장 조각과 조건 값을 되풀이한다 — 로그에 원문 대신 실을 모양을 만든다.
 */
public final class DbRefusalText {

    private DbRefusalText() {
    }

    /**
     * 길이·SQLState·vendor code·원인 type 만 담은 한 줄. DB 의 거부가 아니면 null.
     *
     * <p>함정: 이 값을 찍는 줄에 예외를 함께 넘기면 stack 이 cause 의 메시지로 원문을 되살린다.
     */
    public static String loggableShape(Throwable e) {
        boolean refused = false;
        SQLException sqlError = null;
        StringJoiner causes = new StringJoiner("<");
        for (Throwable t = e; t != null; t = next(t)) {
            causes.add(t.getClass().getSimpleName());
            refused |= t instanceof StatementRefusedException
                    || (t instanceof BusinessException be && be.getExceptionMessage() == ExceptionMessage.PROXY_QUERY_FAILED);
            if (sqlError == null && t instanceof SQLException se) {
                sqlError = se;
            }
        }
        if (!refused) return null;
        return "DB 거부 원문 생략 (chars=" + (e.getMessage() == null ? 0 : e.getMessage().length())
                + ", sqlState=" + (sqlError == null ? null : sqlError.getSQLState())
                + ", vendorCode=" + (sqlError == null ? null : sqlError.getErrorCode()) + ", causes=" + causes + ")";
    }

    // 나뉜 문장의 조각을 DB 가 거부한 것은 cause 로 이어져 있지 않다 — 그 안에 든 실패로 건너간다.
    static Throwable next(Throwable t) {
        Throwable next = t instanceof FederationSqlRunner.ExtractionRefused refused ? refused.failure() : t.getCause();
        return next == t ? null : next;
    }
}
