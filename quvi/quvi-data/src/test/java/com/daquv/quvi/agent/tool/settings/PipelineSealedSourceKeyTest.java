package com.daquv.quvi.agent.tool.settings;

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
import com.daquv.quvi.service.atrest.AgeFixtures;
import com.daquv.quvi.service.atrest.SealedPasswordOpener;
import com.daquv.quvi.service.pipeline.PipelineService;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — a Pipeline's source key may arrive sealed to this QUVI on the add or update that saves the
 * Pipeline: the card shows that it comes sealed, its slot and the hosts it may be sent to, the person types nothing, and
 * the press saves the key it holds. It is refused, with nothing saved, when the definition being saved (the stored one
 * when the update leaves it alone) sends the key to a host the sealed value does not list, when the value lists no hosts,
 * when the deployment has no seal key, when the Pipeline sends no key, and on a preview. Neither card, result, refusal nor
 * read carries the key.
 *
 * Rule: DP-I9
 */
class PipelineSealedSourceKeyTest {

    private static final String USER = "user1";
    private static final String KEY = "src-key-7/Q+x";
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final SettingService settings = mock(SettingService.class);
    private final PipelineService pipelines = mock(PipelineService.class);
    private final DbSourceService dbSources = mock(DbSourceService.class);
    private final PipelinesSettingArea area = new PipelinesSettingArea(pipelines, dbSources,
            SealedPasswordOpener.withKeys(AgeFixtures.KEY_1));
    private final PipelinesSettingArea withoutSealKey = new PipelinesSettingArea(pipelines, dbSources,
            SealedPasswordOpener.none());
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        when(dbSources.labelsByConnectionId()).thenReturn(Map.of(5L, "postgresql://db1:5432/mart"));
        when(pipelines.validate(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        when(pipelines.list()).thenReturn(List.of(stored("https://api.example.com/rates")));
        when(pipelines.get(9L)).thenReturn(stored("https://api.example.com/rates"));
        when(pipelines.save(anyString(), isNull(), any())).thenReturn(stored("https://api.example.com/rates"));
        when(pipelines.save(anyString(), any(), any(), any())).thenReturn(stored("https://api.example.com/rates"));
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
    void theCardShowsThatTheKeyComesSealedWithItsSlotAndHostsAndAsksThePersonToTypeNothing() throws Exception {
        JsonNode data = edit(area, "add", null, newPipeline("https://API.example.com:8443/rates",
                AgeFixtures.SEALED_SOURCE_KEY)).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).as(data.toString()).isTrue();
        assertThat(data.has("secretFields")).isFalse();
        JsonNode line = lineOf(data.path("changes"), "sourceKey");
        assertThat(line.path("to").asText()).contains("sealed value (", "open-api.rates", "api.example.com",
                "api2.example.com");
        assertThat(data.path("changes").toString()).doesNotContain(KEY);
        verify(pipelines, never()).save(anyString(), any(), any());
    }

    @Test
    void thePressSavesTheKeyTheSealedValueHoldsAndNeitherResultNorReadCarriesIt() throws Exception {
        state.setConfirmCardApply(true);

        JsonNode res = edit(area, "add", null, newPipeline("https://api.example.com/rates",
                AgeFixtures.SEALED_SOURCE_KEY));
        JsonNode read = JsonMappers.DEFAULT.readTree(new ReadSettingAreasHandler(SettingBundle.PIPELINES, settings,
                new SettingAreas(List.of(area))).execute(state, ToolName.READ_PIPELINES.wire(),
                Map.of("area", "pipelines")));

        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        ArgumentCaptor<PipelineSaveRequest> saved = ArgumentCaptor.forClass(PipelineSaveRequest.class);
        verify(pipelines).save(eq(USER), isNull(), saved.capture());
        assertThat(saved.getValue().sourceKey()).isEqualTo(KEY);
        assertThat(res.toString()).doesNotContain(KEY, "BEGIN AGE");
        assertThat(read.path("data").path("body").path("value").get(0).path("sourceKeySet").asBoolean()).isTrue();
        assertThat(read.toString()).doesNotContain(KEY);
    }

    @Test
    void anUpdateThatLeavesTheDefinitionAloneChecksTheStoredAddressAndSavesTheKey() throws Exception {
        JsonNode card = edit(area, "update", "9", Map.of("sourceKey", AgeFixtures.SEALED_SOURCE_KEY));
        assertThat(card.path("data").path("confirmRequired").asBoolean()).as(card.toString()).isTrue();
        assertThat(lineOf(card.path("data").path("changes"), "sourceKey").path("from").asText())
                .isEqualTo("stored (not shown)");

        state.setConfirmCardApply(true);
        JsonNode res = edit(area, "update", "9", JsonMappers.DEFAULT.convertValue(
                card.path("data").path("card").path("arguments").path("values"), MAP));

        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        ArgumentCaptor<PipelineSaveRequest> saved = ArgumentCaptor.forClass(PipelineSaveRequest.class);
        verify(pipelines).save(eq(USER), eq(9L), saved.capture(), eq(3L));
        assertThat(saved.getValue().sourceKey()).isEqualTo(KEY);
    }

    @Test
    void anUpdateWhoseStoredAddressTheSealedValueDoesNotListIsRefused() throws Exception {
        when(pipelines.get(9L)).thenReturn(stored("https://collector.example.net/rates"));

        JsonNode res = edit(area, "update", "9", Map.of("sourceKey", AgeFixtures.SEALED_SOURCE_KEY));

        assertRefusedWithNothingSaved(res, "collector.example.net");
    }

    @Test
    void aSaveThatNamesAnotherAddressThanTheSealedValueListsIsRefusedBeforeACardAndOnAPress() throws Exception {
        Map<String, Object> values = newPipeline("https://collector.example.net/rates", AgeFixtures.SEALED_SOURCE_KEY);

        JsonNode asked = edit(area, "add", null, values);
        state.setConfirmCardApply(true);
        JsonNode pressed = edit(area, "add", null, values);

        for (JsonNode res : List.of(asked, pressed)) {
            assertRefusedWithNothingSaved(res, "collector.example.net");
            assertThat(res.path("error").path("message").asText()).contains("open-api.rates", "api.example.com");
        }
    }

    @Test
    void aStreamWhoseOwnPathIsOnTheListedHostKeepsTheKeyThere() throws Exception {
        Map<String, Object> values = newPipeline("https://api.example.com/v1", AgeFixtures.SEALED_SOURCE_KEY);
        values.put("definition", Map.of(
                "http", Map.of("url", "https://api.example.com/v1", "keyIn", "HEADER", "keyName", "X-Api-Key"),
                "streams", List.of(Map.of("table", "rates", "syncMode", "FULL_REFRESH_OVERWRITE",
                        "http", Map.of("path", "/rates"),
                        "columns", List.of(Map.of("name", "rate", "type", "DECIMAL"))))));

        JsonNode data = edit(area, "add", null, values).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).as(data.toString()).isTrue();
    }

    @Test
    void aSealedValueThatListsNoHostsIsRefusedAsASourceKey() throws Exception {
        JsonNode res = edit(area, "add", null, newPipeline("https://api.example.com/rates", AgeFixtures.SEALED_RO));

        assertRefusedWithNothingSaved(res, "names no hosts");
        assertThat(res.toString()).doesNotContain("p@ss w0rd");
    }

    @Test
    void aDeploymentWithoutASealKeyTakesOnlyATypedSourceKey() throws Exception {
        JsonNode res = edit(withoutSealKey, "add", null, newPipeline("https://api.example.com/rates",
                AgeFixtures.SEALED_SOURCE_KEY));

        assertRefusedWithNothingSaved(res, "no sealed values");
    }

    @Test
    void aPipelineThatSendsNoKeyRefusesASealedOneAsItRefusesATypedOne() throws Exception {
        Map<String, Object> values = newPipeline("https://api.example.com/rates", AgeFixtures.SEALED_SOURCE_KEY);
        values.put("definition", Map.of("http", Map.of("url", "https://api.example.com/rates"),
                "streams", List.of(Map.of("table", "rates", "syncMode", "FULL_REFRESH_OVERWRITE",
                        "columns", List.of(Map.of("name", "rate", "type", "DECIMAL"))))));

        JsonNode res = edit(area, "add", null, values);

        assertRefusedWithNothingSaved(res, "sends no sourceKey");
    }

    @Test
    void aPreviewTakesNoSealedSourceKey() throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "pipelines");
        args.put("op", "test");
        args.put("test", "preview");
        args.put("id", "9");
        args.put("values", Map.of("sourceKey", AgeFixtures.SEALED_SOURCE_KEY));

        JsonNode res = JsonMappers.DEFAULT.readTree(new EditSettingAreasHandler(SettingBundle.PIPELINES, settings,
                new SettingAreas(List.of(area))).execute(state, ToolName.EDIT_PIPELINES.wire(), args));

        assertThat(res.path("success").asBoolean()).as(res.toString()).isFalse();
        assertThat(res.toString()).doesNotContain(KEY);
        verify(pipelines, never()).preview(any(), any());
    }

    private void assertRefusedWithNothingSaved(JsonNode res, String reason) {
        assertThat(res.path("error").path("code").asText()).as(res.toString()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains(reason);
        assertThat(res.toString()).doesNotContain(KEY, "BEGIN AGE");
        verify(pipelines, never()).save(anyString(), any(), any());
        verify(pipelines, never()).save(anyString(), any(), any(), any());
    }

    private static JsonNode lineOf(JsonNode changes, String field) {
        for (JsonNode line : changes) {
            if (field.equals(line.path("target").asText())) {
                return line;
            }
        }
        throw new AssertionError("no card line " + field + " in " + changes);
    }

    private static Map<String, Object> newPipeline(String url, String sourceKey) {
        Map<String, Object> values = new HashMap<>();
        values.put("name", "daily_rates");
        values.put("sourceKind", "HTTP");
        values.put("targetDbSourceId", 5);
        values.put("definition", Map.of(
                "http", Map.of("url", url, "keyIn", "HEADER", "keyName", "X-Api-Key"),
                "streams", List.of(Map.of("table", "rates", "syncMode", "FULL_REFRESH_OVERWRITE",
                        "columns", List.of(Map.of("name", "rate", "type", "DECIMAL"))))));
        values.put("sourceKey", sourceKey);
        return values;
    }

    private static PipelineView stored(String url) {
        PipelineDefinition def = new PipelineDefinition(new PipelineDefinition.HttpSource(null, url, null, null, null,
                PipelineDefinition.KeyPlacement.HEADER, "X-Api-Key", null, null, null, null), null,
                List.of(new PipelineDefinition.Stream("rates", SyncMode.FULL_REFRESH_OVERWRITE, null, null,
                        List.of(PipelineDefinition.Column.of("rate", PipelineDefinition.NeutralType.DECIMAL, null, null,
                                null, null, null)), null, null, null, null, null, null, null, null, null, null)));
        return new PipelineView(9L, "daily_rates", PipelineSourceKind.HTTP, 5L, "postgresql://db1:5432/mart", null,
                null, false, true, USER, null, null, 0, false, null, def, List.of(), List.of(), List.of(), "OFF", null,
                null, USER, null, null, null, false, 3L);
    }

    private JsonNode edit(PipelinesSettingArea on, String op, String id, Map<String, Object> values) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "pipelines");
        args.put("op", op);
        args.put("id", id);
        args.put("values", values);
        args.put("confirm", true);
        return JsonMappers.DEFAULT.readTree(new EditSettingAreasHandler(SettingBundle.PIPELINES, settings,
                new SettingAreas(List.of(on))).execute(state, ToolName.EDIT_PIPELINES.wire(), args));
    }
}
