package com.daquv.quvi.service.eval;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 저장된 채점 결과를 읽다 깨진 값을 만나면 그 결과(resultId)와 필드를 밝힌 WARN 을 남기되, 값은
 * 로그에 남기지 않는다. 결과 행은 민감 컬럼을 거친 값을 복호화한 것이라, 파서 예외 문구가 인용하는 토큰이 곧 셀 값이다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
class EvalRunServiceUnparsedResultLogTest extends BaseIntegrationTest {

    private static final String CELL = "CELLVALUE7781";

    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EvalRunService evalRunService;
    @Autowired private TextStoreService textStoreService;

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(EvalRunService.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void corruptStoredResult_warnsNamingResultAndField_withoutTheValue() {
        Long resultId = EvalAnswers.answer(evalRunService, evalRunResultRepository, newRun(), 1, "q",
                EvalComparisonResult.builder().overallPassed(false).resultPassed(false)
                        .goldSql("SELECT 1").predSql("SELECT 1").build()).getId();
        String id = String.valueOf(resultId);
        textStoreService.write(TextStoreEntityType.EVAL_RUN_RESULT, id, EvalRunService.FIELD_GOLD_RESULT,
                "{\"columns\":[],\"rows\":[[" + CELL + "]]}");
        textStoreService.write(TextStoreEntityType.EVAL_RUN_RESULT, id, EvalRunService.FIELD_NORMALIZATIONS,
                "[" + CELL + "]");

        evalRunService.getResultDetail(resultId);

        assertThat(appender.list)
                .filteredOn(e -> e.getLevel() == Level.WARN)
                .extracting(ILoggingEvent::getFormattedMessage)
                .anySatisfy(msg -> assertThat(msg).contains("resultId=" + resultId,
                        EvalRunService.FIELD_GOLD_RESULT))
                .anySatisfy(msg -> assertThat(msg).contains("resultId=" + resultId,
                        EvalRunService.FIELD_NORMALIZATIONS))
                .noneMatch(msg -> msg.contains(CELL));
    }

    private Long newRun() {
        return evalRunRepository.save(EvalRun.builder()
                .startedAt(LocalDateTime.now())
                .label("unparsed-result-log-test")
                .universeId(1L)
                .totalCount(0).passCount(0).failCount(0)
                .status(EvalRunStatus.RUNNING)
                .build()).getId();
    }
}
