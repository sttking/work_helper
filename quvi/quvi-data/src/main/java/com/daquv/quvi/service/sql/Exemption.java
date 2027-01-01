package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbSource;

/**
 * Query Guard 판정 없이 고객 DB 로 나가는 실행 — 왜 판정하지 않는지를 부르는 자리에서 밝힌다.
 *
 * <p>면제는 세 범주뿐이다: Query Guard 자신의 측정, 테이블을 읽지 않는 문장, 사람이 승인한 쓰기. 그 밖의 문장은 판정을 받는다 — 막힐 수 있다는
 * 것은 면제의 이유가 아니다. 이유는 문자열 리터럴로 적는다(test 가 본다): 변수로 미루면 판정이 호출 자리 밖으로 옮겨 간다.
 */
public final class Exemption implements ExecutionClearance {

    private final String reason;

    private Exemption(String reason) {
        this.reason = reason;
    }

    public static Exemption because(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Query Guard 판정을 면제하는 실행은 이유를 적어야 합니다.");
        }
        return new Exemption(reason);
    }

    public String reason() {
        return reason;
    }

    @Override
    public boolean covers(ExecutableSql executable, DbSource connection) {
        return true;
    }

    @Override
    public String grounds() {
        return "Exemption[" + reason + "]";
    }

    @Override
    public String toString() {
        return grounds();
    }
}
