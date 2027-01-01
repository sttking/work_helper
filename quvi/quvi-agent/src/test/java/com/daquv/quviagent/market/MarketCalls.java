package com.daquv.quviagent.market;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 시험의 문 — {@code Bearer t|<id>} 로 그 사람이 되어 마켓·앱·memory·skill API 를 부르고, 표를 비운다. */
final class MarketCalls {

    static final ObjectMapper JSON = new ObjectMapper();

    private final MockMvc mvc;

    MarketCalls(MockMvc mvc) {
        this.mvc = mvc;
    }

    static void clean(JdbcTemplate jdbc) {
        for (String t : List.of("quring_market_use", "quring_market_proposal",
                "quring_market_pick", "quring_market_revision", "quring_market_item",
                "quring_app", "quring_app_bundle", "quring_custom_context",
                "quring_audit_log", "quvi_agent_custom_context", "quvi_text_store",
                "quring_deployment_setting")) {
            jdbc.update("DELETE FROM " + t);
        }
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('app_bundle', 'marketRevision',"
                + " 'marketProposal', 'customContext')");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
    }

    /** 쓸 수 있는 계정 — Universe 1 에 선다. */
    static void person(JdbcTemplate jdbc, String id) {
        TestPermissions.account(jdbc, id);
        jdbc.update("UPDATE quvi_user SET universe_id = 1 WHERE user_id = ?", id);
        GroupRows.reach(jdbc, id, 1L);
    }

    /** 그 계정이 더는 로그인하지 못한다. */
    static void leaves(JdbcTemplate jdbc, String id) {
        jdbc.update("UPDATE quvi_user SET revoked_at = CURRENT_TIMESTAMP WHERE user_id = ?", id);
    }

    /** 배포의 개인 컨텍스트 설정을 저장한다 — 저장하지 않으면 켜짐이다. */
    static void personalContext(JdbcTemplate jdbc, boolean on) {
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = 'personalContext.enabled'");
        jdbc.update("INSERT INTO quring_deployment_setting (setting_key, setting_value, updated_by, updated_at)"
                + " VALUES ('personalContext.enabled', ?, 'root', CURRENT_TIMESTAMP)", String.valueOf(on));
    }

    /** 앱 본문 하나 — 이름(주소 낱말)·표시 이름·파일 하나. */
    static ObjectNode app(String name, String title, String html) {
        ObjectNode app = JSON.createObjectNode();
        app.put("id", name);
        app.put("name", title);
        app.putObject("files").put("index.html", html);
        return app;
    }

    MockHttpServletResponse get(String who, String path) throws Exception {
        return send(MockMvcRequestBuilders.get(path), who);
    }

    MockHttpServletResponse post(String who, String path, Object body) throws Exception {
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders.post(path);
        request.contentType(MediaType.APPLICATION_JSON)
                .content(body == null ? "{}" : body instanceof String text ? text : JSON.writeValueAsString(body));
        return send(request, who);
    }

    JsonNode ok(MockHttpServletResponse response) throws Exception {
        if (response.getStatus() != 200) {
            throw new AssertionError("expected 200 but was " + response.getStatus() + ": "
                    + response.getContentAsString());
        }
        return JSON.readTree(response.getContentAsString());
    }

    static String code(MockHttpServletResponse response) throws Exception {
        return JSON.readTree(response.getContentAsString()).path("code").asText();
    }

    /** 앱을 올리고 항목 id 를 돌려준다. */
    String putUpApp(String who, String name, String html) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("app", app(name, name.toUpperCase(), html));
        body.put("requirements", "nothing");
        return ok(post(who, "/api/market/apps", body)).path("id").asText();
    }

    JsonNode pick(String who, String item, String alias, int revision) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("alias", alias);
        body.put("revision", revision);
        return ok(post(who, "/api/market/" + item + "/pick", body));
    }

    MockHttpServletResponse save(String who, String item, int base, String name, String html) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("base", base);
        body.put("app", app(name, name.toUpperCase(), html));
        return post(who, "/api/market/" + item + "/revisions", body);
    }

    /** 그 사람의 앱 목록에서 그 주소의 번들 — 없으면 null. */
    String bundleOf(String who, String address) throws Exception {
        for (JsonNode app : ok(get(who, "/api/apps")).path("items")) {
            if (app.path("id").asText().equals(address)) {
                return app.path("bundleHash").asText();
            }
        }
        return null;
    }

    JsonNode itemIn(String who, String item) throws Exception {
        for (JsonNode i : ok(get(who, "/api/market")).path("items")) {
            if (i.path("id").asText().equals(item)) {
                return i;
            }
        }
        return null;
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, String who) throws Exception {
        if (who != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer t|" + who);
        }
        return mvc.perform(request).andReturn().getResponse();
    }
}
