package com.daquv.quvi.service.sql;

import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * 물리 문장 관문의 테스트 대역 — 읽기 전용 판정(분석기 왕복)만 빼고 원문을 그대로 통과시킨다.
 *
 * <p>근거 문자열은 여전히 요구한다. 그 요구가 이 관문의 존재 이유라, 대역이 그것까지 눅여 주면
 * 근거 없이 권한 축 밖에 선 호출이 테스트를 통과하게 된다.
 */
public final class PhysicalSqlGateways {

    private PhysicalSqlGateways() {
    }

    /**
     * 관문이 문장을 막는 대역.
     *
     * @param blamesStatement 문장 자체가 거부됐는가. {@code false} 는 분석기가 답을 못 준 경우라
     *                        호출자의 처분이 달라야 한다
     */
    public static PhysicalSqlGateway rejecting(String reason, boolean blamesStatement) {
        PhysicalSqlGateway gateway = mock(PhysicalSqlGateway.class);
        SqlReadOnlyGuard.Verdict verdict = blamesStatement
                ? SqlReadOnlyGuard.Verdict.rejected(reason)
                : SqlReadOnlyGuard.Verdict.unjudged(reason);
        lenient().when(gateway.unshaped(anyString(), any(), anyString(), anyString()))
                .thenThrow(new PhysicalSqlGateway.Rejected(verdict));
        lenient().when(gateway.unshaped(anyString(), anyString(), anyString(), any(), anyString(), anyString()))
                .thenThrow(new PhysicalSqlGateway.Rejected(verdict));
        lenient().when(gateway.verdictFor(anyString(), any())).thenReturn(verdict);
        return gateway;
    }

    /** 대역 {@code gateway} 가 statement rule 판정만은 진짜 관문대로 하게 한다 — 이 판정은 문장과 DB Source 만 본다. */
    public static PhysicalSqlGateway judgingStatementRules(PhysicalSqlGateway gateway) {
        PhysicalSqlGateway real = new PhysicalSqlGateway(null, null);
        doAnswer(inv -> {
            real.requireStatementRule(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(gateway).requireStatementRule(anyString(), any());
        return gateway;
    }

    public static PhysicalSqlGateway passthrough() {
        PhysicalSqlGateway gateway = mock(PhysicalSqlGateway.class);
        lenient().when(gateway.unshaped(anyString(), any(), anyString(), anyString())).thenAnswer(inv -> {
            String reason = inv.getArgument(2);
            if (reason == null || reason.isBlank()) {
                throw new IllegalArgumentException(
                        "권한 셰이핑을 거치지 않는 문장은 그 근거를 함께 낸다.");
            }
            return new ExecutableSql(inv.getArgument(0));
        });
        lenient().when(gateway.unshaped(anyString(), anyString(), anyString(), any(), anyString(), anyString()))
                .thenAnswer(inv -> {
                    String reason = inv.getArgument(4);
                    if (reason == null || reason.isBlank()) {
                        throw new IllegalArgumentException(
                                "권한 셰이핑을 거치지 않는 문장은 그 근거를 함께 낸다.");
                    }
                    return new ExecutableSql((String) inv.getArgument(1) + inv.getArgument(0) + inv.getArgument(2));
                });
        lenient().when(gateway.shaped(anyString(), any(), any(), any(), anyString(), any()))
                .thenAnswer(inv -> new PhysicalSqlGateway.Shaped(
                        new ExecutableSql(inv.getArgument(0)), null, false, List.of(), Set.of()));
        return gateway;
    }
}
