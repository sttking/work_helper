package com.daquv.quvi.service.report;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 요청 밖에서 도는 자동 갱신이 실패하면, 설정 화면에 남는 사유는 그 자리에서 만든 오류 ID 를 싣고
 * 같은 ID 가 예외 원문을 남긴 log 줄에 있다. 소유자가 고칠 실행 전 거절은 문장 그대로 남는다.
 *
 * Rule: SS-I8
 */
// log 를 붙잡으므로 옆 클래스와 같이 돌지 않는다 — logback 재초기화가 붙인 appender 를 떨어뜨린다.
@Isolated
class AutoRefreshFailureReasonCarriesErrorIdTest {

    private static final Long REPORT_ID = 7L;
    private static final String OWNER = "user1";
    private static final String RAW = "NullPointerException at internal.Mapper line 42";
    private static final Pattern ERROR_ID = Pattern.compile("\\(error ID: ([0-9a-f-]{36})\\)$");

    private RefreshPolicyStore policyStore;
    private ReportService reportService;
    private ReportAutoRefreshDispatcher dispatcher;
    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        policyStore = new RefreshPolicyStore(new InMemoryAutoRefreshRows(), 60, 1, 3000, "");
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        policyStore.writeReportPolicy(REPORT_ID, seed);

        Report report = Report.builder().userId(OWNER).universeId(1L).title("Monthly sales").build();
        ReflectionTestUtils.setField(report, "reportId", REPORT_ID);
        ReportRepository reports = mock(ReportRepository.class);
        when(reports.findAllById(any())).thenReturn(List.of(report));
        ReportRefreshTargetResolver targetResolver = mock(ReportRefreshTargetResolver.class);
        DbSource target = mock(DbSource.class);
        when(target.getId()).thenReturn(1L);
        when(targetResolver.resolveAll(any())).thenReturn(List.of(target));
        SettingService settingService = mock(SettingService.class);
        when(settingService.universeIdOf(OWNER)).thenReturn(1L);
        reportService = mock(ReportService.class);
        dispatcher = new ReportAutoRefreshDispatcher(reports, policyStore, new ReportWatermarkProbe(null),
                reportService, targetResolver, settingService, mock(DesignatedOperator.class), ReportAutoRefreshAcrossInstancesTest.freeLeases(), Runnable::run,
                Clock.fixed(Instant.parse("2026-09-01T03:00:00Z"), ZoneOffset.UTC));

        logger = (Logger) LoggerFactory.getLogger(ReportAutoRefreshDispatcher.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    private String storedReason() {
        return policyStore.readReportPolicy(REPORT_ID).getLastErrorReason();
    }

    @Test
    void unexpectedFailureReasonCarriesTheIdOfTheLogLineHoldingTheRawText() {
        doThrow(new IllegalStateException(RAW)).when(reportService).refresh(anyLong(), anyString());

        dispatcher.tick();

        String reason = storedReason();
        assertThat(reason).startsWith(RefreshFailureReason.UNEXPECTED).doesNotContain(RAW);
        Matcher id = ERROR_ID.matcher(reason);
        assertThat(id.find()).as("'the server log has the details' 는 찾을 log 줄을 가리켜야 한다: %s", reason).isTrue();
        assertThat(appender.list)
                .as("원문을 남긴 log 줄이 사유와 같은 ID 를 싣는다")
                .anySatisfy(line -> {
                    assertThat(line.getLevel()).isEqualTo(Level.WARN);
                    assertThat(line.getFormattedMessage()).contains(id.group(1));
                    assertThat(line.getThrowableProxy().getMessage()).isEqualTo(RAW);
                });
    }

    @Test
    void refusalBeforeExecutionKeepsItsSentenceWithoutAnId() {
        RefusedBeforeExecutionException refused =
                new RefusedBeforeExecutionException(ExceptionMessage.NOT_AUTHORIZED, "the owner cannot read sales");
        doThrow(refused).when(reportService).refresh(anyLong(), anyString());

        dispatcher.tick();

        assertThat(storedReason())
                .as("소유자가 고칠 거절 문장에 ID 를 붙이면 잡음이다")
                .isEqualTo(refused.getMessage())
                .doesNotContain("error ID");
    }
}
