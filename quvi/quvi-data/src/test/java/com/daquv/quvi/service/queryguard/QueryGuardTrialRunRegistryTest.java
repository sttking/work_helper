package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: refactor-safety — 실측의 취소 손잡이는 화면이 만든 runId 만으로 가르지 않는다. 취소는 자기가 지목한
 * DB Source 의 실행에만 닿고, 아직 열려 있는 runId 로 두 번째 실행을 열면 거부되어 앞 실행은 계속 끊을 수 있다.
 */
class QueryGuardTrialRunRegistryTest {

    @Test
    @DisplayName("다른 DB Source 를 지목한 취소는 같은 runId 의 실행을 끊지 않는다")
    void cancelReachesOnlyTheNamedDbSource() {
        QueryGuardTrialRunRegistry registry = new QueryGuardTrialRunRegistry();
        AtomicInteger cancels = new AtomicInteger();
        registry.open(1L, "run-1");
        registry.bind(1L, "run-1", cancels::incrementAndGet);

        QueryGuardTrialRunRegistry.CancelResult other = registry.cancel(2L, "run-1");

        assertThat(other).isEqualTo(new QueryGuardTrialRunRegistry.CancelResult(false, "unknown-run"));
        assertThat(cancels.get()).isZero();
        assertThat(registry.wasCancelled(1L, "run-1")).isFalse();
    }

    @Test
    @DisplayName("열려 있는 runId 로 다시 열면 거부되고, 앞 실행은 여전히 끊을 수 있다")
    void reopeningARunInFlightIsRefused() {
        QueryGuardTrialRunRegistry registry = new QueryGuardTrialRunRegistry();
        AtomicInteger cancels = new AtomicInteger();
        registry.open(1L, "run-1");
        registry.bind(1L, "run-1", cancels::incrementAndGet);

        assertThatThrownBy(() -> registry.open(1L, "run-1")).isInstanceOf(BusinessException.class);
        QueryGuardTrialRunRegistry.CancelResult result = registry.cancel(1L, "run-1");

        assertThat(result).isEqualTo(new QueryGuardTrialRunRegistry.CancelResult(true, "cancelled"));
        assertThat(cancels.get()).isEqualTo(1);
        assertThat(registry.wasCancelled(1L, "run-1")).isTrue();
    }

    @Test
    @DisplayName("release 한 runId 는 다시 열 수 있다")
    void releasedRunIdCanBeReopened() {
        QueryGuardTrialRunRegistry registry = new QueryGuardTrialRunRegistry();
        registry.open(1L, "run-1");
        registry.release(1L, "run-1");

        registry.open(1L, "run-1");
        registry.open(2L, "run-1");
    }
}
