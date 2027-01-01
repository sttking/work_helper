package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.starterquestion.UtteranceReviewDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.starterquestion.StarterQuestionAuthoringViewService;
import com.daquv.quvi.service.starterquestion.StarterQuestionService;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the agent sends a decided utterance-draw candidate back to awaiting or harvests now only as a card a
 * Semantic Layer Editor presses, through the review screen's own calls: the agent's call writes nothing, it never
 * approves or rejects a candidate (a person decides it on the screen, having seen its verify run's answer), and only a
 * Semantic Layer Editor reads the review.
 *
 * Rule: SQ-I30, SQ-I33
 */
class StarterQuestionCandidatesSettingAreaTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 1L;
    private static final LocalDateTime AT = LocalDateTime.of(2026, 11, 2, 9, 0);

    private final SettingService settings = mock(SettingService.class);
    private final StarterQuestionService service = mock(StarterQuestionService.class);
    private final StarterQuestionAuthoringViewService view = mock(StarterQuestionAuthoringViewService.class);
    private final UniverseScopeGuard guard = mock(UniverseScopeGuard.class);
    private final SettingAreas areas = new SettingAreas(List.of(
            new StarterQuestionCandidatesSettingArea(service, view, guard)));
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        UtteranceReviewDto.Run run = new UtteranceReviewDto.Run(AT, 1200, "Sales were 1,200 last month.",
                List.of(new UtteranceReviewDto.Table("sales", List.of("month", "amount"), 1, List.of())),
                "SELECT month, amount FROM sales");
        when(view.review(UNIVERSE)).thenReturn(new UtteranceReviewDto(
                new UtteranceReviewDto.Settings(1, 1, UtteranceDrawStore.MAX_SLOTS, "user2", null, null, List.of(),
                        UtteranceDrawStore.QUEUE_LIMIT, List.of()),
                null, false, AT,
                List.of(new UtteranceReviewDto.Awaiting("c1", "SIMPLE", "Sales last month", null, false, List.of(), 3,
                        LocalDate.of(2026, 11, 1), 5, run)),
                List.of(),
                List.of(new UtteranceReviewDto.Decided("c2", "SIMPLE", "Orders this week", null, 2, 4, "user3", AT,
                        List.of(), null)),
                List.of(),
                List.of(),
                List.of(new UtteranceReviewDto.Filtered("s1", "SIMPLE", "Show me a table", null, 2, "LOW_SCORE", 1,
                        null, AT, "v1", "model-a", List.of(new UtteranceReviewDto.Eval("user3", AT, "RIGHT", null)))),
                List.of()));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesACardAndWritesNothing() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);

        JsonNode reopen = edit("starterQuestionCandidates", "reopen", "c2", Map.of("comment", "season changed"))
                .path("data");

        assertThat(reopen.path("confirmRequired").asBoolean()).isTrue();
        assertThat(reopen.toString()).contains("Orders this week", "awaiting");
        verify(service, never()).reconsiderCandidate(anyLong(), anyString(), any());
    }

    @Test
    void onlyADecidedCandidateIsReopened() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        JsonNode reopenAwaiting = edit("starterQuestionCandidates", "reopen", "c1", Map.of());
        JsonNode reopen = edit("starterQuestionCandidates", "reopen", "c2", Map.of("comment", "season changed"));

        assertThat(reopenAwaiting.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(reopen.path("error").isMissingNode()).as(reopen.toString()).isTrue();
        verify(guard).requireUniverse(UNIVERSE);
        verify(service).reconsiderCandidate(UNIVERSE, "c2", "season changed");
    }

    @Test
    void onlyASemanticLayerEditorReadsOrChangesTheReview() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode refused = edit("starterQuestionCandidates", "reopen", "c2", Map.of());

        assertThat(refused.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(service, never()).reconsiderCandidate(anyLong(), anyString(), any());

        authenticateAs(QuviRole.AUDITOR);
        assertThat(get("starterQuestionCandidates").path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");

        authenticateAs(QuviRole.SL_EDITOR);
        JsonNode candidates = get("starterQuestionCandidates").path("data").path("body").path("value");
        assertThat(candidates.path("candidates").get(0).path("id").asText()).isEqualTo("c1");
        assertThat(candidates.path("candidates").get(1).path("state").asText()).isEqualTo("approved");
        assertThat(candidates.path("counts").path("awaiting").asInt()).isEqualTo(1);
    }

    private static Map<String, String> checks(String failing) {
        Map<String, String> out = new LinkedHashMap<>();
        UtteranceDrawStore.CHECKS.forEach(c -> out.put(c, c.equals(failing) ? "fail" : "pass"));
        return out;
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

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
