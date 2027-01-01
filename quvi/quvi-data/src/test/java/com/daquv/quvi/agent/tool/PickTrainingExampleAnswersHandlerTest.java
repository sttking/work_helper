package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.dto.decision.DecisionExampleDto;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.decision.DecisionTrainingSetService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — a Training Example's answer is written only by a person's press on the card, as the answers that
 * person set on it. The agent's call writes nothing; the agent may not propose an answer for an example that hides its
 * reference until answered; and where no person can press a card, no card is raised. On a node whose candidates are
 * judged together the card takes a whole turn: it holds every candidate of it, and the press answers all of them — the
 * ones set to the first choice get it, the rest the second — so no turn is answered in part. A turn with a candidate
 * whose decision input cannot be opened raises no card and takes no press, since it cannot be answered whole. The card
 * carries op pickAnswers, so the press comes back to it.
 *
 * Rule: DN-I3, DN-C4, MSF-C16
 */
class PickTrainingExampleAnswersHandlerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USER = "curator-1";

    private final DecisionTrainingSetService trainingSet = mock(DecisionTrainingSetService.class);
    private final SettingService settings = mock(SettingService.class);
    private EditTrainingHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new EditTrainingHandler(Map.of(EditTrainingHandler.PICK_ANSWERS,
                new PickTrainingExampleAnswersHandler(trainingSet, settings)));
        // 답은 Version 의 값이라 Semantic Layer 역할을 가진 사람으로 부른다
        signIn(QuviRole.SL_EDITOR);
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        // LABEL_REVIEW 는 참고를 보인다 — TRACE 예제 1 은 보이고, SAMPLE 예제 2 는 답 전까지 가린다
        when(trainingSet.view(1L, 7L, 1L)).thenReturn(example(1L, "TRACE", "asis"));
        when(trainingSet.view(1L, 7L, 2L)).thenReturn(example(2L, "SAMPLE", null));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesACardAndWritesNothing() throws Exception {
        JsonNode res = call(Map.of("node", "LABEL_REVIEW", "items", List.of(Map.of("id", 1, "answer", "asis"))));

        verify(trainingSet, never()).update(anyLong(), anyLong(), anyLong(), any());
        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(res.path("data").path("picks").path("rows").get(0).path("proposed").asText()).isEqualTo("asis");
        assertThat(res.path("data").path("card").path("tool").asText()).isEqualTo("EditTraining");
        assertThat(res.path("data").path("card").path("arguments").path("op").asText()).isEqualTo("pickAnswers");
    }

    @Test
    void aConfirmTheAgentPassesIsStillOnlyACard() throws Exception {
        JsonNode res = call(Map.of("node", "LABEL_REVIEW", "confirm", true,
                "items", List.of(Map.of("id", 1, "answer", "asis"))));

        verify(trainingSet, never()).update(anyLong(), anyLong(), anyLong(), any());
        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
    }

    @Test
    void noAnswerMayBeProposedWhereTheReferenceIsHidden() throws Exception {
        JsonNode res = call(Map.of("node", "LABEL_REVIEW", "items", List.of(Map.of("id", 2, "answer", "hold"))));

        assertThat(res.path("success").asBoolean()).isFalse();
        assertThat(res.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
    }

    @Test
    void aHiddenExampleOpensOnTheCardWithNoPick() throws Exception {
        JsonNode res = call(Map.of("node", "LABEL_REVIEW", "items", List.of(Map.of("id", 2))));

        JsonNode row = res.path("data").path("picks").path("rows").get(0);
        assertThat(row.has("proposed")).isFalse();
        assertThat(row.has("reference")).isFalse();
    }

    @Test
    void thePressWritesTheAnswersThePersonSet() throws Exception {
        state.setConfirmCardApply(true);

        call(Map.of("node", "LABEL_REVIEW", "confirm", true,
                "items", List.of(Map.of("id", 1, "answer", "reword"), Map.of("id", 2, "answer", "hold"))));

        ArgumentCaptor<JsonNode> body = ArgumentCaptor.forClass(JsonNode.class);
        verify(trainingSet).update(eq(1L), eq(7L), eq(1L), body.capture());
        assertThat(body.getValue().path("answer").asText()).isEqualTo("reword");
        verify(trainingSet).update(eq(1L), eq(7L), eq(2L), any());
    }

    @Test
    void withNoOneToPressNoCardIsRaised() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER); // 누를 사람이 없는 turn — MCP 는 elicitation 으로 묻는다

        JsonNode res = call(Map.of("node", "LABEL_REVIEW", "items", List.of(Map.of("id", 1, "answer", "asis"))));

        assertThat(res.path("error").path("code").asText()).isEqualTo("TOOL_NOT_AVAILABLE");
        verify(trainingSet, never()).update(anyLong(), anyLong(), anyLong(), any());
    }

    @Test
    void aLinkingCardHoldsEveryCandidateOfTheTurn() throws Exception {
        linkingTurn();

        JsonNode res = call(Map.of("node", "SCHEMA_LINKING", "turn", "wf-9",
                "items", List.of(Map.of("id", 11, "answer", "true"))));

        JsonNode picks = res.path("data").path("picks");
        assertThat(picks.path("turn").asText()).isEqualTo("wf-9");
        assertThat(picks.path("rows").findValuesAsText("id")).containsExactly("11", "12", "13");
        assertThat(picks.path("rows").get(0).path("proposed").asText()).isEqualTo("true");
        verify(trainingSet, never()).answerTurn(anyLong(), anyLong(), any(), anyString(), any());
    }

    @Test
    void aLinkingNodeIsNotAnsweredExampleByExample() throws Exception {
        linkingTurn();

        JsonNode res = call(Map.of("node", "SCHEMA_LINKING", "items", List.of(Map.of("id", 11, "answer", "true"))));

        assertThat(res.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(call(Map.of("node", "SCHEMA_LINKING", "turn", "wf-9",
                "items", List.of(Map.of("id", 99, "answer", "true")))).path("error").path("code").asText())
                .as("an example outside the turn").isEqualTo("INVALID_ARGUMENT");
        assertThat(call(Map.of("node", "SCHEMA_LINKING", "turn", "wf-9",
                "items", List.of(Map.of("id", 11, "answer", "none")))).path("error").path("code").asText())
                .as("one candidate cleared alone").isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void thePressAnswersEveryCandidateOfTheTurn() throws Exception {
        linkingTurn();
        state.setConfirmCardApply(true);
        when(trainingSet.answerTurn(1L, 7L, NodeType.SCHEMA_LINKING, "wf-9", Set.of(11L))).thenReturn(3);

        JsonNode res = call(Map.of("node", "SCHEMA_LINKING", "turn", "wf-9", "confirm", true,
                "items", List.of(Map.of("id", 11, "answer", "true"), Map.of("id", 12, "answer", "false"))));

        verify(trainingSet).answerTurn(1L, 7L, NodeType.SCHEMA_LINKING, "wf-9", Set.of(11L));
        verify(trainingSet, never()).update(anyLong(), anyLong(), anyLong(), any());
        assertThat(res.path("data").path("answers").path("false").asInt()).as("13 was left unpicked").isEqualTo(2);
    }

    @Test
    void aTurnWithACandidateWhoseInputCannotBeOpenedIsNotOffered() throws Exception {
        when(trainingSet.turn(1L, 7L, NodeType.SCHEMA_LINKING, "wf-9"))
                .thenReturn(List.of(candidate(11L), unopened(12L), candidate(13L)));

        JsonNode card = call(Map.of("node", "SCHEMA_LINKING", "turn", "wf-9",
                "items", List.of(Map.of("id", 11, "answer", "true"))));
        state.setConfirmCardApply(true);
        JsonNode press = call(Map.of("node", "SCHEMA_LINKING", "turn", "wf-9", "confirm", true,
                "items", List.of(Map.of("id", 11, "answer", "true"))));

        assertThat(card.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(card.path("error").path("message").asText()).contains("[12]");
        assertThat(card.path("data").path("picks").isMissingNode()).isTrue();
        assertThat(press.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        verify(trainingSet, never()).answerTurn(anyLong(), anyLong(), any(), anyString(), any());
    }

    private void linkingTurn() {
        when(trainingSet.turn(1L, 7L, NodeType.SCHEMA_LINKING, "wf-9"))
                .thenReturn(List.of(candidate(11L), candidate(12L), candidate(13L)));
    }

    private static DecisionExampleDto candidate(Long id) {
        return new DecisionExampleDto(id, "SCHEMA_LINKING", "TRACE", "USED", null, "false", "HEAD", false, null, "wf-9",
                JsonMappers.DEFAULT.createObjectNode().put("question", "q").put("table", "T" + id),
                USER, null, null, null);
    }

    // 판정 입력을 열지 못한 후보 — 서비스는 input 을 비워 돌려준다
    private static DecisionExampleDto unopened(Long id) {
        return new DecisionExampleDto(id, "SCHEMA_LINKING", "TRACE", "USED", null, "false", "HEAD", false, null, "wf-9",
                null, USER, null, null, null);
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        Map<String, Object> withOp = new HashMap<>(args);
        withOp.put("op", EditTrainingHandler.PICK_ANSWERS);
        return MAPPER.readTree(whenSuccess(ToolName.EDIT_TRAINING.wire(), handler.execute(state, ToolName.EDIT_TRAINING.wire(), withOp)));
    }

    private static void signIn(QuviRole role) {
        QuviUserDetails details = new QuviUserDetails(User.builder().userId(USER).build(), QuviRole.expand(Set.of(role)));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private static DecisionExampleDto example(Long id, String source, String reference) {
        return new DecisionExampleDto(id, "LABEL_REVIEW", source, "USED", null, reference,
                reference == null ? null : "GENERATION", false, null, "wf-" + id,
                JsonMappers.DEFAULT.createObjectNode().put("column", "col_" + id).put("label", "Label " + id),
                USER, null, null, null);
    }
}
