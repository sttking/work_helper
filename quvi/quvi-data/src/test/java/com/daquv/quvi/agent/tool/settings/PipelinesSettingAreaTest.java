package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import com.daquv.quvi.service.atrest.SealedPasswordOpener;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.PipelineView;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.pipeline.PipelineService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — an HTTP source's key never passes through the agent: a value the agent puts in sourceKey is
 * refused before anything is saved, the agent can only mark it for the System Admin who confirms the card to type, the
 * press saves that typed key, and neither the card, the result nor a read carries the key — a read says only whether
 * one is set. Pipelines are read by System Admins only, and the refusal a Universe Admin gets names System Admin, so the
 * answer can say whom to ask.
 *
 * Rule: DP-I9
 */
class PipelinesSettingAreaTest {

    private static final String USER = "user1";
    private static final String TYPED_KEY = "typed-key-0001";
    private static final Map<String, Object> SECRET = Map.of("secret", true);

    private final SettingService settings = mock(SettingService.class);
    private final PipelineService pipelines = mock(PipelineService.class);
    private final DbSourceService dbSources = mock(DbSourceService.class);
    private final PipelinesSettingArea area = new PipelinesSettingArea(pipelines, dbSources, SealedPasswordOpener.none());
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        when(dbSources.labelsByConnectionId()).thenReturn(Map.of(5L, "postgresql://db1:5432/mart"));
        when(pipelines.validate(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        when(pipelines.list()).thenReturn(List.of(saved(true)));
        when(pipelines.save(anyString(), isNull(), any())).thenReturn(saved(true));
        authenticateAs(QuviRole.SYSTEM_ADMIN);
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aKeyTheAgentWritesIsRefusedAndNothingIsSaved() throws Exception {
        Map<String, Object> values = newPipeline();
        values.put("sourceKey", TYPED_KEY);

        JsonNode res = edit(values, true);

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("sourceKey is a secret");
        verify(pipelines, never()).save(anyString(), any(), any());
    }

    @Test
    void theAgentMarksTheKeyAndTheCardAsksThePersonForIt() throws Exception {
        Map<String, Object> values = newPipeline();
        values.put("sourceKey", SECRET);

        JsonNode data = edit(values, true).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("secretFields").get(0).asText()).isEqualTo("sourceKey");
        assertThat(data.path("changes").toString()).doesNotContain("sourceKey\"");
        verify(pipelines, never()).save(anyString(), any(), any());
    }

    @Test
    void aSourceThatSendsAKeyNeedsOneMarkedForThePerson() throws Exception {
        JsonNode res = edit(newPipeline(), false);

        assertThat(res.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("{\"secret\": true}");
        verify(pipelines, never()).save(anyString(), any(), any());
    }

    @Test
    void thePressSavesTheTypedKeyAndNeitherResultNorReadCarriesIt() throws Exception {
        Map<String, Object> values = newPipeline();
        values.put("sourceKey", SECRET);
        state.setConfirmCardApply(true);
        state.setCardSecrets(Map.of("sourceKey", TYPED_KEY));

        JsonNode res = edit(values, true);
        JsonNode read = get();

        ArgumentCaptor<PipelineSaveRequest> saved = ArgumentCaptor.forClass(PipelineSaveRequest.class);
        verify(pipelines).save(eq(USER), isNull(), saved.capture());
        assertThat(saved.getValue().sourceKey()).isEqualTo(TYPED_KEY);
        assertThat(res.toString()).doesNotContain(TYPED_KEY);
        JsonNode row = read.path("data").path("body").path("value").get(0);
        assertThat(row.path("sourceKeySet").asBoolean()).isTrue();
        assertThat(read.toString()).doesNotContain(TYPED_KEY);
    }

    @Test
    void aUniverseAdminIsRefusedAndToldThatASystemAdminReadsPipelines() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        JsonNode res = get();

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(res.path("error").path("message").asText()).contains("(System Admin)");
        verify(pipelines, never()).list();
    }

    private static Map<String, Object> newPipeline() {
        Map<String, Object> values = new HashMap<>();
        values.put("name", "daily_rates");
        values.put("sourceKind", "HTTP");
        values.put("targetDbSourceId", 5);
        values.put("definition", Map.of(
                "http", Map.of("url", "https://api.example.com/rates", "keyIn", "HEADER", "keyName", "X-Api-Key"),
                "streams", List.of(Map.of("table", "rates", "syncMode", "FULL_REFRESH_OVERWRITE",
                        "columns", List.of(Map.of("name", "rate", "type", "DECIMAL"))))));
        return values;
    }

    private static PipelineView saved(boolean keySet) {
        PipelineDefinition def = new PipelineDefinition(new PipelineDefinition.HttpSource(null,
                "https://api.example.com/rates", null, null, null, PipelineDefinition.KeyPlacement.HEADER, "X-Api-Key",
                null, null, null, null), null, List.of(new PipelineDefinition.Stream("rates",
                SyncMode.FULL_REFRESH_OVERWRITE, null, null, List.of(PipelineDefinition.Column.of("rate",
                PipelineDefinition.NeutralType.DECIMAL, null, null, null, null, null)), null, null, null, null, null,
                null, null, null, null, null)));
        return new PipelineView(9L, "daily_rates", PipelineSourceKind.HTTP, 5L, "postgresql://db1:5432/mart", null,
                null, false, keySet, USER, null, null, 0, false, null, def, List.of(),
                List.of(), List.of(), "OFF", null, null, USER, null, null, null, false, 3L);
    }

    private JsonNode get() throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.PIPELINES,
                settings, new SettingAreas(List.of(area)));
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_PIPELINES.wire(), handler.execute(state, ToolName.READ_PIPELINES.wire(),
                Map.of("area", "pipelines"))));
    }

    private JsonNode edit(Map<String, Object> values, boolean confirm) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "pipelines");
        args.put("op", "add");
        args.put("values", values);
        args.put("confirm", confirm);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(SettingBundle.PIPELINES,
                settings, new SettingAreas(List.of(area)));
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.EDIT_PIPELINES.wire(), handler.execute(state, ToolName.EDIT_PIPELINES.wire(), args)));
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
