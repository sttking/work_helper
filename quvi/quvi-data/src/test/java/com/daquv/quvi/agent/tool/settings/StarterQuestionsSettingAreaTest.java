package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.starterquestion.StarterQuestionBoardDto;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.starterquestion.StarterQuestionAuthoringViewService;
import com.daquv.quvi.service.starterquestion.StarterQuestionService;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the agent authors a Universe's Starter Questions and their draw settings only as a card a
 * Semantic Layer Editor presses, in the presser's own Universe, through the authoring screen's own saves: the agent's
 * call writes nothing, a role the screen refuses is refused, a backed Starter Question is not reworded, and a field the
 * screen does not save is not taken.
 *
 * Rule: SQ-I4, SQ-I13
 */
class StarterQuestionsSettingAreaTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 1L;

    private final SettingService settings = mock(SettingService.class);
    private final StarterQuestionService service = mock(StarterQuestionService.class);
    private final StarterQuestionAuthoringViewService view = mock(StarterQuestionAuthoringViewService.class);
    private final UtteranceDrawStore store = mock(UtteranceDrawStore.class);
    private final UniverseScopeGuard guard = mock(UniverseScopeGuard.class);
    private final SettingAreas areas = new SettingAreas(List.of(
            new StarterQuestionsSettingArea(service, view, guard),
            new StarterQuestionDrawSettingArea(service, view, store, guard)));
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        when(view.board(UNIVERSE)).thenReturn(new StarterQuestionBoardDto(List.of(
                new StarterQuestionBoardDto.Row(11L, "What were sales last month?", 0, true, null),
                new StarterQuestionBoardDto.Row(12L, "Top 10 customers by revenue", 1, true,
                        new StarterQuestionBoardDto.GoldSupport(5, 5, true))),
                StarterQuestion.MAX_PER_UNIVERSE, StarterQuestion.MAX_LENGTH, false, 0, StarterQuestion.MAX_GOLD_DRAW,
                3, new StarterQuestionBoardDto.UtteranceDraw(1, 3, UtteranceDrawStore.MAX_SLOTS, 0, 0, 0, "user2",
                null)));
        StarterQuestion added = question(13L);
        when(service.add(eq(UNIVERSE), anyString())).thenReturn(added);
        List<StarterQuestion> ordered = List.of(question(11L), question(12L), added);
        when(service.listAll(UNIVERSE)).thenReturn(ordered);
        when(store.slotsOf(UNIVERSE)).thenReturn(new UtteranceDrawStore.Slots(1, 3, "user2"));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesACardAndWritesNothingEvenWithConfirm() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);

        JsonNode data = edit("starterQuestions", "add", null, Map.of("question", "Orders this week")).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("card").path("tool").asText()).isEqualTo("EditStarterQuestions");
        assertThat(data.toString()).contains("Orders this week");
        verify(service, never()).add(anyLong(), anyString());
    }

    @Test
    void thePressAddsThroughTheScreensSaveAndMovesItToTheGivenPlace() throws Exception {
        authenticateAs(QuviRole.SL_MAINTAINER);
        state.setConfirmCardApply(true);

        JsonNode res = edit("starterQuestions", "add", null, Map.of("question", " Orders this week ", "position", 1));

        assertThat(res.path("error").isMissingNode()).as(res.toString()).isTrue();
        verify(guard).requireUniverse(UNIVERSE);
        verify(service).add(UNIVERSE, " Orders this week ");
        verify(service, times(2)).moveUp(13L);
        verify(service, never()).moveDown(anyLong());
    }

    @Test
    void aRoleTheScreenRefusesIsRefusedAndAReaderSeesTheListAsNotEditable() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode res = edit("starterQuestions", "add", null, Map.of("question", "Orders this week"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(service, never()).add(anyLong(), anyString());

        authenticateAs(QuviRole.AUDITOR);
        JsonNode body = get("starterQuestions").path("data").path("body");
        assertThat(body.path("editable").isBoolean()).isTrue();
        assertThat(body.path("editable").asBoolean()).isFalse();
        assertThat(body.path("value").path("questions").get(1).path("backed").asBoolean()).isTrue();
        assertThat(body.path("value").path("questions").get(1).path("id").asText()).isEqualTo("12");
    }

    @Test
    void aBackedQuestionIsNotRewordedAndARowOutsideTheUniverseIsNotFound() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        JsonNode backed = edit("starterQuestions", "update", "12", Map.of("question", "Top 5 customers"));
        JsonNode elsewhere = edit("starterQuestions", "disable", "99", Map.of());

        assertThat(backed.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(backed.toString()).contains("Gold case");
        assertThat(elsewhere.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(service, never()).edit(anyLong(), anyLong(), anyString());
        verify(service, never()).setActive(anyLong(), anyBoolean());
    }

    @Test
    void takingDownOnThePressKeepsTheText() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        edit("starterQuestions", "disable", "11", Map.of());

        verify(service).setActive(11L, false);
        verify(service, never()).delete(anyLong());
    }

    @Test
    void fieldsAndOpsTheScreenDoesNotSaveAreNotTaken() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        JsonNode active = edit("starterQuestions", "update", "11", Map.of("active", false));
        JsonNode harvest = edit("starterQuestionDraw", "set", null, Map.of("dryRun", true));
        JsonNode decide = edit("starterQuestionDraw", "approve", "c1", Map.of());

        assertThat(active.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(harvest.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(decide.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(service, never()).setActive(anyLong(), anyBoolean());
        verify(service, never()).decideCandidate(anyLong(), anyString(), anyBoolean(), any(), any());
    }

    @Test
    void oneSlotCountKeepsTheOtherAndThePresserBecomesTheHarvestsOperator() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);

        JsonNode card = edit("starterQuestionDraw", "set", null, Map.of("simpleSlots", 2)).path("data");

        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        assertThat(card.path("changes").toString()).contains("simpleSlots", "harvestOperator");
        verify(service, never()).saveUtteranceDraw(anyLong(), any(), any());

        state.setConfirmCardApply(true);
        edit("starterQuestionDraw", "set", null, Map.of("simpleSlots", 2));

        verify(service).saveUtteranceDraw(UNIVERSE, 2, 3);
        verify(service, never()).saveGoldDraw(anyLong(), anyInt());
        verify(service, never()).saveSchedule(anyLong(), any());
    }

    @Test
    void unreadableCandidateCountsAreReadAsNullNotZero() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        when(view.board(UNIVERSE)).thenReturn(new StarterQuestionBoardDto(List.of(),
                StarterQuestion.MAX_PER_UNIVERSE, StarterQuestion.MAX_LENGTH, false, 0, StarterQuestion.MAX_GOLD_DRAW,
                0, new StarterQuestionBoardDto.UtteranceDraw(1, 3, UtteranceDrawStore.MAX_SLOTS, null, null, null,
                "user2", null)));

        JsonNode value = get("starterQuestionDraw").path("data").path("body").path("value");

        assertThat(value.path("candidates").path("awaiting").isNull()).isTrue();
        assertThat(value.path("candidates").path("approved").isNull()).isTrue();
        assertThat(value.path("candidates").path("rejected").isNull()).isTrue();
    }

    private JsonNode get(String area) throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.STARTER_QUESTIONS, settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_STARTER_QUESTIONS.wire(), handler.execute(state, ToolName.READ_STARTER_QUESTIONS.wire(), Map.of("area", area))));
    }

    private JsonNode edit(String area, String op, String id, Map<String, Object> values) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", area);
        args.put("op", op);
        if (id != null) {
            args.put("id", id);
        }
        args.put("values", values);
        args.put("confirm", true);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(SettingBundle.STARTER_QUESTIONS, settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.EDIT_STARTER_QUESTIONS.wire(), handler.execute(state, ToolName.EDIT_STARTER_QUESTIONS.wire(), args)));
    }

    private static StarterQuestion question(Long id) {
        StarterQuestion q = mock(StarterQuestion.class);
        when(q.getStarterQuestionId()).thenReturn(id);
        return q;
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
