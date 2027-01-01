package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.entity.ApiKeyStatus;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.auth.ApiKeyService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — an API Key is a System Admin's: it is refused to anyone else on the call and again on the press, it is
 * never issued here, and a read carries only its first characters.
 *
 * Rule: SEC-I9, AR-I2, UX-I20
 */
class ApiKeysSettingAreaTest {

    private static final String USER = "user1";
    private static final Long OWN = 1L;
    private static final Long VERSION = 7L;
    private static final String API_KEY = "0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0.0.v3.mldsa65.c2lnbmF0dXJlLXZhbHVlLXRoYXQtbXVzdC1zdGF5";

    private final SettingService settings = mock(SettingService.class);
    private final ApiKeyRepository keys = mock(ApiKeyRepository.class);
    private final AgentState state = new AgentState();
    private final ApiKey key = ApiKey.builder().apiKey(API_KEY).keyName("Nightly export").build();
    private SettingAreas areas;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(key, "id", 5L);
        when(keys.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(key));
        when(keys.findById(5L)).thenReturn(Optional.of(key));
        ApiKeyService apiKeys = new ApiKeyService(keys, mock(CheckpointVersionService.class));

        areas = new SettingAreas(List.of(new ApiKeysSettingArea(apiKeys)));
        state.setUserId(USER);
        state.setVersionId(VERSION);
        when(settings.universeIdOf(USER)).thenReturn(OWN);
    }

    @Test
    void anApiKeyIsReadByItsFirstCharactersOnlyAndIsNeverIssuedHere() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode read = get("apiKeys");
        JsonNode add = edit("apiKeys", "add", null, Map.of(), false);

        JsonNode row = read.path("data").path("body").path("value").get(0);
        assertThat(row.path("preview").asText()).isEqualTo(API_KEY.substring(0, 12) + "...");
        assertThat(read.toString()).doesNotContain(API_KEY).doesNotContain(API_KEY.substring(12, 40));
        assertThat(read.path("data").path("body").path("ops").toString()).isEqualTo("[\"delete\"]");
        assertThat(add.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
    }

    @Test
    void aSystemAdminsPressRevokesTheApiKey() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        JsonNode card = edit("apiKeys", "delete", "5", Map.of(), true);
        assertThat(card.path("data").path("confirmRequired").asBoolean()).as(card.toString()).isTrue();
        assertThat(key.getStatus()).isEqualTo(ApiKeyStatus.ACTIVE);

        press();
        JsonNode res = edit("apiKeys", "delete", "5", Map.of(), true);

        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        assertThat(key.getStatus()).isEqualTo(ApiKeyStatus.REVOKED);
        assertThat(res.toString()).doesNotContain(API_KEY);
    }

    @Test
    void onlyASystemAdminReadsOrRevokesApiKeysOnTheCallAndOnThePress() throws Exception {
        for (QuviRole role : List.of(QuviRole.UNIVERSE_ADMIN, QuviRole.ACCESS_ADMIN)) {
            authenticateAs(role);
            state.setConfirmCardApply(false);
            JsonNode read = get("apiKeys");
            JsonNode called = edit("apiKeys", "delete", "5", Map.of(), false);
            press();
            JsonNode pressed = edit("apiKeys", "delete", "5", Map.of(), true);

            assertThat(read.path("error").path("code").asText()).as(role.name()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
            assertThat(called.path("error").path("code").asText()).as(role.name()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
            assertThat(pressed.path("error").path("code").asText()).as(role.name()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        }
        assertThat(key.getStatus()).isEqualTo(ApiKeyStatus.ACTIVE);
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    // ── harness ──

    private void press() {
        state.setConfirmCardApply(true);
        state.setIssuedSecrets(new ArrayList<>());
    }

    private JsonNode get(String area) throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_RESOURCES.wire(), handler.execute(state, ToolName.READ_RESOURCES.wire(), Map.of("area", area))));
    }

    private JsonNode edit(String area, String op, String id, Map<String, Object> values, boolean confirm)
            throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", area);
        args.put("op", op);
        if (id != null) {
            args.put("id", id);
        }
        args.put("values", values);
        args.put("confirm", confirm);
        return JsonMappers.DEFAULT.readTree(new EditSettingAreasHandler(settings, areas)
                .execute(state, ToolName.EDIT_RESOURCES.wire(), args));
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, QuviRole.expand(EnumSet.of(role)));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
