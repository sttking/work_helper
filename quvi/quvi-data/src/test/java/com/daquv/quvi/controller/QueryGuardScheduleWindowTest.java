package com.daquv.quvi.controller;

import com.daquv.quvi.repository.QueryGuardConnectionSettingRepository;
import com.daquv.quvi.service.queryguard.QueryGuardRunService;
import com.daquv.quvi.service.queryguard.QueryGuardScheduleService;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — yml 야간 창 → Schedule 응답. 화면이 받는 일정은 야간 dispatcher 가 쓰는 창이다:
 * 창이 잘못됐으면(자정을 넘는 23:00~05:00 포함) 야간 cycle 이 서지 않으므로 enabled=false 이고 시각을 내지 않는다.
 */
class QueryGuardScheduleWindowTest {

    private static Map<String, Object> schedule(String start, String end) {
        QueryGuardRunService runService = mock(QueryGuardRunService.class);
        when(runService.findPausedCycle()).thenReturn(Optional.empty());
        QueryGuardSettingsResolver resolver = new QueryGuardSettingsResolver(
                mock(QueryGuardConnectionSettingRepository.class),
                start, end, 30000, 0.5, 20, 3, 30, 100, 30, "observe");
        return new QueryGuardScheduleController(runService, mock(QueryGuardScheduleService.class),
                mock(UniverseScopeGuard.class), resolver).getSchedule().getBody().getData();
    }

    @Test
    @DisplayName("올바른 창이면 그 창으로 켜져 있다")
    void validWindowIsReported() {
        Map<String, Object> s = schedule(" 01:30", "05:00 ");

        assertThat(s.get("enabled")).isEqualTo(true);
        assertThat(s.get("startTime")).isEqualTo("01:30");
        assertThat(s.get("endTime")).isEqualTo("05:00");
    }

    @Test
    @DisplayName("자정을 넘거나 형식이 틀린 창이면 꺼져 있고 시각을 내지 않는다")
    void invalidWindowIsReportedAsNotRunning() {
        for (String[] w : new String[][] {{"23:00", "05:00"}, {"2am", "06:00"}}) {
            Map<String, Object> s = schedule(w[0], w[1]);

            assertThat(s.get("enabled")).as("%s~%s", w[0], w[1]).isEqualTo(false);
            assertThat(s.get("startTime")).isNull();
            assertThat(s.get("endTime")).isNull();
        }
    }
}
