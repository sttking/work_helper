package com.daquv.quvi.dto.report;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.report.ReportRefreshSchedule;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 자동 갱신 스케줄 종류의 허용 값은 {@code ScheduleKind} 하나가 진다. 저장 요청은 대소문자·공백을 가리지 않고 읽고 값이 없으면
 * 주기로, 모르는 값은 모른다고 하며, 되읽은 프리셋의 종류 이름은 요청이 받는 이름과 같다(저장→되읽기가 어긋나지 않는다).
 */
class ScheduleKindTest {

    @Test
    void theRequestIsReadLeniently_andAMissingKindIsAnInterval() {
        assertThat(ScheduleKind.of(null)).isEqualTo(ScheduleKind.INTERVAL);
        assertThat(ScheduleKind.of("  weekly ")).isEqualTo(ScheduleKind.WEEKLY);
        assertThat(ScheduleKind.of("cron")).isEqualTo(ScheduleKind.CRON);
    }

    @Test
    void anUnknownKindIsNotGuessed() {
        assertThat(ScheduleKind.of("HOURLY")).isNull();
        assertThat(ScheduleKind.of("")).isNull();
    }

    @Test
    void everyPresetKindTheViewCanReportIsAKindTheRequestAccepts() {
        for (ReportRefreshSchedule.PresetKind preset : ReportRefreshSchedule.PresetKind.values()) {
            assertThat(ScheduleKind.of(preset.name())).as(preset.name()).isNotNull();
        }
        assertThat(Arrays.stream(ScheduleKind.values()).map(Enum::name))
                .containsExactly("INTERVAL", "DAILY", "WEEKLY", "MONTHLY", "CRON");
    }
}
