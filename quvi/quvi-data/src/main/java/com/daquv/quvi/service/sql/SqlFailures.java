package com.daquv.quvi.service.sql;

/** 질의 실패 사유를 읽는 사람에게 낼 문구로 옮긴다. */
public final class SqlFailures {

    private SqlFailures() {
    }

    /**
     * 파싱 실패 사유에 <b>어느 단계의 실패인가</b>를 붙인다. 읽는 사람이 제 SQL 을 고치러 가지
     * 않게 하는 것이 목적이다 — 이 실패는 DB 가 아니라 우리 파서가 낸 것이라, 같은 문장이 DB
     * 에서는 멀쩡히 돈다.
     *
     * <p>위치 단서를 함께 의심하게 두는 것도 같은 이유다. 파생 테이블 안에서 멎으면 백트래킹이
     * 좌표를 바깥 첫 항목으로 되돌려 보고해, 멀쩡한 구문이 범인으로 지목된다.
     *
     * @param message 분석기가 준 원문 사유. null 이면 사유 없이 단계만 알린다
     */
    public static String parseFailure(String message) {
        return "SQL 을 구문 트리로 분해하지 못했습니다 - DB 가 낸 오류가 아니라서 DB 에서 직접"
                + " 실행하면 정상일 수 있습니다. 표시된 위치는 실제 원인보다 앞일 수 있습니다"
                + (message == null || message.isBlank() ? "" : ": " + message);
    }
}
