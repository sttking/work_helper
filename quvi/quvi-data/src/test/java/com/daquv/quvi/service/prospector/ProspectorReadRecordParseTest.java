package com.daquv.quvi.service.prospector;

import java.util.List;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quvi.dto.prospector.ProspectorReads.Record;
import com.daquv.quvi.dto.prospector.ProspectorReads.Result;
import com.daquv.quvi.util.JsonMappers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 실행 행의 읽기 기록은 Detection 읽기 여부·Scope 탭 집계·읽기 목록·멈춘 읽기의 '왜' 가 모두 한 길로 푼다.
 * 풀지 못한 기록은 어느 길에서도 없는 기록처럼 다뤄지되, 그 실행 행 id 를 담은 WARN 을 남긴다 — 조용히 '읽지 않음' 이 되지 않는다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 ListAppender 가 떨어진다.
@Isolated
class ProspectorReadRecordParseTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(ProspectorReadRecords.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void aCorruptRecordIsEmptyAndLeavesAWarnWithItsRunId() {
        assertThat(ProspectorReadRecords.parseRecord("audit-wf-1", "{not json")).isEmpty();

        assertThat(appender.list).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.WARN);
            assertThat(e.getFormattedMessage()).contains("audit-wf-1");
        });
    }

    @Test
    void aMissingRecordIsEmptyWithoutAWarn() {
        assertThat(ProspectorReadRecords.parseRecord("audit-wf-1", null)).isEmpty();
        assertThat(ProspectorReadRecords.parseRecord("audit-wf-1", " ")).isEmpty();

        assertThat(appender.list).isEmpty();
    }

    @Test
    void aWrittenRecordReadsBack() throws Exception {
        String json = JsonMappers.DEFAULT.writeValueAsString(
                new Record(Result.READ, null, null, List.of(), null, null, 0, true, 0));

        assertThat(ProspectorReadRecords.parseRecord("audit-wf-1", json))
                .hasValueSatisfying(r -> assertThat(r.audit()).isTrue());
        assertThat(appender.list).isEmpty();
    }
}
