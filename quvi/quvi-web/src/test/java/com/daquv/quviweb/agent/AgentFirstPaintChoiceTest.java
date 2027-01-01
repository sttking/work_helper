package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.unit.DataSize;

import com.daquv.quviweb.apps.FirstPaintChoice;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — a person's choice is read from the agent's settings with the request's own identity, only for a request that
 * carries one; the agent failing is drawn as the deployment's values and is not asked again for a while, whereas an
 * identity the agent does not know is no outage.
 *
 * Rule: UX-I16
 */
class AgentFirstPaintChoiceTest {

    private static final FakeAgent AGENT = start();

    private static FakeAgent start() {
        try {
            return new FakeAgent();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterAll
    static void stop() {
        AGENT.close();
    }

    private final MutableClock clock = new MutableClock();
    private AgentFirstPaintChoice choice;

    @BeforeEach
    void fresh() {
        AGENT.settingsStatus = 200;
        AGENT.settingsBody = "{\"settings\":{\"language\":\"en\"},\"applied\":{\"language\":\"en\",\"theme\":\"dark\"}}";
        AGENT.settingsDelayMs = 0;
        AGENT.settingsCalls.set(0);
        AGENT.settingsHeaders.set(null);
        choice = new AgentFirstPaintChoice(new AgentProxySettings(AGENT.url(), DataSize.ofMegabytes(1), 300, 300, 300),
                new ObjectMapper(), clock);
    }

    private static MockHttpServletRequest signedIn() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
        request.addHeader("Authorization", "Bearer t1");
        request.addHeader("X-Front-Hint", "kept");
        request.addHeader("Cookie", "JSESSIONID=x");
        request.addHeader("Accept", "text/html");
        return request;
    }

    @Test
    void theAppliedValuesComeWithTheRequestsIdentityAndWithoutItsCookies() {
        assertThat(choice.of(signedIn())).isEqualTo(new FirstPaintChoice("en", "dark"));

        assertThat(AGENT.settingsHeaders.get()).containsEntry("authorization", "Bearer t1").containsEntry("x-front-hint", "kept")
                .containsEntry("accept", "application/json").doesNotContainKey("cookie");
    }

    @Test
    void aRequestWithoutIdentityIsNotAsked() {
        assertThat(choice.of(new MockHttpServletRequest("GET", "/"))).isEqualTo(FirstPaintChoice.NONE);

        assertThat(AGENT.settingsCalls.get()).isZero();
    }

    @Test
    void anIdentityTheAgentDoesNotKnowIsDrawnAsBeforeLoginAndAskedAgainNextTime() {
        AGENT.settingsStatus = 401;

        assertThat(choice.of(signedIn())).isEqualTo(FirstPaintChoice.NONE);
        assertThat(choice.of(signedIn())).isEqualTo(FirstPaintChoice.NONE);

        assertThat(AGENT.settingsCalls.get()).isEqualTo(2);
    }

    @Test
    void anAgentThatFailsIsNotAskedAgainUntilTheCooldownPasses() {
        AGENT.settingsStatus = 503;
        assertThat(choice.of(signedIn())).isEqualTo(FirstPaintChoice.NONE);

        AGENT.settingsStatus = 200;
        clock.advance(AgentFirstPaintChoice.RETRY_COOLDOWN.minusSeconds(1));
        assertThat(choice.of(signedIn())).isEqualTo(FirstPaintChoice.NONE);
        assertThat(AGENT.settingsCalls.get()).isEqualTo(1);

        clock.advance(Duration.ofSeconds(2));
        assertThat(choice.of(signedIn())).isEqualTo(new FirstPaintChoice("en", "dark"));
        assertThat(AGENT.settingsCalls.get()).isEqualTo(2);
    }

    @Test
    void anAgentThatAnswersTooSlowlyFailsTheSameWay() {
        AGENT.settingsDelayMs = 1500;

        assertThat(choice.of(signedIn())).isEqualTo(FirstPaintChoice.NONE);
        assertThat(choice.of(signedIn())).isEqualTo(FirstPaintChoice.NONE);

        assertThat(AGENT.settingsCalls.get()).isEqualTo(1);
    }

    @Test
    void anAnswerThatIsNotTheContractFailsTheSameWay() {
        AGENT.settingsBody = "not json";

        assertThat(choice.of(signedIn())).isEqualTo(FirstPaintChoice.NONE);
        assertThat(choice.of(signedIn())).isEqualTo(FirstPaintChoice.NONE);

        assertThat(AGENT.settingsCalls.get()).isEqualTo(1);
    }

    @Test
    void withNoAgentAddressNothingIsAsked() {
        AgentFirstPaintChoice none = new AgentFirstPaintChoice(
                new AgentProxySettings("", DataSize.ofMegabytes(1), 300, 300, 300), new ObjectMapper(), clock);

        assertThat(none.of(signedIn())).isEqualTo(FirstPaintChoice.NONE);
    }

    private static final class MutableClock extends Clock {

        private Instant now = Instant.parse("2026-12-15T00:00:00Z");

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
