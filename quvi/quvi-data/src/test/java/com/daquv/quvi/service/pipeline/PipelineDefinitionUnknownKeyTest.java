package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.service.atrest.SealedPasswordOpener;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.settings.PipelinesSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.PipelineController;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.PagingKind;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — what a System Admin saves is what runs: a key in a definition that quvi-data does not know is refused
 * on the Pipelines screen and on the agent's confirm card, naming where it sits, and nothing is saved — it is never dropped so that
 * a different definition is saved. A stored definition holding a key quvi no longer knows still reads.
 *
 * Rule: DP-I1
 */
class PipelineDefinitionUnknownKeyTest {

    private static final String USER = "user1";

    private final PipelineService service = mock(PipelineService.class);

    @BeforeEach
    void setUp() {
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
    void theScreenRefusesAMisspelledPagingKeyAndSavesNothing() throws Exception {
        screen().perform(post("/pipelines").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name": "daily_rates", "sourceKind": "HTTP", "targetDbSourceId": 5,
                         "definition": {"http": {"url": "https://api.example.com/rates",
                                                 "pageing": {"kind": "PAGE", "param": "page"}},
                                        "streams": [{"table": "rates",
                                                     "columns": [{"name": "rate", "type": "DECIMAL"}]}]}}
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("http.pageing")))
                .andExpect(content().string(containsString("paging")));

        verify(service, never()).save(anyString(), any(), any());
    }

    @Test
    void theScreenNamesAnUnknownKeyInsideAColumnOrPaging() throws Exception {
        screen().perform(post("/pipelines/9").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name": "daily_rates", "sourceKind": "HTTP", "targetDbSourceId": 5,
                         "definition": {"http": {"url": "https://api.example.com/rates"},
                                        "streams": [{"table": "rates",
                                                     "columns": [{"name": "rate", "type": "DECIMAL"},
                                                                 {"name": "day", "type": "DATE", "fromat": "yyyyMMdd"}]}]}}
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("streams[0].columns[1].fromat")));

        verify(service, never()).save(anyString(), any(), any());
    }

    @Test
    void theScreenStillSavesAKnownDefinitionWithFieldsOutsideIt() throws Exception {
        screen().perform(post("/pipelines").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name": "daily_rates", "sourceKind": "HTTP", "targetDbSourceId": 5, "clearSourceKey": false,
                         "definition": {"http": {"url": "https://api.example.com/rates",
                                                 "paging": {"kind": "PAGE", "param": "page", "size": 100}},
                                        "streams": [{"table": "rates",
                                                     "columns": [{"name": "rate", "type": "DECIMAL"}]}]}}
                        """))
                .andExpect(status().isOk());

        verify(service).save(anyString(), any(), any());
    }

    @Test
    void theAgentsCardIsRefusedForAnUnknownKeyNamingItsPlace() throws Exception {
        when(service.validate(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        Map<String, Object> values = new HashMap<>();
        values.put("name", "daily_rates");
        values.put("sourceKind", "HTTP");
        values.put("targetDbSourceId", 5);
        values.put("definition", Map.of(
                "http", Map.of("url", "https://api.example.com/rates",
                        "paging", Map.of("kind", "PAGE", "param", "page", "sise", 100)),
                "streams", List.of(Map.of("table", "rates",
                        "columns", List.of(Map.of("name", "rate", "type", "DECIMAL"))))));

        JsonNode res = agentEdit(values);

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("http.paging.sise").contains("size");
        verify(service, never()).validate(any(), any());
        verify(service, never()).save(anyString(), any(), any());
    }

    @Test
    void aStoredDefinitionWithAKeyQuviNoLongerKnowsStillReads() {
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(TextStoreEntityType.PIPELINE, "9", PipelineDefinitionStore.DEFINITION)).thenReturn("""
                {"http": {"url": "https://api.example.com/rates", "retired": 1,
                          "paging": {"kind": "PAGE", "param": "page", "retired": 2}},
                 "retired": 3, "streams": [{"table": "rates", "retired": 4,
                                            "columns": [{"name": "rate", "type": "DECIMAL", "retired": 5}]}]}
                """);

        PipelineDefinition def = new PipelineDefinitionStore(textStore, new ObjectMapper(), mock(StoredValueCipher.class)).read(9L);

        assertThat(def.http().paging().kind()).isEqualTo(PagingKind.PAGE);
        assertThat(def.streamsOrEmpty().get(0).columnsOrEmpty()).extracting(PipelineDefinition.Column::name)
                .containsExactly("rate");
    }

    private MockMvc screen() {
        return MockMvcBuilders.standaloneSetup(new PipelineController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private JsonNode agentEdit(Map<String, Object> values) throws Exception {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        AgentState state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
        PipelinesSettingArea area = new PipelinesSettingArea(service, mock(DbSourceService.class), SealedPasswordOpener.none());
        Map<String, Object> args = new HashMap<>();
        args.put("area", "pipelines");
        args.put("op", "add");
        args.put("values", values);
        args.put("confirm", true);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(SettingBundle.PIPELINES, settings,
                new SettingAreas(List.of(area)));
        return JsonMappers.DEFAULT.readTree(handler.execute(state, ToolName.EDIT_PIPELINES.wire(), args));
    }
}
