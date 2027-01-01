package com.daquv.quvi.service.report;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;

/**
 * Purpose: invariant — 자동 갱신의 허용 창을 읽지 못해 24시간으로 흘려 보낼 때는 그 사실이 기동 때 경고 한 줄로 남는다.
 * 창을 못 읽은 배포는 화면에도 "창 안" 으로 보이므로, 이 줄이 없으면 밤에만 돌 줄 알았던 갱신이 낮에도 소스를 두드린다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 재초기화로 붙인 appender 가 떨어진다.
@Isolated
class ReportAutoRefreshWindowTypoIsLoggedTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(RefreshPolicyStore.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    private static RefreshPolicyStore startedWith(String window) {
        RefreshPolicyStore store = new RefreshPolicyStore(null, 60, 1, 3000, window);
        store.warnIfWindowUnreadable();
        return store;
    }

    private List<String> warnings() {
        return appender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    @Test
    void unreadableWindowIsWarnedAtStartup() {
        for (String typo : List.of("22:00~06:00", "22-6", "밤에만")) {
            appender.list.clear();
            RefreshPolicyStore store = startedWith(typo);

            assertThat(store.withinWindow(LocalTime.of(12, 0)))
                    .as("못 읽은 창은 여전히 막지 않는다 (%s)", typo)
                    .isTrue();
            assertThat(warnings())
                    .as("못 읽은 창 '%s' 은 24시간으로 돈다는 사실과 함께 값이 로그에 남는다", typo)
                    .singleElement(STRING)
                    .contains(typo)
                    .contains("24시간");
        }
    }

    @Test
    void readableOrEmptyWindowLeavesNoWarning() {
        startedWith("22:00-06:00");
        startedWith("");
        startedWith(null);

        assertThat(warnings()).isEmpty();
    }
}
