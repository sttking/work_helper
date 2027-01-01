package com.daquv.quvi.service.signal;

import com.daquv.quvi.entity.SignalEvent;
import com.daquv.quvi.entity.SignalKind;
import com.daquv.quvi.entity.SignalPolarity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>신호는 사용자가 자기 일을 하다 남긴 것만 세어진다.</b> 두 가지를 잠근다:
 * 무게를 받는 종류는 모두 사용자의 일에서 부수적으로 남은 것이라는 것(검수자의 판정은 신호가 아니다),
 * 그리고 부호가 다른 신호는 서로를 상쇄하지 않는다는 것(긍정 5·부정 2 는 긍정 3 이 아니다).
 *
 * <p>둘째가 특히 조용히 깨진다 — 합산은 언제나 "점수 하나" 라는 편한 형태를 제시하는데,
 * 그 형태에서는 강하게 갈린 turn 과 아무 신호 없는 turn 이 같은 칸에 앉는다.
 *
 * Rule: SG-I16, SG-I17
 */
class SignalPolicyTest {

    private final SignalPolicy policy = new SignalPolicy();

    @Test
    void onlySignalsLeftByUsersInTheirOwnWorkAreWeighed() {
        for (SignalKind kind : SignalKind.values()) {
            if (policy.weightOf(kind) > 0) {
                assertThat(kind.selfBorne())
                        .as("%s 는 사용자의 일에서 남은 신호가 아닌데 무게를 받는다", kind)
                        .isTrue();
            }
        }
    }

    @Test
    void oppositePolaritiesDoNotCancelEachOther() {
        List<SignalEvent> mixed = List.of(
                event(SignalKind.SAVED_SQL),
                event(SignalKind.SAVED_SQL_EDITED));
        List<SignalEvent> positiveOnly = List.of(event(SignalKind.SAVED_SQL));

        assertThat(policy.scoreOf(mixed, SignalPolarity.POSITIVE))
                .isEqualTo(policy.scoreOf(positiveOnly, SignalPolarity.POSITIVE));
        assertThat(policy.scoreOf(mixed, SignalPolarity.NEGATIVE)).isPositive();
        assertThat(policy.scoreOf(positiveOnly, SignalPolarity.NEGATIVE)).isZero();
    }

    private SignalEvent event(SignalKind kind) {
        return SignalEvent.builder()
                .kind(kind)
                .workflowId("wf-1")
                .universeId(1L)
                .userId("user1")
                .build();
    }
}
