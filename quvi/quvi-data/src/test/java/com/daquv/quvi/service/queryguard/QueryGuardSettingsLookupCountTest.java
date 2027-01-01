package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToDoubleFunction;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.QueryGuardConnectionSetting;
import com.daquv.quvi.repository.QueryGuardConnectionSettingRepository;

/**
 * Purpose: property — DbSource 별 설정을 묻는 resolver 메서드는 한 번 부를 때 설정 행을 한 번만 읽는다.
 * 게이트는 SQL 실행마다 이 메서드들을 차례로 부르므로, 한 메서드 안의 중복 조회는 판정 하나의 조회 수를 몇 배로 만든다.
 */
class QueryGuardSettingsLookupCountTest {

    private final AtomicInteger lookups = new AtomicInteger();

    private QueryGuardSettingsResolver resolver() {
        QueryGuardConnectionSettingRepository repo = mock(QueryGuardConnectionSettingRepository.class);
        QueryGuardConnectionSetting row = QueryGuardConnectionSetting.builder()
                .dbConnectionId(7L)
                .enabled(true)
                .similarityBlockThreshold(0.7)
                .minSafePoolSize(5)
                .responseTopK(4)
                .executeTimeoutMs(1234)
                .build();
        when(repo.findById(any())).thenAnswer(inv -> {
            lookups.incrementAndGet();
            return Optional.of(row);
        });
        return new QueryGuardSettingsResolver(repo, "02:00", "06:00", 30000, 0.5, 20, 3, 30, 100, 30, "observe");
    }

    private double callOnce(ToDoubleFunction<DbSource> accessor) {
        DbSource conn = new DbSource();
        conn.setId(7L);
        lookups.set(0);
        double value = accessor.applyAsDouble(conn);
        assertThat(lookups).as("설정 행 조회 수").hasValue(1);
        return value;
    }

    @Test
    @DisplayName("DbSource 별 설정 메서드는 호출 한 번에 설정 행을 한 번만 읽고 그 행의 값을 낸다")
    void eachAccessorReadsTheRowOnce() {
        QueryGuardSettingsResolver r = resolver();

        assertThat(callOnce(c -> r.enabledFor(c) ? 1 : 0)).isEqualTo(1);
        assertThat(callOnce(r::similarityBlockThreshold)).isEqualTo(0.7);
        assertThat(callOnce(r::minSafePoolSize)).isEqualTo(5);
        assertThat(callOnce(r::responseTopK)).isEqualTo(4);
        assertThat(callOnce(r::executeTimeoutMsFor)).isEqualTo(1234);
    }
}
