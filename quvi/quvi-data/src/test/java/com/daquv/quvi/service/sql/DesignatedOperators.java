package com.daquv.quvi.service.sql;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * 담당자 판정 대역 — 테스트가 "그 사람이 아직 있나"를 흉내 내는 자리.
 *
 * <p>실물은 {@code quvi_user} 를 본다. 그 조회를 테스트마다 다시 세우면 담당자 무효를 다루는
 * 테스트가 사용자 저장소의 형상에 묶인다.
 */
public final class DesignatedOperators {

    private DesignatedOperators() {
    }

    /** 누구를 물어도 유효하다 — 담당자가 관심사가 아닌 테스트용. */
    public static DesignatedOperator valid() {
        DesignatedOperator operator = mock(DesignatedOperator.class);
        lenient().when(operator.rejectionFor(any())).thenReturn(null);
        lenient().when(operator.isValid(any())).thenReturn(true);
        return operator;
    }

    /** 누구를 물어도 무효다 — 멈춤이 관심사인 테스트용. */
    public static DesignatedOperator gone(String reason) {
        DesignatedOperator operator = mock(DesignatedOperator.class);
        lenient().when(operator.rejectionFor(any())).thenReturn(reason);
        lenient().when(operator.isValid(any())).thenReturn(false);
        return operator;
    }
}
