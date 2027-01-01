package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportRowsMarkRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.databind.ObjectMapper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 읽다 실패한 행이 몇 개든, 한 페이지 읽기는 WARN 을 한 줄만 남기고,
 * 그 줄은 실패 건수와 어느 칸(entity·dataset·행 칸)의 행인지를 말한다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 LoggingSystem 이 logback 을 다시 초기화하며 붙여 둔 appender 를 떼어 낸다.
@Isolated
class ReportRowFailuresLogOnceTest {

    private static final int CORRUPT = 500;

    private final TextStoreService textStoreService = mock(TextStoreService.class);
    private final TextStoreRepository textStoreRepository = mock(TextStoreRepository.class);
    private final ReportDataStorageService storage =
            new ReportDataStorageService(textStoreService, textStoreRepository, mock(ReportRowsMarkRepository.class),
                    mock(ReportDataSlots.class), new ObjectMapper(), 10_000);

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(ReportDataStorageService.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void corruptRowsOnOnePageLogOneLineNamingTheReport() {
        String entityId = "42";
        Map<String, String> rowJsons = new LinkedHashMap<>();
        for (int r = 0; r < CORRUPT; r++) {
            rowJsons.put("ds:0:row:" + r, "[1, 2");
        }
        when(textStoreService.readBatchMultiField(eq(TextStoreEntityType.CUSTOM_REPORT_DATA), any(), any()))
                .thenReturn(Map.of(entityId, rowJsons));

        ReportDatasetPageDto page = storage.getDatasetPage(42L, 0, 0, 1000);

        assertThat(page.getRows()).hasSize(CORRUPT);
        assertThat(warnings()).singleElement().satisfies(m -> assertThat(m)
                .contains(CORRUPT + "건", "entityType=CUSTOM_REPORT_DATA", "entityId=42", "idx=0"));
    }

    private List<String> warnings() {
        return appender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }
}
