package com.daquv.quvi.service.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Purpose: invariant — 에이전트가 저장한 보고서를 계정에 여는 데 실패하거나 앞 보고서를 덮어쓰지 못해 새로 만들 때, 모델에 가는
 * 표시(shareFailed·replaced)만 남기지 않고 보고서 id·Trigger id 와 원인을 로그에 남긴다. 운영자가 찾을 단서가 그 줄뿐이다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 재초기화로 붙인 appender 가 떨어진다.
@Isolated
class AgentReportServiceLogsSwallowedFailuresTest {

    private static final String OWNER = "owner";
    private static final Long UNIVERSE = 7L;
    private static final String TRIGGER = "trigger-1";

    private final ReportService reportService = mock(ReportService.class);
    private final ReportCrudService crud = mock(ReportCrudService.class);
    private final ReportAgentMark mark = mock(ReportAgentMark.class);
    private final SettingService settings = mock(SettingService.class);
    private final Map<String, Object> draft = Map.of("suggested_title", "t", "view_draft_id", "d");
    private AgentReportService service;
    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        service = new AgentReportService(reportService, crud, mark, new PublicBaseUrl("https://q.example"), settings);
        when(settings.universeIdOf(OWNER)).thenReturn(UNIVERSE);
        when(crud.memberIds(UNIVERSE)).thenReturn(Set.of(OWNER, "u2"));
        when(reportService.draftView(any(), eq(OWNER))).thenReturn(Map.of("template_source", "{}"));
        logger = (Logger) LoggerFactory.getLogger(AgentReportService.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void aFailedOpeningIsLoggedWithTheReportTheTriggerAndTheCause() {
        when(reportService.saveWithBookmark(any(), eq(OWNER)))
                .thenReturn(CompletableFuture.completedFuture(Map.of("reportId", 55L, "title", "t")));
        when(crud.shareToUsersAdding(anyLong(), any(), any())).thenThrow(new IllegalStateException("text store down"));

        assertThat(service.save(OWNER, TRIGGER, draft, false, List.of("u2")).shareFailed()).isTrue();

        assertThat(appender.list).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.WARN);
            assertThat(e.getFormattedMessage()).contains("55").contains(TRIGGER);
            assertThat(e.getThrowableProxy().getMessage()).contains("text store down");
        });
    }

    @Test
    void anOverwriteThatIsGivenUpIsLoggedWithTheReportTheTriggerAndTheCause() {
        when(mark.latestOf(TRIGGER)).thenReturn(44L);
        when(crud.requireWritable(eq(44L), any())).thenThrow(new BusinessException(ExceptionMessage.NOT_FOUND));
        when(reportService.saveWithBookmark(any(), eq(OWNER)))
                .thenReturn(CompletableFuture.completedFuture(Map.of("reportId", 56L, "title", "t")));

        assertThat(service.save(OWNER, TRIGGER, draft, true, null).replaced()).isFalse();

        assertThat(appender.list).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.WARN);
            assertThat(e.getFormattedMessage()).contains("44").contains(TRIGGER).contains("BusinessException");
        });
    }
}
