package com.daquv.quvi.config.filter;

import com.daquv.quvi.config.security.CorsProperties;
import com.daquv.quvi.config.security.SessionAuthenticationStrategy;
import com.daquv.quvi.exception.ErrorIdErrorAttributes;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.core.annotation.OrderUtils;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.ServletWebRequest;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 예외 처리기를 거치지 않고 filter 가 직접 쓴 오류 본문도 요청 ID 를 {@code errorId} 로 싣고,
 *          서버 오류(5xx)는 문장 끝에도 그 ID 를 붙이며 거절(4xx)은 문장을 건드리지 않는다. 기동 중 503 을 쓰는 filter 는
 *          요청 ID 를 심는 filter 뒤에 돈다. filter 밖으로 새어 나간 예외가 떨어지는 프레임워크 기본 오류 본문도 MDC 가
 *          비워진 error dispatch 에서 같은 ID 를 싣는다.
 *
 * Rule: SS-I8
 */
class ErrorBodiesOutsideTheHandlersCarryErrorIdTest {

    private static final String REQUEST_ID = "req-1234";

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void seatRequestId() {
        MDC.put(MdcFilter.REQUEST_ID_KEY, REQUEST_ID);
    }

    @AfterEach
    void clear() {
        MDC.clear();
    }

    @Test
    void startupRefusal_carriesTheIdInTheFieldAndAtTheEndOfTheSentence() throws Exception {
        ApplicationAvailability availability = mock(ApplicationAvailability.class);
        when(availability.getReadinessState()).thenReturn(ReadinessState.REFUSING_TRAFFIC);
        MockHttpServletResponse response = new MockHttpServletResponse();

        new ReadinessGateFilter(availability, objectMapper)
                .doFilter(new MockHttpServletRequest("GET", "/api/x"), response, new MockFilterChain());

        JsonNode body = objectMapper.readTree(response.getContentAsByteArray());
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(body.path("errorId").asText()).isEqualTo(REQUEST_ID);
        assertThat(body.path("message").asText()).endsWith("(오류 ID: " + REQUEST_ID + ")");
    }

    @Test
    void readinessGateRunsAfterTheRequestIdIsSeated() {
        assertThat(OrderUtils.getOrder(ReadinessGateFilter.class))
                .isGreaterThan(OrderUtils.getOrder(MdcFilter.class));
    }

    @Test
    void sessionWriteRefusal_carriesTheIdOnlyInTheField() throws Exception {
        CorsProperties cors = new CorsProperties();
        ReflectionTestUtils.setField(cors, "allowedOrigins", List.of("https://portal.customer.example"));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/x/1/delete");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionAuthenticationStrategy.SESSION_USER_ATTRIBUTE, "someone");
        request.setSession(session);
        request.addHeader("Origin", "https://evil.customer.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        new SessionWriteOriginFilter(cors, objectMapper).doFilter(request, response, new MockFilterChain());

        JsonNode body = objectMapper.readTree(response.getContentAsByteArray());
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(body.path("errorId").asText()).isEqualTo(REQUEST_ID);
        assertThat(body.path("message").asText()).isEqualTo("접근 권한이 없습니다.");
    }

    @Test
    void aFilterFailure_leavesTheRequestIdForTheErrorDispatch() {
        MDC.clear();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        request.addHeader(MdcFilter.REQUEST_ID_HEADER, REQUEST_ID);

        assertThatThrownBy(() -> new MdcFilter().doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            throw new IllegalStateException("canonical store down");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(MDC.get(MdcFilter.REQUEST_ID_KEY)).isNull();
        assertThat(request.getAttribute(MdcFilter.REQUEST_ID_KEY)).isEqualTo(REQUEST_ID);
    }

    @Test
    void theFrameworkErrorBody_carriesTheIdInTheFieldAndAtTheEndOfTheSentenceOnErrorDispatch() {
        MDC.clear();
        MockHttpServletRequest request = errorDispatch(500);
        request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("jdbc:internal-host"));

        Map<String, Object> body = new ErrorIdErrorAttributes()
                .getErrorAttributes(new ServletWebRequest(request), ErrorAttributeOptions.defaults());

        assertThat(body).containsEntry("errorId", REQUEST_ID).containsEntry("status", 500);
        assertThat((String) body.get("message")).endsWith("(오류 ID: " + REQUEST_ID + ")").doesNotContain("jdbc");
    }

    @Test
    void theFrameworkErrorBodyOfARefusal_carriesTheIdOnlyInTheField() {
        MDC.clear();

        Map<String, Object> body = new ErrorIdErrorAttributes()
                .getErrorAttributes(new ServletWebRequest(errorDispatch(404)), ErrorAttributeOptions.defaults());

        assertThat(body).containsEntry("errorId", REQUEST_ID).doesNotContainKey("message");
    }

    private static MockHttpServletRequest errorDispatch(int status) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
        request.setAttribute(MdcFilter.REQUEST_ID_KEY, REQUEST_ID);
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, status);
        return request;
    }
}
