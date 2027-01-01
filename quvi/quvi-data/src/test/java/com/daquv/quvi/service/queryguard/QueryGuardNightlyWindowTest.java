package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.LocalTime;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.repository.QueryGuardConnectionSettingRepository;

/**
 * Purpose: refactor-safety — 야간 창 설정(start-time/end-time) → 창. 잘못된 설정은 기본 창(02:00~06:00)으로
 * 대신하지 않고 빈 창이 된다 — 그래야 야간 cycle 과 stale sweep 이 함께 선다.
 */
class QueryGuardNightlyWindowTest {

    private static Optional<QueryGuardSettingsResolver.NightlyWindow> window(String start, String end) {
        return new QueryGuardSettingsResolver(mock(QueryGuardConnectionSettingRepository.class),
                start, end, 30000, 0.5, 20, 3, 30, 100, 30, "observe").nightlyWindow();
    }

    @Test
    @DisplayName("HH:MM 두 값이면 그 창과 길이를 낸다(앞뒤 공백 무시)")
    void parsesWindow() {
        QueryGuardSettingsResolver.NightlyWindow w = window(" 01:30", "05:00 ").orElseThrow();

        assertThat(w.start()).isEqualTo(LocalTime.of(1, 30));
        assertThat(w.end()).isEqualTo(LocalTime.of(5, 0));
        assertThat(w.lengthMs()).isEqualTo(12_600_000L);
    }

    @Test
    @DisplayName("형식이 틀리거나 end ≤ start(자정을 넘는 창 포함)면 빈 창이다")
    void invalidWindowIsEmpty() {
        assertThat(window("2am", "06:00")).isEmpty();
        assertThat(window("02:00", "")).isEmpty();
        assertThat(window("06:00", "06:00")).isEmpty();
        assertThat(window("23:00", "02:00")).isEmpty();
    }
}
