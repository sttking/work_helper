package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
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

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — where a tool call is authorised, a {@code CallDataEndpoint} naming a Data Endpoint id that the app's manifest
 * does not list is refused before anything is called, and so is a {@code ReadDataEndpoint} naming one; an app whose manifest
 * lists none is not judged by id. Only the two tools that run a Data Endpoint by its id are judged this way.
 *
 * Rule: QAP-C19, QAP-I1
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class AppDataEndpointGateTest {

    private static final Map<String, List<String>> TOOLS = Map.of("quvi-data", List.of("CallDataEndpoint", "ListTables"));

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AppSaves saves;
    @Autowired
    private ObjectMapper json;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_app_share_target");
        jdbc.update("DELETE FROM quring_app");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'app_bundle'");
        jdbc.update("DELETE FROM quring_app_bundle");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        GroupRows.reach(jdbc, "ada", 1L);
    }

    private void save(String id, List<String> dataEndpoints) {
        AppSaves.Plan plan = saves.planConverted("ada", new AppSaves.Request(id, "Sales", null, null, null, TOOLS, dataEndpoints, null),
                Map.of("index.html", "<p>hi</p>".getBytes(StandardCharsets.UTF_8)));
        saves.commit(plan);
    }

    private MockHttpServletResponse call(String app, String tool, String arguments) throws Exception {
        return mvc.perform(post("/api/apps/" + app + "/tool-calls").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, AppDirs.ADA)
                .content("{\"server\":\"quvi-data\",\"name\":\"" + tool + "\",\"arguments\":" + arguments + "}"))
                .andReturn().getResponse();
    }

    private boolean refusedAsUndeclared(MockHttpServletResponse response) throws Exception {
        JsonNode body = json.readTree(response.getContentAsString());
        return response.getStatus() == 200 && "error".equals(body.path("status").asText())
                && body.path("text").asText().contains("not declared in this app's manifest");
    }

    @Test
    void anIdTheManifestDoesNotListIsRefusedAndAListedOneIsHandedOn() throws Exception {
        save("sales", List.of("endpoint-a1"));

        assertThat(refusedAsUndeclared(call("sales", "CallDataEndpoint", "{\"endpointId\":\"endpoint-other\"}"))).isTrue();
        assertThat(refusedAsUndeclared(call("sales", "CallDataEndpoint", "{}"))).isTrue();
        assertThat(refusedAsUndeclared(call("sales", "CallDataEndpoint", "{\"endpointId\":[\"endpoint-a1\"]}"))).isTrue();
        // This deployment attaches no MCP server, so a call that is handed on ends as not found — which is not a refusal here.
        assertThat(refusedAsUndeclared(call("sales", "CallDataEndpoint", "{\"endpointId\":\"endpoint-a1\"}"))).isFalse();
    }

    @Test
    void theReadToolIsJudgedByTheSameList() throws Exception {
        save("sales", List.of("endpoint-a1"));

        assertThat(refusedAsUndeclared(call("sales", "ReadDataEndpoint", "{\"endpointId\":\"endpoint-other\"}"))).isTrue();
        assertThat(refusedAsUndeclared(call("sales", "ReadDataEndpoint", "{}"))).isTrue();
        assertThat(refusedAsUndeclared(call("sales", "ReadDataEndpoint", "{\"endpointId\":\"endpoint-a1\"}"))).isFalse();
    }

    @Test
    void anAppThatListsNoIdIsNotJudgedByIdAndAnotherToolIsNeverJudgedByIt() throws Exception {
        save("open", List.of());
        save("sales", List.of("endpoint-a1"));

        assertThat(refusedAsUndeclared(call("open", "CallDataEndpoint", "{\"endpointId\":\"endpoint-anything\"}"))).isFalse();
        assertThat(refusedAsUndeclared(call("sales", "ListTables", "{\"endpointId\":\"endpoint-other\"}"))).isFalse();
        assertThat(refusedAsUndeclared(call("not-held-here", "CallDataEndpoint", "{\"endpointId\":\"endpoint-x\"}"))).isFalse();
    }
}
