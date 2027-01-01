package com.daquv.quviagent.screentext;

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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.group.GroupRows;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;

/**
 * invariant — a Universe's words for the chat screen's three spots are read only by people who reach that Universe, set only
 * by a System Admin or by a Universe Admin of that Universe, and a spot not set (or set blank) has no words, so the screen
 * shows the product wording there. A refused try changes nothing and is recorded; a change is recorded as which spot and
 * language changed, without the words.
 *
 * Rule: CW-I22
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data"})
@AutoConfigureMockMvc
class ScreenTextApiTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PW = "pw-screen-text-3b9e";
    private static final String READ = "/api/screen-text";
    private static final String ADMIN = "/api/admin/screen-text";
    private static final String LOGIN_COOKIE = "quvi_login";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user_role", "quvi_custom_role_member", "quvi_custom_role", "quvi_user_second_factor",
                "quvi_user_recovery_code", "quvi_login_session", "quring_mcp_oauth_grant", "quring_audit_log",
                "quring_universe_screen_text")) {
            jdbc.update("DELETE FROM " + t);
        }
        GroupRows.clear(jdbc);
        jdbc.update("DELETE FROM quvi_user");
        user("root", "SYSTEM_ADMIN", 1);
        user("uadmin", "UNIVERSE_ADMIN", 2);
        user("pat", null, 3);
        user("lee", null, 4);
        GroupRows.reach(jdbc, "uadmin", 7);
        GroupRows.reach(jdbc, "pat", 7);
        GroupRows.reach(jdbc, "lee", 8);
    }

    @Test
    void aPersonReadsTheirOwnUniversesWordsAndNoOtherUniversesAndNothingSetIsEmpty() throws Exception {
        assertThat(call("GET", READ, null, null).getStatus()).isEqualTo(401);
        String pat = token("pat");

        JsonNode none = body(call("GET", READ, pat, null));
        assertThat(none.path("universeId").asLong()).isEqualTo(7);
        assertThat(none.path("texts").size()).as("nothing set means the product wording").isZero();

        assertThat(call("POST", ADMIN + "/7", token("root"),
                Map.of("texts", Map.of("emptyHeading", Map.of("ko", "무엇이든 물어보세요", "en", "Ask anything")))).getStatus())
                .isEqualTo(200);

        JsonNode set = body(call("GET", READ, pat, null));
        assertThat(set.path("texts").path("emptyHeading").path("ko").asText()).isEqualTo("무엇이든 물어보세요");
        assertThat(set.path("texts").path("emptyHeading").path("en").asText()).isEqualTo("Ask anything");
        assertThat(set.path("texts").has("footnote")).isFalse();
        assertThat(body(call("GET", READ + "?universeId=7", pat, null)).path("universeId").asLong()).isEqualTo(7);

        assertThat(call("GET", READ + "?universeId=8", pat, null).getStatus()).as("a Universe that is not theirs")
                .isEqualTo(403);
        assertThat(body(call("GET", READ, token("lee"), null)).path("texts").size()).as("another Universe's words").isZero();
    }

    @Test
    void onlyASystemAdminOrTheUniverseAdminOfThatUniverseSetsWordsAndARefusedTryIsRecorded() throws Exception {
        Map<String, Object> words = Map.of("texts", Map.of("footnote", Map.of("ko", "근거를 확인하세요")));

        assertThat(call("POST", ADMIN + "/7", token("pat"), words).getStatus()).isEqualTo(403);
        assertThat(call("POST", ADMIN + "/8", token("uadmin"), words).getStatus()).as("another Universe").isEqualTo(403);
        assertThat(call("POST", ADMIN + "/99", token("root"), words).getStatus()).as("no Group reaches it").isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_universe_screen_text", Integer.class)).isZero();
        assertThat(jdbc.queryForList("SELECT actor FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED' ORDER BY actor",
                String.class)).containsExactly("pat", "root", "uadmin");

        assertThat(call("POST", ADMIN + "/7", token("uadmin"), words).getStatus()).isEqualTo(200);
        assertThat(call("POST", ADMIN + "/8", token("root"), words).getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForList("SELECT universe_id FROM quring_universe_screen_text ORDER BY universe_id",
                Long.class)).containsExactly(7L, 8L);
    }

    @Test
    void whoMayEditIsWhatTheAdminActionsAndTheEditableListSay() throws Exception {
        assertThat(body(call("GET", ADMIN, token("root"), null)).path("universeIds")).extracting(JsonNode::asLong)
                .containsExactly(7L, 8L);
        assertThat(body(call("GET", ADMIN, token("uadmin"), null)).path("universeIds")).extracting(JsonNode::asLong)
                .containsExactly(7L);
        assertThat(body(call("GET", ADMIN, token("pat"), null)).path("universeIds").size()).isZero();

        assertThat(adminActions("root")).contains("screenText.configure");
        assertThat(adminActions("uadmin")).contains("screenText.configure");
        assertThat(adminActions("pat")).doesNotContain("screenText.configure");
    }

    @Test
    void aBlankClearsASpotAndATooLongOrUnknownWordWritesNothingAtAllAndTheAuditNamesNoWords() throws Exception {
        String root = token("root");
        call("POST", ADMIN + "/7", root, Map.of("texts", Map.of("inputHint", Map.of("ko", "질문을 입력하세요", "en", "Type a question"))));
        assertThat(body(call("GET", READ, token("pat"), null)).path("texts").path("inputHint").size()).isEqualTo(2);

        JsonNode cleared = body(call("POST", ADMIN + "/7", root, Map.of("texts", Map.of("inputHint", Map.of("ko", "  ")))));
        assertThat(cleared.path("texts").path("inputHint").has("ko")).as("blank returns the spot to the product wording").isFalse();
        assertThat(cleared.path("texts").path("inputHint").path("en").asText()).as("a language left out is unchanged")
                .isEqualTo("Type a question");

        String tooLong = "가".repeat(170); // 510 bytes
        assertThat(call("POST", ADMIN + "/7", root, Map.of("texts", Map.of("footnote", Map.of("ko", "ok", "en", tooLong)))).getStatus())
                .isEqualTo(400);
        assertThat(call("POST", ADMIN + "/7", root, Map.of("texts", Map.of("footnote", Map.of("ko", "ok"), "banner", Map.of("ko", "x")))).getStatus())
                .isEqualTo(400);
        assertThat(call("POST", ADMIN + "/7", root, Map.of("texts", Map.of("footnote", Map.of("fr", "x")))).getStatus())
                .isEqualTo(400);
        assertThat(body(call("GET", READ, token("pat"), null)).path("texts").has("footnote"))
                .as("a refused write wrote none of its parts").isFalse();

        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log WHERE verb = 'SETTING_CHANGED'"
                + " ORDER BY 1", String.class)).containsExactly("setting:screen-text:7 inputHint.en",
                "setting:screen-text:7 inputHint.ko", "setting:screen-text:7 inputHint.ko");
    }

    private List<String> adminActions(String id) throws Exception {
        MockHttpServletResponse login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("loginId", id, "password", PW)))).andReturn().getResponse();
        JsonNode me = body(mvc.perform(get("/api/auth/account").cookie(login.getCookie(LOGIN_COOKIE))).andReturn()
                .getResponse());
        List<String> out = new ArrayList<>();
        me.path("adminActions").forEach(n -> out.add(n.asText()));
        return out;
    }

    private void user(String id, String role, long roleId) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, NULL, 0, 0, 0)", id, hasher.hash(PW), id);
        if (role != null) {
            jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                    + " granted_at) VALUES (?, ?, ?, 'DIRECT', 'root', CURRENT_TIMESTAMP)", roleId, id, role);
        }
    }

    private String token(String id) throws Exception {
        MockHttpServletResponse login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("loginId", id, "password", PW)))).andReturn().getResponse();
        assertThat(body(login).path("status").asText()).isEqualTo("signedIn");
        Cookie session = login.getCookie(LOGIN_COOKIE);
        MockHttpServletResponse r = mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        return body(r).path("accessToken").asText();
    }

    private MockHttpServletResponse call(String method, String path, String token, Map<String, ?> body) throws Exception {
        MockHttpServletRequestBuilder request = method.equals("GET") ? get(path) : post(path)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private static JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }
}
