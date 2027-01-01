package com.daquv.quviagent.relay;

/**
 * 릴레이의 감사 출구. 운영 기본은 DB({@link DbAuditLog})이고, 구조화 로그({@link LoggingAuditLog})는 시험·DB 없는 실행용이다.
 *
 * <p>계약: {@link #record} 와 {@link #recorded} 는 던지지 않는다. 항목에는 도구 인자·결과의 글을 싣지 않는다(고객 데이터) — 크기와 코드만.
 */
public interface AuditLog {

    void record(AuditEntry entry);

    /** {@link #record} 와 같되 줄이 남았는지 답한다 — 줄이 없으면 하지 않는 일만 쓴다. 쓰기 실패를 삼키는 출구는 이것을 재정의해야 한다. */
    default boolean recorded(AuditEntry entry) {
        record(entry);
        return true;
    }

    static AuditLog none() {
        return entry -> {
        };
    }
}
