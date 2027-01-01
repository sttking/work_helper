package com.daquv.quviagent.secretcard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.contract.SecretCardApi;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpServer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;

/**
 * invariant — a secret the person typed on a confirmation card, and one the apply issued, are never kept by this server: the
 * value is in no log line (message or stack), in no row of any table (the Audit Log included), in no error answer it
 * gives however the call ends — even when the data server's own failure text echoes it — and in no printed form of the
 * request and answer types. The issued secret is in the one answer that shows it.
 */
@Isolated
@SpringBootTest
@AutoConfigureMockMvc
class SecretCardLeavesNoTraceTest {

    private static final String TYPED = "typed-secret-7f3a91";
    private static final String ISSUED = "issued-secret-c04d52";
    private static final String CARD = "secret-card.eyJqIjoiMSJ9.Ab_c-1";
    private static final String ADA = "Bearer https://idp.example/realm|ada";
    private static final String UNCONNECTED = "Bearer https://idp.example/realm|unconnected";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final FakeDataDoor DATA = new FakeDataDoor();

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        IdentityVerifier testIdentityVerifier() {
            return TestPeople.verifier();
        }

        @Bean
        @Primary
        PersonRuns testPersonRuns() {
            return TestPeople.runs();
        }

        @Bean
        @Primary
        PersonMcpTokens testPersonMcpTokens() {
            return new PersonMcpTokens() {
                @Override
                public String token(String person, URI server) {
                    if ("unconnected".equals(person)) {
                        throw new McpConsentRequired(server.getHost(), TestPeople.CONSENT_URL);
                    }
                    return TestPeople.MINTED + person;
                }
            };
        }

        @Bean
        @Primary
        AttachedServers testAttachedServers() {
            return new AttachedServers(() -> List.of(new McpServer("data", DATA.door(), false, false)));
        }
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Logger root;
    private Level before;

    @BeforeEach
    void capture() {
        DATA.reset();
        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        before = root.getLevel();
        // The DEBUG an operator turns on to diagnose is covered; TRACE is the framework dumping handler arguments whole.
        root.setLevel(Level.DEBUG);
        logs.start();
        root.addAppender(logs);
    }

    @AfterEach
    void release() {
        root.detachAppender(logs);
        root.setLevel(before);
    }

    // 루트 로거는 다른 스레드(세션의 읽기 스레드 등)도 쓴다 — 들여다보는 동안 목록이 바뀌지 않게 appender 의 자물쇠 안에서 복사한다.
    private List<ILoggingEvent> logged() {
        synchronized (logs) {
            return List.copyOf(logs.list);
        }
    }


    @AfterAll
    static void stop() {
        DATA.close();
    }

    private MockHttpServletResponse apply(String auth, String body) throws Exception {
        var request = post("/api/secret-cards/apply").contentType(MediaType.APPLICATION_JSON).content(body);
        if (auth != null) {
            request.header("Authorization", auth);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private static String typed() {
        return "{\"card\":\"" + CARD + "\",\"secrets\":{\"password\":\"" + TYPED + "\"}}";
    }

    private void assertNoTrace() {
        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : logged()) {
            lines.add(event.getFormattedMessage());
            lines.add(String.valueOf(event.getArgumentArray() == null ? "" : List.of(event.getArgumentArray())));
            if (event.getThrowableProxy() != null) {
                lines.add(ThrowableProxyUtil.asString(event.getThrowableProxy()));
            }
        }
        assertThat(String.join("\n", lines)).doesNotContain(TYPED).doesNotContain(ISSUED);
        assertThat(everyRow()).doesNotContain(TYPED).doesNotContain(ISSUED);
    }

    // Every table of the test database, the Audit Log and the text store among them.
    private String everyRow() {
        StringBuilder rows = new StringBuilder();
        for (String table : jdbc.queryForList("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES"
                + " WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_TYPE = 'BASE TABLE'", String.class)) {
            for (Map<String, Object> row : jdbc.queryForList("SELECT * FROM \"" + table + "\"")) {
                rows.append(row).append('\n');
            }
        }
        return rows.toString();
    }

    private static void assertNoValueIn(MockHttpServletResponse response) throws Exception {
        assertThat(response.getContentAsString()).doesNotContain(TYPED).doesNotContain(ISSUED);
    }

    @Test
    void anApplyThatIssuedASecretShowsItInItsAnswerOnlyAndKeepsTheTypedValueOut() throws Exception {
        DATA.answers(200, "{\"success\":true,\"data\":{\"result\":{\"saved\":true},\"issued\":[{\"name\":\"apiKey\","
                + "\"value\":\"" + ISSUED + "\",\"hint\":\"issu…\"}]}}");

        MockHttpServletResponse response = apply(ADA, typed());

        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode answer = JSON.readTree(response.getContentAsString());
        assertThat(answer.path("issued").path(0).path("value").asText()).isEqualTo(ISSUED);
        assertThat(response.getContentAsString()).doesNotContain(TYPED);
        assertThat(DATA.received()).singleElement().satisfies(in -> assertThat(in.body()).contains(TYPED));
        // The one answer that shows it is the only place: the logs and every table lack it.
        assertThat(String.join("\n", logged().stream().map(ILoggingEvent::getFormattedMessage).toList()))
                .doesNotContain(TYPED).doesNotContain(ISSUED);
        assertThat(everyRow()).doesNotContain(TYPED).doesNotContain(ISSUED);
    }

    @Test
    void aFailureOfTheDoorThatEchoesTheValueIsAnsweredWithoutIt() throws Exception {
        DATA.answers(500, "{\"success\":false,\"message\":\"cannot store " + TYPED + "\"}");
        MockHttpServletResponse failed = apply(ADA, typed());
        assertThat(failed.getStatus()).isEqualTo(502);
        assertNoValueIn(failed);

        DATA.answers(401, "{\"success\":false,\"message\":\"bad token, saw " + TYPED + "\"}");
        MockHttpServletResponse rejected = apply(ADA, typed());
        assertThat(rejected.getStatus()).isEqualTo(403);
        assertNoValueIn(rejected);

        DATA.answers(502, "not json at all " + TYPED);
        MockHttpServletResponse garbled = apply(ADA, typed());
        assertThat(garbled.getStatus()).isEqualTo(502);
        assertNoValueIn(garbled);

        DATA.answers(200, "{\"success\":false,\"data\":\"" + ISSUED + "\"}");
        MockHttpServletResponse unsuccessful = apply(ADA, typed());
        assertThat(unsuccessful.getStatus()).isEqualTo(502);
        assertNoValueIn(unsuccessful);
        assertNoTrace();
    }

    @Test
    void aRefusalOfTheDoorCarriesItsMessageAndTheAgentAddsNothingOfTheValue() throws Exception {
        DATA.answers(400, "{\"success\":false,\"message\":\"The password is too short.\"}");

        MockHttpServletResponse refused = apply(ADA, typed());

        assertThat(refused.getStatus()).isEqualTo(400);
        assertThat(JSON.readTree(refused.getContentAsString()).path("message").asText())
                .isEqualTo("The password is too short.");
        assertNoValueIn(refused);
        assertNoTrace();
    }

    @Test
    void aCallThatNeverReachesTheDoorLeavesNoTraceEither() throws Exception {
        MockHttpServletResponse noGrant = apply(UNCONNECTED, typed());
        assertThat(noGrant.getStatus()).isEqualTo(403);
        assertNoValueIn(noGrant);

        MockHttpServletResponse noIdentity = apply(null, typed());
        assertThat(noIdentity.getStatus()).isEqualTo(401);
        assertNoValueIn(noIdentity);

        // A body that is not JSON: the parser's own message quotes the text around the fault.
        MockHttpServletResponse unreadable = apply(ADA, "{\"card\":\"" + CARD + "\",\"secrets\":{\"password\":" + TYPED + "}}");
        assertThat(unreadable.getStatus()).isEqualTo(400);
        assertNoValueIn(unreadable);

        MockHttpServletResponse noCard = apply(ADA, "{\"secrets\":{\"password\":\"" + TYPED + "\"}}");
        assertThat(noCard.getStatus()).isEqualTo(400);
        assertNoValueIn(noCard);

        assertThat(DATA.received()).isEmpty();
        assertNoTrace();
    }

    @Test
    void theRequestAndAnswerTypesDoNotPrintAValue() throws Exception {
        SecretCardApi.SecretCardApplyRequest request = new SecretCardApi.SecretCardApplyRequest(CARD,
                Map.of("password", TYPED), null);
        SecretCardApi.SecretCardApplied applied = new SecretCardApi.SecretCardApplied(JSON.readTree("{\"saved\":true}"),
                JSON.readTree("[{\"name\":\"apiKey\",\"value\":\"" + ISSUED + "\"}]"));

        assertThat(request.toString()).doesNotContain(TYPED).contains("password");
        assertThat(applied.toString()).doesNotContain(ISSUED);
        assertThat(String.valueOf(new SecretCardDoor.Result.Ok(applied.issued()))).doesNotContain(ISSUED);
    }
}
