package com.daquv.quvi.agent.tool.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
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

import com.daquv.quvi.service.atrest.SealedPasswordOpener;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineObjectKind;
import com.daquv.quvi.dto.pipeline.PipelinePreviewRequest;
import com.daquv.quvi.dto.pipeline.PipelinePreviewView;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.PipelineView;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.pipeline.PipelineService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the Pipelines screen's run operations reach the agent as cards on the same core path: backfill,
 * reset, revert and a one-Stream replay write nothing on the agent's call and, pressed, call the Pipeline service with
 * the period or Stream the card showed; a Stream the Pipeline does not have is refused before a card; a Pipeline
 * Object the last read still found is not taken off the list, and a release card takes a table off it only when
 * pressed; preview runs at once with no card, saves nothing and gives the agent the fields found, never the source's
 * records. A turn no person watches puts up a Pipeline card that waits and writes nothing, while another pair's card
 * is still refused there.
 *
 * Rule: DP-C1
 */
class PipelineOperationsCardTest {

    private static final String USER = "user1";

    private final SettingService settings = mock(SettingService.class);
    private final PipelineService pipelines = mock(PipelineService.class);
    private final PipelinesSettingArea area = new PipelinesSettingArea(pipelines, mock(DbSourceService.class), SealedPasswordOpener.none());
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        when(pipelines.get(9L)).thenReturn(pipeline());
        when(pipelines.objects()).thenReturn(List.of(object(31L, true), object(32L, false)));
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
    void aBackfillCardWritesNothingAndItsPressRunsThatPeriod() throws Exception {
        Map<String, Object> period = Map.of("from", "2026-12-01", "to", "2026-12-07");

        JsonNode card = edit("backfill", "9", period).path("data");
        state.setConfirmCardApply(true);
        edit("backfill", "9", period);

        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        verify(pipelines).backfill(USER, 9L, LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-07"));
    }

    @Test
    void resetRevertAndAOneStreamReplayPressWithTheStreamTheCardShowed() throws Exception {
        state.setConfirmCardApply(true);
        when(pipelines.revert(9L, "rates")).thenReturn(pipeline());

        edit("reset", "9", Map.of("stream", "rates"));
        edit("revert", "9", Map.of("stream", "rates"));
        edit("replay", "9", Map.of("runId", 4, "stream", "rates"));

        verify(pipelines).reset(USER, 9L, "rates");
        verify(pipelines).revert(9L, "rates");
        verify(pipelines).replay(USER, 9L, 4L, "rates");
    }

    @Test
    void aTurnNoPersonWatchesPutsUpAPipelineCardThatWaitsAndWritesNothing() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);

        JsonNode card = edit("backfill", "9", Map.of("from", "2026-12-01", "to", "2026-12-07")).path("data");
        JsonNode elsewhere = JsonMappers.DEFAULT.readTree(new EditSettingAreasHandler(SettingBundle.RESOURCES, settings,
                new SettingAreas(List.of(area))).execute(state, ToolName.EDIT_RESOURCES.wire(),
                new HashMap<>(Map.of("area", "dbSources", "op", "update", "id", "1", "values", Map.of("x", 1)))));

        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        assertThat(card.path("card").path("tool").asText()).isEqualTo(ToolName.EDIT_PIPELINES.wire());
        assertThat(card.path("card").path("arguments").path("op").asText()).isEqualTo("backfill");
        assertThat(card.path("message").asText()).contains("waits in this conversation");
        verify(pipelines, never()).backfill(anyString(), anyLong(), any(), any());
        assertThat(elsewhere.path("error").path("code").asText()).isEqualTo("TOOL_NOT_AVAILABLE");
    }

    @Test
    void aStreamThePipelineDoesNotHaveIsRefusedBeforeACard() throws Exception {
        JsonNode res = edit("reset", "9", Map.of("stream", "missing"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("rates");
        verify(pipelines, never()).reset(anyString(), anyLong(), anyString());
    }

    @Test
    void anObjectTheLastReadStillFoundStaysOnTheList() throws Exception {
        state.setConfirmCardApply(true);

        JsonNode present = edit("removeObject", "31", Map.of());
        edit("removeObject", "32", Map.of());

        assertThat(present.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        verify(pipelines, never()).removeObject(31L);
        verify(pipelines).removeObject(32L);
    }

    @Test
    void aReleaseCardWritesNothingAndItsPressTakesTheTableOffTheList() throws Exception {
        JsonNode card = edit("releaseObject", "31", Map.of()).path("data");
        JsonNode missing = edit("releaseObject", "32", Map.of());
        verify(pipelines, never()).releaseObject(anyLong());
        state.setConfirmCardApply(true);
        edit("releaseObject", "31", Map.of());

        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        assertThat(missing.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        verify(pipelines).releaseObject(31L);
    }

    @Test
    void previewRunsAtOnceWithTheStoredKeyAndNoCard() throws Exception {
        when(pipelines.preview(eq(USER), any())).thenReturn(new PipelinePreviewView("rates", 1,
                List.of("{\"rate\": 1.25}"), List.of(), List.of()));
        Map<String, Object> args = new HashMap<>(Map.of("area", "pipelines", "op", "test", "test", "preview",
                "id", "9", "values", Map.of("stream", "rates")));

        JsonNode res = JsonMappers.DEFAULT.readTree(handler().execute(state, ToolName.EDIT_PIPELINES.wire(), args));

        ArgumentCaptor<PipelinePreviewRequest> asked = ArgumentCaptor.forClass(PipelinePreviewRequest.class);
        verify(pipelines).preview(eq(USER), asked.capture());
        assertThat(asked.getValue().pipelineId()).isEqualTo(9L);
        assertThat(asked.getValue().stream()).isEqualTo("rates");
        assertThat(res.path("data").path("confirmRequired").asBoolean()).isFalse();
        assertThat(res.toString()).doesNotContain("1.25");
        verify(pipelines, never()).save(anyString(), any(), any());
    }

    private JsonNode edit(String op, String id, Map<String, Object> values) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "pipelines");
        args.put("op", op);
        args.put("id", id);
        if (!values.isEmpty()) {
            args.put("values", values);
        }
        args.put("confirm", true);
        return JsonMappers.DEFAULT.readTree(handler().execute(state, ToolName.EDIT_PIPELINES.wire(), args));
    }

    private EditSettingAreasHandler handler() {
        return new EditSettingAreasHandler(SettingBundle.PIPELINES, settings, new SettingAreas(List.of(area)));
    }

    private static PipelineView pipeline() {
        PipelineDefinition def = new PipelineDefinition(new PipelineDefinition.HttpSource(null,
                "https://api.example.com/rates", null, null, null, PipelineDefinition.KeyPlacement.HEADER, "X-Api-Key",
                null, null, null, null), null, List.of(new PipelineDefinition.Stream("rates",
                SyncMode.FULL_REFRESH_OVERWRITE, null, null, List.of(PipelineDefinition.Column.of("rate",
                PipelineDefinition.NeutralType.DECIMAL, null, null, null, null, null)), null, null, null, null, null,
                null, null, null, null, null)));
        PipelineView.StreamView stream = new PipelineView.StreamView("rates", SyncMode.FULL_REFRESH_OVERWRITE,
                List.of(), null, 1, 0, 0, null, List.of(), Map.of(), List.of(OffsetDateTime.parse(
                "2026-12-11T01:00:00Z")), false);
        return new PipelineView(9L, "daily_rates", PipelineSourceKind.HTTP, 5L, "postgresql://db1:5432/mart", null,
                null, true, true, USER, null, null, 0, false, null, def, List.of(),
                List.of(), List.of(stream), "ON", null, null, USER, null, null, null, false, 3L);
    }

    private static PipelineView.ObjectView object(Long id, boolean present) {
        return new PipelineView.ObjectView(id, 9L, "daily_rates", 5L, "postgresql://db1:5432/mart",
                PipelineObjectKind.TABLE, null, "rates_" + id, null, "rates", null, present, null, null, null);
    }
}
