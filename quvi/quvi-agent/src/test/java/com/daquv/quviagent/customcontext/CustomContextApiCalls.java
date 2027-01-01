package com.daquv.quviagent.customcontext;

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

/**
 * 시험의 문 — {@code Bearer t|<id>} 로 그 사람이 되어 memory·skill API 를 부르고, 표를 비운다. 이 패키지의 시험은 모두 같은 설정으로
 * 서서 Spring context 하나를 나눠 쓴다.
 */
final class CustomContextApiCalls {

    static final ObjectMapper JSON = new ObjectMapper();

    private final MockMvc mvc;

    CustomContextApiCalls(MockMvc mvc) {
        this.mvc = mvc;
    }

    static void clean(JdbcTemplate jdbc) {
        for (String t : List.of("quring_custom_context", "quring_custom_context_change",
                "quring_audit_log", "quring_deployment_setting", "quvi_agent_custom_context",
                "quvi_text_store")) {
            jdbc.update("DELETE FROM " + t);
        }
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('customContext', 'customContextChange')");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
    }

    /** 배포의 개인 컨텍스트 설정을 저장한다 — 저장하지 않으면 켜짐이다. */
    static void personalContext(JdbcTemplate jdbc, boolean on) {
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = 'personalContext.enabled'");
        jdbc.update("INSERT INTO quring_deployment_setting (setting_key, setting_value, updated_by, updated_at)"
                + " VALUES ('personalContext.enabled', ?, 'root', CURRENT_TIMESTAMP)", String.valueOf(on));
    }

    /** 쓸 수 있는 계정 — 역할이 있으면 그 역할을, Universe 가 있으면 그 Universe 에 닿는 Group 의 구성원으로 선다. */
    static void person(JdbcTemplate jdbc, String id, Long universe, String... roles) {
        TestPermissions.account(jdbc, id);
        jdbc.update("UPDATE quvi_user SET universe_id = ? WHERE user_id = ?", universe, id);
        if (universe != null) {
            GroupRows.reach(jdbc, id, universe);
        }
        for (String role : roles) {
            TestPermissions.role(jdbc, id, role);
        }
    }

    MockHttpServletResponse get(String who, String path) throws Exception {
        return send(MockMvcRequestBuilders.get(path), who);
    }

    MockHttpServletResponse post(String who, String path, Object body) throws Exception {
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders.post(path);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON)
                    .content(body instanceof String text ? text : JSON.writeValueAsString(body));
        }
        return send(request, who);
    }

    JsonNode ok(MockHttpServletResponse response) throws Exception {
        if (response.getStatus() != 200) {
            throw new AssertionError("expected 200 but was " + response.getStatus() + ": "
                    + response.getContentAsString());
        }
        return JSON.readTree(response.getContentAsString());
    }

    static JsonNode body(MockHttpServletResponse response) throws Exception {
        return JSON.readTree(response.getContentAsString());
    }

    static String code(MockHttpServletResponse response) throws Exception {
        return body(response).path("code").asText();
    }

    /** 사람 소유 하나를 등록하고 id 를 돌려준다. */
    String personal(String who, String kind, String name, String description, String body) throws Exception {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("kind", kind);
        input.put("name", name);
        input.put("description", description);
        input.put("body", body);
        return ok(post(who, "/api/custom-context/personal", input)).path("item").path("id").asText();
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, String who) throws Exception {
        if (who != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer t|" + who);
        }
        return mvc.perform(request).andReturn().getResponse();
    }
}
