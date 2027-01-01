package com.daquv.quvi.service.document;

import java.io.IOException;
import java.sql.SQLException;
import java.util.StringJoiner;

/**
 * 문서를 읽지 못한 실패와 그 갈래. 메시지에는 Document Key·Document Query 이름·Operator 가 실려 log 와 문장 상태로만
 * 가고, agent 에는 갈래만 넘어간다.
 */
public class DocumentReadFailure extends IOException {

    public enum Kind {
        /** 이 문서를 낸 문장이 active main 에 없다 — 사람이 되살리기 전에는 계속 실패한다. */
        WITHDRAWN,
        /** 문장의 본문이 비었거나, 읽기 전용이 아니거나, DB Source 가 풀리지 않는다. */
        STATEMENT,
        /** Operator 가 없거나 더 이상 유효하지 않다. */
        OPERATOR,
        /** 문장이 이 키의 행을 내지 않았다 — 사라졌는지는 열거만 판정한다. */
        NO_ROW,
        /** 같은 Document Key 의 행이 둘 이상이다. */
        DUPLICATE_KEY,
        /** Query Guard 가 이 읽기를 운영 DB 에 무겁다고 판정해 고객 DB 로 보내지 않았다. */
        QUERY_GUARD,
        // 권한 거부·문장 오류·연결 장애를 벤더 중립으로 가를 수 없어 하나로 둔다.
        CUSTOMER_DB
    }

    private final Kind kind;

    public DocumentReadFailure(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public DocumentReadFailure(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    // 고객 DB 의 거부 원문은 문장 조각과 조건 값을 되풀이한다 — 원문은 문장 상태로만 가고, log 에는 길이·SQLState·원인 type 만 남긴다.
    static String logSummary(Throwable e) {
        SQLException sqlError = null;
        StringJoiner causes = new StringJoiner("<");
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            causes.add(t.getClass().getSimpleName());
            if (sqlError == null && t instanceof SQLException se) {
                sqlError = se;
            }
        }
        return "원문 생략 (kind=" + (e instanceof DocumentReadFailure failure ? failure.kind() : null)
                + ", chars=" + (e.getMessage() == null ? 0 : e.getMessage().length())
                + ", sqlState=" + (sqlError == null ? null : sqlError.getSQLState())
                + ", vendorCode=" + (sqlError == null ? null : sqlError.getErrorCode())
                + ", causes=" + causes + ")";
    }
}
