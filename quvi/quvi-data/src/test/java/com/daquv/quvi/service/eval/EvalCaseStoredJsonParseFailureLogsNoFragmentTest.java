package com.daquv.quvi.service.eval;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quvi.util.JsonMappers;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Eval Case 에 저장된 후속 턴·대체 Gold·Trajectory 기대를 JSON 으로 읽지 못해도 그 값의 어느 조각도
 * 텍스트 로그에 남지 않는다. 그 값은 질문과 Gold SQL 을 싣고 Jackson 의 메시지는 읽지 못한 토큰을 되풀이하므로, 실패 줄에는
 * Eval Case id 와 예외 종류만 남는다.
 *
 * Rule: DM-I6
 */
@Isolated
class EvalCaseStoredJsonParseFailureLogsNoFragmentTest {

    /** JSON 으로 읽을 수 없는 낱말 — Jackson 은 "Unrecognized token 'ZxqKim'" 으로 이 조각을 되풀이한다. */
    private static final String FRAGMENT = "ZxqKim";
    private static final String MALFORMED =
            "[{\"question\":\"이번 달 매출\",\"goldSql\":\"SELECT 1\"}, " + FRAGMENT + "]";

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(EvalCrudService.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void parserMessageCarriesTheFragment() {
        // 파서가 조각을 메시지에 싣지 않게 되면 아래 단언은 아무것도 지키지 않는다 — 그때는 입력을 바꾼다.
        assertThatThrownBy(() -> JsonMappers.DEFAULT.readTree(MALFORMED)).hasMessageContaining(FRAGMENT);
    }

    @Test
    void unreadableFollowUpTurnsLeaveNoFragment() {
        assertThat(EvalCrudService.parseFollowUpTurns(7, MALFORMED)).isEmpty();
        assertFailureLoggedWithoutFragment("followUpTurns 파싱 실패");
    }

    @Test
    void unreadableAlternativeGoldLeavesNoFragment() {
        assertThat(EvalCrudService.parseAltGoldSqls(7, MALFORMED)).isEmpty();
        assertFailureLoggedWithoutFragment("altGoldSqls 파싱 실패");
    }

    @Test
    void unreadableTrajectoryExpectationLeavesNoFragment() {
        assertThat(EvalCrudService.parseTrajectory(7, "{\"tools\": " + FRAGMENT + "}")).isNull();
        assertFailureLoggedWithoutFragment("Trajectory 기대 파싱 실패");
    }

    private void assertFailureLoggedWithoutFragment(String failure) {
        List<String> lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertThat(lines).as("읽지 못한 값의 실패 줄").anyMatch(line -> line.contains(failure) && line.contains("evalCaseId=7"));
        assertThat(lines).noneMatch(line -> line.contains(FRAGMENT));
    }
}
