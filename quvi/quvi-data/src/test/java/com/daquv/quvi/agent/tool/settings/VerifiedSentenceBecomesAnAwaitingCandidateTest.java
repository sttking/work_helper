package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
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

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.starterquestion.UtteranceReviewDto;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.repository.StarterQuestionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.starterquestion.StarterOperatorCheck;
import com.daquv.quvi.service.starterquestion.StarterQuestionAuthoringViewService;
import com.daquv.quvi.service.starterquestion.StarterQuestionService;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — a sentence that passed the verify becomes an awaiting candidate with the run that verified it, the
 * turns a rewrite rests on and the people who asked it, through a card the harvest Operator applies; the card and the
 * review never say who asked; it is not drawn before a person approves it; one a person rejected is not added again; it
 * is neither put to a person whose role the verify's answer is not known for nor decided by them; and an excluded user
 * counts in no candidate's askers, whether excluded before or after it was added.
 *
 * Rule: SQ-I28, SQ-I30, SQ-I32, SQ-I33, SQ-I39, SQ-I40, SQ-I41
 */
class VerifiedSentenceBecomesAnAwaitingCandidateTest {

    private static final String OPERATOR = "user1";
    private static final Long UNIVERSE = 1L;
    private static final String TODAY = LocalDate.now().toString();

    private final SettingService settings = mock(SettingService.class);
    private UtteranceDrawStore store;
    private StarterQuestionService service;
    private StarterQuestionAuthoringViewService view;
    private SettingAreas areas;
    private AgentState state;

    @BeforeEach
    void setUp() {
        Map<String, String> memory = new HashMap<>();
        TextStoreService textStore = mock(TextStoreService.class);
        doAnswer(inv -> memory.put(inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(any(TextStoreEntityType.class), anyString(), anyString(), any());
        when(textStore.read(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(inv -> memory.get((String) inv.getArgument(2)));
        UniverseConfigRepository rows = UniverseConfigRows.inMemory(new HashMap<>());
        store = new UtteranceDrawStore(textStore, rows);
        store.saveSlots(UNIVERSE, new UtteranceDrawStore.Slots(1, 1, OPERATOR));
        UniverseScopeGuard guard = mock(UniverseScopeGuard.class);
        GoldEvalCaseLookupService gold = mock(GoldEvalCaseLookupService.class);
        service = new StarterQuestionService(mock(StarterQuestionRepository.class), textStore,
                settings, guard, gold, store, mock(UniverseRepository.class), rows);
        view = new StarterQuestionAuthoringViewService(service, gold, store, mock(StarterOperatorCheck.class),
                mock(LeaseService.class));
        areas = new SettingAreas(List.of(new StarterQuestionCandidatesSettingArea(service, view, guard)));
        state = new AgentState();
        state.setUserId(OPERATOR);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE);
        authenticateAs(QuviRole.SL_EDITOR);
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aVerifiedSentenceWaitsWithItsRunAndIsDrawnOnlyOnceApproved() throws Exception {
        Map<String, Object> values = Map.of("candidate", candidate("Sales last month"));

        JsonNode card = edit("add", null, values).path("data");
        assertThat(card.path("confirmRequired").asBoolean()).as(card.toString()).isTrue();
        assertThat(card.path("changes").toString()).contains("Sales were 1,200", "SELECT SUM(amount) FROM sales")
                .doesNotContain("asker-a", "asker-b");
        assertThat(store.candidatesOf(UNIVERSE)).as("nothing is kept before a person applies the card").isEmpty();

        state.setConfirmCardApply(true);
        String id = edit("add", null, values).path("data").path("result").path("id").asText();

        assertThat(store.candidatesOf(UNIVERSE)).singleElement().satisfies(c -> {
            assertThat(c.id()).isEqualTo(id);
            assertThat(c.state()).isEqualTo(UtteranceDrawStore.State.AWAITING);
            assertThat(c.askerUserIds()).containsExactly("asker-a", "asker-b");
            assertThat(c.askers()).isEqualTo(2);
            assertThat(c.authorUserId()).isEqualTo("asker-a");
            assertThat(c.run().tables()).singleElement().satisfies(t -> assertThat(t.rowCount()).isEqualTo(1));
        });
        assertThat(view.review(UNIVERSE).awaiting()).singleElement().satisfies(a -> {
            assertThat(a.run().answer()).isEqualTo("Sales were 1,200.");
            assertThat(a.run().sql()).isEqualTo("SELECT SUM(amount) FROM sales");
        });
        assertThat(store.approvedSentences(UNIVERSE, UtteranceDrawStore.Kind.SIMPLE)).isEmpty();

        edit("approve", id, Map.of("checks", checks("pass")));
        assertThat(store.approvedSentences(UNIVERSE, UtteranceDrawStore.Kind.SIMPLE)).containsExactly("Sales last month");
    }

    @Test
    void aRewrittenFollowUpKeepsItsMarkAndTheTurnsItRestsOn() throws Exception {
        state.setConfirmCardApply(true);
        Map<String, Object> rewritten = candidate("Sales last month by branch");
        rewritten.put("rewritten", true);
        rewritten.put("original", "and by branch?");
        assertThat(edit("add", null, Map.of("candidate", rewritten)).path("error").path("message").asText())
                .contains("restsOn");

        rewritten.put("restsOn", List.of(Map.of("role", "user", "text", "Sales last month")));
        edit("add", null, Map.of("candidate", rewritten));

        assertThat(view.review(UNIVERSE).awaiting()).singleElement().satisfies(a -> {
            assertThat(a.rewritten()).isTrue();
            assertThat(a.original()).isEqualTo("and by branch?");
            assertThat(a.conversation()).extracting(UtteranceReviewDto.Turn::text).containsExactly("Sales last month");
        });
    }

    @Test
    void aRejectedSentenceIsNotAddedAgain() throws Exception {
        state.setConfirmCardApply(true);
        Map<String, Object> values = Map.of("candidate", candidate("Sales last month"));
        String id = edit("add", null, values).path("data").path("result").path("id").asText();
        edit("reject", id, Map.of("checks", checks("fail")));

        assertThat(edit("add", null, values).path("error").path("message").asText()).contains(id, "REJECTED");
        assertThat(store.candidatesOf(UNIVERSE)).singleElement()
                .satisfies(c -> assertThat(c.state()).isEqualTo(UtteranceDrawStore.State.REJECTED));
    }

    @Test
    void aUserExcludedAfterwardsLeavesTheAskerCountTheOrderAndTheDecision() throws Exception {
        state.setConfirmCardApply(true);
        Map<String, Object> tested = candidate("Sales last month");
        tested.put("askerUserIds", List.of("asker-a", "tester1", "tester2"));
        String testedId = edit("add", null, Map.of("candidate", tested)).path("data").path("result").path("id").asText();
        edit("add", null, Map.of("candidate", candidate("Orders today")));
        assertThat(view.review(UNIVERSE).awaiting()).extracting(UtteranceReviewDto.Awaiting::sentence)
                .containsExactly("Sales last month", "Orders today");

        store.saveExcludedUsers(UNIVERSE, List.of("tester1", "tester2"));

        assertThat(view.review(UNIVERSE).awaiting()).extracting(UtteranceReviewDto.Awaiting::sentence,
                UtteranceReviewDto.Awaiting::askers).containsExactly(tuple("Orders today", 2), tuple("Sales last month", 1));

        edit("approve", testedId, Map.of("checks", checks("pass")));
        assertThat(view.review(UNIVERSE).approved()).singleElement().satisfies(d -> assertThat(d.askers()).isEqualTo(1));
        assertThat(store.candidatesOf(UNIVERSE)).filteredOn(c -> c.id().equals(testedId)).singleElement()
                .satisfies(c -> assertThat(c.decisions().get(0).askers()).isEqualTo(1));
    }

    @Test
    void anExcludedUserIsLeftOutOfAnAddedCandidateAndTheirOwnSentenceIsRefused() throws Exception {
        store.saveExcludedUsers(UNIVERSE, List.of("asker-b"));
        Map<String, Object> values = Map.of("candidate", candidate("Sales last month"));

        JsonNode asked = null;
        for (JsonNode change : edit("add", null, values).path("data").path("changes")) {
            if (change.toString().contains("\"askers\"")) {
                asked = change;
            }
        }
        assertThat(asked).as("the card says how many people asked").isNotNull();
        assertThat(asked.path("to").asInt()).as(asked.toString()).isEqualTo(1);

        state.setConfirmCardApply(true);
        edit("add", null, values);
        assertThat(store.candidatesOf(UNIVERSE)).singleElement()
                .satisfies(c -> assertThat(c.askerUserIds()).containsExactly("asker-a"));

        store.saveExcludedUsers(UNIVERSE, List.of("asker-a"));
        assertThat(edit("add", null, Map.of("candidate", candidate("Orders today"))).has("error")).isTrue();
        assertThat(store.candidatesOf(UNIVERSE)).hasSize(1);
    }

    @Test
    void aSentenceWithoutARunWithRowsAFullQueueAndAnyoneButTheOperatorAreRefused() throws Exception {
        state.setConfirmCardApply(true);
        Map<String, Object> noRun = candidate("Orders today");
        noRun.remove("run");
        assertThat(edit("add", null, Map.of("candidate", noRun)).path("error").path("message").asText())
                .contains("candidate.run is required");
        Map<String, Object> noRows = candidate("Orders today");
        noRows.put("run", run(0));
        assertThat(edit("add", null, Map.of("candidate", noRows)).path("error").path("message").asText())
                .contains("no table with rows");

        for (int i = 0; i < UtteranceDrawStore.QUEUE_LIMIT; i++) {
            edit("add", null, Map.of("candidate", candidate("Sales " + i)));
        }
        assertThat(edit("add", null, Map.of("candidate", candidate("Orders today"))).has("error")).isTrue();
        assertThat(store.candidatesOf(UNIVERSE)).hasSize(UtteranceDrawStore.QUEUE_LIMIT);

        state.setUserId("user2");
        assertThat(edit("add", null, Map.of("candidate", candidate("Orders today"))).path("error").path("message")
                .asText()).contains("harvest Operator", OPERATOR);
    }

    @Test
    void aCandidateWhoseAnswerIsKnownOnlyToAdminsIsNeitherShownToNorDecidedByAnEditor() throws Exception {
        state.setConfirmCardApply(true);
        authenticateAs(QuviRole.SL_EDITOR, QuviRole.UNIVERSE_ADMIN);
        String id = edit("add", null, Map.of("candidate", candidate("Sales last month"))).path("data").path("result")
                .path("id").asText();

        authenticateAs(QuviRole.SL_EDITOR);
        UtteranceReviewDto review = view.review(UNIVERSE);
        assertThat(review.awaiting()).isEmpty();
        assertThat(review.withheld()).containsExactly(id);
        for (String op : List.of("approve", "reject")) {
            assertThat(edit(op, id, Map.of("checks", checks("approve".equals(op) ? "pass" : "fail"))).path("error")
                    .path("message").asText()).contains(id, "Universe Admin");
        }
        assertThatThrownBy(() -> service.decideCandidate(UNIVERSE, id, true, checks("pass"), null))
                .isInstanceOf(BusinessException.class);
        assertThat(store.approvedSentences(UNIVERSE, UtteranceDrawStore.Kind.SIMPLE)).isEmpty();

        authenticateAs(QuviRole.SL_EDITOR, QuviRole.UNIVERSE_ADMIN);
        assertThat(view.review(UNIVERSE).awaiting()).singleElement()
                .satisfies(a -> assertThat(a.run().answer()).isEqualTo("Sales were 1,200."));
        edit("approve", id, Map.of("checks", checks("pass")));
        assertThat(store.approvedSentences(UNIVERSE, UtteranceDrawStore.Kind.SIMPLE)).containsExactly("Sales last month");
    }

    @Test
    void anAwaitingCandidateNobodyCanSeeTheAnswerOfGivesItsPlaceToANewVerify() throws Exception {
        state.setConfirmCardApply(true);
        Map<String, Object> values = Map.of("candidate", candidate("Sales last month"));
        edit("add", null, values);
        UtteranceDrawStore.Candidate c = store.candidatesOf(UNIVERSE).get(0);
        store.saveCandidates(UNIVERSE, List.of(new UtteranceDrawStore.Candidate(c.id(), c.kind(), c.sentence(),
                c.original(), c.rewritten(), c.conversation(), c.askers(), c.askerUserIds(), c.authorUserId(),
                c.authoredOn(), c.lastAskedOn(), c.judgement(), null, c.state(), c.decisions(), c.createdAt())));
        assertThat(view.review(UNIVERSE).awaiting()).isEmpty();
        assertThat(view.review(UNIVERSE).withheld()).isEmpty();

        edit("add", null, values);

        assertThat(store.candidatesOf(UNIVERSE)).hasSize(1);
        assertThat(view.review(UNIVERSE).awaiting()).singleElement()
                .satisfies(a -> assertThat(a.run().answer()).isEqualTo("Sales were 1,200."));
    }

    private static Map<String, Object> candidate(String sentence) {
        return new HashMap<>(Map.of("sentence", sentence, "kind", "SIMPLE", "askerUserIds",
                List.of("asker-a", "asker-b", "asker-a"), "authorUserId", "asker-a", "authoredOn", TODAY, "lastAskedOn",
                TODAY, "score", 4, "model", "model-a", "run", run(1)));
    }

    private static Map<String, Object> run(int rows) {
        return Map.of("sql", "SELECT SUM(amount) FROM sales", "answer", "Sales were 1,200.", "at",
                "2026-12-30T02:10:00+09:00", "millis", 1200, "tables",
                List.of(Map.of("name", "sales", "columns", List.of("amount"), "rowCount", rows)));
    }

    // "fail" 이면 첫 체크 하나만 걸린다
    private static Map<String, String> checks(String first) {
        Map<String, String> out = new HashMap<>();
        UtteranceDrawStore.CHECKS.forEach(c -> out.put(c, "pass"));
        out.put(UtteranceDrawStore.CHECKS.get(0), first);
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

    private static void authenticateAs(QuviRole first, QuviRole... rest) {
        User user = User.builder().userId(OPERATOR).userPwd("x").userNm(OPERATOR).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(first, rest));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
