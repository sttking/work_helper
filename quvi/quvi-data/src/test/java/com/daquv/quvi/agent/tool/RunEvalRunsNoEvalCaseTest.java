package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — EditEval runs no Eval Case on any channel: a call without an op, or with op run, is refused with a
 * sentence that names the Eval skill and StartEvalRun and points at ReadEval for results, nothing is started, and the
 * seed tool schema offers no op run and none of the fields only that op took. The management ops stay.
 *
 * Rule: TI-I96
 */
class RunEvalRunsNoEvalCaseTest {

    private final EditEvalHandler handler = new EditEvalHandler(mock(SettingService.class));

    @Test
    void noOpAndOpRunAreRefused_pointingAtTheEvalSkill() throws Exception {
        for (Map<String, Object> args : List.of(Map.<String, Object>of(), Map.<String, Object>of("op", "run"),
                Map.<String, Object>of("op", "RUN", "evalCaseIds", List.of(1, 2)))) {
            JsonNode res = call(args);

            assertThat(res.path("success").asBoolean()).as(args.toString()).isFalse();
            assertThat(res.path("error").path("code").asText()).isEqualTo(ToolResponse.TOOL_NOT_AVAILABLE);
            assertThat(res.path("error").path("message").asText())
                    .contains("Eval skill").contains("StartEvalRun").contains("ReadEval");
        }
    }

    @Test
    void theManagementOpsAreStillTaken() throws Exception {
        JsonNode stop = call(Map.of("op", "stop"));

        assertThat(stop.path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        assertThat(stop.path("error").path("message").asText()).contains("runId");
    }

    @Test
    void theSeedSchemaOffersNoOpRunAndNoFieldOnlyItTook() throws Exception {
        JsonNode schema = JsonMappers.DEFAULT.readTree(SeedManifest.readSeededToolParameters().get("EditEval"));

        List<String> ops = new ArrayList<>();
        schema.path("properties").path("op").path("enum").forEach(n -> ops.add(n.asText()));

        assertThat(ops).containsExactly("stop", "delete", "import", "add", "update");
        assertThat(schema.path("properties").fieldNames()).toIterable()
                .doesNotContain("evalCaseIds", "effortPreset", "isSequential", "runPredOnGoldFailure");
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        AgentState state = new AgentState();
        state.setUserId("user1");
        return JsonMappers.DEFAULT.readTree(handler.execute(state, "EditEval", args));
    }
}
