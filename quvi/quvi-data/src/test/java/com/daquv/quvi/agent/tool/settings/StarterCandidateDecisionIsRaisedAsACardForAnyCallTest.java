package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.starterquestion.UtteranceReviewDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.starterquestion.StarterQuestionAuthoringViewService;
import com.daquv.quvi.service.starterquestion.StarterQuestionService;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — approving or rejecting an utterance-draw candidate and marking a sentence left out before review
 * raise a card for any call, and the card's press saves through the review screen's own service calls, with every check
 * answered and the comment kept; approve with a failing check and reject with none are refused before any card.
 */
class StarterCandidateDecisionIsRaisedAsACardForAnyCallTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 1L;
    private static final LocalDateTime AT = LocalDateTime.of(2026, 11, 2, 9, 0);

    private final SettingService settings = mock(SettingService.class);
    private final StarterQuestionService service = mock(StarterQuestionService.class);
    private final StarterQuestionAuthoringViewService view = mock(StarterQuestionAuthoringViewService.class);
    private final SettingAreas areas = new SettingAreas(List.of(new StarterQuestionCandidatesSettingArea(service, view,
            mock(UniverseScopeGuard.class))));
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        when(view.review(UNIVERSE)).thenReturn(new UtteranceReviewDto(
                new UtteranceReviewDto.Settings(1, 1, UtteranceDrawStore.MAX_SLOTS, "user2", null, null, List.of(),
                        UtteranceDrawStore.QUEUE_LIMIT, List.of()),
                null, false, AT,
                List.of(new UtteranceReviewDto.Awaiting("c1", "SIMPLE", "Sales last month", null, false, List.of(), 3,
                        LocalDate.of(2026, 11, 1), 5, null)),
                List.of(), List.of(), List.of(), List.of(),
                List.of(new UtteranceReviewDto.Filtered("s1", "SIMPLE", "Show me a table", null, 2, "LOW_SCORE", 1,
                        null, AT, "v1", "model-a", List.of())),
                List.of()));
        authenticateAs(QuviRole.SL_EDITOR);
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theCardIsRaisedAndItsPressDecidesAsTheScreenDoes() throws Exception {
        JsonNode card = edit("reject", "c1", Map.of("checks", checks("timely"), "comment", "dated")).path("data");
        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        assertThat(card.toString()).contains("Sales last month", "rejected", "timely");
        verify(service, never()).decideCandidate(anyLong(), anyString(), anyBoolean(), any(), any());

        state.setConfirmCardApply(true);
        JsonNode rejected = edit("reject", "c1", Map.of("checks", checks("timely"), "comment", "dated"));
        JsonNode approved = edit("approve", "c1", Map.of("checks", checks(null)));

        assertThat(rejected.path("data").path("result").path("state").asText()).isEqualTo("rejected");
        assertThat(approved.path("data").path("result").path("state").asText()).isEqualTo("approved");
        verify(service).decideCandidate(UNIVERSE, "c1", false, checks("timely"), "dated");
        verify(service).decideCandidate(UNIVERSE, "c1", true, checks(null), null);
    }

    @Test
    void aMarkKeepsTheVerdictWithTheSentence() throws Exception {
        state.setConfirmCardApply(true);

        JsonNode marked = edit("mark", "s1", Map.of("verdict", "RIGHT", "comment", "too vague"));

        assertThat(marked.path("data").path("result").path("verdict").asText()).isEqualTo("RIGHT");
        verify(service).evaluateJudgement(UNIVERSE, "s1", "RIGHT", "too vague");
    }

    @Test
    void aDecisionTheChecksDoNotAllowIsRefusedBeforeAnyCard() throws Exception {
        Map<String, String> unanswered = checks(null);
        unanswered.remove("worth");
        for (JsonNode result : List.of(
                edit("approve", "c1", Map.of("checks", checks("fit"))),
                edit("reject", "c1", Map.of("checks", checks(null))),
                edit("reject", "c1", Map.of("checks", unanswered)),
                edit("mark", "s1", Map.of("verdict", "MAYBE")))) {
            assertThat(result.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        }
        verify(service, never()).decideCandidate(anyLong(), anyString(), anyBoolean(), any(), any());
        verify(service, never()).evaluateJudgement(anyLong(), anyString(), any(), any());
    }

    private static Map<String, String> checks(String failing) {
        Map<String, String> out = new LinkedHashMap<>();
        UtteranceDrawStore.CHECKS.forEach(c -> out.put(c, c.equals(failing) ? "fail" : "pass"));
        return out;
    }

    private JsonNode edit(String op, String id, Map<String, Object> values) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "starterQuestionCandidates");
        args.put("op", op);
        args.put("id", id);
        args.put("values", values);
        args.put("confirm", true);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(SettingBundle.STARTER_QUESTIONS, settings, areas);
        String wire = ToolName.EDIT_STARTER_QUESTIONS.wire();
        return JsonMappers.DEFAULT.readTree(whenSuccess(wire, handler.execute(state, wire, args)));
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
