package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — the Eval screen has one read tool, whose views reach the readers the separate tools had. A
 * read without a view reads the latest verdicts, and a field the other view takes is refused before any reader runs.
 *
 * Rule: UX-I5
 */
class EvalReadsAreOneToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final List<String> ran = new ArrayList<>();
    private final AgentState state = new AgentState();

    private final ReadEvalHandler eval = new ReadEvalHandler(Map.of(
            ReadEvalHandler.STATUS, part("status"),
            ReadEvalHandler.RUNS, part("runs")));

    @Test
    void aReadWithoutAViewReadsTheLatestVerdicts() throws Exception {
        call(Map.of("evalCaseIds", List.of(3)));

        assertThat(ran).containsExactly("status");
    }

    @Test
    void eachViewReachesItsOwnReader() throws Exception {
        call(Map.of("view", "runs", "limit", 5));
        call(Map.of("view", "status", "runId", 3));

        assertThat(ran).containsExactly("runs", "status");
    }

    @Test
    void aFieldTheOtherViewTakesIsRefusedBeforeAnyReaderRuns() throws Exception {
        JsonNode runs = call(Map.of("view", "runs", "runId", 3));
        JsonNode status = call(Map.of("limit", 5));

        assertThat(runs.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(runs.path("error").path("message").asText()).contains("runId");
        assertThat(status.path("error").path("message").asText()).contains("limit");
        assertThat(ran).isEmpty();
    }

    @Test
    void aViewOutsideTheListIsRefusedWithTheList() throws Exception {
        JsonNode unknown = call(Map.of("view", "bogus"));

        assertThat(unknown.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(unknown.path("error").path("message").asText()).contains("status", "runs");
        assertThat(ran).isEmpty();
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        return MAPPER.readTree(whenSuccess(ToolName.READ_EVAL.wire(), eval.execute(state, ToolName.READ_EVAL.wire(), new HashMap<>(args))));
    }

    private ToolHandler<ToolState> part(String view) {
        return new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ToolState s, String toolName, Map<String, Object> arguments) {
                ran.add(view);
                return ToolResponse.success(Map.of("view", view));
            }
        };
    }
}
