package com.daquv.quvi.config.filter;

import java.util.List;

import com.daquv.quvi.config.observability.RequestDbStats;
import com.daquv.quvi.config.observability.SlowLogProperties;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.annotation.OrderUtils;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-08-25 admin 슬로우. 총 시간만 있는 로그는 "느리다"는 신고와
 * 정보량이 같다. 느린 요청 한 줄에 <b>하위 누적치가 함께</b> 실려야 원인 구간이 갈리므로
 * 판별표의 재료이므로, 그 한 줄의 내용을 잠근다. async 응답(NL2SQL·다운로드)의 줄도 동기 응답과 같은
 * session·workflow·요청 ID 스탬프를 단다.
 *
 * Rule: OBS-A5
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 LoggingSystem 이 logback 을 다시 초기화하며 모든 logger 의 appender 를
// 떼어 낸다 — setUp 에서 붙인 ListAppender 가 로그 직전에 사라지면 줄이 0개로 잡힌다.
@Isolated
class SlowRequestFilterTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(SlowRequestFilter.class);
        appender = new ListAppender<>() {
            @Override
            protected void append(ILoggingEvent event) {
                // MDC 는 읽을 때 가져온다 — 찍힌 순간의 스탬프를 잡아 둔다.
                event.prepareForDeferredProcessing();
                super.append(event);
            }
        };
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void slowRequestLineCarriesTheDbBreakdown() throws Exception {
        SlowRequestFilter filter = new SlowRequestFilter(new SlowLogProperties(true, 0, 0, 0, 0));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/slow");
        MockHttpServletResponse response = new MockHttpServletResponse();

        FilterChain chain = (req, res) -> {
            RequestDbStats stats = RequestDbStats.current();
            assertThat(stats).as("요청 스코프 누적기가 체인 안에서 보여야 한다").isNotNull();
            stats.addQuery(200_000_000L);
            stats.addQuery(30_000_000L);
            stats.addAcquire(5_000_000L);
        };

        filter.doFilter(request, response, chain);

        assertThat(lines()).hasSize(1);
        assertThat(lines().get(0))
                .startsWith("SLOW REQUEST GET /api/slow")
                .contains("status=200")
                .contains("db 230ms/2q max 200ms")
                .contains("acquire 5ms")
                .contains("async=false");
    }

    @Test
    void bindingIsRemovedWhenTheRequestEnds() throws Exception {
        SlowRequestFilter filter = new SlowRequestFilter(new SlowLogProperties(true, 0, 0, 0, 0));

        filter.doFilter(new MockHttpServletRequest("GET", "/api/slow"), new MockHttpServletResponse(),
                (req, res) -> { });

        assertThat(RequestDbStats.current()).isNull();
    }

    @Test
    void fastRequestLeavesNoLine() throws Exception {
        SlowRequestFilter filter = new SlowRequestFilter(new SlowLogProperties(true, 60_000, 0, 0, 0));

        filter.doFilter(new MockHttpServletRequest("GET", "/api/fast"), new MockHttpServletResponse(),
                (req, res) -> { });

        assertThat(lines()).isEmpty();
    }

    @Test
    void aPathEndingInAFileNameIsStillMeasured() throws Exception {
        // quvi-data 는 정적 리소스를 내주지 않는다 — 파일 이름으로 끝나는 경로도 API 요청이라 재야 한다.
        SlowRequestFilter filter = new SlowRequestFilter(new SlowLogProperties(true, 0, 0, 0, 0));

        filter.doFilter(new MockHttpServletRequest("GET", "/v3/document/7/media/figure.png"),
                new MockHttpServletResponse(), (req, res) -> assertThat(RequestDbStats.current()).isNotNull());

        assertThat(lines()).hasSize(1);
        assertThat(lines().get(0)).startsWith("SLOW REQUEST GET /v3/document/7/media/figure.png");
    }

    @Test
    void asyncRequestLineCarriesTheRequestsLogStamp() throws Exception {
        SlowRequestFilter filter = new SlowRequestFilter(new SlowLogProperties(true, 0, 0, 0, 0));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/nl2sql");
        request.setAsyncSupported(true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        new MdcFilter().doFilter(request, response, (req, res) -> filter.doFilter(req, res, (innerReq, innerRes) -> {
            MDC.put("sessionId", "s-1");
            MDC.put("workflowId", "w-1");
            innerReq.startAsync();
        }));
        assertThat(MDC.getCopyOfContextMap()).as("요청 스레드의 스탬프는 비워진 뒤").isNullOrEmpty();

        request.getAsyncContext().complete();

        assertThat(appender.list).hasSize(1);
        ILoggingEvent line = appender.list.get(0);
        assertThat(line.getFormattedMessage()).contains("async=true");
        assertThat(line.getMDCPropertyMap())
                .containsEntry("sessionId", "s-1")
                .containsEntry("workflowId", "w-1")
                .containsEntry(MdcFilter.REQUEST_ID_KEY, response.getHeader(MdcFilter.REQUEST_ID_HEADER));
        assertThat(MDC.getCopyOfContextMap()).as("완료 스레드에 스탬프를 남기지 않는다").isNullOrEmpty();
    }

    @Test
    void anEventStreamThatStaysOpenIsNotASlowRequest() throws Exception {
        SlowRequestFilter filter = new SlowRequestFilter(new SlowLogProperties(true, 0, 0, 0, 0));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sse/console");
        request.setAsyncSupported(true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> {
            res.setContentType("text/event-stream;charset=UTF-8");
            req.startAsync();
        });
        request.getAsyncContext().complete();

        assertThat(appender.list).as("연결이 닫혔다고 느린 요청 줄이 남지 않는다").isEmpty();
    }

    @Test
    void sitsAloneRightAfterTheRequestIdFilter() {
        // 같은 순위의 filter 가 있으면 선후가 bean 등록 순서에 맡겨져, 기동 중 503 이 재지는지가 무관한 수정으로 바뀐다.
        assertThat(OrderUtils.getOrder(SlowRequestFilter.class))
                .isEqualTo(OrderUtils.getOrder(MdcFilter.class) + 1)
                .isLessThan(OrderUtils.getOrder(ReadinessGateFilter.class));
    }

    private List<String> lines() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }
}
