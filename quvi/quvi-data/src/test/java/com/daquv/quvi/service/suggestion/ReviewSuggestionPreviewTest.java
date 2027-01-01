package com.daquv.quvi.service.suggestion;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.ReviewSuggestionHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.util.JsonMappers;

/**
 * Purpose: invariant — a Suggestion's card content and its Gold SQL run are read without standing a card or asking anyone,
 * and writing nothing: ReviewSuggestion's preview works in a turn with no person present, closes nothing, answers a reader of
 * the queue (an Auditor included) for the card's content and only those who judge for the Gold SQL run, and takes the id alone.
 *
 * Rule: SG-I14
 */
class ReviewSuggestionPreviewTest extends BaseIntegrationTest {

    private static final String OPERATOR = "preview-suggest-op";

    @Autowired private AgentSuggestionService suggestionService;
    @Autowired private SuggestionReviewService reviewService;
    @Autowired private ObjectProvider<ComponentFactory> componentFactory;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private SlVersionService slVersionService;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;

    private Long universeId;
    private Long branchId;
    private ReviewSuggestionHandler handler;

    @BeforeEach
    void seed() {
        universeId = universeRepository.save(Universe.builder().name("Suggestion preview").build()).getUniverseId();
        User user = userRepository.findLive(OPERATOR).orElseGet(() -> UserFixtures.createUser(OPERATOR));
        user.assignUniverse(universeId);
        userRepository.save(user);
        branchId = new EvalCaseVersionFixtures.Branches(slVersionService).of(universeId);
        handler = componentFactory.getObject().reviewSuggestionHandler();
        signIn(QuviRole.AUDITOR);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theCardsContentIsReadWithNoPersonInTheTurn_andNothingIsWrittenOrClosed() throws Exception {
        String id = newEvalCase();
        long cases = evalCaseRepository.count();

        Map<?, ?> out = call(noPerson(), Map.of("id", id, "preview", "changes"));

        Map<?, ?> data = (Map<?, ?>) out.get("data");
        assertThat(out.get("success")).isEqualTo(true);
        assertThat(data.get("preview")).isEqualTo("changes");
        assertThat(data.containsKey("applied") || data.containsKey("suggestion")).as("a preview is no card").isFalse();
        Map<?, ?> shown = (Map<?, ?>) data.get("result");
        assertThat(shown.get("suggestionId")).isEqualTo(id);
        assertThat(shown.get("changes")).asList().isNotEmpty();
        assertThat(reviewService.require(universeId, id).status()).isEqualTo(Suggestion.Status.PENDING);
        assertThat(evalCaseRepository.count()).isEqualTo(cases);

        Map<?, ?> card = call(noPerson(), Map.of("id", id));
        assertThat(String.valueOf(card)).as("standing the card still needs a person").contains("TOOL_NOT_AVAILABLE");
    }

    @Test
    void aJudgedSuggestionHasNoCardToPreview() throws Exception {
        String id = newEvalCase();
        reviewService.resolve(universeId, id, Suggestion.Status.DISMISSED, "duplicate", OPERATOR, null);

        Map<?, ?> out = call(noPerson(), Map.of("id", id, "preview", "changes"));

        assertThat(String.valueOf(out)).contains("INVALID_ARGUMENT").contains("already DISMISSED");
    }

    @Test
    void aRoleOutsideTheQueuesReadersGetsNeitherPreview() throws Exception {
        String id = newEvalCase();
        signIn(QuviRole.ACCESS_ADMIN);

        assertThat(String.valueOf(call(noPerson(), Map.of("id", id, "preview", "changes")))).contains("NOT_AUTHORIZED");
        assertThat(String.valueOf(call(noPerson(), Map.of("id", id, "preview", "goldSql")))).contains("NOT_AUTHORIZED");
    }

    @Test
    void theGoldSqlRunIsForThoseWhoJudge_andReportsWhyItDidNotRun() throws Exception {
        String id = newEvalCase();

        assertThat(String.valueOf(call(noPerson(), Map.of("id", id, "preview", "goldSql"))))
                .as("an Auditor reads the queue but does not judge").contains("NOT_AUTHORIZED");

        signIn(QuviRole.SL_EDITOR);
        Map<?, ?> out = call(noPerson(), Map.of("id", id, "preview", "goldSql"));

        Map<?, ?> data = (Map<?, ?>) out.get("data");
        assertThat(data.get("preview")).isEqualTo("goldSql");
        Map<?, ?> ran = (Map<?, ?>) data.get("result");
        assertThat(ran.get("ran")).as("this Universe has no DB Source to run on").isEqualTo(false);
        assertThat(String.valueOf(ran.get("error"))).isNotBlank();
        assertThat(reviewService.require(universeId, id).status()).isEqualTo(Suggestion.Status.PENDING);
    }

    @Test
    void onlyANewEvalCaseHasAGoldSql() throws Exception {
        signIn(QuviRole.SL_EDITOR);
        Suggestion edit = suggestionService.suggestEdit(new AgentSuggestionService.SuggestionTurn(
                Suggestion.Source.QUVI_BOT, universeId, "wf-preview-edit", OPERATOR, List.of()), "EditTable",
                Map.of("tableName", "ORDERS", "description", "d"), "asked twice", null);

        Map<?, ?> out = call(noPerson(), Map.of("id", edit.id(), "preview", "goldSql"));

        assertThat(String.valueOf(out)).contains("INVALID_ARGUMENT").contains("Only a new Eval Case Suggestion");
    }

    @Test
    void aPreviewTakesTheIdAlone_andOnlyTheNamedPreviews() throws Exception {
        String id = newEvalCase();

        assertThat(String.valueOf(call(noPerson(), Map.of("id", id, "preview", "changes", "dismissReason", "x"))))
                .contains("INVALID_ARGUMENT").contains("id only");
        assertThat(String.valueOf(call(noPerson(), Map.of("id", id, "preview", "apply"))))
                .contains("INVALID_ARGUMENT").contains("changes").contains("goldSql");
    }

    private Map<?, ?> call(AgentState state, Map<String, Object> args) throws Exception {
        return JsonMappers.DEFAULT.readValue(whenSuccess("ReviewSuggestion", handler.execute(state, "ReviewSuggestion", args)),
                Map.class);
    }

    private AgentState noPerson() {
        AgentState state = new AgentState();
        state.setUserId(OPERATOR);
        state.setVersionId(branchId);
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);
        return state;
    }

    private String newEvalCase() {
        return suggestionService.suggestEvalCase(new AgentSuggestionService.SuggestionTurn(Suggestion.Source.QUVI_BOT,
                universeId, "wf-preview-" + System.nanoTime(), OPERATOR, List.of()),
                new LinkedHashMap<>(Map.of("question", "last month's new accounts", "goldSql", "SELECT 1")),
                "asked twice", null).id();
    }

    private static void signIn(QuviRole... roles) {
        QuviUserDetails details = new QuviUserDetails(User.builder().userId(OPERATOR).build(), Set.of(roles));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
