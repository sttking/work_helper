package com.daquv.quvi.service.report;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.dto.report.WatermarkTarget;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.sql.DesignatedOperator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 보고서 자동 갱신의 감시 문장을 DB(DB Proxy 포함)가 거부하면, 그 거부 원문은 텍스트 로그에 남지 않는다.
 * 실패 줄에는 소유자에게 보인 오류 ID 와 원문 길이·SQLState·원인 type 만 남고, 거부가 아닌 실패는 예외를 그대로 싣는다.
 *
 * Rule: DM-I6
 */
// log 를 붙잡으므로 옆 클래스와 같이 돌지 않는다 — logback 재초기화가 붙인 appender 를 떨어뜨린다.
@Isolated
class WatermarkProbeFailureLogsNoDbRefusalTextTest {

    private static final Long REPORT_ID = 7L;
    private static final String OWNER = "user1";
    /** DB 가 오류 문구에 되풀이한 Access Rule 의 조건 값 — 로그 어디에도 나오면 안 된다. */
    private static final String FRAGMENT = "ZxqLee";
    private static final String RAW_ERROR = "syntax error at or near \"" + FRAGMENT + "\": WHERE name = '" + FRAGMENT + "'";
    private static final Pattern ERROR_ID = Pattern.compile("\\(error ID: ([0-9a-f-]{36})\\)$");

    private final FederationQueryExecutor federationQueryExecutor = mock(FederationQueryExecutor.class);

    private RefreshPolicyStore policyStore;
    private ReportAutoRefreshDispatcher dispatcher;
    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        policyStore = new RefreshPolicyStore(new InMemoryAutoRefreshRows(), 60, 1, 3000, "");
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        seed.setProbes(List.of(new WatermarkTarget("sales.orders", null)));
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
        dispatcher = new ReportAutoRefreshDispatcher(reports, policyStore,
                new ReportWatermarkProbe(federationQueryExecutor), mock(ReportService.class), targetResolver,
                settingService, mock(DesignatedOperator.class), ReportAutoRefreshAcrossInstancesTest.freeLeases(),
                Runnable::run, Clock.fixed(Instant.parse("2026-09-01T03:00:00Z"), ZoneOffset.UTC));

        logger = (Logger) LoggerFactory.getLogger(ReportAutoRefreshDispatcher.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void aWatchQueryTheDbRefusedLogsItsShapeAndErrorIdButNotItsText() {
        String detail = "Query Execution Failed: " + RAW_ERROR;

        ILoggingEvent line = failureLineOf(new StatementRefusedException(detail, new SQLException(RAW_ERROR, "42601")));

        assertThat(line.getThrowableProxy()).as("stack 은 cause 의 메시지로 원문을 되살린다").isNull();
        assertThat(line.getFormattedMessage())
                .contains("chars=" + detail.length(), "sqlState=42601", "causes=StatementRefusedException<SQLException")
                .doesNotContain(FRAGMENT);
        String reason = policyStore.readReportPolicy(REPORT_ID).getLastErrorReason();
        Matcher id = ERROR_ID.matcher(reason);
        assertThat(id.find()).as("사유가 오류 ID 를 싣는다: %s", reason).isTrue();
        assertThat(line.getFormattedMessage()).contains(id.group(1));
    }

    @Test
    void aRefusalTheDbProxyCarriedIsNotLogged() {
        ILoggingEvent line = failureLineOf(new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED, RAW_ERROR));

        assertThat(line.getThrowableProxy()).isNull();
        assertThat(line.getFormattedMessage()).doesNotContain(FRAGMENT);
    }

    @Test
    void aFailureThatIsNotARefusalKeepsItsStack() {
        ILoggingEvent line = failureLineOf(new IllegalStateException("mapper broke"));

        assertThat(line.getThrowableProxy().getCause().getMessage()).isEqualTo("mapper broke");
    }

    private ILoggingEvent failureLineOf(RuntimeException failure) {
        doThrow(failure).when(federationQueryExecutor)
                .executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());

        dispatcher.tick();

        return appender.list.stream().filter(e -> e.getFormattedMessage().contains("워터마크 측정 실패"))
                .findFirst().orElseThrow();
    }
}
