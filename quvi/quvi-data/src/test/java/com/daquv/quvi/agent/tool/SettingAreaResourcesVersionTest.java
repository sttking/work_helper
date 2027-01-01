package com.daquv.quvi.agent.tool;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.ApiKeysSettingArea;
import com.daquv.quvi.agent.tool.settings.McpGatewayToolPoliciesSettingArea;
import com.daquv.quvi.agent.tool.settings.McpServersSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.CheckpointVersionController;
import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.auth.ApiKeyService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Entry;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Op;
import com.daquv.quvi.service.checkpoint.VersionChain;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a Resources Version item is read and restored through the agent through the setting area that already
 * changes it, not a tool of its own: view history shows the entries the Resources Version screen shows that person
 * (Access Admin and Auditor included, though they do not read the area itself), API Key entries carry no key value
 * and only a System Admin or Auditor sees them. op restore only raises a card, whatever confirm the agent passes;
 * only a press restores, through the item's own path under the presser's roles, recorded with its origin, and the
 * area's editor role is the one asked. An MCP Server has one restore, not a second by revision.
 *
 * Rule: MSF-C16, UX-C3, RV-C2, RV-C8, RV-I4
 */
class SettingAreaResourcesVersionTest extends BaseIntegrationTest {

    private static final String POLICIES = "mcpGatewayToolPolicies";

    @Autowired private CheckpointVersionController controller;
    @Autowired private CheckpointVersionService versions;
    @Autowired private ToolPolicyService toolPolicyService;
    @Autowired private UserRepository userRepository;
    @Autowired private ApiKeyRepository apiKeyRepository;
    @Autowired private McpGatewayToolPoliciesSettingArea policiesArea;
    @Autowired private ApiKeysSettingArea apiKeysArea;
    @Autowired private McpServersSettingArea mcpServersArea;

    private ReadSettingAreasHandler reads;
    private EditSettingAreasHandler cards;
    private AgentState state;
    private String tool;
    private String olderEntryId;

    @BeforeEach
    void setUp() {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(1L);
        SettingAreas areas = new SettingAreas(List.of(policiesArea, apiKeysArea, mcpServersArea));
        List<SettingAreaPart> parts = List.of(
                new ResourcesVersionPart(POLICIES, "MCP Gateway screen (Tool Policies)",
                        Set.of(VersionItemKind.TOOL_POLICY, VersionItemKind.TOOL_POLICY_DEFAULT), controller, versions),
                new ResourcesVersionPart("apiKeys", "API Key screen", Set.of(VersionItemKind.API_KEY), controller,
                        versions),
                new ResourcesVersionPart("mcpServers", "MCP Servers screen", Set.of(VersionItemKind.MCP_SERVER),
                        controller, versions));
        reads = new ReadSettingAreasHandler(settings, areas, parts);
        cards = new EditSettingAreasHandler(settings, areas, parts);
        state = new AgentState();
        state.setUserId("rv_operator");
        state.setVersionId(1L);
        actAs("rv_master_", UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        tool = "RvAreaTool_" + suffix();
        toolPolicyService.put(tool, policy("SL_EDITOR"));
        toolPolicyService.put(tool, policy("SL_EDITOR", "AUDITOR"));
        List<Entry> rows = versions.list(VersionChain.RESOURCES, null, 0, 200).items().stream()
                .map(CheckpointVersionService.EntryView::entry)
                .filter(e -> e.key().equals("tool:" + tool)).toList();
        olderEntryId = rows.get(1).id();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesACardShowingBothShapesAndRestoresNothingEvenWithConfirm() throws Exception {
        actAs("rv_admin_", Set.of(QuviRole.UNIVERSE_ADMIN));

        JsonNode data = restore(POLICIES, olderEntryId).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).as(data.toString()).isTrue();
        assertThat(data.path("card").path("tool").asText()).isEqualTo("EditResources");
        assertThat(data.path("card").path("arguments").path("id").asText()).isEqualTo(olderEntryId);
        JsonNode roles = changeOf(data, "roles");
        assertThat(roles.path("from").asText()).contains("SL_EDITOR", "AUDITOR");
        assertThat(roles.path("to").asText()).contains("SL_EDITOR").doesNotContain("AUDITOR");
        assertThat(toolPolicyService.read().tools().get(tool).roles()).containsExactly("SL_EDITOR", "AUDITOR");
    }

    @Test
    void aPressBySomeoneWithoutTheAreasEditorRoleRestoresNothing() throws Exception {
        state.setConfirmCardApply(true);
        actAs("rv_access_", Set.of(QuviRole.ACCESS_ADMIN));

        JsonNode res = restore(POLICIES, olderEntryId);

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(toolPolicyService.read().tools().get(tool).roles()).containsExactly("SL_EDITOR", "AUDITOR");
    }

    @Test
    void aPressRestoresAsThePresserAndRecordsTheOrigin() throws Exception {
        state.setConfirmCardApply(true);
        String presser = actAs("rv_presser_", Set.of(QuviRole.UNIVERSE_ADMIN));

        JsonNode res = restore(POLICIES, olderEntryId);

        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        assertThat(toolPolicyService.read().tools().get(tool).roles()).containsExactly("SL_EDITOR");
        Entry latest = versions.latest(VersionChain.RESOURCES, "tool:" + tool).orElseThrow();
        assertThat(latest.op()).isEqualTo(Op.RESTORE);
        assertThat(latest.restoredFrom()).isEqualTo(olderEntryId);
        assertThat(latest.actor()).isEqualTo(presser);
    }

    @Test
    void theCurrentShapeAndAnotherAreasEntryGetNoCard() throws Exception {
        String current = versions.latest(VersionChain.RESOURCES, "tool:" + tool).orElseThrow().id();

        JsonNode now = restore(POLICIES, current);
        JsonNode elsewhere = restore("mcpServers", olderEntryId);

        assertThat(now.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(elsewhere.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(elsewhere.path("error").path("message").asText()).contains("not an item of area mcpServers");
    }

    @Test
    void accessAdminAndAuditorReadTheHistoryButNotTheAreaAndAnEditorAloneReadsNeither() throws Exception {
        for (QuviRole role : List.of(QuviRole.ACCESS_ADMIN, QuviRole.AUDITOR)) {
            actAs("rv_reader_", Set.of(role));

            JsonNode history = read(POLICIES, Map.of("text", tool));
            JsonNode area = get(Map.of("area", POLICIES));

            assertThat(history.path("data").path("body").path("items").toString()).as("%s", role)
                    .contains(olderEntryId);
            assertThat(area.path("data").path("views").toString()).as("%s", role).contains("history");
            assertThat(area.path("data").has("value")).as("%s", role).isFalse();
        }
        actAs("rv_access_", Set.of(QuviRole.ACCESS_ADMIN));
        JsonNode listed = get(Map.of()).path("data").path("areas");
        assertThat(listed.toString()).contains(POLICIES);

        actAs("rv_editor_", Set.of(QuviRole.SL_EDITOR));
        assertThat(read(POLICIES, Map.of()).path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
    }

    @Test
    void anApiKeyEntryCarriesNoKeyValueAndOnlyASystemAdminOrAuditorSeesIt() throws Exception {
        String raw = "qv_live_" + UUID.randomUUID().toString().replace("-", "");
        ApiKey key = apiKeyRepository.saveAndFlush(ApiKey.builder().apiKey(raw).keyName("partner-key-" + suffix())
                .expiresAt(LocalDateTime.now().plusDays(30)).build());
        versions.record(ApiKeyService.versionItem(key), null, ApiKeyService.versionState(key));
        String entryId = versions.latest(VersionChain.RESOURCES, "apikey:" + key.getId()).orElseThrow().id();

        String list = read("apiKeys", Map.of()).toString();
        String entry = read("apiKeys", Map.of("entryId", entryId)).toString();
        JsonNode ops = get(Map.of("area", "apiKeys")).path("data").path("ops");
        actAs("rv_auditor_", Set.of(QuviRole.AUDITOR));
        String auditor = read("apiKeys", Map.of()).toString();
        actAs("rv_admin_", Set.of(QuviRole.UNIVERSE_ADMIN));
        String universeAdmin = read("apiKeys", Map.of()).toString();

        assertThat(list).contains(key.getKeyName()).doesNotContain(raw);
        assertThat(entry).contains(entryId).doesNotContain(raw);
        assertThat(ops.toString()).doesNotContain("restore");
        assertThat(auditor).contains(key.getKeyName());
        assertThat(universeAdmin).doesNotContain(key.getKeyName());
    }

    @Test
    void anMcpServerHasOneRestore() throws Exception {
        List<String> ops = new ArrayList<>();
        for (JsonNode row : get(Map.of()).path("data").path("areas")) {
            if ("mcpServers".equals(row.path("area").asText())) row.path("ops").forEach(o -> ops.add(o.asText()));
        }

        assertThat(ops).filteredOn("restore"::equals).hasSize(1);
        assertThat(mcpServersArea.ops()).doesNotContain("restore");
    }

    private JsonNode restore(String area, String entryId) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", area);
        args.put("op", "restore");
        args.put("id", entryId);
        args.put("confirm", true);
        return JsonMappers.DEFAULT.readTree(whenSuccess("EditResources", cards.execute(state, "EditResources", args)));
    }

    private JsonNode read(String area, Map<String, Object> filters) throws Exception {
        return get(Map.of("area", area, "view", "history", "filters", filters));
    }

    private JsonNode get(Map<String, Object> args) throws Exception {
        return JsonMappers.DEFAULT.readTree(whenSuccess("ReadResources", reads.execute(state, "ReadResources", new HashMap<>(args))));
    }

    private static JsonNode changeOf(JsonNode data, String target) {
        for (JsonNode c : data.path("changes")) {
            if (target.equals(c.path("target").asText())) return c;
        }
        throw new AssertionError("no change for " + target + " in " + data);
    }

    private String actAs(String prefix, Set<QuviRole> roles) {
        User user = UserFixtures.createUser(prefix + suffix());
        userRepository.save(user);
        UserFixtures.setAuthentication(user, roles);
        return user.getUserId();
    }

    private static ToolPolicyService.Policy policy(String... roles) {
        return new ToolPolicyService.Policy(List.of(roles), List.of(), List.of(), null);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
