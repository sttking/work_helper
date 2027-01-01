package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;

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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.contract.AppsApi;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.store.LongTexts;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — what a person keeps about an app is theirs and is kept per person, whatever Universes they stand in: a pin, the
 * time they last opened it and their folders. Opening makes the app the most recent; an app is pinned once and unpinning
 * one that was never pinned ends the same; another person's marks are never read or changed. Folders are one slot per person,
 * replaced whole, within fixed limits, with an app in at most one folder; ids that name no app are kept as written. The marks
 * and folders go with the account.
 *
 * Rule: QAP-C7
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class AppMarksApiTest {

    private static final String BO = "Bearer https://idp.example/realm|bo";
    private static final String CY = "Bearer https://idp.example/realm|cy";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private AppMarks marks;
    @Autowired
    private LongTexts texts;
    @Autowired
    private PlatformTransactionManager transactions;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_app_mark");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'app_folders'");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        for (String person : new String[] {"bo", "cy"}) {
            TestPermissions.account(jdbc, person);
            GroupRows.reach(jdbc, person, 1L);
        }
        GroupRows.reach(jdbc, "bo", 2L);
    }

    private MockHttpServletResponse send(String method, String path, String auth, String body) throws Exception {
        var request = method.equals("GET") ? get(path) : post(path).contentType(MediaType.APPLICATION_JSON)
                .content(body == null ? "{}" : body);
        if (auth != null) {
            request.header(HttpHeaders.AUTHORIZATION, auth);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private static String ua(String app) {
        return "{\"appId\":\"" + app + "\"}";
    }

    private int pin(String auth, String app) throws Exception {
        return send("POST", "/api/app-pins", auth, ua(app)).getStatus();
    }

    private int unpin(String auth, String app) throws Exception {
        return send("POST", "/api/app-pins/delete", auth, ua(app)).getStatus();
    }

    private int open(String auth, String app) throws Exception {
        return send("POST", "/api/apps/" + app + "/opens", auth, null).getStatus();
    }

    private JsonNode personOf(String auth) throws Exception {
        MockHttpServletResponse response = send("GET", "/api/app-person", auth, null);
        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode body = json.readTree(response.getContentAsString());
        assertThat(json.readTree(json.writeValueAsString(json.treeToValue(body, AppsApi.AppPerson.class))))
                .as("the answer is the contract's shape").isEqualTo(body);
        return body;
    }

    private static JsonNode mark(JsonNode person, String app) {
        for (JsonNode m : person.path("marks")) {
            if (m.path("appId").asText().equals(app)) {
                return m;
            }
        }
        return null;
    }

    private int folders(String auth, String foldersJson) throws Exception {
        return send("POST", "/api/app-folders", auth, "{\"folders\":" + foldersJson + "}").getStatus();
    }

    private static String folder(String id, String name, String... apps) {
        List<String> quoted = new ArrayList<>();
        for (String app : apps) {
            quoted.add("\"" + app + "\"");
        }
        return "{\"id\":\"" + id + "\",\"name\":\"" + name + "\",\"appIds\":[" + String.join(",", quoted) + "]}";
    }

    @Test
    void aPinAndALastOpenedBelongToThePerson() throws Exception {
        assertThat(pin(BO, "notes")).isEqualTo(200);
        assertThat(open(BO, "ledger")).isEqualTo(204);

        JsonNode bo = personOf(BO);
        assertThat(bo.path("userId").asText()).isEqualTo("bo");
        assertThat(bo.has("universeId")).as("the person's apps know no Universe").isFalse();
        assertThat(bo.path("marks")).hasSize(2);
        assertThat(mark(bo, "notes").path("pinned").asBoolean()).isTrue();
        assertThat(mark(bo, "notes").has("openedAt")).as("pinned, never opened").isFalse();
        assertThat(mark(bo, "ledger").path("pinned").asBoolean()).isFalse();
        assertThat(mark(bo, "ledger").path("openedAt").asText()).endsWith("Z");

        assertThat(personOf(CY).path("marks")).as("another person's marks are never read").isEmpty();
        assertThat(unpin(CY, "notes")).isEqualTo(204);
        assertThat(mark(personOf(BO), "notes").path("pinned").asBoolean()).as("cy's unpin touched nothing of bo's")
                .isTrue();
    }

    @Test
    void openingMakesTheAppTheMostRecentAndKeepsItsPin() throws Exception {
        assertThat(pin(BO, "notes")).isEqualTo(200);
        assertThat(open(BO, "notes")).isEqualTo(204);
        Thread.sleep(5);
        assertThat(open(BO, "ledger")).isEqualTo(204);
        JsonNode person = personOf(BO);
        String notes = mark(person, "notes").path("openedAt").asText();
        String ledger = mark(person, "ledger").path("openedAt").asText();
        assertThat(ledger).isGreaterThan(notes);
        assertThat(mark(person, "notes").path("pinned").asBoolean()).isTrue();

        Thread.sleep(5);
        assertThat(open(BO, "notes")).isEqualTo(204);
        JsonNode again = personOf(BO);
        assertThat(mark(again, "notes").path("openedAt").asText()).isGreaterThan(ledger);
        assertThat(again.path("marks")).as("one row per app").hasSize(2);

        assertThat(send("POST", "/api/app-pins", BO, ua("notes")).getContentAsString())
                .as("pinning again answers with the last open").contains(mark(again, "notes").path("openedAt").asText());
    }

    @Test
    void anOpenOfAMalformedIdRecordsNothingAndStillEndsNoContent() throws Exception {
        assertThat(open(BO, "..x")).isEqualTo(204);
        assertThat(send("POST", "/api/apps/notes/opens", BO, "not json").getStatus())
                .as("the body is not read").isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_mark WHERE app_id = '..x'", Integer.class))
                .isZero();
        assertThat(send("POST", "/api/apps/notes/opens", null, "{}").getStatus()).isEqualTo(401);
    }

    @Test
    void anAppIsPinnedOnceAndUnpinningWhatWasNeverPinnedEndsTheSame() throws Exception {
        assertThat(pin(BO, "notes")).isEqualTo(200);
        assertThat(pin(BO, "notes")).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_mark WHERE user_id = 'bo'",
                Integer.class)).isEqualTo(1);

        assertThat(unpin(BO, "ledger")).as("never pinned").isEqualTo(204);
        assertThat(unpin(BO, "notes")).isEqualTo(204);
        assertThat(unpin(BO, "notes")).isEqualTo(204);
        assertThat(personOf(BO).path("marks")).as("a row with neither pin nor open is not kept").isEmpty();

        assertThat(open(BO, "notes")).isEqualTo(204);
        assertThat(pin(BO, "notes")).isEqualTo(200);
        assertThat(unpin(BO, "notes")).isEqualTo(204);
        JsonNode kept = mark(personOf(BO), "notes");
        assertThat(kept.path("pinned").asBoolean()).isFalse();
        assertThat(kept.path("openedAt").asText()).as("unpinning keeps the last open").isNotEmpty();
    }

    private JsonNode order(String auth, String... apps) throws Exception {
        MockHttpServletResponse response = send("POST", "/api/app-pins/order", auth,
                "{\"appIds\":" + json.writeValueAsString(apps) + "}");
        assertThat(response.getStatus()).isEqualTo(200);
        return json.readTree(response.getContentAsString()).path("appIds");
    }

    @Test
    void thePinsKeepThePersonsOrderAndAPinLeftOutKeepsItsPlace() throws Exception {
        for (String app : new String[] {"a", "b", "c", "d"}) {
            assertThat(pin(BO, app)).isEqualTo(200);
        }
        assertThat(open(BO, "opened")).isEqualTo(204);
        assertThat(mark(personOf(BO), "a").has("pinOrder")).as("no place until the person gives one").isFalse();

        assertThat(order(BO, "d", "c", "b", "a").toString()).isEqualTo("[\"d\",\"c\",\"b\",\"a\"]");
        assertThat(order(BO, "a", "opened", "d").toString()).as("c and b were not named, opened is no pin")
                .isEqualTo("[\"a\",\"c\",\"b\",\"d\"]");
        assertThat(mark(personOf(BO), "a").path("pinOrder").asInt()).isZero();
        assertThat(mark(personOf(BO), "d").path("pinOrder").asInt()).isEqualTo(3);
        assertThat(mark(personOf(BO), "opened").has("pinOrder")).isFalse();
        assertThat(personOf(CY).path("marks")).isEmpty();

        assertThat(open(BO, "a")).isEqualTo(204);
        assertThat(unpin(BO, "a")).isEqualTo(204);
        assertThat(pin(BO, "a")).isEqualTo(200);
        assertThat(mark(personOf(BO), "a").has("pinOrder")).as("a new pin does not come back to the old place").isFalse();

        for (String bad : new String[] {"{}", "{\"appIds\":[\"b\",\"b\"]}", "{\"appIds\":[\"../x\"]}"}) {
            assertThat(send("POST", "/api/app-pins/order", BO, bad).getStatus()).as(bad).isEqualTo(400);
        }
        assertThat(send("POST", "/api/app-pins/order", null, "{\"appIds\":[]}").getStatus()).isEqualTo(401);
    }

    @Test
    void theNumberOfRecentAppsThePersonChoseIsReadWithTheirMarks() throws Exception {
        assertThat(personOf(BO).has("recentApps")).isFalse();
        try {
            assertThat(send("POST", "/api/settings", BO, "{\"recentApps\":\"8\"}").getStatus()).isEqualTo(200);
            assertThat(personOf(BO).path("recentApps").asInt()).isEqualTo(8);
            assertThat(personOf(CY).has("recentApps")).isFalse();
            assertThat(send("POST", "/api/settings", BO, "{\"recentApps\":\"50\"}").getStatus()).isEqualTo(400);
        } finally {
            send("POST", "/api/settings", BO, "{\"recentApps\":null}");
        }
        assertThat(personOf(BO).has("recentApps")).isFalse();
    }

    @Test
    void aMarkIsRefusedForAMalformedApp() throws Exception {
        assertThat(send("POST", "/api/app-pins", BO, "{}").getStatus()).isEqualTo(400);
        assertThat(send("POST", "/api/app-pins", BO, ua("../x")).getStatus()).isEqualTo(400);
        assertThat(send("POST", "/api/app-pins/delete", BO, "{}").getStatus()).isEqualTo(400);
        assertThat(personOf(BO).path("marks")).isEmpty();
    }

    @Test
    void thePersonReadsTheirStar() throws Exception {
        assertThat(send("POST", "/api/app-stars", BO, ua("notes")).getStatus()).isEqualTo(200);
        JsonNode person = personOf(BO);
        assertThat(person.path("starred").asText()).isEqualTo("notes");
        assertThat(person.path("picked")).isEmpty();
        assertThat(person.path("folders")).isEmpty();
        assertThat(personOf(CY).has("starred")).isFalse();
    }

    @Test
    void foldersAreOneSlotPerPersonReplacedWholeAndKeepOrderAndUnknownIds() throws Exception {
        assertThat(folders(BO, "[" + folder("f1", "  Work ", "notes", "ledger") + "," + folder("f2", "Home") + "]"))
                .isEqualTo(200);

        JsonNode one = personOf(BO).path("folders");
        assertThat(one).hasSize(2);
        assertThat(one.get(0).path("id").asText()).isEqualTo("f1");
        assertThat(one.get(0).path("name").asText()).as("the name is kept stripped").isEqualTo("Work");
        assertThat(one.get(0).path("appIds").get(0).asText()).isEqualTo("notes");
        assertThat(one.get(0).path("appIds").get(1).asText()).as("an id that names no app is kept as written")
                .isEqualTo("ledger");
        assertThat(one.get(1).path("appIds")).isEmpty();
        assertThat(personOf(CY).path("folders")).as("another person's folders are never read").isEmpty();

        MockHttpServletResponse replaced = send("POST", "/api/app-folders", BO,
                "{\"folders\":[" + folder("f2", "Home", "ledger", "notes") + "]}");
        assertThat(replaced.getStatus()).isEqualTo(200);
        assertThat(json.readTree(replaced.getContentAsString()).path("folders")).hasSize(1);
        JsonNode after = personOf(BO).path("folders");
        assertThat(after).as("the whole slot is replaced").hasSize(1);
        assertThat(after.get(0).path("appIds").get(0).asText()).as("order of apps is kept").isEqualTo("ledger");
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT entity_id) FROM quring_text_store"
                + " WHERE entity_type = 'app_folders' AND entity_id = 'bo'", Integer.class)).isEqualTo(1);

        assertThat(folders(BO, "[]")).isEqualTo(200);
        assertThat(personOf(BO).path("folders")).isEmpty();
    }

    @Test
    void foldersKeptPerUniverseBeforeAreReadFromTheSmallestUniverseAndMoveToThePersonsSlotOnTheNextWrite() throws Exception {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            texts.write("app_folders", "bo:2", "folders", "[" + folder("g2", "Two", "ops") + "]");
            texts.write("app_folders", "bo:1", "folders", "[" + folder("g1", "One", "notes") + "]");
        });

        JsonNode legacy = personOf(BO).path("folders");
        assertThat(legacy).hasSize(1);
        assertThat(legacy.get(0).path("id").asText()).as("Universe 1's, the smallest").isEqualTo("g1");

        assertThat(folders(BO, "[" + folder("f1", "Now", "ledger") + "]")).isEqualTo(200);

        assertThat(personOf(BO).path("folders").get(0).path("id").asText()).isEqualTo("f1");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'app_folders'"
                + " AND entity_id LIKE 'bo:%'", Integer.class)).as("the old slots are gone").isZero();
    }

    @Test
    void foldersOutsideTheLimitsOrWithAnAppInTwoAreRefusedAndChangeNothing() throws Exception {
        assertThat(folders(BO, "[" + folder("f1", "Keep", "notes") + "]")).isEqualTo(200);

        List<String> tooMany = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            tooMany.add(folder("f" + i, "N" + i));
        }
        List<String> manyApps = new ArrayList<>();
        for (int f = 0; f < 3; f++) {
            List<String> apps = new ArrayList<>();
            for (int a = 0; a < 700; a++) {
                apps.add("a" + f + "x" + a);
            }
            manyApps.add(folder("m" + f, "M" + f, apps.toArray(new String[0])));
        }
        List<String> bad = List.of(
                "[" + String.join(",", tooMany) + "]",
                "[" + folder("a", "A") + "," + folder("a", "B") + "]",
                "[" + folder("a b", "A") + "]",
                "[" + folder("x".repeat(41), "A") + "]",
                "[" + folder("a", "   ") + "]",
                "[" + folder("a", "n".repeat(101)) + "]",
                "[" + folder("a", "A", "notes") + "," + folder("b", "B", "notes") + "]",
                "[" + folder("a", "A", "notes", "notes") + "]",
                "[" + folder("a", "A", "../x") + "]",
                "[" + String.join(",", manyApps) + "]",
                "null");
        for (String body : bad) {
            assertThat(folders(BO, body)).as(body.length() > 120 ? body.substring(0, 120) : body).isEqualTo(400);
        }
        assertThat(send("POST", "/api/app-folders", BO, "{}").getStatus()).isEqualTo(400);

        JsonNode kept = personOf(BO).path("folders");
        assertThat(kept).hasSize(1);
        assertThat(kept.get(0).path("id").asText()).isEqualTo("f1");

        List<String> edge = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            edge.add(folder("e" + i, i == 0 ? "n".repeat(100) : "N" + i, i == 0 ? "p1" : "p" + (i + 1)));
        }
        assertThat(folders(BO, "[" + String.join(",", edge) + "]")).as("100 folders, a 100-character name").isEqualTo(200);
    }

    @Test
    void accountDeletionRemovesTheMarksAndFoldersOfThatPersonOnly() throws Exception {
        assertThat(pin(BO, "notes")).isEqualTo(200);
        assertThat(open(BO, "ledger")).isEqualTo(204);
        assertThat(folders(BO, "[" + folder("f1", "A", "notes") + "]")).isEqualTo(200);
        assertThat(pin(CY, "notes")).isEqualTo(200);
        assertThat(folders(CY, "[" + folder("c1", "C") + "]")).isEqualTo(200);
        // 앱이 사람×Universe 마다 칸을 두던 때의 칸도 그 사람의 것이다 — 뒤가 숫자뿐인 칸만.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            texts.write("app_folders", "bo:2", "folders", "[]");
            texts.write("app_folders", "bo:1:7", "folders", "[]");
        });

        marks.accountDeleted("bo");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_mark WHERE user_id = 'bo'",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'app_folders'"
                + " AND entity_id IN ('bo', 'bo:2')", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'app_folders'"
                + " AND entity_id = 'bo:1:7'", Integer.class)).as("a slot that is not this account's").isPositive();
        assertThat(mark(personOf(CY), "notes")).isNotNull();
        assertThat(personOf(CY).path("folders")).hasSize(1);
    }

    @Test
    void withoutAnIdentityEveryDoorIsClosed() throws Exception {
        for (String auth : new String[] {null, "Bearer broken", "Basic abc"}) {
            assertThat(send("GET", "/api/app-person", auth, null).getStatus()).isEqualTo(401);
            assertThat(send("POST", "/api/app-pins", auth, ua("notes")).getStatus()).isEqualTo(401);
            assertThat(send("POST", "/api/app-pins/delete", auth, ua("notes")).getStatus()).isEqualTo(401);
            assertThat(send("POST", "/api/app-folders", auth, "{\"folders\":[]}").getStatus()).isEqualTo(401);
        }
    }
}
