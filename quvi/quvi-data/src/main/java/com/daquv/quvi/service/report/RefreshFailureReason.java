package com.daquv.quvi.service.report;

import com.daquv.quvi.exception.RefusedBeforeExecutionException;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.sql.SQLException;
import java.sql.SQLInvalidAuthorizationSpecException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTimeoutException;
import java.sql.SQLTransientConnectionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

/**
 * 자동 갱신 실패를 보고서 소유자와 운영자에게 보일 사유 하나로 접는다.
 *
 * <p>예외 메시지를 그대로 싣지 않는 것이 요점이다 — 드라이버 메시지에는 DB 호스트·포트·계정 같은 내부가
 * 실려 오고, 이 사유는 정책에 저장돼 설정 화면으로 나간다. 원문은 서버 log 에만 남기고(DB 의 거부는
 * 길이·SQLState·원인 type 만), 사유에는 그 log 줄을 찾는 오류 ID 를 붙인다({@link #withErrorId}).
 */
final class RefreshFailureReason {

    static final String TIMEOUT = "the query timed out";
    static final String CONNECTION = "could not connect to the database";
    static final String PERMISSION = "the database denied permission";
    static final String SQL_ERROR = "the database rejected the query";
    static final String DATASET_FAILED = "a dataset could not be run — the server log has the details";
    static final String UNEXPECTED = "unexpected error — the server log has the details";

    private RefreshFailureReason() {
    }

    static String of(Throwable failure) {
        // 실행 전 거절의 사유는 제품이 쓴 문장이고 DB 에 닿지 않았다 — 수동 갱신이 화면에 보이는 것과 같은 문장이다.
        String refused = refusal(failure);
        if (refused != null) return refused;
        if (any(failure, RefreshFailureReason::isTimeout)) return TIMEOUT;
        if (any(failure, RefreshFailureReason::isConnection)) return CONNECTION;
        if (any(failure, RefreshFailureReason::isPermission)) return PERMISSION;
        if (any(failure, t -> t instanceof SQLException)) return SQL_ERROR;
        return UNEXPECTED;
    }

    /**
     * 사유 끝에 오류 ID 를 붙인다 — 실행 전 거절은 소유자가 고칠 문장이라 그대로 둔다.
     * errorId 는 이 실패를 적은 log 줄에 실은 값이어야 한다.
     */
    static String withErrorId(String reason, Throwable failure, String errorId) {
        return refusal(failure) != null ? reason : reason + " (error ID: " + errorId + ")";
    }

    private static String refusal(Throwable failure) {
        RefusedBeforeExecutionException refused = find(failure, RefusedBeforeExecutionException.class);
        return refused != null && refused.getMessage() != null && !refused.getMessage().isBlank()
                ? refused.getMessage() : null;
    }

    private static boolean isTimeout(Throwable t) {
        return t instanceof SQLTimeoutException || t instanceof SocketTimeoutException
                || t instanceof TimeoutException
                // 취소된 문장을 timeout 타입 대신 SQLSTATE 로만 알리는 드라이버가 있다.
                || sqlState(t, "57014") || sqlState(t, "HYT00");
    }

    private static boolean isConnection(Throwable t) {
        return t instanceof SQLNonTransientConnectionException || t instanceof SQLTransientConnectionException
                || t instanceof ConnectException || t instanceof UnknownHostException
                || t instanceof NoRouteToHostException || sqlState(t, "08");
    }

    private static boolean isPermission(Throwable t) {
        return t instanceof SQLInvalidAuthorizationSpecException || sqlState(t, "28") || sqlState(t, "42501");
    }

    private static boolean sqlState(Throwable t, String prefix) {
        return t instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().startsWith(prefix);
    }

    private static boolean any(Throwable failure, Predicate<Throwable> test) {
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (test.test(t)) return true;
        }
        return false;
    }

    private static <T extends Throwable> T find(Throwable failure, Class<T> type) {
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (type.isInstance(t)) return type.cast(t);
        }
        return null;
    }
}
