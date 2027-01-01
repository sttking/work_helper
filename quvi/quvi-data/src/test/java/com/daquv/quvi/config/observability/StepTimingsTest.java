package com.daquv.quvi.config.observability;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 단계 사이에 쌓인 쿼리는 그 단계 몫으로만 잡히고 total 은 전부를 합친다.
 * 누적기가 없는 스레드에서는 시간만 남는다.
 */
class StepTimingsTest {

    private static final long MS = 1_000_000L;

    @Test
    void attributesQueriesToTheStepTheyRanIn() {
        RequestDbStats stats = new RequestDbStats();
        stats.addQuery(5 * MS); // 시작 전 쿼리는 어느 단계에도 들지 않는다

        String summary;
        try (RequestDbStats.Binding binding = RequestDbStats.bind(stats)) {
            StepTimings timings = new StepTimings();
            stats.addQuery(10 * MS);
            stats.addQuery(20 * MS);
            timings.mark("copy");
            stats.addQuery(7 * MS);
            timings.mark("diff");
            timings.mark("events");
            summary = timings.summary();
        }

        assertThat(summary)
                .matches("total \\d+ms\\(db 37ms/3q\\) \\| copy \\d+ms\\(db 30ms/2q\\)"
                        + " \\| diff \\d+ms\\(db 7ms/1q\\) \\| events \\d+ms\\(db 0ms/0q\\)");
    }

    @Test
    void reportsTimeOnlyWithoutABoundAccumulator() {
        try (RequestDbStats.Binding binding = RequestDbStats.bind(null)) {
            StepTimings timings = new StepTimings();
            timings.mark("copy");

            assertThat(timings.summary()).matches("total \\d+ms \\| copy \\d+ms");
        }
    }
}
