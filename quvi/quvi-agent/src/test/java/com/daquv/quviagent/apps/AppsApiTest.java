package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * boundary — 앱의 만들기·고치기·지우기·목록과 번들 읽기가 계약 모양으로 답하고, 글이 아닌 파일·예약된 이름·모르는 needs 는 받지 않거나
 * 숨기며, 신원이 없으면 닫힌다. 목록은 needs 의 역할 가운데 하나를 지금 가진 사람에게만 그 앱을 싣는다. 쓰기는 앱 공유 게시 권한을
 * 가진 사람만 한다. 번들 읽기만 신원 없이 해시로 열린다. 호스트가 앱 대신 저장하는 파일은 저장 전에 그 사람·앱·형식·크기로 한 줄이
 * 남고, 이름·내용은 남지 않는다. 줄을 남기지 못하면 오류로 답해 호스트가 저장하지 않게 한다. 앱을 바꾸는 본문이 Data Endpoint 목록을
 * 말하지 않으면 그 앱이 가진 목록이 남는다.
 *
 * Rule: QAP-C2, QAP-C19, QAP-I9
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class AppsApiTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_app");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'app_bundle'");
        jdbc.update("DELETE FROM quring_app_bundle");
        jdbc.update("DELETE FROM quring_audit_log");
        TestPermissions.clear(jdbc);
        TestPermissions.grant(jdbc, "ada", AppPermissions.APP_PUBLISH);
        TestPermissions.account(jdbc, "bo");
    }

    private MockHttpServletResponse send(String method, String path, String auth, String body) throws Exception {
        var request = method.equals("GET") ? get(path) : post(path).contentType(MediaType.APPLICATION_JSON)
                .content(body == null ? "{}" : body);
        if (auth != null) {
            request.header(HttpHeaders.AUTHORIZATION, auth);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString());
    }

    /** 응답은 계약 타입으로 읽어 다시 써도 같다 — 계약에 없는 속성을 쓰지 않는다. */
    private void assertShape(Class<?> type, JsonNode body) throws Exception {
        assertThat(json.readTree(json.writeValueAsString(json.treeToValue(body, type)))).isEqualTo(body);
    }

    private static final String BO = "Bearer https://idp.example/realm|bo";
    private static final String NOTES = "{\"id\":\"notes\",\"name\":\"Notes\",\"icon\":\"pen\",\"rail\":\"main\","
            + "\"files\":{\"index.html\":\"<p>메모</p>\",\"app.js\":\"console.log(1)\",\"empty.css\":\"\"}}";

    @Test
    void whoPublishedChangedOrRemovedAnAppIsInTheAuditLog() throws Exception {
        assertThat(send("POST", "/api/apps", AppDirs.ADA, NOTES).getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/apps/notes", AppDirs.ADA, NOTES).getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/apps/notes/delete", AppDirs.ADA, "{}").getStatus()).isEqualTo(204);
        assertThat(send("POST", "/api/apps/notes/delete", AppDirs.ADA, "{}").getStatus()).isEqualTo(404);

        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE verb = 'APP_CHANGED'"
                + " AND actor = 'ada' AND target = 'app:notes' AND allowed = 1 ORDER BY logged_at", String.class))
                .as("a write that did nothing leaves no line").containsExactlyInAnyOrder("create", "update", "delete");
    }

    @Test
    void anAppIsCreatedListedReadAsABundleChangedAndDeleted() throws Exception {
        MockHttpServletResponse created = send("POST", "/api/apps", AppDirs.ADA, NOTES);
        assertThat(created.getStatus()).isEqualTo(200);
        JsonNode summary = body(created);
        assertShape(AppsApi.AppSummary.class, summary);
        String hash = summary.path("bundleHash").asText();

        JsonNode list = body(send("GET", "/api/apps", AppDirs.ADA, null));
        assertShape(AppsApi.AppList.class, list);
        assertThat(list.path("items")).hasSize(1);
        assertThat(list.path("items").get(0).path("id").asText()).isEqualTo("notes");

        MockHttpServletResponse bundleResponse = send("GET", "/api/app-bundles/" + hash, null, null);
        assertThat(bundleResponse.getStatus()).isEqualTo(200);
        JsonNode bundle = body(bundleResponse);
        assertShape(AppsApi.AppBundle.class, bundle);
        assertThat(bundle.path("files").path("index.html").asText()).isEqualTo("<p>메모</p>");
        assertThat(bundle.path("files").path("empty.css").asText()).isEmpty();
        assertThat(bundle.path("files").path("manifest.json").asText()).isEqualTo(
                "{\"id\":\"notes\",\"name\":\"Notes\",\"icon\":\"pen\",\"rail\":\"main\"}");
        assertThat(Bundle.hashOfText(json.convertValue(bundle.path("files"),
                new TypeReference<Map<String, String>>() { }))).isEqualTo(hash);

        MockHttpServletResponse changed = send("POST", "/api/apps/notes", AppDirs.ADA,
                "{\"name\":\"Notes 2\",\"files\":{\"index.html\":\"<p>v2</p>\"}}");
        assertThat(changed.getStatus()).isEqualTo(200);
        assertThat(body(changed).path("bundleHash").asText()).isNotEqualTo(hash);
        assertThat(body(send("GET", "/api/apps", AppDirs.ADA, null)).path("items").get(0).path("name").asText())
                .isEqualTo("Notes 2");
        // 옛 번들은 해시로 불변이라 그대로 읽힌다.
        assertThat(send("GET", "/api/app-bundles/" + hash, null, null).getStatus()).isEqualTo(200);

        assertThat(send("POST", "/api/apps/notes/delete", AppDirs.ADA, null).getStatus()).isEqualTo(204);
        assertThat(body(send("GET", "/api/apps", AppDirs.ADA, null)).path("items")).isEmpty();
        assertThat(send("POST", "/api/apps/notes/delete", AppDirs.ADA, null).getStatus()).isEqualTo(404);
        assertThat(send("POST", "/api/apps/notes", AppDirs.ADA, NOTES).getStatus()).isEqualTo(404);
    }

    @Test
    void aLongTextWithMultibyteCharactersIsStoredInPiecesAndReadBackWhole() throws Exception {
        String text = "가나다라마바사".repeat(1200);
        JsonNode summary = body(send("POST", "/api/apps", AppDirs.ADA, json.writeValueAsString(
                Map.of("id", "long", "name", "Long", "files", Map.of("big.txt", text)))));

        JsonNode bundle = body(send("GET", "/api/app-bundles/" + summary.path("bundleHash").asText(), null, null));

        assertThat(bundle.path("files").path("big.txt").asText()).isEqualTo(text);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'app_bundle'",
                Integer.class)).isGreaterThan(1);
    }

    @Test
    void creatingAnIdThatIsAliveIsAConflictAndADeletedIdCanBeCreatedAgain() throws Exception {
        send("POST", "/api/apps", AppDirs.ADA, NOTES);

        MockHttpServletResponse again = send("POST", "/api/apps", AppDirs.ADA, NOTES);
        assertThat(again.getStatus()).isEqualTo(409);
        assertThat(body(again).path("code").asText()).isEqualTo("app.conflict");

        send("POST", "/api/apps/notes/delete", AppDirs.ADA, null);
        assertThat(send("POST", "/api/apps", AppDirs.ADA, NOTES).getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app", Integer.class)).isEqualTo(1);
    }

    @Test
    void anAppWithANeedsValueThisServerDoesNotKnowIsStoredButHidden() throws Exception {
        MockHttpServletResponse created = send("POST", "/api/apps", AppDirs.ADA,
                "{\"id\":\"admin-only\",\"name\":\"Admin\",\"needs\":{\"role\":\"admin\"},\"files\":{\"index.html\":\"x\"}}");

        assertThat(created.getStatus()).isEqualTo(200);
        assertThat(body(send("GET", "/api/apps", AppDirs.ADA, null)).path("items")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app", Integer.class)).isEqualTo(1);
    }

    private List<String> listedTo(String auth) throws Exception {
        List<String> ids = new ArrayList<>();
        body(send("GET", "/api/apps", auth, null)).path("items").forEach(a -> ids.add(a.path("id").asText()));
        return ids;
    }

    private void publishWithNeeds(String id, String needs) throws Exception {
        assertThat(send("POST", "/api/apps", AppDirs.ADA, "{\"id\":\"" + id + "\",\"name\":\"" + id + "\",\"needs\":"
                + needs + ",\"files\":{\"index.html\":\"x\"}}").getStatus()).as(needs).isEqualTo(200);
    }

    @Test
    void anAppWithRolesIsListedOnlyToAPersonHoldingOneOfThemNow() throws Exception {
        publishWithNeeds("open", "null");
        publishWithNeeds("audit", "{\"anyRole\":[\"AUDITOR\",\"SL_EDITOR\"]}");

        assertThat(listedTo(BO)).as("no built-in role").containsExactly("open");
        assertThat(listedTo(AppDirs.ADA)).as("publishing is not a role").containsExactly("open");

        TestPermissions.role(jdbc, "bo", "AUDITOR");
        assertThat(listedTo(BO)).containsExactly("audit", "open");

        jdbc.update("DELETE FROM quvi_user_role WHERE user_id = 'bo'");
        TestPermissions.role(jdbc, "bo", "SYSTEM_ADMIN");
        assertThat(listedTo(BO)).as("a role taken away is gone from the next list; roles are not ranked")
                .containsExactly("open");
    }

    @Test
    void anAppWhoseRolesThisServerDoesNotKnowIsStoredButListedToNobody() throws Exception {
        for (String role : new String[] {"SYSTEM_ADMIN", "ACCESS_ADMIN", "UNIVERSE_ADMIN", "SL_EDITOR", "SL_APPROVER",
                "SL_MAINTAINER", "AUDITOR"}) {
            TestPermissions.role(jdbc, "bo", role);
        }
        publishWithNeeds("lower", "{\"anyRole\":[\"auditor\"]}");
        publishWithNeeds("unknown", "{\"anyRole\":[\"AUDITOR\",\"OWNER\"]}");
        publishWithNeeds("empty", "{\"anyRole\":[]}");
        publishWithNeeds("more", "{\"anyRole\":[\"AUDITOR\"],\"universe\":1}");

        assertThat(listedTo(BO)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app", Integer.class)).isEqualTo(4);
    }

    @Test
    void badInputIsRefusedWithTheErrorEnvelopeAndStoresNothing() throws Exception {
        String[] bad = {
                "{\"name\":\"No id\",\"files\":{\"index.html\":\"x\"}}",
                "{\"id\":\"a\",\"files\":{\"index.html\":\"x\"}}",
                "{\"id\":\"a\",\"name\":\"A\"}",
                "{\"id\":\"_kit\",\"name\":\"A\",\"files\":{\"index.html\":\"x\"}}",
                "{\"id\":\"a\",\"name\":\"A\",\"files\":{\"manifest.json\":\"{}\"}}",
                "{\"id\":\"a\",\"name\":\"A\",\"files\":{\"../x.js\":\"x\"}}",
                "{\"id\":\"a\",\"name\":\"A\",\"files\":{\"logo.png\":\"\\u0000PNG\"}}",
                "{\"id\":\"a\",\"name\":\"A\",\"files\":{\"a.js\":\"bad \\ud800 surrogate\"}}",
                "{\"id\":\"a\",\"name\":\"A\",\"needs\":\"admin\",\"files\":{\"index.html\":\"x\"}}",
                "{\"id\":\"a\",\"name\":\"A\",\"files\":{\"a.js\":1}}",
                "{\"id\":\"a\",\"name\":\"A\",\"dataEndpoints\":\"endpoint-1\",\"files\":{\"index.html\":\"x\"}}",
                "{\"id\":\"a\",\"name\":\"A\",\"dataEndpoints\":[1],\"files\":{\"index.html\":\"x\"}}",
                "{\"id\":\"a\",\"name\":\"A\",\"dataEndpoints\":[\"endpoint-1\",\"endpoint-1\"],\"files\":{\"index.html\":\"x\"}}",
                "{not json"};
        for (String input : bad) {
            MockHttpServletResponse response = send("POST", "/api/apps", AppDirs.ADA, input);
            assertThat(response.getStatus()).as(input).isEqualTo(400);
            JsonNode error = body(response);
            assertShape(ErrorEnvelope.class, error);
            assertThat(error.path("code").asText()).as(input).isEqualTo("app.invalidValue");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_bundle", Integer.class)).isZero();
    }

    private List<String> dataEndpointsAfter(String path, String declared) throws Exception {
        MockHttpServletResponse response = send("POST", path, AppDirs.ADA,
                "{\"id\":\"sales\",\"name\":\"Sales\"" + declared + ",\"files\":{\"index.html\":\"x\"}}");
        assertThat(response.getStatus()).as(declared).isEqualTo(200);
        List<String> ids = new ArrayList<>();
        body(send("GET", "/api/apps", AppDirs.ADA, null)).path("items").get(0).path("dataEndpoints")
                .forEach(id -> ids.add(id.asText()));
        return ids;
    }

    @Test
    void aReplaceThatNamesNoDataEndpointsKeepsTheListAndOneThatNamesThemReplacesIt() throws Exception {
        assertThat(dataEndpointsAfter("/api/apps", ",\"dataEndpoints\":[\"endpoint-1\",\"endpoint-2\"]"))
                .containsExactly("endpoint-1", "endpoint-2");
        assertThat(dataEndpointsAfter("/api/apps/sales", "")).containsExactly("endpoint-1", "endpoint-2");
        assertThat(dataEndpointsAfter("/api/apps/sales", ",\"dataEndpoints\":null"))
                .containsExactly("endpoint-1", "endpoint-2");
        assertThat(dataEndpointsAfter("/api/apps/sales", ",\"dataEndpoints\":[\"endpoint-3\"]"))
                .containsExactly("endpoint-3");
        assertThat(dataEndpointsAfter("/api/apps/sales", ",\"dataEndpoints\":[]")).isEmpty();
    }

    @Test
    void aBodyIdThatDiffersFromThePathIsRefused() throws Exception {
        send("POST", "/api/apps", AppDirs.ADA, NOTES);

        MockHttpServletResponse response = send("POST", "/api/apps/notes", AppDirs.ADA,
                "{\"id\":\"other\",\"name\":\"X\",\"files\":{\"index.html\":\"x\"}}");

        assertThat(response.getStatus()).isEqualTo(400);
    }

    @Test
    void everyRouteThatNeedsAPersonIsClosedWithoutAVerifiedIdentity() throws Exception {
        for (String auth : new String[] {null, "Bearer broken", "Basic abc"}) {
            for (MockHttpServletResponse response : new MockHttpServletResponse[] {
                    send("GET", "/api/apps", auth, null), send("POST", "/api/apps", auth, NOTES),
                    send("POST", "/api/apps/notes", auth, NOTES), send("POST", "/api/apps/notes/delete", auth, null)}) {
                assertThat(response.getStatus()).isEqualTo(401);
                assertThat(response.getHeader(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
                JsonNode error = body(response);
                assertShape(ErrorEnvelope.class, error);
                assertThat(error.path("code").asText()).isEqualTo("auth.required");
            }
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app", Integer.class)).isZero();
    }

    @Test
    void aPersonWithoutTheAppPublishPermissionReadsTheListButCannotPublishChangeOrRemove() throws Exception {
        assertThat(send("POST", "/api/apps", AppDirs.ADA, NOTES).getStatus()).isEqualTo(200);

        assertThat(send("GET", "/api/apps", BO, null).getStatus()).isEqualTo(200);
        for (MockHttpServletResponse response : new MockHttpServletResponse[] {
                send("POST", "/api/apps", BO, NOTES.replace("\"notes\"", "\"bo-notes\"")),
                send("POST", "/api/apps/notes", BO, "{\"name\":\"Mine\",\"files\":{\"index.html\":\"x\"}}"),
                send("POST", "/api/apps/notes/delete", BO, null)}) {
            assertThat(response.getStatus()).isEqualTo(403);
            assertShape(ErrorEnvelope.class, body(response));
            assertThat(body(response).path("code").asText()).isEqualTo("auth.forbidden");
        }
        assertThat(body(send("GET", "/api/apps", BO, null)).path("items").get(0).path("name").asText())
                .isEqualTo("Notes");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED'"
                + " AND actor = 'bo' AND target = ?", Integer.class, AppPermissions.APP_PUBLISH)).isEqualTo(3);
    }

    @Test
    void theBundleReadTakesOnlyAWellFormedHashAndAnswersNotFoundForAnythingElse() throws Exception {
        for (String hash : new String[] {"a".repeat(64), "A".repeat(64), "short", "a".repeat(65)}) {
            MockHttpServletResponse response = send("GET", "/api/app-bundles/" + hash, null, null);
            assertThat(response.getStatus()).as(hash).isEqualTo(404);
            assertThat(body(response).path("code").asText()).isEqualTo("app.notFound");
        }
    }

    @Test
    void aFileTheHostSavesForAnAppIsRecordedWithThePersonTheAppItsTypeAndSizeOnly() throws Exception {
        MockHttpServletResponse saved = send("POST", "/api/apps/admin/file-saves", AppDirs.ADA,
                "{\"mimeType\":\"application/json\",\"bytes\":48213,\"name\":\"secret-branch.json\"}");

        assertThat(saved.getStatus()).isEqualTo(204);
        List<Map<String, Object>> lines = jdbc.queryForList("SELECT actor, target, reason, result_bytes, app_id, allowed"
                + " FROM quring_audit_log WHERE verb = 'FILE_SAVED'");
        assertThat(lines).hasSize(1);
        Map<String, Object> line = lines.get(0);
        assertThat(line.get("actor")).isEqualTo("ada");
        assertThat(line.get("app_id")).isEqualTo("admin");
        assertThat(line.get("target")).isEqualTo("file:application_json");
        assertThat(((Number) line.get("result_bytes")).intValue()).isEqualTo(48213);
        assertThat(((Number) line.get("allowed")).intValue()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE target LIKE '%secret%'"
                + " OR reason LIKE '%secret%'", Integer.class)).as("the name the app wrote is not kept").isZero();
    }

    // The host records before it saves, so a type refused here is a file the person approved and does not get.
    @Test
    void everyTypeTheHostSavesIsRecordedAndTheOfficeOnesStayApart() throws Exception {
        String office = "application/vnd.openxmlformats-officedocument.";
        List<String> types = List.of("application/json", "text/csv", "text/plain", "text/html",
                office + "presentationml.presentation", office + "spreadsheetml.sheet", office + "wordprocessingml.document",
                "application/pdf", "image/png", "image/jpeg", "model/stl", "model/step", "model/3mf", "model/obj");
        for (String type : types) {
            assertThat(send("POST", "/api/apps/admin/file-saves", AppDirs.ADA,
                    "{\"mimeType\":\"" + type + "\",\"bytes\":1}").getStatus()).as(type).isEqualTo(204);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT target) FROM quring_audit_log WHERE verb = 'FILE_SAVED'",
                Integer.class)).isEqualTo(types.size());
    }

    @Test
    void aFileSaveWhoseLineTheAuditStoreRefusesIsAnsweredWithAnError() throws Exception {
        String save = "{\"mimeType\":\"text/csv\",\"bytes\":1}";
        jdbc.execute("ALTER TABLE quring_audit_log RENAME TO quring_audit_log_away");
        try {
            MockHttpServletResponse refused = send("POST", "/api/apps/admin/file-saves", AppDirs.ADA, save);
            assertThat(refused.getStatus()).isEqualTo(503);
            assertShape(ErrorEnvelope.class, body(refused));
            assertThat(body(refused).path("code").asText()).isEqualTo("appFile.notRecorded");
        } finally {
            jdbc.execute("ALTER TABLE quring_audit_log_away RENAME TO quring_audit_log");
        }
        assertThat(send("POST", "/api/apps/admin/file-saves", AppDirs.ADA, save).getStatus()).isEqualTo(204);
    }

    @Test
    void aFileSaveWithoutAPersonOrWithoutATypeAndSizeIsRefusedAndLeavesNoLine() throws Exception {
        assertThat(send("POST", "/api/apps/admin/file-saves", null,
                "{\"mimeType\":\"text/csv\",\"bytes\":1}").getStatus()).isEqualTo(401);
        for (String bad : List.of("{\"bytes\":1}", "{\"mimeType\":\"text/csv\"}", "{\"mimeType\":\"text/csv\",\"bytes\":-1}",
                "{\"mimeType\":\"../etc\",\"bytes\":1}")) {
            assertThat(send("POST", "/api/apps/admin/file-saves", AppDirs.ADA, bad).getStatus()).as(bad).isEqualTo(400);
        }
        assertThat(send("POST", "/api/apps/-dash-first/file-saves", AppDirs.ADA,
                "{\"mimeType\":\"text/csv\",\"bytes\":1}").getStatus()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'FILE_SAVED'",
                Integer.class)).isZero();
    }
}
