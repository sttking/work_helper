package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.agent.tool.StarterQuestionReviewViews;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.starterquestion.UtteranceReviewDto;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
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
 * Purpose: invariant — the sentences a harvest left out all reach the review with the judgement they carried, a person's
 * mark lands on any of them, survives the next harvest and reaches the examples the harvest rates by, a line is added
 * only where the stop changed, and only the harvest Operator records a harvest, through a card.
 *
 * Rule: SQ-I35, SQ-I42, SQ-I43
 */
class HarvestStopsReachTheReviewTest {

    private static final String OPERATOR = "user1";
    private static final Long UNIVERSE = 1L;
    private static final String TODAY = LocalDate.now().toString();

    private final SettingService settings = mock(SettingService.class);
    private UtteranceDrawStore store;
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
        StarterQuestionService service = new StarterQuestionService(mock(StarterQuestionRepository.class), textStore,
                settings, guard, gold, store, mock(UniverseRepository.class), rows);
        view = new StarterQuestionAuthoringViewService(service, gold, store, mock(StarterOperatorCheck.class),
                mock(LeaseService.class));
        areas = new SettingAreas(List.of(new StarterQuestionCandidatesSettingArea(service, view, guard)));
        state = new AgentState();
        state.setUserId(OPERATOR);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE);
        authenticate();
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void whatAHarvestLeftOutIsListedWithItsJudgementAndTakesAMark() throws Exception {
        Map<String, Object> repeat = stop("Sales in October 2026", "Sales last month", "POOL_DUPLICATE", 4);
        repeat.put("duplicateOf", "Monthly sales");
        List<Map<String, Object>> stops = List.of(repeat, stop("Show me a table", "Show me a table", "LOW_SCORE", 2),
                stop("Sales in Q3", null, "DATE_DROPPED", 4), stop("Why did sales fall", "Why did sales fall",
                        "VERIFY_FAILED", 5), stop("Orders today", "Orders today", "BUDGET", 5));

        JsonNode card = edit("recordStops", null, Map.of("stops", stops)).path("data");
        assertThat(card.path("confirmRequired").asBoolean()).as(card.toString()).isTrue();
        assertThat(card.toString()).contains("Sales last month", "repeats the pool", "Monthly sales");
        assertThat(store.ledgerOf(UNIVERSE)).as("nothing is kept before a person applies the card").isEmpty();

        state.setConfirmCardApply(true);
        assertThat(edit("recordStops", null, Map.of("stops", stops)).path("data").path("result").path("recorded")
                .asInt()).isEqualTo(5);

        List<UtteranceReviewDto.Filtered> leftOut = view.review(UNIVERSE).filtered();
        assertThat(leftOut).as("a sentence that only waits is not left out").extracting(UtteranceReviewDto.Filtered::fate)
                .containsExactlyInAnyOrder("POOL_DUPLICATE", "LOW_SCORE", "DATE_DROPPED", "VERIFY_FAILED");
        UtteranceReviewDto.Filtered repeated = of(leftOut, "POOL_DUPLICATE");
        assertThat(repeated.sentence()).isEqualTo("Sales last month");
        assertThat(repeated.original()).isEqualTo("Sales in October 2026");
        assertThat(repeated.score()).isEqualTo(4);
        assertThat(repeated.duplicateOf()).isEqualTo("Monthly sales");
        assertThat(repeated.model()).isEqualTo("model-a");
        assertThat(of(leftOut, "DATE_DROPPED").sentence()).isEqualTo("Sales in Q3");

        edit("mark", of(leftOut, "LOW_SCORE").id(), Map.of("verdict", "RIGHT"));
        edit("recordStops", null, Map.of("stops", stops));

        UtteranceReviewDto.Filtered marked = of(view.review(UNIVERSE).filtered(), "LOW_SCORE");
        assertThat(marked.evals()).extracting(UtteranceReviewDto.Eval::verdict).containsExactly("RIGHT");
        assertThat(store.ledgerOf(UNIVERSE)).hasSize(5).allSatisfy(e -> assertThat(e.verdicts()).hasSize(1));
        assertThat(view.review(UNIVERSE).stats()).singleElement()
                .satisfies(s -> assertThat(s.right()).isEqualTo(1));
    }

    @Test
    void theHarvestReadsPeoplesMarksAsExamplesOfWhatToRateHighAndLow() throws Exception {
        store.saveExamples(UNIVERSE, List.of("Why did costs rise"));
        Map<String, Object> repeat = stop("Sales last month", "Sales last month", "POOL_DUPLICATE", 4);
        repeat.put("duplicateOf", "Monthly sales");
        state.setConfirmCardApply(true);
        edit("recordStops", null, Map.of("stops", List.of(stop("Orders by region", "Orders by region", "LOW_SCORE", 2),
                stop("Show me a table", "Show me a table", "LOW_SCORE", 1),
                repeat, stop("Hello", "Hello", "LOW_SCORE", 1))));
        List<UtteranceReviewDto.Filtered> leftOut = view.review(UNIVERSE).filtered();
        edit("mark", idOf(leftOut, "Orders by region"), Map.of("verdict", "WRONG"));
        edit("mark", idOf(leftOut, "Show me a table"), Map.of("verdict", "RIGHT"));
        edit("mark", idOf(leftOut, "Sales last month"), Map.of("verdict", "RIGHT"));

        JsonNode body = ratingExamples().path("data").path("body");

        assertThat(body.path("good")).extracting(JsonNode::asText)
                .containsExactly("Why did costs rise", "Orders by region");
        assertThat(body.path("leftOut")).as("a repeat rightly left out says nothing of how worth asking it is")
                .extracting(JsonNode::asText).containsExactly("Show me a table");
    }

    @Test
    void everySentenceLeftOutIsCountedReadAndMarkedHoweverManyThereAre() throws Exception {
        LocalDateTime now = LocalDateTime.now();
        store.saveLedger(UNIVERSE, IntStream.range(0, 250)
                .mapToObj(i -> oldLine("e" + i, now.minusMinutes(i), List.of())).toList());

        JsonNode page = JsonMappers.DEFAULT.readTree(new StarterQuestionReviewViews(view).view(state, UNIVERSE,
                "leftOut", Map.of("skip", 249, "limit", 1), null)).path("data").path("body");
        assertThat(page.path("total").asInt()).as(page.toString()).isEqualTo(250);
        assertThat(page.path("truncated").asBoolean()).isFalse();
        assertThat(page.path("items").path(0).path("id").asText()).isEqualTo("e249");

        state.setConfirmCardApply(true);
        assertThat(edit("mark", "e249", Map.of("verdict", "WRONG")).path("data").path("result").path("verdict")
                .asText()).isEqualTo("WRONG");
    }

    @Test
    void aSentenceThatLaterPassesLeavesTheListAndKeepsItsHistory() throws Exception {
        state.setConfirmCardApply(true);
        edit("recordStops", null, Map.of("stops", List.of(stop("Sales", "Sales", "LOW_SCORE", 3))));
        edit("recordStops", null, Map.of("stops", List.of(stop("Sales", "Sales", "CANDIDATE", 3))));

        assertThat(view.review(UNIVERSE).filtered()).isEmpty();
        assertThat(store.ledgerOf(UNIVERSE)).singleElement().satisfies(e -> assertThat(e.verdicts())
                .extracting(UtteranceDrawStore.Verdict::fate).containsExactly("LOW_SCORE", "CANDIDATE"));
    }

    @Test
    void aSentenceTwoGroupsShareKeepsTheStopThatWentFurthest() throws Exception {
        state.setConfirmCardApply(true);
        List<Map<String, Object>> stops = List.of(stop("Sales", "Sales", "VERIFY_FAILED", 5),
                stop("Sales", "Sales", "DUPLICATE", 4), stop("Orders", "Orders", "DUPLICATE", 4),
                stop("Orders", "Orders", "LOW_SCORE", 2));

        edit("recordStops", null, Map.of("stops", stops));
        edit("recordStops", null, Map.of("stops", stops));

        assertThat(view.review(UNIVERSE).filtered()).extracting(UtteranceReviewDto.Filtered::fate)
                .containsExactlyInAnyOrder("VERIFY_FAILED", "LOW_SCORE");
        assertThat(store.ledgerOf(UNIVERSE)).as("the next harvest stopped them at the same place").hasSize(2)
                .allSatisfy(e -> assertThat(e.verdicts()).hasSize(1));
    }

    @Test
    void aLineOlderThanTheWindowIsDroppedUnlessAPersonMarkedIt() throws Exception {
        LocalDateTime old = LocalDateTime.now().minusDays(120);
        store.saveLedger(UNIVERSE, List.of(oldLine("e1", old, List.of()),
                oldLine("e2", old, List.of(new UtteranceDrawStore.HumanEval("user2", old, "WRONG", null)))));
        state.setConfirmCardApply(true);

        edit("recordStops", null, Map.of("stops", List.of(stop("Sales", "Sales", "LOW_SCORE", 2))));

        assertThat(store.ledgerOf(UNIVERSE)).extracting(UtteranceDrawStore.LedgerEntry::raw)
                .containsExactlyInAnyOrder("e2", "Sales");
    }

    @Test
    void anyoneButTheHarvestOperatorAndAnUnknownFateAreRefused() throws Exception {
        state.setConfirmCardApply(true);
        assertThat(edit("recordStops", null, Map.of("stops", List.of(stop("Sales", "Sales", "GONE", 2))))
                .path("error").path("message").asText()).contains("stops[0].fate");

        state.setUserId("user2");
        assertThat(edit("recordStops", null, Map.of("stops", List.of(stop("Sales", "Sales", "LOW_SCORE", 2))))
                .path("error").path("message").asText()).contains("harvest Operator", OPERATOR);
        assertThat(store.ledgerOf(UNIVERSE)).isEmpty();
    }

    private static UtteranceDrawStore.LedgerEntry oldLine(String id, LocalDateTime at,
                                                          List<UtteranceDrawStore.HumanEval> evals) {
        return new UtteranceDrawStore.LedgerEntry(id, UtteranceDrawStore.Kind.SIMPLE, id, id, null, false, List.of(),
                null, null, at.toLocalDate(), List.of(new UtteranceDrawStore.Verdict(at, "LOW_SCORE",
                new UtteranceDrawStore.Judgement(1), 1)), evals);
    }

    private static UtteranceReviewDto.Filtered of(List<UtteranceReviewDto.Filtered> list, String fate) {
        return list.stream().filter(f -> fate.equals(f.fate())).findFirst().orElseThrow();
    }

    private static String idOf(List<UtteranceReviewDto.Filtered> list, String sentence) {
        return list.stream().filter(f -> sentence.equals(f.sentence())).findFirst().orElseThrow().id();
    }

    private static Map<String, Object> stop(String raw, String sentence, String fate, int score) {
        Map<String, Object> out = new HashMap<>(Map.of("raw", raw, "kind", "SIMPLE", "fate", fate, "score", score,
                "askers", 1, "lastAskedOn", TODAY, "model", "model-a"));
        if (sentence != null) {
            out.put("sentence", sentence);
        }
        return out;
    }

    private JsonNode ratingExamples() throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.STARTER_QUESTIONS, settings, areas,
                List.of(new StarterQuestionReviewViews(view)));
        String wire = ToolName.READ_STARTER_QUESTIONS.wire();
        return JsonMappers.DEFAULT.readTree(whenSuccess(wire, handler.execute(state, wire,
                Map.of("area", "starterQuestionCandidates", "view", "ratingExamples"))));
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

    private static void authenticate() {
        User user = User.builder().userId(OPERATOR).userPwd("x").userNm(OPERATOR).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(QuviRole.SL_EDITOR));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
