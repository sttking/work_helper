package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.tool.BranchWriteTools;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — folding the Decision Training tools into one read and one write tool moves no capability. The
 * ops that write this Version's Decision Training (sampleExamples, editExamples, pickAnswers) take a Semantic Layer
 * role and, on protected main, wait for a Branch. A card's press runs only the card ops, and a field a view or op does
 * not take is refused before anything runs.
 *
 * Rule: DN-I16, DN-C4, MSF-C16
 */
class DecisionTrainingToolsKeepEachStepsGateTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USER = "curator-1";
    private static final Map<String, Map<String, Object>> CALLS = calls();

    private final List<String> ran = new ArrayList<>();
    private EditTrainingHandler edit;
    private ReadTrainingHandler read;
    private AgentState state;

    @BeforeEach
    void setUp() {
        Map<String, ToolHandler<ToolState>> ops = new HashMap<>();
        CALLS.keySet().forEach(op -> ops.put(op, part(op)));
        edit = new EditTrainingHandler(ops);
        read = new ReadTrainingHandler(Map.of(ReadTrainingHandler.EXAMPLES, part(ReadTrainingHandler.EXAMPLES)));
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void withoutASemanticLayerRoleNoOpRuns() throws Exception {
        signIn(QuviRole.UNIVERSE_ADMIN);

        for (String op : CALLS.keySet()) {
            JsonNode res = call(op);
            assertThat(res.path("error").path("code").asText()).as(op).isEqualTo("NOT_AUTHORIZED");
        }
        assertThat(ran).isEmpty();
    }

    @Test
    void onProtectedMainTheOpsWaitForABranch() throws Exception {
        signIn(QuviRole.SL_EDITOR);
        state.setBranchOpener((name, description) -> 8L);

        for (String op : CALLS.keySet()) {
            JsonNode res = call(op);
            assertThat(res.path("error").path("code").asText()).as(op).isEqualTo("PRECONDITION_NOT_MET");
        }
        assertThat(ran).isEmpty();
        assertThat(state.getVersionId()).isEqualTo(7L);
    }

    @Test
    void theOpsKeptOffTheBranchAreExactlyTheOnesThatDoNotWriteTheVersion() {
        for (String op : CALLS.keySet()) {
            assertThat(BranchWriteTools.opOutsideBranch(ToolName.EDIT_TRAINING.wire(), Map.of("op", op))).as(op)
                    .isEqualTo(!EditTrainingHandler.VERSION_OPS.contains(op));
        }
    }

    @Test
    void aPressRunsOnlyTheCardOps() throws Exception {
        signIn(QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        for (String op : CALLS.keySet()) {
            JsonNode res = call(op);
            assertThat(res.path("success").asBoolean()).as(op).isEqualTo(EditTrainingHandler.CARD_OPS.contains(op));
        }
        assertThat(ran).containsExactlyInAnyOrderElementsOf(EditTrainingHandler.CARD_OPS);
    }

    @Test
    void aFieldTheViewOrOpDoesNotTakeIsRefusedBeforeAnythingRuns() throws Exception {
        signIn(QuviRole.SL_EDITOR);

        JsonNode op = MAPPER.readTree(whenSuccess(ToolName.EDIT_TRAINING.wire(), edit.execute(state, ToolName.EDIT_TRAINING.wire(),
                new HashMap<>(Map.of("op", "sampleExamples", "node", "LABEL_REVIEW", "runId", 3)))));
        JsonNode view = MAPPER.readTree(whenSuccess(ToolName.READ_TRAINING.wire(), read.execute(state, ToolName.READ_TRAINING.wire(),
                new HashMap<>(Map.of("view", "examples", "node", "LABEL_REVIEW", "perQuestion", true)))));

        assertThat(op.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(op.path("error").path("message").asText()).contains("runId");
        assertThat(view.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(view.path("error").path("message").asText()).contains("perQuestion");
        assertThat(ran).isEmpty();
    }

    private JsonNode call(String op) throws Exception {
        Map<String, Object> args = new HashMap<>(CALLS.get(op));
        args.put("op", op);
        return MAPPER.readTree(whenSuccess(ToolName.EDIT_TRAINING.wire(), edit.execute(state, ToolName.EDIT_TRAINING.wire(), args)));
    }

    private ToolHandler<ToolState> part(String name) {
        return new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ToolState s, String toolName, Map<String, Object> arguments) {
                ran.add(name);
                return ToolResponse.success(Map.of("ran", name));
            }
        };
    }

    private static Map<String, Map<String, Object>> calls() {
        Map<String, Map<String, Object>> m = new LinkedHashMap<>();
        m.put(EditTrainingHandler.SAMPLE_EXAMPLES, Map.of("node", "LABEL_REVIEW", "perChoice", 5));
        m.put(EditTrainingHandler.EDIT_EXAMPLES, Map.of("node", "LABEL_REVIEW", "ids", List.of(1), "status", "USED"));
        m.put(EditTrainingHandler.PICK_ANSWERS, Map.of("node", "LABEL_REVIEW", "items", List.of(Map.of("id", 1))));
        return m;
    }

    private static void signIn(QuviRole role) {
        QuviUserDetails details = new QuviUserDetails(User.builder().userId(USER).build(), QuviRole.expand(Set.of(role)));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
