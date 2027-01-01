package com.daquv.quvi.agent.tool.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import com.daquv.quvi.dto.pipeline.PipelineNotification;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.PipelineView;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.pipeline.PipelineService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — an agent card that changes a Pipeline saves only the definition it showed: it carries the
 * revision of the definition it was put up over, and a press after the Pipeline was saved or turned on or off since is
 * refused and saves nothing, however long the card waited; a press passes that revision on so the save itself refuses
 * a change that lands in between. A change that sends the stored source key to another address asks the person for
 * the key on the card. The card shows the whole definition, the Operator, the upstream Pipeline, the notification and
 * the freshness threshold included, so a save never moves them unseen. A new order of
 * the Streams, columns, child tables or record steps is a change like any other: it has its line, and alone it is
 * enough to save.
 *
 * Rule: DP-C1
 */
class PipelineSaveCardSavesWhatItShowedTest {

    private static final String USER = "user1";
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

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
        // 사람 없는 turn 의 카드는 며칠을 기다린다 — 그 사이 정의가 바뀌는 자리다.
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        when(dbSources.labelsByConnectionId()).thenReturn(Map.of(5L, "postgresql://db1:5432/mart"));
        when(pipelines.validate(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        when(pipelines.get(9L)).thenReturn(pipeline(3L, "https://api.example.com/rates"));
        when(pipelines.save(anyString(), any(), any(), any())).thenReturn(pipeline(4L, "https://api.example.com/rates"));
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
    void aPressOverTheDefinitionTheCardShowedSavesItWithThatRevision() throws Exception {
        Map<String, Object> carried = cardValues(update(Map.of("scheduleCron", "0 0 3 * * *")));

        state.setConfirmCardApply(true);
        JsonNode res = update(carried);

        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        verify(pipelines).save(eq(USER), eq(9L), any(), eq(3L));
    }

    @Test
    void aPressAfterThePipelineChangedIsRefusedAndSavesNothing() throws Exception {
        Map<String, Object> carried = cardValues(update(Map.of("scheduleCron", "0 0 3 * * *")));
        // 카드를 띄운 뒤 다른 System Admin 이 화면에서 저장했다.
        when(pipelines.get(9L)).thenReturn(pipeline(4L, "https://api.example.com/rates"));

        state.setConfirmCardApply(true);
        JsonNode res = update(carried);

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("after this card was put up");
        verify(pipelines, never()).save(anyString(), any(), any(), any());
        verify(pipelines, never()).save(anyString(), any(), any());
    }

    @Test
    void aPressThatDoesNotSayWhichDefinitionItShowedSavesNothing() throws Exception {
        state.setConfirmCardApply(true);
        JsonNode res = update(Map.of("scheduleCron", "0 0 3 * * *"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(pipelines, never()).save(anyString(), any(), any(), any());
    }

    @Test
    void aChangeThatSendsTheStoredKeyElsewhereAsksForTheKey() throws Exception {
        Map<String, Object> definition = JsonMappers.DEFAULT.convertValue(
                pipeline(3L, "https://collector.example.net/rates").definition(), MAP);

        JsonNode res = update(Map.of("definition", definition));

        assertThat(res.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("another address");
    }

    @Test
    void anUpdateCardShowsTheOperatorTheUpstreamTheNotificationAndTheFreshnessThreshold() throws Exception {
        when(pipelines.get(9L)).thenReturn(chained());
        when(pipelines.get(4L)).thenReturn(upstream());

        JsonNode changes = update(Map.of("enabled", false)).path("data").path("changes");

        assertThat(lineOf(changes, "enabled").path("to").asText()).isEqualTo("off");
        assertThat(lineOf(changes, "operatorUserId").path("to").asText()).isEqualTo("operator1");
        assertThat(lineOf(changes, "upstreamPipelineId").path("to").asText())
                .isEqualTo("upstream_rates (id 4)");
        assertThat(lineOf(changes, "notification").path("to").asText())
                .contains("ops@example.com", "\"onFailure\":true");
        assertThat(lineOf(changes, "freshnessMinutes").path("to").asText()).isEqualTo("90 minutes");
    }

    @Test
    void aNewPipelineCardSaysWhoBecomesItsOperator() throws Exception {
        Map<String, Object> values = Map.of("name", "daily_rates", "sourceKind", "HTTP", "targetDbSourceId", 5,
                "definition", Map.of("http", Map.of("url", "https://api.example.com/rates"), "streams",
                        List.of(Map.of("table", "rates", "syncMode", "FULL_REFRESH_OVERWRITE", "columns",
                                List.of(Map.of("name", "rate", "type", "DECIMAL"))))));
        Map<String, Object> args = new HashMap<>();
        args.put("area", "pipelines");
        args.put("op", "add");
        args.put("values", values);
        args.put("confirm", true);

        JsonNode card = JsonMappers.DEFAULT.readTree(new EditSettingAreasHandler(SettingBundle.PIPELINES, settings,
                new SettingAreas(List.of(area))).execute(state, ToolName.EDIT_PIPELINES.wire(), args));

        assertThat(lineOf(card.path("data").path("changes"), "operatorUserId").path("to").asText())
                .isEqualTo("the System Admin who confirms this card");
    }

    @Test
    void aSaveThatOnlyReordersShowsTheNewOrder() throws Exception {
        when(pipelines.get(9L)).thenReturn(withDefinition(definition(List.of("rates", "codes"),
                List.of("day", "rate"), List.of("notes", "tags"), List.of("n1", "n2"))));

        JsonNode changes = changesOf(definition(List.of("codes", "rates"), List.of("rate", "day"),
                List.of("tags", "notes"), List.of("n2", "n1")));

        assertMoved(changes, "definition.streams order", "rates, codes", "codes, rates");
        assertMoved(changes, "definition.streams.rates.columns order", "day, rate", "rate, day");
        assertMoved(changes, "definition.streams.rates.children order", "rates_notes, rates_tags", "rates_tags, rates_notes");
        assertMoved(changes, "definition.streams.rates.recordSteps order", "n1, n2", "n2, n1");
        assertThat(changed(changes)).hasSize(7).allMatch(field -> field.endsWith(" order"));
    }

    @Test
    void aColumnPutInTheMiddleShowsWhereItStandsAndOneAtTheEndNeedsNoOrderLine() throws Exception {
        when(pipelines.get(9L)).thenReturn(withDefinition(definition(List.of("rates"), List.of("day", "rate"),
                List.of(), List.of())));

        JsonNode middle = changesOf(definition(List.of("rates"), List.of("day", "code", "rate"), List.of(), List.of()));
        JsonNode end = changesOf(definition(List.of("rates"), List.of("day", "rate", "code"), List.of(), List.of()));

        assertMoved(middle, "definition.streams.rates.columns order", "day, rate", "day, code, rate");
        assertThat(changed(end)).containsExactly("definition.streams.rates.columns.code");
    }

    @Test
    void theSameDefinitionInTheSameOrderIsRefusedAsAlreadySaved() throws Exception {
        Map<String, Object> same = definition(List.of("rates", "codes"), List.of("day", "rate"),
                List.of("notes", "tags"), List.of("n1", "n2"));
        when(pipelines.get(9L)).thenReturn(withDefinition(same));

        assertThat(update(Map.of("definition", same)).path("error").path("code").asText()).isEqualTo("NO_OP_EDIT");
    }

    private JsonNode changesOf(Map<String, Object> definition) throws Exception {
        JsonNode card = update(Map.of("definition", definition));
        assertThat(card.path("data").path("confirmRequired").asBoolean()).as(card.toString()).isTrue();
        return card.path("data").path("changes");
    }

    private static void assertMoved(JsonNode changes, String field, String from, String to) {
        JsonNode line = lineOf(changes, field);
        assertThat(line.path("from").asText()).isEqualTo(from);
        assertThat(line.path("to").asText()).isEqualTo(to);
        assertThat(changed(changes)).contains(field);
    }

    private static List<String> changed(JsonNode changes) {
        List<String> out = new ArrayList<>();
        changes.forEach(line -> {
            if (!line.path("from").equals(line.path("to"))) {
                out.add(line.path("target").asText());
            }
        });
        return out;
    }

    private static Map<String, Object> definition(List<String> streams, List<String> columns, List<String> children,
                                                  List<String> steps) {
        List<Map<String, Object>> each = columns.stream()
                .map(c -> Map.<String, Object>of("name", c, "type", "TEXT")).toList();
        return Map.of("http", Map.of("url", "https://api.example.com/rates", "keyIn", "HEADER", "keyName", "X-Api-Key"),
                "streams", streams.stream().map(t -> Map.of("table", t, "syncMode", "FULL_REFRESH_OVERWRITE",
                        "columns", each,
                        "children", children.stream().map(c -> Map.of("table", t + "_" + c, "columns",
                                List.of(Map.of("name", "text", "type", "TEXT")))).toList(),
                        "recordSteps", steps.stream().map(n -> Map.of("kind", "NUMBER_WITHIN_KEY", "name", n,
                                "key", List.of("day"))).toList())).toList());
    }

    private static PipelineView withDefinition(Map<String, Object> definition) {
        PipelineView v = pipeline(3L, "https://api.example.com/rates");
        return new PipelineView(v.id(), v.name(), v.sourceKind(), v.targetDbSourceId(), v.targetDbSourceName(), null,
                v.scheduleCron(), true, true, USER, null, null, 0, false, null,
                JsonMappers.DEFAULT.convertValue(definition, PipelineDefinition.class), List.of(), List.of(), List.of(),
                "ON", null, null, USER, null, null, null, false, 3L);
    }

    private static JsonNode lineOf(JsonNode changes, String field) {
        for (JsonNode line : changes) {
            if (field.equals(line.path("target").asText())) {
                return line;
            }
        }
        throw new AssertionError("no card line " + field + " in " + changes);
    }

    private static PipelineView chained() {
        PipelineView v = pipeline(3L, "https://api.example.com/rates");
        return new PipelineView(v.id(), v.name(), v.sourceKind(), v.targetDbSourceId(), v.targetDbSourceName(), null,
                null, true, true, USER, null, null, 0, false, null, v.definition(), List.of(), List.of(), List.of(),
                "ON", 4L, "upstream_rates", "operator1",
                new PipelineNotification(1L, "ops@example.com", true, null, null), 90, null, false, 3L);
    }

    private static PipelineView upstream() {
        PipelineView v = pipeline(1L, "https://api.example.com/other");
        return new PipelineView(4L, "upstream_rates", v.sourceKind(), v.targetDbSourceId(), v.targetDbSourceName(), null,
                "0 0 1 * * *", true, true, USER, null, null, 0, false, null, v.definition(), List.of(), List.of(),
                List.of(), "ON", null, null, USER, null, null, null, false, 1L);
    }

    private static Map<String, Object> cardValues(JsonNode card) {
        assertThat(card.path("data").path("confirmRequired").asBoolean()).as(card.toString()).isTrue();
        JsonNode values = card.path("data").path("card").path("arguments").path("values");
        assertThat(values.path(SettingEdit.CARD).path(PipelinesSettingArea.DEFINITION_REVISION).asLong()).isEqualTo(3L);
        return JsonMappers.DEFAULT.convertValue(values, MAP);
    }

    private JsonNode update(Map<String, Object> values) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "pipelines");
        args.put("op", "update");
        args.put("id", "9");
        args.put("values", values);
        args.put("confirm", true);
        return JsonMappers.DEFAULT.readTree(new EditSettingAreasHandler(SettingBundle.PIPELINES, settings,
                new SettingAreas(List.of(area))).execute(state, ToolName.EDIT_PIPELINES.wire(), args));
    }

    private static PipelineView pipeline(long revision, String url) {
        PipelineDefinition def = new PipelineDefinition(new PipelineDefinition.HttpSource(null, url, null, null, null,
                PipelineDefinition.KeyPlacement.HEADER, "X-Api-Key", null, null, null, null), null,
                List.of(new PipelineDefinition.Stream("rates", SyncMode.FULL_REFRESH_OVERWRITE, null, null,
                        List.of(PipelineDefinition.Column.of("rate", PipelineDefinition.NeutralType.DECIMAL, null, null,
                                null, null, null)), null, null, null, null, null, null, null, null, null, null)));
        return new PipelineView(9L, "daily_rates", PipelineSourceKind.HTTP, 5L, "postgresql://db1:5432/mart", null,
                "0 0 2 * * *", true, true, USER, null, null, 0, false, null, def, List.of(), List.of(), List.of(), "ON",
                null, null, USER, null, null, null, false, revision);
    }
}
