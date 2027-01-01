package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.agent.tool.settings.StarterQuestionCandidatesSettingArea;
import com.daquv.quvi.agent.tool.settings.StarterQuestionsSettingArea;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.starterquestion.StarterQuestionBoardDto;
import com.daquv.quvi.dto.starterquestion.StarterQuestionGoldCasesDto;
import com.daquv.quvi.dto.starterquestion.UtteranceReviewDto;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.starterquestion.StarterQuestionAuthoringViewService;
import com.daquv.quvi.service.starterquestion.StarterQuestionService;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — ReadStarterQuestions gives an agent what the Starter Questions screen showed beyond the Starter
 * Question list: the Gold case behind a backed question, the Gold cases a question can be taken from (a page that says
 * where it starts and how many remain), and the candidate review's harvest record, left-out sentences, people and
 * judgement agreement. The left-out sentences nobody has marked come before the marked ones. A list that could not be
 * read is said to be unknown, never empty, and only a Semantic Layer Editor reads the review's views, as the review
 * carries the verification answers.
 *
 * Rule: SQ-C6, SQ-I43
 */
class StarterQuestionReviewViewsTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 1L;
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 16, 9, 0);

    private final SettingService settings = mock(SettingService.class);
    private final StarterQuestionAuthoringViewService view = mock(StarterQuestionAuthoringViewService.class);
    private final SettingAreas areas = new SettingAreas(List.of(
            new StarterQuestionsSettingArea(mock(StarterQuestionService.class), view, mock(UniverseScopeGuard.class)),
            new StarterQuestionCandidatesSettingArea(mock(StarterQuestionService.class), view,
                    mock(UniverseScopeGuard.class))));
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        UserFixtures.setAuthentication(UserFixtures.createUser(USER), Set.of(QuviRole.SL_EDITOR));
    }

    @AfterEach
    void signOut() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @Test
    void aBackedQuestionNamesItsGoldCase() throws Exception {
        when(view.board(UNIVERSE)).thenReturn(new StarterQuestionBoardDto(List.of(
                new StarterQuestionBoardDto.Row(11L, "sales last month", 0, true,
                        new StarterQuestionBoardDto.GoldSupport(5, 3, true)),
                new StarterQuestionBoardDto.Row(12L, "top customers", 1, false, null)),
                10, 200, false, 2, 5, null, null));

        JsonNode rows = read(Map.of("area", "starterQuestions")).path("data").path("body").path("value")
                .path("questions");

        assertThat(rows.get(0).path("goldCase").path("evalCaseId").asInt()).isEqualTo(5);
        assertThat(rows.get(0).path("goldCase").path("displayNo").asInt()).isEqualTo(3);
        assertThat(rows.get(1).has("goldCase")).isFalse();
    }

    @Test
    void goldCasesIsOnePageThatSaysWhereItStartsAndHowManyRemain() throws Exception {
        when(view.goldCases(UNIVERSE, 20, null)).thenReturn(new StarterQuestionGoldCasesDto(List.of(
                new StarterQuestionGoldCasesDto.Item(5, 3, "sales last month", true, true),
                new StarterQuestionGoldCasesDto.Item(6, 4, "top customers", null, false)), 42, 20, 20));

        JsonNode body = read(Map.of("area", "starterQuestions", "view", "goldCases", "filters", Map.of("skip", 20)))
                .path("data").path("body");

        assertThat(body.path("total").asInt()).isEqualTo(42);
        assertThat(body.path("skip").asInt()).isEqualTo(20);
        assertThat(body.path("limit").asInt()).isEqualTo(20);
        assertThat(body.path("cases").get(1).path("lastRunPassed").isNull()).isTrue();
        assertThat(body.path("cases").get(0).path("alreadyAdded").asBoolean()).isTrue();
    }

    @Test
    void theReviewViewsReadThePeriodAndLeaveAnUnreadableListUnknown() throws Exception {
        UtteranceReviewDto.Filtered olderUnmarked = new UtteranceReviewDto.Filtered("f1", "SIMPLE", "hello", null, 1,
                "LOW_SCORE", 1, null, AT.minusDays(1), "v3", "model-a", List.of());
        UtteranceReviewDto.Filtered newerMarked = new UtteranceReviewDto.Filtered("f2", "SIMPLE", "show a table", null, 2,
                "LOW_SCORE", 1, null, AT, "v3", "model-a",
                List.of(new UtteranceReviewDto.Eval("user2", AT, "RIGHT", null)));
        UtteranceReviewDto review = new UtteranceReviewDto(
                new UtteranceReviewDto.Settings(1, 0, 3, "user1", null, null, List.of(), 50, null),
                new StarterQuestionBoardDto.Report(AT, false, "DONE", null, Map.of("read", 20), List.of()), false, AT,
                List.of(), List.of(), List.of(), List.of(), null, List.of(olderUnmarked, newerMarked),
                List.of(new UtteranceReviewDto.PromptStat("v3", "model-a", 1, 0, 0, 1)));
        when(view.review(eq(UNIVERSE), any(), any())).thenReturn(review);

        JsonNode harvest = readCandidates("lastHarvest", Map.of());
        JsonNode leftOut = readCandidates("leftOut", Map.of("limit", 1));
        JsonNode users = readCandidates("users", Map.of("from", "2026-12-01"));
        JsonNode judgement = readCandidates("judgement", Map.of());

        assertThat(harvest.path("data").path("body").path("harvest").path("status").asText()).isEqualTo("DONE");
        JsonNode body = leftOut.path("data").path("body");
        assertThat(body.path("total").asInt()).isEqualTo(2);
        assertThat(body.path("items").get(0).path("id").asText())
                .as("the first page starts with a sentence nobody has marked, not with the newest").isEqualTo("f1");
        assertThat(body.path("truncated").asBoolean()).isTrue();
        verify(view).review(UNIVERSE, LocalDate.of(2026, 12, 1), null);
        assertThat(users.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(users.path("error").path("message").asText()).contains("unknown, not empty");
        assertThat(judgement.path("data").path("body").path("byPromptVersion").get(0).path("right").asInt())
                .isEqualTo(1);
    }

    @Test
    void aMalformedDateIsRefusedBeforeTheRead_andOnlyAnEditorReadsTheReview() throws Exception {
        JsonNode badDate = readCandidates("users", Map.of("to", "12/01"));
        UserFixtures.setAuthentication(UserFixtures.createUser(USER), Set.of(QuviRole.UNIVERSE_ADMIN));
        JsonNode admin = readCandidates("lastHarvest", Map.of());

        assertThat(badDate.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(admin.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
    }

    private JsonNode readCandidates(String viewName, Map<String, Object> filters) throws Exception {
        return read(Map.of("area", "starterQuestionCandidates", "view", viewName, "filters", filters));
    }

    private JsonNode read(Map<String, Object> args) throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.STARTER_QUESTIONS, settings,
                areas,
                List.of(new StarterQuestionGoldCasesView(view), new StarterQuestionReviewViews(view)));
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_STARTER_QUESTIONS.wire(),
                handler.execute(state, ToolName.READ_STARTER_QUESTIONS.wire(), new HashMap<>(args))));
    }
}
