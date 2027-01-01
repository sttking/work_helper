package com.daquv.quvi.service.sql;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.CompileSqlResult;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-14. 분석기를 만들지 못하면(연결의 db_type 이 빈 경우 등) 읽기 전용 판정을 건너뛰고
 * 문장을 그대로 실행했다. 운영 DB 연결은 읽기 전용이 아니라, 그 연결로 들어온 Gold 의 DELETE 가 DB 에 닿았다.
 *
 * Rule: PX-A5, SX-C3, NR-C11
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 LoggingSystem 이 logback 을 다시 초기화하며 모든 logger 의 appender 를
// 떼어 낸다 — 붙인 ListAppender 가 로그 직전에 사라지면 줄이 0개로 잡힌다.
@Isolated
class SqlReadOnlyGuardTest {

    @Test
    void withoutAnAnalyzerNothingRuns() {
        SqlReadOnlyGuard.Verdict verdict = SqlReadOnlyGuard.check(null, "DELETE FROM t");

        assertThat(verdict.passed()).isFalse();
        // 문장 탓이 아니다 — 야자 야간 실측은 이 둘을 갈라 풀에서 내릴지 건너뛸지 정한다.
        assertThat(verdict.analyzable()).isFalse();
    }

    // 분석기가 던진 예외를 사유 문자열로만 넘기면 고장 난 밤의 로그가 평범한 문장 거부와 구별되지 않았다.
    @Test
    void anAnalyzerCrashIsUnjudgedAndLeavesItsStackInTheLog() {
        SqlAnalysisService crashing = new SqlAnalysisService(null, "postgres") {
            @Override
            public CompileSqlResult compile(String sql) {
                throw new IllegalStateException("analyzer-crash-for-test");
            }
        };
        Logger logger = (Logger) LoggerFactory.getLogger(SqlReadOnlyGuard.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            SqlReadOnlyGuard.Verdict verdict = SqlReadOnlyGuard.check(crashing, "SELECT 1");

            assertThat(verdict.passed()).isFalse();
            assertThat(verdict.analyzable()).isFalse();
            assertThat(appender.list)
                    .filteredOn(e -> e.getThrowableProxy() != null
                            && "analyzer-crash-for-test".equals(e.getThrowableProxy().getMessage()))
                    .singleElement()
                    .satisfies(e -> {
                        assertThat(e.getLevel()).isEqualTo(Level.WARN);
                        assertThat(e.getThrowableProxy().getClassName())
                                .isEqualTo(IllegalStateException.class.getName());
                    });
        } finally {
            logger.detachAppender(appender);
        }
    }
}
