package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.DecisionTrainingController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.decision.DecisionEarlierExchangeDto;
import com.daquv.quvi.dto.decision.DecisionExampleDto;
import com.daquv.quvi.dto.decision.DecisionExamplePageDto;
import com.daquv.quvi.dto.decision.DecisionNodeDto;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * Purpose: invariant — the Agent screen reads Decision Training through the agent's own read tool: each ReadTraining
 * screen view answers, as its body, the JSON the Decision Training panel's own request answers on the conversation's
 * Version (the same controller call with the panel's defaults), an Auditor reads them as on the screen, and a node that
 * is not a Decision Node, a missing id or a field the view does not take is refused before the request.
 *
 * Rule: DN-C4
 */
class DecisionTrainingScreenViewsTest {

    private static final long VERSION = 70L;
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 17, 9, 0);

    private final ObjectMapper spring = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    private final DecisionTrainingController training = mock(DecisionTrainingController.class);
    private final ReadTrainingHandler handler = new ReadTrainingHandler(ReadTrainingHandler.screenViews(training));
    private final AgentState state = new AgentState();

    @BeforeEach
    void setUp() {
        state.setUserId("user1");
        state.setVersionId(VERSION);
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.AUDITOR));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    @Test
    void eachScreenView_isThePanelsRead_withItsDefaults() throws Exception {
        List<DecisionNodeDto> nodes = List.of(new DecisionNodeDto("SCHEMA_LINKING", "MULTI_SELECT",
                List.of(new DecisionNodeDto.Choice("yes", "the table is needed")), List.of("question"), true, false));
        DecisionExampleDto example = new DecisionExampleDto(9L, "SCHEMA_LINKING", "TRACE", "LABELED", "yes", null,
                null, true, null, "wf-1", spring.createObjectNode().put("question", "sales by region"), "user1", AT, AT,
                List.of(new DecisionEarlierExchangeDto("last month?", "12", "wf-0")));
        DecisionExamplePageDto page = new DecisionExamplePageDto(List.of(example), 1, Map.of("yes", 1L),
                Map.of("yes", 1L));
        when(training.nodes()).thenReturn(ok(nodes));
        when(training.examples(null, "SCHEMA_LINKING", VERSION, "USED", null, null, 0, 50)).thenReturn(ok(page));
        when(training.example(9L, null, VERSION)).thenReturn(ok(example));
        Map<String, Object> node = Map.of("node", "SCHEMA_LINKING");

        assertThat(body("nodes", Map.of())).isEqualTo(screen(nodes));
        assertThat(body("trainingSet", Map.of("node", "SCHEMA_LINKING", "status", "USED", "answer", "")))
                .isEqualTo(screen(page));
        assertThat(body("example", Map.of("id", 9))).isEqualTo(screen(example));
    }

    @Test
    void aNodeThatIsNotADecisionNodeOrAMissingIdOrAFieldTheViewDoesNotTake_isRefusedBeforeTheRequest()
            throws Exception {
        for (String view : List.of("trainingSet")) {
            assertThat(read(view, Map.of("node", "SQL_AGENT")).path("error").path("code").asText())
                    .as(view).isEqualTo(ToolResponse.INVALID_ARGUMENT);
            assertThat(read(view, Map.of()).path("error").path("code").asText())
                    .as(view).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        }
        assertThat(read("example", Map.of()).path("error").path("code").asText())
                .isEqualTo(ToolResponse.MISSING_ARGUMENT);
        assertThat(read("example", Map.of("id", "9.5")).path("error").path("code").asText())
                .isEqualTo(ToolResponse.ARGS_PARSE_ERROR);
        verifyNoInteractions(training);
    }

    @Test
    void someoneWhoDoesNotOpenTheAgentScreen_isRefused() throws Exception {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.ACCESS_ADMIN));

        assertThat(read("nodes", Map.of()).path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        verifyNoInteractions(training);
    }

    private JsonNode screen(Object data) throws Exception {
        return spring.readTree(spring.writeValueAsString(data));
    }

    private JsonNode body(String view, Map<String, Object> args) throws Exception {
        JsonNode out = read(view, args);
        assertThat(out.path("success").asBoolean()).as("%s", out).isTrue();
        assertThat(out.path("data").path("view").asText()).isEqualTo(view);
        return out.path("data").path("body");
    }

    private JsonNode read(String view, Map<String, Object> args) throws Exception {
        Map<String, Object> call = new HashMap<>(args);
        call.put("view", view);
        String tool = ToolName.READ_TRAINING.wire();
        return JsonMappers.DEFAULT.readTree(whenSuccess(tool, handler.execute(state, tool, call)));
    }
}
