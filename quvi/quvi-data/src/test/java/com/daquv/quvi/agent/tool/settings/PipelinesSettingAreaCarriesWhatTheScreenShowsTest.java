package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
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

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineNotification;
import com.daquv.quvi.dto.pipeline.PipelineObjectKind;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.PipelineView;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.atrest.SealedPasswordOpener;
import com.daquv.quvi.service.pipeline.PipelineService;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — what the agent reads of a Pipeline is what the Pipelines screen shows of it: the upstream Pipeline,
 * Operator, notification and freshness (with how stale it is), each Stream's state, and each Pipeline Object's presence,
 * row count and last load. A save carries those four too: what it names replaces the saved value (null or empty clears
 * it), what it leaves out stays, and a notification with a key the screen has no field for is refused.
 *
 * Rule: DP-C2
 */
class PipelinesSettingAreaCarriesWhatTheScreenShowsTest {

    private static final String USER = "user1";
    private static final OffsetDateTime AT = OffsetDateTime.parse("2026-12-01T02:00:00+09:00");

    private final SettingService settings = mock(SettingService.class);
    private final PipelineService pipelines = mock(PipelineService.class);
    private final DbSourceService dbSources = mock(DbSourceService.class);
    private final PipelinesSettingArea area = new PipelinesSettingArea(pipelines, dbSources, SealedPasswordOpener.none());
    private final AgentState state = new AgentState();

    @BeforeEach
    void setUp() {
        state.setUserId(USER);
        state.setVersionId(7L);
        when(dbSources.labelsByConnectionId()).thenReturn(Map.of(5L, "db1"));
        when(pipelines.validate(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        when(pipelines.get(9L)).thenReturn(saved());
        when(pipelines.list()).thenReturn(List.of(saved()));
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(QuviRole.SYSTEM_ADMIN));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theListAndTheOneAreReadWithTheirUpstreamOperatorNotificationAndFreshness() throws Exception {
        JsonNode row = read(Map.of("area", "pipelines")).path("data").path("body").path("value").get(0);
        JsonNode one = read(Map.of("area", "pipelines", "id", "9")).path("data").path("body").path("detail");

        for (JsonNode r : List.of(row, one)) {
            assertThat(r.path("upstreamPipelineId").asText()).isEqualTo("4");
            assertThat(r.path("upstreamPipelineName").asText()).isEqualTo("upstream_rates");
            assertThat(r.path("operatorUserId").asText()).isEqualTo("op1");
            assertThat(r.path("notification").path("universeId").asLong()).isEqualTo(1L);
            assertThat(r.path("notification").path("onFailure").asBoolean()).isTrue();
            assertThat(r.path("freshnessMinutes").asInt()).isEqualTo(60);
            assertThat(r.path("minutesSinceSuccess").asLong()).isEqualTo(90L);
            assertThat(r.path("stale").asBoolean()).isTrue();
        }
    }

    @Test
    void theOneCarriesEachStreamsStateAndEachObjectsPresenceAndRows() throws Exception {
        JsonNode one = read(Map.of("area", "pipelines", "id", "9")).path("data").path("body").path("detail");

        JsonNode stream = one.path("streams").get(0);
        assertThat(stream.path("table").asText()).isEqualTo("rates");
        assertThat(stream.path("cursor").asText()).isEqualTo("2026-11-30");
        assertThat(stream.path("addedFields").get(0).asText()).isEqualTo("volume");
        assertThat(stream.path("generations")).hasSize(1);
        JsonNode object = one.path("objects").get(0);
        assertThat(object.path("present").asBoolean()).isTrue();
        assertThat(object.path("rowCount").asLong()).isEqualTo(120L);
        assertThat(object.path("streamTable").asText()).isEqualTo("rates");
        assertThat(object.has("lastLoadAt")).isTrue();
    }

    @Test
    void aSaveThatNamesTheFourReplacesThemAndOneThatLeavesThemOutKeepsThem() {
        Map<String, Object> notification = new HashMap<>();
        notification.put("universeId", 2);
        notification.put("recipient", "ops@example.com");
        notification.put("afterFailures", 3);
        Map<String, Object> named = new HashMap<>();
        named.put("upstreamPipelineId", null);
        named.put("operatorUserId", "op2");
        named.put("notification", notification);
        named.put("freshnessMinutes", 120);

        PipelineSaveRequest replaced = planned(named);
        PipelineSaveRequest kept = planned(Map.of("name", "renamed"));

        assertThat(replaced.upstreamPipelineId()).isNull();
        assertThat(replaced.operatorUserId()).isEqualTo("op2");
        assertThat(replaced.notification()).isEqualTo(new PipelineNotification(2L, "ops@example.com", null, 3, null));
        assertThat(replaced.freshnessMinutes()).isEqualTo(120);
        assertThat(kept.name()).isEqualTo("renamed");
        assertThat(kept.upstreamPipelineId()).isEqualTo(4L);
        assertThat(kept.operatorUserId()).isEqualTo("op1");
        assertThat(kept.notification()).isEqualTo(saved().notification());
        assertThat(kept.freshnessMinutes()).isEqualTo(60);
    }

    @Test
    void aNullOrEmptyNotificationClearsItAndAnUnknownKeyIsRefused() {
        Map<String, Object> cleared = new HashMap<>();
        cleared.put("notification", null);
        assertThat(planned(cleared).notification()).isNull();
        assertThat(planned(Map.of("notification", Map.of())).notification()).isNull();

        assertThatThrownBy(() -> planned(Map.of("notification", Map.of("email", "a@b.c"))))
                .isInstanceOf(SettingRefusal.class).hasMessageContaining("no key [email]");
        assertThatThrownBy(() -> planned(Map.of("freshnessMinutes", 0))).isInstanceOf(SettingRefusal.class)
                .hasMessageContaining("minutes");
    }

    // The card's plan is what a press saves: validate receives the request the save would carry.
    private PipelineSaveRequest planned(Map<String, Object> values) {
        area.plan(new SettingScope(USER, 1L, 7L), new SettingEdit(SettingEdit.UPDATE, "9", values));
        ArgumentCaptor<PipelineSaveRequest> asked = ArgumentCaptor.forClass(PipelineSaveRequest.class);
        verify(pipelines, atLeastOnce()).validate(asked.capture(), anyLong());
        return asked.getValue();
    }

    private JsonNode read(Map<String, Object> args) throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.PIPELINES, settings,
                new SettingAreas(List.of(area)));
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_PIPELINES.wire(),
                handler.execute(state, ToolName.READ_PIPELINES.wire(), args)));
    }

    private static PipelineView saved() {
        PipelineDefinition def = new PipelineDefinition(new PipelineDefinition.HttpSource(null,
                "https://api.example.com/rates", null, null, null, PipelineDefinition.KeyPlacement.NONE, null, null, null,
                null, null), null, List.of(new PipelineDefinition.Stream("rates", SyncMode.FULL_REFRESH_OVERWRITE, null,
                null, List.of(PipelineDefinition.Column.of("rate", PipelineDefinition.NeutralType.DECIMAL, null, null,
                null, null, null)), null, null, null, null, null, null, null, null, null, null)));
        PipelineView.StreamView stream = new PipelineView.StreamView("rates", SyncMode.FULL_REFRESH_OVERWRITE, List.of(),
                null, 1, 0, 0, "2026-11-30", List.of("volume"), Map.of(), List.of(AT), false);
        PipelineView.ObjectView object = new PipelineView.ObjectView(30L, 9L, "daily_rates", 5L, "db1",
                PipelineObjectKind.TABLE, null, "rates", AT, "rates", null, true, 120L, AT, AT);
        return new PipelineView(9L, "daily_rates", PipelineSourceKind.HTTP, 5L, "db1", null, null, false, false, USER, AT,
                null, 0, false, null, def, List.of(), List.of(object), List.of(stream), "OFF", 4L, "upstream_rates",
                "op1", new PipelineNotification(1L, "ops@example.com", true, null, null), 60, 90L, true, 3L);
    }
}
