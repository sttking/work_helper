package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.contract.AppsApi;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — a person stars one app, whatever Universes they stand in, and starring another moves the star. A star
 * changes nothing of the app (its list entry, who sees it) and is kept when the app can no longer be opened, so it opens
 * again when the app is shown again; only the person unstarring it, or the account's deletion, removes it. A person reads
 * and changes only their own star.
 *
 * Rule: QAP-C5
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class AppStarsApiTest {

    private static final String BO = "Bearer https://idp.example/realm|bo";
    private static final String CY = "Bearer https://idp.example/realm|cy";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private AppStars stars;
    @Autowired
    private AppStore store;
    @Autowired
    private AppUploads uploads;

    @BeforeEach
    void clean() throws Exception {
        jdbc.update("DELETE FROM quring_app_star");
        jdbc.update("DELETE FROM quring_app_share_target");
        jdbc.update("DELETE FROM quring_app");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'app_bundle'");
        jdbc.update("DELETE FROM quring_app_bundle");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        TestPermissions.grant(jdbc, "ada", AppPermissions.APP_PUBLISH);
        for (String person : new String[] {"bo", "cy"}) {
            TestPermissions.account(jdbc, person);
            GroupRows.reach(jdbc, person, 1L);
        }
        GroupRows.reach(jdbc, "bo", 2L);
        TestPermissions.account(jdbc, "nobody");
        app("notes", null);
        app("ledger", null);
        app("ops", "{\"anyRole\":[\"UNIVERSE_ADMIN\"]}");
    }

    private void app(String id, String needs) throws Exception {
        String body = "{\"id\":\"" + id + "\",\"name\":\"" + id + "\"" + (needs == null ? "" : ",\"needs\":" + needs)
                + ",\"files\":{\"index.html\":\"<p>" + id + "</p>\"}}";
        assertThat(send("POST", "/api/apps", AppDirs.ADA, body).getStatus()).isEqualTo(200);
    }

    private MockHttpServletResponse send(String method, String path, String auth, String body) throws Exception {
        var request = method.equals("GET") ? get(path) : post(path).contentType(MediaType.APPLICATION_JSON)
                .content(body == null ? "{}" : body);
        if (auth != null) {
            request.header(HttpHeaders.AUTHORIZATION, auth);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private int star(String auth, String app) throws Exception {
        return send("POST", "/api/app-stars", auth, "{\"appId\":\"" + app + "\"}").getStatus();
    }

    /** The starred app's id, or null when there is none. */
    private String starOf(String auth) throws Exception {
        MockHttpServletResponse response = send("GET", "/api/app-stars", auth, null);
        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode body = json.readTree(response.getContentAsString());
        assertThat(json.readTree(json.writeValueAsString(json.treeToValue(body, AppsApi.AppStar.class))))
                .as("the answer is the contract's shape").isEqualTo(body);
        return body.has("appId") ? body.path("appId").asText() : null;
    }

    private JsonNode listOf(String auth) throws Exception {
        return json.readTree(send("GET", "/api/apps", auth, null).getContentAsString()).path("items");
    }

    @Test
    void aPersonHasOneStarWhateverUniversesTheyStandInAndStarringAnotherAppMovesIt() throws Exception {
        assertThat(star(BO, "notes")).isEqualTo(200);
        assertThat(star(BO, "ledger")).as("moves the star").isEqualTo(200);
        assertThat(star(BO, "ledger")).as("the same again changes nothing").isEqualTo(200);

        assertThat(starOf(BO)).isEqualTo("ledger");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_star WHERE user_id = 'bo'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void aPersonWhoStandsInNoUniverseStarsToo() throws Exception {
        assertThat(star("Bearer https://idp.example/realm|nobody", "notes")).isEqualTo(200);

        assertThat(starOf("Bearer https://idp.example/realm|nobody")).isEqualTo("notes");
    }

    @Test
    void aStarChangesNothingOfTheApp() throws Exception {
        JsonNode before = listOf(BO);
        assertThat(star(BO, "notes")).isEqualTo(200);

        assertThat(listOf(BO)).as("placement and what the person is shown").isEqualTo(before);
        assertThat(listOf(CY)).as("nobody else's list").isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app", Integer.class)).isEqualTo(3);
    }

    @Test
    void aPersonReadsAndChangesOnlyTheirOwnStar() throws Exception {
        assertThat(star(BO, "notes")).isEqualTo(200);

        assertThat(starOf(CY)).isNull();
        assertThat(send("POST", "/api/app-stars/delete", CY, "{}").getStatus()).isEqualTo(204);
        assertThat(starOf(BO)).as("cy's unstar touched nothing of bo's").isEqualTo("notes");
    }

    @Test
    void aStarIsKeptOnlyForAWellFormedApp() throws Exception {
        assertThat(send("POST", "/api/app-stars", BO, "{}").getStatus()).isEqualTo(400);
        assertThat(send("POST", "/api/app-stars", BO, "{\"appId\":\"../x\"}").getStatus()).isEqualTo(400);
        assertThat(starOf(BO)).isNull();
        assertThat(starOf(CY)).isNull();
    }

    @Test
    void aStarStaysWhenItsAppCannotBeOpenedAndOpensAgainWhenItIsShownAgain() throws Exception {
        TestPermissions.role(jdbc, "bo", "UNIVERSE_ADMIN");
        assertThat(star(BO, "ops")).isEqualTo(200);
        assertThat(listOf(BO).findValuesAsText("id")).contains("ops");

        jdbc.update("DELETE FROM quvi_user_role WHERE user_id = 'bo'");
        assertThat(listOf(BO).findValuesAsText("id")).as("needs no longer met").doesNotContain("ops");
        assertThat(starOf(BO)).as("the mark stays").isEqualTo("ops");

        TestPermissions.role(jdbc, "bo", "UNIVERSE_ADMIN");
        assertThat(listOf(BO).findValuesAsText("id")).contains("ops");
        assertThat(starOf(BO)).isEqualTo("ops");

        assertThat(send("POST", "/api/apps/ops/delete", AppDirs.ADA, "{}").getStatus()).isEqualTo(204);
        assertThat(starOf(BO)).as("deleted app: the mark stays too").isEqualTo("ops");
    }

    @Test
    void aStarOnAnAppSharedToThePersonOpensWhileItIsSharedAndStaysWhenTheShareIsTaken() throws Exception {
        TestPermissions.account(jdbc, "dee");
        GroupRows.reach(jdbc, "dee", 1L);
        AppUploads.Prepared prepared = uploads.prepare("plan", new AppsApi.AppInput("plan", "Plan", null, null, null,
                null, java.util.Map.of("index.html", "<p>plan</p>"), null, null, null));
        store.putBundle(prepared.bundle());
        String id = store.createOwned(prepared.manifest(), prepared.bundle().hash(), "dee").id();
        String dee = "Bearer https://idp.example/realm|dee";

        assertThat(listOf(BO).findValuesAsText("id")).as("PERSONAL: not shown to bo").doesNotContain(id);
        assertThat(send("POST", "/api/apps/" + id + "/share", dee, "{\"visibility\":\"USERS\",\"sharedWith\":[\"bo\"]}")
                .getStatus()).isEqualTo(200);
        assertThat(star(BO, id)).isEqualTo(200);
        assertThat(listOf(BO).findValuesAsText("id")).as("what the first screen opens").contains(id);

        assertThat(send("POST", "/api/apps/" + id + "/unshare", dee, "{}").getStatus()).isEqualTo(200);
        assertThat(listOf(BO).findValuesAsText("id")).as("unshared: the guide, not the app").doesNotContain(id);
        assertThat(starOf(BO)).as("the star stays").isEqualTo(id);

        assertThat(send("POST", "/api/apps/" + id + "/share", dee, "{\"visibility\":\"USERS\",\"sharedWith\":[\"bo\"]}")
                .getStatus()).isEqualTo(200);
        assertThat(listOf(BO).findValuesAsText("id")).as("shared again: opens again").contains(id);
        assertThat(starOf(BO)).isEqualTo(id);
    }

    @Test
    void theOnlyWaysAStarGoesAreTheUnstarAndTheAccountsDeletion() throws Exception {
        assertThat(star(BO, "notes")).isEqualTo(200);
        assertThat(star(CY, "notes")).isEqualTo(200);

        assertThat(send("POST", "/api/app-stars/delete", BO, "{}").getStatus()).isEqualTo(204);
        assertThat(send("POST", "/api/app-stars/delete", BO, "{}").getStatus())
                .as("unstarring what is not starred ends the same").isEqualTo(204);
        assertThat(starOf(BO)).isNull();

        assertThat(star(BO, "ledger")).isEqualTo(200);
        stars.accountDeleted("bo");
        assertThat(starOf(BO)).isNull();
        assertThat(starOf(CY)).as("another account's star stays").isEqualTo("notes");
    }

    @Test
    void withoutAnIdentityEveryDoorIsClosed() throws Exception {
        for (String auth : new String[] {null, "Bearer broken", "Basic abc"}) {
            assertThat(send("GET", "/api/app-stars", auth, null).getStatus()).isEqualTo(401);
            assertThat(send("POST", "/api/app-stars", auth, "{\"appId\":\"notes\"}").getStatus())
                    .isEqualTo(401);
            assertThat(send("POST", "/api/app-stars/delete", auth, "{}").getStatus()).isEqualTo(401);
        }
    }
}
