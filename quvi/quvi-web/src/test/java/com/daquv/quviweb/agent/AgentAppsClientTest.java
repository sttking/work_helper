package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.unit.DataSize;

import com.daquv.quviweb.apps.AgentAppsUnavailableException;
import com.daquv.quviweb.apps.AppPerson;
import com.daquv.quviweb.apps.AppRegistryController.AppSummary;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * boundary — web_quvi's agent client reads the agent's app list (with who made an app, how widely it is read, whether the
 * caller may change it and when it changed) and the person's marks with the request's own identity, only for a request that
 * carries one; the agent failing is thrown, never read as "none", and it is not asked again for that person for a while
 * while others still are, whereas an identity the agent does not know is no outage.
 */
class AgentAppsClientTest {

    private static final FakeAgent AGENT = start();
    private static final String HASH = "b".repeat(64);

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
    private AgentAppsClient client;

    @BeforeEach
    void fresh() {
        AGENT.personStatus = 200;
        AGENT.personBody = "{\"userId\":\"u1\",\"starred\":\"a\","
                + "\"marks\":[{\"appId\":\"a\",\"pinned\":true,\"openedAt\":\"2026-12-01T00:00:00Z\"},{\"appId\":\"b\",\"pinned\":false,\"openedAt\":null}],"
                + "\"picked\":[\"c\"],\"folders\":[{\"id\":\"f1\",\"name\":\"Work\",\"appIds\":[\"a\",\"zzz\"]}]}";
        AGENT.personCalls.set(0);
        AGENT.personHeaders.set(null);
        AGENT.personRequestLine.set(null);
        AGENT.appsStatus = 200;
        AGENT.appsCalls.set(0);
        client = new AgentAppsClient(new AgentProxySettings(AGENT.url(), DataSize.ofMegabytes(1), 300, 300, 300),
                new ObjectMapper(), clock);
    }

    private static MockHttpServletRequest signedIn() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/apps");
        request.addHeader("Authorization", "Bearer t1");
        request.addHeader("Cookie", "JSESSIONID=x");
        return request;
    }

    @Test
    void thePersonsMarksAreReadWithTheRequestsIdentityAndWithoutItsCookies() {
        AppPerson person = client.personOf(signedIn());

        assertThat(AGENT.personRequestLine.get()).isEqualTo("GET /api/app-person");
        assertThat(AGENT.personHeaders.get()).containsEntry("authorization", "Bearer t1").doesNotContainKey("cookie");
        assertThat(person.userId()).isEqualTo("u1");
        assertThat(person.starred()).isEqualTo("a");
        assertThat(person.marks()).containsExactly(new AppPerson.Mark("a", true, "2026-12-01T00:00:00Z"),
                new AppPerson.Mark("b", false, null));
        assertThat(person.picked()).containsExactly("c");
        assertThat(person.folders()).containsExactly(new AppPerson.Folder("f1", "Work", List.of("a", "zzz")));
    }

    @Test
    void whatTheAgentSaysOfAnAppReadOnlyByRoleAndOfAHiddenOneIsReadAndAbsentMeansNeither() {
        String hash = "a".repeat(64);
        AGENT.appsBody = "{\"items\":[{\"id\":\"x\",\"name\":\"X\",\"bundleHash\":\"" + hash + "\",\"madeBy\":\"u2\",\"byRole\":true},"
                + "{\"id\":\"y\",\"name\":\"Y\",\"bundleHash\":\"" + hash + "\",\"madeBy\":\"u2\"}]}";
        AGENT.personBody = "{\"userId\":\"u1\",\"marks\":[{\"appId\":\"y\",\"pinned\":false,\"hidden\":true},"
                + "{\"appId\":\"x\",\"pinned\":true}],\"picked\":[],\"folders\":[]}";

        assertThat(client.appsFor(signedIn())).extracting(app -> app.byRole()).containsExactly(true, false);
        assertThat(client.personOf(signedIn()).marks()).extracting(AppPerson.Mark::hidden).containsExactly(true, false);
    }

    @Test
    void aPersonWithNoStarOrMarksIsReadAsNoneStarred() {
        AGENT.personBody = "{\"userId\":\"u1\",\"marks\":[],\"picked\":[],\"folders\":[]}";

        AppPerson person = client.personOf(signedIn());

        assertThat(person.userId()).isEqualTo("u1");
        assertThat(person.starred()).isNull();
    }

    @Test
    void aRequestWithoutIdentityIsNotAsked() {
        assertThat(client.personOf(new MockHttpServletRequest("GET", "/api/apps"))).isSameAs(AppPerson.NONE);

        assertThat(AGENT.personCalls.get()).isZero();
    }

    @Test
    void anIdentityTheAgentDoesNotKnowIsNoOutage() {
        AGENT.personStatus = 403;

        assertThat(client.personOf(signedIn())).isSameAs(AppPerson.NONE);
        AGENT.personStatus = 401;
        assertThat(client.personOf(signedIn())).isSameAs(AppPerson.NONE);
        AGENT.personStatus = 200;

        assertThat(client.personOf(signedIn()).userId()).isEqualTo("u1");
        assertThat(AGENT.personCalls.get()).isEqualTo(3);
    }

    private void assertUnread(ThrowingCallable read) {
        assertThatThrownBy(read).isInstanceOf(AgentAppsUnavailableException.class);
    }

    @Test
    void anAgentThatFailsIsNotAskedAgainForThatPersonUntilTheCooldownPasses() {
        AGENT.personStatus = 503;
        assertUnread(() -> client.personOf(signedIn()));

        AGENT.personStatus = 200;
        clock.advance(AgentAppsClient.RETRY_COOLDOWN.minusSeconds(1));
        assertUnread(() -> client.personOf(signedIn()));
        assertUnread(() -> client.appsFor(signedIn()));
        assertUnread(() -> client.rolesOf(signedIn()));
        assertThat(AGENT.personCalls.get()).isEqualTo(1);
        assertThat(AGENT.appsCalls.get()).isZero();

        clock.advance(Duration.ofSeconds(2));
        assertThat(client.personOf(signedIn()).userId()).isEqualTo("u1");
    }

    @Test
    void oneFailedReadDoesNotKeepAnotherPersonFromBeingAskedFor() {
        AGENT.personStatus = 503;
        assertUnread(() -> client.personOf(signedIn()));
        AGENT.personStatus = 200;
        MockHttpServletRequest another = new MockHttpServletRequest("GET", "/api/apps");
        another.addHeader("Authorization", "Bearer t2");

        assertThat(client.personOf(another).userId()).isEqualTo("u1");
    }

    @Test
    void anAnswerThatIsNotJsonFailsTheSameWay() {
        AGENT.personBody = "not json";

        assertUnread(() -> client.personOf(signedIn()));
        assertUnread(() -> client.personOf(signedIn()));

        assertThat(AGENT.personCalls.get()).isEqualTo(1);
    }

    @Test
    void withNoAgentAddressNothingIsAsked() {
        AgentAppsClient none = new AgentAppsClient(new AgentProxySettings("", DataSize.ofMegabytes(1), 300, 300, 300),
                new ObjectMapper(), clock);

        assertThat(none.personOf(signedIn())).isSameAs(AppPerson.NONE);
    }

    @Test
    void theAgentsAppCarriesWhoMadeItHowWidelyItIsReadWhetherTheCallerMayChangeItAndWhenItChanged() {
        AGENT.appsBody = "{\"items\":[{\"id\":\"a\",\"name\":\"A\",\"bundleHash\":\"" + HASH + "\",\"madeBy\":\"u1\","
                + "\"visibility\":\"USERS\",\"editable\":false,\"changedAt\":\"2026-12-02T03:04:05Z\"},"
                + "{\"id\":\"b\",\"name\":\"B\",\"bundleHash\":\"" + HASH + "\"}]}";

        List<AppSummary> apps = client.appsFor(signedIn());

        assertThat(apps).hasSize(2);
        assertThat(apps.get(0).madeBy()).isEqualTo("u1");
        assertThat(apps.get(0).visibility()).isEqualTo("USERS");
        assertThat(apps.get(0).editable()).isFalse();
        assertThat(apps.get(0).changedAt()).isEqualTo("2026-12-02T03:04:05Z");
        assertThat(apps.get(1).madeBy()).isNull();
        assertThat(apps.get(1).visibility()).isNull();
        assertThat(apps.get(1).editable()).isNull();
        assertThat(apps.get(1).changedAt()).isNull();
        assertThat(apps).allMatch(app -> !app.shipped());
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
