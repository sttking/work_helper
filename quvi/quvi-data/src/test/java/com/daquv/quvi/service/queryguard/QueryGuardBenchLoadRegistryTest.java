package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: refactor-safety — Bench 적재의 진행 상황·중단 손잡이는 화면이 만든 runId 만으로 가르지 않는다. 폴링과 중단은
 * 자기가 지목한 DB Source 의 적재에만 닿고, 아직 열려 있는 runId 로 두 번째 적재를 열면 거부되어 앞 적재는 계속
 * 멈추고 읽을 수 있다.
 */
class QueryGuardBenchLoadRegistryTest {

    @Test
    @DisplayName("다른 DB Source 를 지목한 폴링·중단은 같은 runId 의 적재를 읽지도 멈추지도 못한다")
    void progressAndCancelReachOnlyTheNamedDbSource() {
        QueryGuardBenchLoadRegistry registry = new QueryGuardBenchLoadRegistry();
        registry.open(1L, "load-1", 3);
        registry.step(1L, "load-1", "SELECT 1 FROM a");

        QueryGuardBenchLoadRegistry.Snapshot other = registry.snapshot(2L, "load-1");
        boolean known = registry.cancel(2L, "load-1");

        assertThat(other.found()).isFalse();
        assertThat(other.current()).isNull();
        assertThat(known).isFalse();
        assertThat(registry.isCancelled(1L, "load-1")).isFalse();
    }

    @Test
    @DisplayName("열려 있는 runId 로 다시 열면 거부되고, 앞 적재는 여전히 멈추고 읽을 수 있다")
    void reopeningALoadInFlightIsRefused() {
        QueryGuardBenchLoadRegistry registry = new QueryGuardBenchLoadRegistry();
        registry.open(1L, "load-1", 3);
        registry.step(1L, "load-1", "");

        assertThatThrownBy(() -> registry.open(1L, "load-1", 5)).isInstanceOf(BusinessException.class);
        boolean known = registry.cancel(1L, "load-1");

        assertThat(known).isTrue();
        assertThat(registry.isCancelled(1L, "load-1")).isTrue();
        QueryGuardBenchLoadRegistry.Snapshot snap = registry.snapshot(1L, "load-1");
        assertThat(snap.total()).isEqualTo(3);
        assertThat(snap.done()).isEqualTo(1);
    }

    @Test
    @DisplayName("release 한 runId 는 다시 열 수 있고, 다른 DB Source 는 같은 runId 로 따로 연다")
    void releasedRunIdCanBeReopened() {
        QueryGuardBenchLoadRegistry registry = new QueryGuardBenchLoadRegistry();
        registry.open(1L, "load-1", 3);
        registry.open(2L, "load-1", 4);
        registry.release(1L, "load-1");

        registry.open(1L, "load-1", 5);

        assertThat(registry.snapshot(1L, "load-1").total()).isEqualTo(5);
        assertThat(registry.snapshot(2L, "load-1").total()).isEqualTo(4);
    }
}
