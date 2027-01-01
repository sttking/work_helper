package com.daquv.quviagent.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;


import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.settings.StartAppViewSetting;
import com.daquv.quviagent.settings.VoiceKeySetting;
import com.daquv.quviagent.settings.VoiceWaitingSetting;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * boundary — GET·POST /api/settings 의 응답과 오류는 계약 스키마를 통과하고, 고르지 않은 사람은 배포 기본 언어·light 를 적용받으며
 * settings 에는 키가 없다. 사람은 검증한 토큰의 키뿐이다.
 */
@SpringBootTest(properties = {"quvi.agent.default-language=en"})
@AutoConfigureMockMvc
class UserSettingsApiTest {

    @TestConfiguration
    static class Identity {
        /** "Bearer <iss>|<sub>" 를 그 사람으로 보는 시험용 검증기 — 서명 검증은 이 면의 일이 아니다. */
        @Bean
        @Primary
        IdentityVerifier testIdentityVerifier() {
            return TestPeople.verifier();
        }
    }

    private static final String ADA = "Bearer https://idp.example/realm|ada";
    private static final String BOB = "Bearer https://idp.example/realm|bob";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StartAppViewSetting deployment;
    @Autowired
    private VoiceKeySetting voiceKey;
    @Autowired
    private VoiceWaitingSetting voiceWaiting;

    // 언어·밝기·기본 Effort 는 quvi-data 처럼 계정 줄에 둔다 — 두 사람의 계정 줄을 고르지 않은 채로 둔다.
    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quvi_chat_user_setting");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key IN ('startApp.view', 'voice.key')");
        jdbc.update("DELETE FROM quvi_user WHERE user_id IN (?, ?)", TestPeople.idOf(ADA), TestPeople.idOf(BOB));
        for (String auth : new String[] {ADA, BOB}) {
            jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm) VALUES (?, '', ?)", TestPeople.idOf(auth),
                    TestPeople.idOf(auth));
        }
    }

    private MockHttpServletResponse read(String auth) throws Exception {
        var request = get("/api/settings");
        if (auth != null) {
            request.header(HttpHeaders.AUTHORIZATION, auth);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletResponse write(String auth, String body) throws Exception {
        return mvc.perform(post("/api/settings").header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private static JsonNode json(MockHttpServletResponse response) throws Exception {
        return Contracts.MAPPER.readTree(response.getContentAsString());
    }

    private static void assertResponseShape(JsonNode body) throws Exception {
        SettingsApi.UserSettingsResponse read = Contracts.MAPPER.treeToValue(body, SettingsApi.UserSettingsResponse.class);
        assertThat(read.settings()).isNotNull();
        assertThat(read.applied().language()).isNotNull();
        assertThat(read.applied().theme()).isNotNull();
    }

    private static void assertErrorShape(JsonNode body) throws Exception {
        ErrorEnvelope read = Contracts.MAPPER.treeToValue(body, ErrorEnvelope.class);
        assertThat(read.code()).contains(".");
        assertThat(read.message()).isNotBlank();
    }

    @Test
    void aPersonWhoChoseNothingGetsTheDeploymentLanguageAndLightWithNoKeysInSettings() throws Exception {
        MockHttpServletResponse response = read(ADA);

        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode body = json(response);
        assertResponseShape(body);
        assertThat(body.path("settings").size()).isZero();
        assertThat(body.path("applied").path("language").asText()).isEqualTo("en");
        assertThat(body.path("applied").path("theme").asText()).isEqualTo("light");
    }

    @Test
    void aChoiceIsSavedAnswersTheSameShapeAndIsReadBack() throws Exception {
        MockHttpServletResponse saved = write(ADA, "{\"language\":\"ko\",\"theme\":\"dark\"}");

        assertThat(saved.getStatus()).isEqualTo(200);
        assertResponseShape(json(saved));
        JsonNode body = json(read(ADA));
        assertThat(body.path("settings").path("language").asText()).isEqualTo("ko");
        assertThat(body.path("settings").path("theme").asText()).isEqualTo("dark");
        assertThat(body.path("applied").path("language").asText()).isEqualTo("ko");
        assertThat(body.path("applied").path("theme").asText()).isEqualTo("dark");
    }

    @Test
    void choosingOneValueLeavesTheOtherNotChosen() throws Exception {
        JsonNode body = json(write(ADA, "{\"theme\":\"dark\"}"));

        assertThat(body.path("settings").has("language")).isFalse();
        assertThat(body.path("settings").path("theme").asText()).isEqualTo("dark");
        assertThat(body.path("applied").path("language").asText()).isEqualTo("en");
    }

    @Test
    void timeDisplayClockAndAPinnedZoneAreSavedAndAZoneNotPinnedStaysAbsentFromApplied() throws Exception {
        JsonNode none = json(read(ADA));
        assertThat(none.path("applied").path("timeDisplay").asText()).isEqualTo("absolute");
        assertThat(none.path("applied").path("clock").asText()).isEqualTo("24h");
        assertThat(none.path("applied").has("timeZone")).as("the browser's zone reads the time").isFalse();

        write(ADA, "{\"timeDisplay\":\"relative\",\"clock\":\"12h\",\"timeZone\":\"Europe/Berlin\"}");
        JsonNode chosen = json(read(ADA));
        assertThat(chosen.path("settings").path("timeDisplay").asText()).isEqualTo("relative");
        assertThat(chosen.path("applied").path("clock").asText()).isEqualTo("12h");
        assertThat(chosen.path("applied").path("timeZone").asText()).isEqualTo("Europe/Berlin");
    }

    @Test
    void chatChoicesFallBackToLeftWorkspaceAndOnAndAnEffortNotChosenStaysAbsentFromApplied() throws Exception {
        JsonNode none = json(read(ADA));
        assertThat(none.path("applied").path("chatSide").asText()).isEqualTo("left");
        assertThat(none.path("applied").path("resultPlace").asText()).isEqualTo("workspace");
        assertThat(none.path("applied").path("followUps").asText()).isEqualTo("on");
        assertThat(none.path("settings").has("defaultChat")).isFalse();
        assertThat(none.path("applied").path("defaultChat").asText()).isEqualTo("on");
        assertThat(none.path("applied").has("effort")).as("a new conversation takes its model's own").isFalse();

        write(ADA, "{\"chatSide\":\"right\",\"resultPlace\":\"chat\",\"followUps\":\"off\",\"effort\":\"low\"}");
        JsonNode chosen = json(read(ADA));
        assertThat(chosen.path("settings").path("chatSide").asText()).isEqualTo("right");
        assertThat(chosen.path("applied").path("resultPlace").asText()).isEqualTo("chat");
        assertThat(chosen.path("applied").path("followUps").asText()).isEqualTo("off");
        assertThat(chosen.path("applied").path("effort").asText()).isEqualTo("low");

        write(ADA, "{\"defaultChat\":\"off\"}");
        assertThat(json(read(ADA)).path("applied").path("defaultChat").asText()).isEqualTo("off");
    }

    @Test
    void answerSqlFoldedIsAJsonBooleanStoredPerPersonAndAppliedAsFalseWhenNotChosen() throws Exception {
        assertThat(json(read(ADA)).path("applied").path("answerSqlFolded").isBoolean()).isTrue();
        assertThat(json(read(ADA)).path("applied").path("answerSqlFolded").booleanValue()).isFalse();

        JsonNode saved = json(write(ADA, "{\"answerSqlFolded\":true}"));

        assertThat(saved.path("settings").path("answerSqlFolded").isBoolean()).isTrue();
        assertThat(saved.path("settings").path("answerSqlFolded").booleanValue()).isTrue();
        assertThat(saved.path("applied").path("answerSqlFolded").booleanValue()).isTrue();
        assertThat(json(read(BOB)).path("settings").has("answerSqlFolded")).isFalse();
        for (String bad : new String[] {"{\"answerSqlFolded\":\"true\"}", "{\"answerSqlFolded\":1}"}) {
            MockHttpServletResponse response = write(ADA, bad);
            assertThat(response.getStatus()).as(bad).isEqualTo(400);
            assertThat(json(response).path("code").asText()).as(bad).isEqualTo("settings.invalidValue");
        }
        assertThat(json(write(ADA, "{\"answerSqlFolded\":null}")).path("settings").has("answerSqlFolded")).isFalse();
    }

    @Test
    void dbColumnLabelsIsAJsonBooleanStoredPerPersonAndAppliedAsFalseWhenNotChosen() throws Exception {
        assertThat(json(read(ADA)).path("applied").path("dbColumnLabels").isBoolean()).isTrue();
        assertThat(json(read(ADA)).path("applied").path("dbColumnLabels").booleanValue()).isFalse();

        JsonNode saved = json(write(ADA, "{\"dbColumnLabels\":true}"));

        assertThat(saved.path("settings").path("dbColumnLabels").booleanValue()).isTrue();
        assertThat(saved.path("applied").path("dbColumnLabels").booleanValue()).isTrue();
        assertThat(json(read(BOB)).path("settings").has("dbColumnLabels")).isFalse();
        for (String bad : new String[] {"{\"dbColumnLabels\":\"true\"}", "{\"dbColumnLabels\":1}"}) {
            MockHttpServletResponse response = write(ADA, bad);
            assertThat(response.getStatus()).as(bad).isEqualTo(400);
        }
        assertThat(json(write(ADA, "{\"dbColumnLabels\":null}")).path("settings").has("dbColumnLabels")).isFalse();
    }

    @Test
    void chatPaneWidthIsWholePixelsStoredPerPersonAndAbsentFromAppliedWhenNotChosen() throws Exception {
        assertThat(json(read(ADA)).path("applied").has("chatPaneWidth")).as("the screen's own default width stands").isFalse();

        JsonNode saved = json(write(ADA, "{\"chatPaneWidth\":\"448px\"}"));

        assertThat(saved.path("settings").path("chatPaneWidth").asText()).isEqualTo("448px");
        assertThat(saved.path("applied").path("chatPaneWidth").asText()).isEqualTo("448px");
        assertThat(json(read(BOB)).path("settings").has("chatPaneWidth")).isFalse();
        for (String bad : new String[] {"{\"chatPaneWidth\":448}", "{\"chatPaneWidth\":\"28rem\"}",
                "{\"chatPaneWidth\":\"447.5px\"}", "{\"chatPaneWidth\":\"0px\"}"}) {
            MockHttpServletResponse response = write(ADA, bad);
            assertThat(response.getStatus()).as(bad).isEqualTo(400);
            assertThat(json(response).path("code").asText()).as(bad).isEqualTo("settings.invalidValue");
        }
        assertThat(json(read(ADA)).path("settings").path("chatPaneWidth").asText()).isEqualTo("448px");
        assertThat(json(write(ADA, "{\"chatPaneWidth\":null}")).path("settings").has("chatPaneWidth")).isFalse();
    }

    @Test
    void nullGoesBackToNotChosenAndLeavesNoRow() throws Exception {
        write(ADA, "{\"theme\":\"dark\",\"timeZone\":\"Asia/Seoul\"}");

        MockHttpServletResponse cleared = write(ADA, "{\"timeZone\":null}");

        assertThat(cleared.getStatus()).isEqualTo(200);
        JsonNode body = json(cleared);
        assertThat(body.path("settings").has("timeZone")).isFalse();
        assertThat(body.path("settings").path("theme").asText()).isEqualTo("dark");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_chat_user_setting WHERE setting_key = 'time_zone'",
                Integer.class)).isZero();
        assertThat(write(ADA, "{\"timeZone\":null}").getStatus()).as("clearing what is not chosen").isEqualTo(200);
    }

    @Test
    void unknownPropertiesAreIgnoredAndNeverStored() throws Exception {
        MockHttpServletResponse response = write(ADA, "{\"language\":\"ko\",\"fontSize\":\"large\"}");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(json(response).path("settings").has("fontSize")).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_chat_user_setting", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT ui_language FROM quvi_user WHERE user_id = ?", String.class,
                TestPeople.idOf(ADA))).isEqualTo("ko");
    }

    @Test
    void aValueOutsideTheAllowedSetIsRefusedWithTheErrorEnvelopeAndStoresNothing() throws Exception {
        for (String bad : new String[] {"{\"language\":\"fr\"}", "{\"theme\":\"sepia\"}", "{\"clock\":\"36h\"}",
                "{\"timeDisplay\":\"ago\"}", "{\"timeZone\":\"+09:00\"}", "{\"timeZone\":\"Mars/Base\"}",
                "{\"chatSide\":\"top\"}", "{\"resultPlace\":\"popup\"}", "{\"followUps\":\"true\"}",
                "{\"effort\":\"xhigh\"}", "{\"effort\":\"HIGH\"}",
                "{\"language\":1}", "[\"language\"]", "{\"language\":\"en\",\"theme\":\"sepia\"}"}) {
            MockHttpServletResponse response = write(ADA, bad);

            assertThat(response.getStatus()).as(bad).isEqualTo(400);
            JsonNode body = json(response);
            assertErrorShape(body);
            assertThat(body.path("code").asText()).as(bad).isEqualTo("settings.invalidValue");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_chat_user_setting", Integer.class)).isZero();
    }

    @Test
    void aBodyThatIsNotJsonIsRefusedWithTheErrorEnvelope() throws Exception {
        MockHttpServletResponse response = write(ADA, "{not json");

        assertThat(response.getStatus()).isEqualTo(400);
        assertErrorShape(json(response));
    }

    @Test
    void aRequestWithoutAVerifiedIdentityIsRefusedWithTheErrorEnvelope() throws Exception {
        for (MockHttpServletResponse response : new MockHttpServletResponse[] {read(null), read("Bearer broken"),
                write("Basic abc", "{\"language\":\"en\"}")}) {
            assertThat(response.getStatus()).isEqualTo(401);
            assertThat(response.getHeader(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
            JsonNode body = json(response);
            assertErrorShape(body);
            assertThat(body.path("code").asText()).isEqualTo("auth.required");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_chat_user_setting", Integer.class)).isZero();
    }

    @Test
    void howTheAppAtSignInIsShownIsTheirOwnChoiceThenTheDeploymentsThenAsBefore() throws Exception {
        assertThat(json(read(ADA)).path("applied").path("startAppView").asText()).isEqualTo("normal");

        deployment.change("root", "fill");
        assertThat(json(read(ADA)).path("applied").path("startAppView").asText()).isEqualTo("fill");
        assertThat(json(read(ADA)).path("settings").has("startAppView")).isFalse();

        write(ADA, "{\"startAppView\":\"normal\"}");
        assertThat(json(read(ADA)).path("applied").path("startAppView").asText()).isEqualTo("normal");
        assertThat(json(read(BOB)).path("applied").path("startAppView").asText()).isEqualTo("fill");
        assertThat(write(ADA, "{\"startAppView\":\"huge\"}").getStatus()).isEqualTo(400);

        write(ADA, "{\"startAppView\":null}");
        assertThat(json(read(ADA)).path("applied").path("startAppView").asText()).isEqualTo("fill");
    }

    @Test
    void theKeyThatCallsTheVoiceIsTheirOwnChoiceThenTheDeploymentsThenTheProducts() throws Exception {
        JsonNode first = json(read(ADA)).path("applied");
        assertThat(first.path("voiceKey").asText()).isEqualTo("Ctrl+Shift+Space");
        assertThat(first.path("voiceLogo").asText()).isEqualTo("shown");
        assertThat(first.path("voiceWhilePresenting").asText()).isEqualTo("closed");

        voiceKey.change("root", "Alt+V");
        assertThat(json(read(ADA)).path("applied").path("voiceKey").asText()).isEqualTo("Alt+V");
        assertThat(json(read(ADA)).path("settings").has("voiceKey")).isFalse();

        write(ADA, "{\"voiceKey\":\"off\",\"voiceLogo\":\"hidden\",\"voiceWhilePresenting\":\"open\"}");
        JsonNode chosen = json(read(ADA)).path("applied");
        assertThat(chosen.path("voiceKey").asText()).isEqualTo("off");
        assertThat(chosen.path("voiceLogo").asText()).isEqualTo("hidden");
        assertThat(chosen.path("voiceWhilePresenting").asText()).isEqualTo("open");
        assertThat(json(read(BOB)).path("applied").path("voiceKey").asText()).isEqualTo("Alt+V");
        assertThat(write(ADA, "{\"voiceKey\":\"Space\"}").getStatus()).isEqualTo(400);
    }

    @Test
    void theWordsOfWaitingAreTheirOwnChoiceThenTheDeploymentsThenTheProducts() throws Exception {
        JsonNode first = json(read(ADA)).path("applied");
        assertThat(first.path("voiceTakingOn").asText()).isEqualTo("said");
        assertThat(first.path("voiceStillAfter").asText()).isEqualTo("20");
        assertThat(first.path("voiceStillEvery").asText()).isEqualTo("off");

        voiceWaiting.change("root", new VoiceWaitingSetting.Words("silent", "60", "120"));
        write(ADA, "{\"voiceStillAfter\":\"off\"}");
        JsonNode chosen = json(read(ADA)).path("applied");
        assertThat(chosen.path("voiceTakingOn").asText()).isEqualTo("silent");
        assertThat(chosen.path("voiceStillAfter").asText()).isEqualTo("off");
        assertThat(chosen.path("voiceStillEvery").asText()).isEqualTo("120");
        assertThat(json(read(BOB)).path("applied").path("voiceStillAfter").asText()).isEqualTo("60");
        assertThat(json(read(BOB)).path("settings").has("voiceStillAfter")).isFalse();
        voiceWaiting.change("root", new VoiceWaitingSetting.Words("said", "20", "off"));
    }

    @Test
    void nobodyReadsOrWritesAnotherPersonsSettingsAndABodyCannotNameAPerson() throws Exception {
        write(ADA, "{\"language\":\"ko\",\"theme\":\"dark\"}");

        JsonNode bob = json(read(BOB));
        assertThat(bob.path("settings").size()).isZero();

        write(BOB, "{\"theme\":\"light\",\"sub\":\"ada\",\"iss\":\"https://idp.example/realm\"}");

        JsonNode ada = json(read(ADA));
        assertThat(ada.path("settings").path("theme").asText()).isEqualTo("dark");
        assertThat(ada.path("settings").path("language").asText()).isEqualTo("ko");
    }
}
