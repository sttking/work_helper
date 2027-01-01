package com.daquv.quvi.config.bootstrap;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-09-01 dev. SL Branch 생성이 NonUniqueObjectException 으로 실패했다
 * (PromptMain#15904631 이 사본과 같은 id 로 채번됨). {@code SequenceSyncRunner} 의 보정 판정이
 * "여유가 increment 미만인가"였고, 건강한 DB 의 정상 상태(= 실행 중인 인스턴스가 블록의 남은 몫을
 * 들고 있는 상태)가 항상 그 조건을 만족해 기동마다 RESTART 가 돌았다. 인스턴스가 둘 이상이면
 * 그 RESTART 가 상대가 이미 받아 든 미발급 구간을 다시 발급한다.
 *
 * <p>여기서 잠그는 주장: 보정은 "다음에 발급될 id 의 하한이 MAX(PK) 이하일 때"만 돈다.
 */
class SequenceSyncGuardTest {

    private static final long INCREMENT = 50;

    private static boolean needsSyncPostgres(long maxId, long lastValue, boolean isCalled) {
        return maxId >= SequenceSyncRunner.lowestFutureIdPostgres(lastValue, isCalled, INCREMENT);
    }

    private static boolean needsSyncOracle(long maxId, long lastNumber, long cacheSize) {
        return maxId >= SequenceSyncRunner.lowestFutureIdOracle(lastNumber, cacheSize, INCREMENT);
    }

    // ── PostgreSQL ──

    @Test
    void runningInstanceHoldingRestOfItsBlock_isNotBehind() {
        // 사고 당시 상태: last_value - MAX(id) = 48. 블록 [maxId-1, maxId+48] 중 maxId 까지 씀.
        long maxId = 15_904_631L;
        assertThat(needsSyncPostgres(maxId, maxId + 48, true)).isFalse();
        // 블록을 딱 맞게 소진한 경계도 정상 — 다음 블록은 [maxId+1, maxId+50] 이다.
        assertThat(needsSyncPostgres(maxId, maxId, true)).isFalse();
    }

    @Test
    void sequenceBehindData_isBehind() {
        // 데이터 이관 후: 시퀀스는 그대로인데 row 만 앞서 있다.
        assertThat(needsSyncPostgres(10_000L, 500L, true)).isTrue();
        // 다음 블록 [9_951, 10_000] 이 maxId 를 정확히 덮는 경계.
        assertThat(needsSyncPostgres(10_000L, 9_950L, true)).isTrue();
        assertThat(needsSyncPostgres(10_000L, 10_000L, true)).isFalse();
    }

    @Test
    void restartedSequence_countsAWholeBlockBelowLastValue() {
        // is_called=false 면 다음 nextval 이 last_value 를 그대로 돌려주고,
        // PooledOptimizer 는 그것을 블록 상한으로 삼는다 → 하한은 last_value - 49.
        long lastValue = 10_050L;
        assertThat(needsSyncPostgres(10_000L, lastValue, false)).isFalse();
        assertThat(needsSyncPostgres(10_001L, lastValue, false)).isTrue();
    }

    @Test
    void restartValueLeavesTheNextBlockAboveExistingRows() {
        // 보정값이 max+increment 인 이유: 그 값으로 RESTART 하면(is_called=false)
        // 다음 블록이 [maxId+1, maxId+50] 이 되어 기존 row 를 덮지 않는다.
        long maxId = 10_000L;
        long restartValue = maxId + INCREMENT;
        assertThat(SequenceSyncRunner.lowestFutureIdPostgres(restartValue, false, INCREMENT))
                .isEqualTo(maxId + 1);
    }

    // ── Oracle ──

    @Test
    void oracleCachedSequence_isNotBehind() {
        // LAST_NUMBER 는 캐시에 올린 값 중 최대라 실제 다음 발급값보다 최대 (cache-1)*increment 크다.
        long maxId = 10_000L;
        assertThat(needsSyncOracle(maxId, maxId + 20 * INCREMENT, 20)).isFalse();
        // NOCACHE 면 LAST_NUMBER 자체가 다음 발급값.
        assertThat(needsSyncOracle(maxId, maxId + INCREMENT, 0)).isFalse();
        assertThat(needsSyncOracle(maxId, maxId, 0)).isTrue();
    }
}
