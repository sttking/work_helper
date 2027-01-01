package com.daquv.quvi.agent.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — the agent reads the settings as the Settings screen shows them to the same person and changes them only through a
 * card a Universe Admin presses: the agent's call writes nothing, whatever confirm it passes, and raises no card for a
 * person who could not press it. The card changes every value ReadResources shows — the Version's on its Branch, the
 * Universe's without one — except the switch that
 * refuses statements outside the semantic schema, and who sees each place of the chat screen, which only its own area
 * reads and changes; and its schema advertises exactly the settings it changes.
 *
 * Rule: UX-I20, UX-A13, UX-C3
 */
class SettingsToolsTest {

    private static final String USER = "user1";

    private final SettingService settings = mock(SettingService.class);
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        when(settings.loadSettingForEditor(USER, 7L)).thenAnswer(inv -> Setting.builder()
                .tableTopK(50).rejectOutsideSemanticSchema(true).chatSurfaceFloors(Map.of("dictation", "EVERYONE")).build());
        when(settings.updateSettingFields(eq(USER), any(), eq(7L)))
                .thenAnswer(inv -> Setting.builder().tableTopK(80).build());
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesACardAndWritesNothingEvenWithConfirm() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);

        JsonNode data = edit(Map.of("tableTopK", 80), true).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        // Version 의 값은 Version 도구의 카드다 — area settings 를 실어야 누를 때 다시 이 길로 온다.
        assertThat(data.path("card").path("tool").asText()).isEqualTo("EditVersions");
        assertThat(data.path("card").path("arguments").path("area").asText()).isEqualTo("settings");
        assertThat(data.path("changes").get(0).path("from").asText()).isEqualTo("50");
        assertThat(data.path("changes").get(0).path("to").asText()).isEqualTo("80");
        verify(settings, never()).updateSettingFields(anyString(), any(), any());
    }

    @Test
    void theSemanticSchemaSwitchGoesOnlyThroughItsOwnAreaWhoseCardCarriesTheWarning() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode res = edit(Map.of(VersionSettingService.REJECT_OUTSIDE_SEMANTIC_SCHEMA, false), true);

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText())
                .contains("area " + VersionSettingService.REJECT_OUTSIDE_SEMANTIC_SCHEMA);
        verify(settings, never()).updateSettingFields(anyString(), any(), any());
    }

    @Test
    void theCardChangesEveryValueGetSettingsShowsButTheSemanticSchemaSwitch() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        JsonNode data = get().path("data");
        Set<String> shown = new TreeSet<>();
        data.path("version").fieldNames().forEachRemaining(shown::add);
        data.path("outsideVersion").fieldNames().forEachRemaining(shown::add);

        shown.remove(VersionSettingService.REJECT_OUTSIDE_SEMANTIC_SCHEMA);

        assertThat(new TreeSet<>(EditSettingAreasHandler.KEYS)).isEqualTo(shown);
    }

    @Test
    void whoSeesEachPlaceOfTheChatScreenIsReadOnlyThroughItsArea() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode data = get().path("data");

        assertThat(data.path("version").has("chatSurfaceFloors")).isFalse();
        assertThat(data.path("outsideVersion").has("chatSurfaceFloors")).isFalse();
    }

    @Test
    void whoSeesEachPlaceOfTheChatScreenIsChangedThroughItsArea() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode res = edit(Map.of("chatSurfaceFloors", Map.of("dictation", "EVERYONE")), false);

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("area chatSurfaceFloors", "op update");
    }

    @Test
    void aUniverseValueRaisesACardOnMainWithoutABranch() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setBranchOpener((name, description) -> 9L);

        JsonNode data = edit(Map.of("webSearchBackend", "mcp"), false).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("changes").get(0).path("target").asText()).isEqualTo("webSearchBackend");
        assertThat(state.getVersionId()).isEqualTo(7L);
    }

    @Test
    void aVersionSettingOnMainAsksForABranch() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);
        state.setBranchOpener((name, description) -> 9L);

        JsonNode res = edit(Map.of("tableTopK", 80), false);

        assertThat(res.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(res.path("error").path("message").asText()).contains("CreateBranch");
    }

    @Test
    void aUniverseAdminsPressSavesTheUniversesValueAsTheScreenDoes() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);
        when(settings.updateSettingFields(eq(USER), any(), eq(7L)))
                .thenAnswer(inv -> Setting.builder().webSearchBackend("mcp").build());

        JsonNode data = edit(Map.of("webSearchBackend", "mcp"), true).path("data");

        assertThat(data.path("settings").path("webSearchBackend").asText()).isEqualTo("mcp");
    }

    @Test
    void aPressWithoutUniverseAdminChangesNothing() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        JsonNode res = edit(Map.of("tableTopK", 80), true);

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(settings, never()).updateSettingFields(anyString(), any(), any());
    }

    @Test
    void aPersonWithoutUniverseAdminGetsNoCard() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);

        JsonNode res = edit(Map.of("tableTopK", 80), false);

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(res.path("error").path("message").asText()).contains("Universe Admin");
        assertThat(res.path("data").path("confirmRequired").asBoolean()).isFalse();
    }

    @Test
    void anAdminWithoutASemanticLayerLevelGetsNoCardForAVersionSetting() throws Exception {
        for (QuviRole admin : List.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN)) {
            authenticateAs(admin);

            JsonNode res = edit(Map.of("tableTopK", 80), false);

            assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
            assertThat(res.path("error").path("message").asText()).contains("SL_EDITOR");
            assertThat(res.path("data").path("confirmRequired").asBoolean()).isFalse();
        }
    }

    @Test
    void aUniverseAdminsPressSavesOnTheConversationsVersionAsTheScreenDoes() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        JsonNode data = edit(Map.of("tableTopK", 80), true).path("data");

        assertThat(data.path("settings").path("tableTopK").asInt()).isEqualTo(80);
        verify(settings).updateSettingFields(eq(USER), any(), eq(7L));
    }

    @Test
    void theCardsSchemaAdvertisesExactlyTheSettingsItChanges() throws Exception {
        JsonNode schema = JsonMappers.DEFAULT.readTree(
                SeedManifest.readSeededToolParameters().get(ToolName.EDIT_RESOURCES.wire()));
        Set<String> advertised = new TreeSet<>();
        schema.path("properties").path("settings").path("properties").fieldNames().forEachRemaining(advertised::add);

        assertThat(advertised).isEqualTo(new TreeSet<>(EditSettingAreasHandler.keysOf(SettingBundle.RESOURCES)));
        assertThat(advertised).doesNotContain(VersionSettingService.REJECT_OUTSIDE_SEMANTIC_SCHEMA);
    }

    // Settings 화면의 값은 두 도구가 나눠 읽는다 — Universe·배포 값은 ReadResources, Version 값은 ReadVersions area settings.
    // 둘을 합쳐 화면 하나로 본다(hidden 은 합친다).
    private JsonNode get() throws Exception {
        JsonNode outside = JsonMappers.DEFAULT.readTree(new ReadSettingAreasHandler(SettingBundle.RESOURCES, settings, SettingAreas.none()).execute(state, ToolName.READ_RESOURCES.wire(), Map.of()));
        JsonNode version = JsonMappers.DEFAULT.readTree(new ReadSettingAreasHandler(SettingBundle.VERSIONS, settings, SettingAreas.none()).execute(state, ToolName.READ_VERSIONS.wire(),
                Map.of("area", "settings")));
        ObjectNode merged = ((ObjectNode) outside.path("data")).deepCopy();
        version.path("data").fields().forEachRemaining(e -> {
            if (e.getKey().equals("hidden") && merged.has("hidden")) {
                ((ArrayNode) merged.get("hidden")).addAll((ArrayNode) e.getValue());
            } else if (e.getValue().isObject() && merged.path(e.getKey()).isObject()) {
                ((ObjectNode) merged.get(e.getKey())).setAll((ObjectNode) e.getValue());
            } else {
                merged.set(e.getKey(), e.getValue());
            }
        });
        ObjectNode out = ((ObjectNode) outside).deepCopy();
        out.set("data", merged);
        return out;
    }

    // Version 의 값을 실은 카드는 EditVersions area settings, 그 밖은 EditResources 다.
    private JsonNode edit(Map<String, Object> values, boolean confirm) throws Exception {
        boolean versionSide = values.keySet().stream().anyMatch(VersionSettingService.KEYS::contains);
        Map<String, Object> args = new HashMap<>();
        args.put("settings", values);
        args.put("confirm", confirm);
        SettingBundle bundle = versionSide ? SettingBundle.VERSIONS : SettingBundle.RESOURCES;
        if (versionSide) {
            args.put("area", "settings");
        }
        EditSettingAreasHandler handler = new EditSettingAreasHandler(bundle, settings, SettingAreas.none());
        return JsonMappers.DEFAULT.readTree(handler.execute(state, bundle.edit().wire(), args));
    }

    private static void authenticateAs(QuviRole first, QuviRole... more) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(first, more));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
