package com.daquv.quvi.config.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.availability.ApplicationAvailabilityBean;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 기동 이관 중에 온 요청과 종료가 시작된 뒤에 온 새 요청은 둘 다 503 으로 거절되지만, 본문 문장은
 *          기동 중인지 종료 중인지를 가른다. 거절 사유를 잘못 읽으면 운영자가 멈춘 instance 를 기동 쪽에서 찾는다.
 *
 * Rule: DEP-D13
 */
class ReadinessGateTellsStartingFromShuttingDownTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ApplicationAvailabilityBean availability = new ApplicationAvailabilityBean();

    @Test
    void beforeTrafficWasEverAccepted_theRefusalSaysStarting() throws Exception {
        MockHttpServletResponse response = refuse();

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(message(response)).startsWith(ReadinessGateFilter.STARTING);
    }

    @Test
    void afterTrafficWasAcceptedAndThenRefused_theRefusalSaysShuttingDown() throws Exception {
        publish(ReadinessState.ACCEPTING_TRAFFIC);
        publish(ReadinessState.REFUSING_TRAFFIC);

        MockHttpServletResponse response = refuse();

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(message(response)).startsWith(ReadinessGateFilter.SHUTTING_DOWN);
    }

    private void publish(ReadinessState state) {
        availability.onApplicationEvent(new AvailabilityChangeEvent<>(this, state));
    }

    private MockHttpServletResponse refuse() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new ReadinessGateFilter(availability, objectMapper)
                .doFilter(new MockHttpServletRequest("GET", "/api/x"), response, new MockFilterChain());
        return response;
    }

    private String message(MockHttpServletResponse response) throws Exception {
        return objectMapper.readTree(response.getContentAsByteArray()).path("message").asText();
    }
}
