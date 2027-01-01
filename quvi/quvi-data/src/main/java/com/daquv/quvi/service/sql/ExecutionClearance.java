package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbSource;

/**
 * 문장을 고객 DB 로 내보내도 된다는 증표 — Query Guard 판정을 받았거나, 판정하지 않는 이유를 그 자리에서 밝혔다.
 * {@link SqlExecutor} 의 실행 메서드는 이것 없이는 부를 수 없다.
 *
 * <p>구현은 판정({@code QueryGuardGateService.Admission})과 {@link Exemption} 둘뿐이다. 셋째를 더하면 판정을 건너뛰는
 * 길이 이름 없이 하나 더 생긴다 — 패키지가 달라 sealed 로 막지 못해 test 가 막는다.
 */
public interface ExecutionClearance {

    /**
     * 이 증표가 {@code executable} 을 {@code connection} 에서 돌리라고 낸 것인가 — 판정한 글자가 실행문 자신이거나 실행문이 감싼
     * 원문이고, 판정한 DbSource 가 그 연결이다. 판정하지 않는 증표는 늘 참이다.
     */
    boolean covers(ExecutableSql executable, DbSource connection);

    /**
     * 실행을 허락한 근거 한 줄 — 판정이면 판정한 DbSource 와 문장(hash), 면제면 그 이유. 실행기의 log 가 싣는다.
     *
     * <p>함정: 추상 메서드가 둘이라 lambda 로 만들 수 없다. 하나로 줄이면 {@code (sql, conn) -> true} 가 구현 목록 검사에
     * 보이지 않는 셋째 증표가 된다.
     */
    String grounds();
}
