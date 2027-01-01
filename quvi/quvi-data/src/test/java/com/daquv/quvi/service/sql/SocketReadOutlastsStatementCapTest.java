package com.daquv.quvi.service.sql;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 공유 풀의 socket read 상한은 statement 상한에서 파생되고 그보다 길어서, 상한 안에서 끝날 실행을
 *          끊지 않는다. 드라이버 캡({@code setQueryTimeout})과 watchdog {@code cancel()} 이 먼저 돌 수 있도록 watchdog
 *          시점보다도 늦게 터진다. statement 상한을 끄면(0 이하) socket read 상한도 걸지 않는다.
 * Rule: YJ-Q040
 */
class SocketReadOutlastsStatementCapTest {

    @ParameterizedTest
    @ValueSource(ints = {1, 30, 600, 3_600, 86_400, Integer.MAX_VALUE})
    void outlastsStatementCapAndWatchdog(int queryTimeoutSeconds) {
        long socketReadMs = JdbcTemplateResolver.socketReadTimeoutMs(queryTimeoutSeconds);

        assertThat(socketReadMs).isGreaterThan(queryTimeoutSeconds * 1000L);
        assertThat(socketReadMs)
                .isGreaterThan(((long) queryTimeoutSeconds + SqlExecutor.WATCHDOG_GRACE_SECONDS) * 1000L);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void offWhenStatementCapIsOff(int queryTimeoutSeconds) {
        assertThat(JdbcTemplateResolver.socketReadTimeoutMs(queryTimeoutSeconds)).isZero();
    }
}
