package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.EvalExecutionController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.eval.ClassifyAxis;
import com.daquv.quvi.dto.eval.GlobalEvalSettings;
import com.daquv.quvi.dto.eval.EvalCaseClassifyResponse;
import com.daquv.quvi.dto.eval.EvalCaseHistoryEntryDto;
import com.daquv.quvi.dto.eval.EvalCaseListResponse;
import com.daquv.quvi.dto.eval.EvalCaseSlReferencesResponse;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto;
import com.daquv.quvi.dto.eval.EvalRunPageDto;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.EvalRunResultsPageDto;
import com.daquv.quvi.dto.eval.EvalRunSettingsDiffDto;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.service.eval.EffortPresetVerdictService;
import com.daquv.quvi.service.eval.AgentDrivenEvalRunService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * Purpose: invariant — the Eval screens read through the agent's own read tool: each ReadEval screen view answers, as
 * its body, the JSON the screen's own request answers (the same controller call, with the screen's defaults) for the
 * conversation's Universe, on the conversation's Version unless the view names one; an Auditor reads every GET view but not
 * the two reads quvi-data takes by POST; a missing id or a field the view does not take is refused before the request; and
 * where Eval tools stand a heldOut Eval Case's number and details are in no view, only counted as not shown, and so is
 * a result whose Eval Case is deleted.
 *
 * Rule: TI-C23, TI-I98
 */
class EvalScreenViewsTest {

    private static final Long UNIVERSE = 7L;
    private static final Long PINNED = 70L;
    private static final Long RUN = 501L;
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 16, 9, 0);

    private final ObjectMapper spring = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    private final EvalExecutionController tests = mock(EvalExecutionController.class);
    private final SettingService settings = mock(SettingService.class);
    private final EvalCaseRepository cases = mock(EvalCaseRepository.class);
    private final AgentDrivenEvalRunService evalRuns = mock(AgentDrivenEvalRunService.class);
    private final EvalReadings splits = new EvalReadings(mock(EvalRunService.class), cases, evalRuns);
    private final AgentState state = new AgentState();

    @BeforeEach
    void setUp() {
        state.setUserId("user1");
        state.setVersionId(PINNED);
        when(settings.universeIdOf("user1")).thenReturn(UNIVERSE);
        as(QuviRole.SYSTEM_ADMIN);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static void as(QuviRole role) {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(role));
    }

    private ReadEvalHandler tool(EvalReadings eval) {
        return new ReadEvalHandler(ReadEvalHandler.screenViews(tests, settings, eval));
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    private static EvalRunSummaryDto summary() {
        return EvalRunSummaryDto.builder().id(RUN).startedAt(AT).finishedAt(AT.plusMinutes(3)).triggeredBy("user1")
                .universeId(UNIVERSE).versionId(PINNED).branchName("main").versionNumber(4).totalCount(10).passCount(7)
                .failCount(1).status(EvalRunStatus.COMPLETED).effortPreset("low")
                .settingsSnapshot(Map.of("mode", "AGENT", "tolerance", 0.01)).baseRunId(500L).worseCount(1)
                .betterCount(2).build();
    }

    private static EvalRunResultDto result(int evalCaseId) {
        return EvalRunResultDto.builder().id(9000L + evalCaseId).runId(RUN).evalCaseId(evalCaseId).workflowId("wf-" + evalCaseId)
                .inputQuestion("question " + evalCaseId).runStartedAt(AT).resultVerdict(Verdict.FAIL).goldSql("SELECT 1")
                .predSql("SELECT 2").build();
    }

    private static EvalCaseListResponse.EvalCaseItem item(int id) {
        return EvalCaseListResponse.EvalCaseItem.builder().id(id).caseKey("k-" + id).displayNo(id - 30)
                .inputQuestion("question " + id).goldSql("SELECT 1").build();
    }

    private static EvalRunCaseComparisonDto.Row row(int evalCaseId) {
        return EvalRunCaseComparisonDto.Row.builder().evalCaseId(evalCaseId).displayNo(evalCaseId - 30).openEvalCaseId(evalCaseId)
                .question("question " + evalCaseId).change(EvalRunCaseComparisonDto.Change.WORSE).flips(false).build();
    }

    @Test
    void eachScreenView_isTheScreensOwnRequest_withItsDefaults() throws Exception {
        EvalRunPageDto page = EvalRunPageDto.builder().content(List.of(summary())).page(1).size(20).totalElements(21)
                .totalPages(2).triggeredByOptions(List.of("user1", "user2")).sort("startedAt,desc").build();
        when(tests.getRunPage(UNIVERSE, 71L, "user1", "startedAt,desc", 1, 20)).thenReturn(ok(page));
        when(tests.getRunPage(UNIVERSE, null, null, null, 0, 20)).thenReturn(ok(page));
        when(tests.getRunSummary(RUN)).thenReturn(ok(summary()));
        EvalRunCaseComparisonDto pairing = EvalRunCaseComparisonDto.builder().runId(RUN).runVersionId(PINNED)
                .baseRunId(500L).flipWindow(5).rows(List.of(row(31))).build();
        when(tests.getRunCases(RUN, 500L, null, 72L)).thenReturn(ok(pairing));
        EvalRunSettingsDiffDto diff = EvalRunSettingsDiffDto.builder().runId(RUN).baseVersionId(PINNED)
                .status(EvalRunSettingsDiffDto.Status.NO_BASE).build();
        when(tests.getRunSettingsDiff(RUN, null, PINNED)).thenReturn(ok(diff));
        EffortPresetVerdictService.Table table = new EffortPresetVerdictService.Table(RUN, "low", List.of(
                new EffortPresetVerdictService.PresetRow("low", RUN, AT, Map.of("low",
                        new EffortPresetVerdictService.LevelCount(4, 3, List.of(3), List.of())),
                        List.of("none", "low"), 1300L, EffortPresetVerdictService.Verdict.FAIL)));
        when(tests.getPresetVerdict(RUN)).thenReturn(ok(table));
        EvalRunResultsPageDto results = EvalRunResultsPageDto.builder().results(List.of(result(31)))
                .lastResultId(9031L).hasMore(true).total(10).build();
        when(tests.getRunResults(RUN, 9000L, 20)).thenReturn(ok(results));
        List<EvalRunResultDto> latest = List.of(result(31));
        when(tests.getLatestResults(UNIVERSE, PINNED)).thenReturn(ok(latest));
        when(tests.getResultDetail(9031L)).thenReturn(ok(result(31)));
        List<EvalCaseHistoryEntryDto> history = List.of(EvalCaseHistoryEntryDto.builder().runId(RUN).runStartedAt(AT)
                .runStatus(EvalRunStatus.COMPLETED).versionId(PINNED).branchName("main").versionNumber(4)
                .resultId(9031L).build());
        when(tests.getCaseHistory(31, 12)).thenReturn(ok(history));
        EvalCaseImpactService.Reach reach = new EvalCaseImpactService.Reach(List.of("column:orders.amount"),
                List.of(31, 32));
        when(tests.reachOfBranchChange(PINNED)).thenReturn(ok(reach));
        when(tests.reachOfColumn(PINNED, "orders", "amount")).thenReturn(ok(reach));

        assertThat(body("runPage", Map.of("versionId", 71, "triggeredBy", "user1", "sort", "startedAt,desc",
                "page", 1))).isEqualTo(screen(page));
        assertThat(body("runPage", Map.of())).isEqualTo(screen(page));
        assertThat(body("runSummary", Map.of("runId", RUN))).isEqualTo(screen(summary()));
        assertThat(body("runCases", Map.of("runId", RUN, "base", 500, "viewVersionId", 72))).isEqualTo(screen(pairing));
        assertThat(body("runSettingsDiff", Map.of("runId", RUN, "baseVersion", PINNED))).isEqualTo(screen(diff));
        assertThat(body("presetVerdict", Map.of("runId", RUN))).isEqualTo(screen(table));
        assertThat(body("runResults", Map.of("runId", RUN, "after", 9000))).isEqualTo(screen(results));
        assertThat(body("latestResults", Map.of())).isEqualTo(screen(latest));
        assertThat(body("result", Map.of("resultId", 9031))).isEqualTo(screen(result(31)));
        assertThat(body("caseHistory", Map.of("evalCaseId", 31))).isEqualTo(screen(history));
        assertThat(body("reach", Map.of())).isEqualTo(screen(reach));
        assertThat(body("reach", Map.of("table", "orders", "column", "amount"))).isEqualTo(screen(reach));
    }

    @Test
    void theEvalCaseList_isTheScreensListNarrowedByItsAddress_onThePinnedVersionUnlessOneIsNamed() throws Exception {
        List<EvalCaseListResponse> lists = List.of(new EvalCaseListResponse(UNIVERSE, List.of(item(31)),
                GlobalEvalSettings.builder().tolerance(0.0).build(), PINNED, true));
        when(tests.getEvalCases(eq(UNIVERSE), eq(PINNED), argThat(p -> p != null && "orders".equals(p.getFirst("q"))
                && "all".equals(p.getFirst("searchIn")) && "1-5".equals(p.getFirst("evalCaseIds"))
                && "tables".equals(p.getFirst("by")) && List.of("orders,customers", "items").equals(p.get("group"))
                && "1".equals(p.getFirst("changed")) && "orders".equals(p.getFirst("table"))
                && "amount".equals(p.getFirst("column")) && String.valueOf(RUN).equals(p.getFirst("run")))))
                .thenReturn(ok(lists));
        when(tests.getEvalCases(eq(UNIVERSE), eq(71L), any())).thenReturn(ok(List.of()));
        when(tests.getLatestResults(UNIVERSE, 71L)).thenReturn(ok(List.of()));

        assertThat(body("cases", Map.of("q", "orders", "searchIn", "all", "evalCaseRange", "1-5", "by", "tables",
                "group", List.of("orders,customers", "items"), "changed", true, "table", "orders", "column", "amount",
                "runId", RUN))).isEqualTo(screen(lists));
        assertThat(body("cases", Map.of("versionId", 71))).isEqualTo(screen(List.of()));
        assertThat(body("latestResults", Map.of("versionId", 71))).isEqualTo(screen(List.of()));
    }

    @Test
    void theClassificationAndTheReferences_areTheScreensPostReads_onThePinnedVersion() throws Exception {
        EvalCaseClassifyResponse groups = EvalCaseClassifyResponse.builder().axis(ClassifyAxis.HETEROGENEOUS)
                .versionId(PINNED).groups(List.of(EvalCaseClassifyResponse.EvalGroup.builder().groupKey("orders")
                        .label("orders").testCount(1).evalCaseIds(List.of(31)).build()))
                .evalCaseIdToGroupKey(Map.of(31, "orders")).build();
        when(tests.classifyEvalCases(argThat(r -> UNIVERSE.equals(r.getUniverseId()) && PINNED.equals(r.getVersionId())
                && r.getAxis() == ClassifyAxis.HETEROGENEOUS))).thenReturn(ok(groups));
        EvalCaseSlReferencesResponse refs = EvalCaseSlReferencesResponse.builder().versionId(PINNED)
                .references(Map.of(31, EvalCaseSlReferencesResponse.EvalRefs.builder().tables(List.of("orders"))
                        .columns(List.of(new EvalCaseSlReferencesResponse.ColumnRef("orders", "amount"))).build()))
                .drafts(List.of(EvalCaseSlReferencesResponse.EvalRefs.builder().error("cannot parse").build())).build();
        when(tests.getEvalCaseSlReferences(argThat(r -> PINNED.equals(r.getVersionId())
                && List.of(31).equals(r.getEvalCaseIds()) && Map.of(31, List.of("SELECT 2")).equals(r.getPredSqls())
                && List.of("SELECT x").equals(r.getDraftSqls())))).thenReturn(ok(refs));

        assertThat(body("classify", Map.of("axis", "HETEROGENEOUS"))).isEqualTo(screen(groups));
        assertThat(body("slReferences", Map.of("evalCaseIds", List.of(31), "predSqls", Map.of("31", List.of("SELECT 2")),
                "draftSqls", List.of("SELECT x")))).isEqualTo(screen(refs));
    }

    @Test
    void anAuditorReadsEveryGetView_butNotTheTwoReadsQuviDataTakesByPost() throws Exception {
        as(QuviRole.AUDITOR);
        when(tests.getRunSummary(RUN)).thenReturn(ok(summary()));

        assertThat(body("runSummary", Map.of("runId", RUN))).isEqualTo(screen(summary()));
        assertThat(read("classify", Map.of("axis", "HOMOGENEOUS")).path("error").path("code").asText())
                .isEqualTo(ToolResponse.NOT_AUTHORIZED);
        assertThat(read("slReferences", Map.of("evalCaseIds", List.of(31))).path("error").path("code").asText())
                .isEqualTo(ToolResponse.NOT_AUTHORIZED);
        verify(tests).getRunSummary(RUN);
        verify(tests, never()).classifyEvalCases(any());
    }

    @Test
    void aRoleOutsideTheEvalScreen_isRefusedBeforeTheRequest() throws Exception {
        as(QuviRole.ACCESS_ADMIN);

        for (String view : List.of("runPage", "cases", "latestResults", "reach")) {
            assertThat(read(view, Map.of()).path("error").path("code").asText()).as(view)
                    .isEqualTo(ToolResponse.NOT_AUTHORIZED);
        }
        verifyNoInteractions(tests);
    }

    @Test
    void aMissingIdOrAFieldTheViewDoesNotTakeOrABadValue_isRefusedBeforeTheRequest() throws Exception {
        for (String view : List.of("runSummary", "runCases", "runSettingsDiff", "presetVerdict", "runResults")) {
            assertThat(read(view, Map.of()).path("error").path("code").asText()).as(view)
                    .isEqualTo(ToolResponse.MISSING_ARGUMENT);
        }
        assertThat(read("result", Map.of()).path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        assertThat(read("caseHistory", Map.of()).path("error").path("code").asText())
                .isEqualTo(ToolResponse.MISSING_ARGUMENT);
        assertThat(read("classify", Map.of()).path("error").path("code").asText())
                .isEqualTo(ToolResponse.MISSING_ARGUMENT);
        JsonNode badAxis = read("classify", Map.of("axis", "tables"));
        assertThat(badAxis.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(badAxis.path("error").path("message").asText()).contains("HETEROGENEOUS");
        assertThat(read("reach", Map.of("table", "orders")).path("error").path("code").asText())
                .isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(read("slReferences", Map.of("predSqls", Map.of("x", List.of("SELECT 2")))).path("error")
                .path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(read("runSummary", Map.of("runId", RUN, "versionId", 3)).path("error").path("code").asText())
                .isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(read("runPage", Map.of("runId", RUN)).path("error").path("message").asText()).contains("runId");
        verifyNoInteractions(tests);
    }

    @Test
    void noArgumentNamesTheUniverse_andWithoutAVersionTheVersionReadsAreRefused() throws Exception {
        assertThat(SeedManifest.readSeededToolParameters().get(ToolName.READ_EVAL.wire())).doesNotContain("universeId");
        assertThat(EvalScreenView.TAKES.values()).allSatisfy(taken -> assertThat(taken).doesNotContain("universeId"));

        state.setVersionId(null);
        Map<String, Map<String, Object>> asked = Map.of("cases", Map.of(), "latestResults", Map.of(),
                "classify", Map.of("axis", "HOMOGENEOUS"), "reach", Map.of());
        asked.forEach((view, args) -> {
            try {
                assertThat(read(view, args).path("error").path("code").asText()).as(view)
                        .isEqualTo(ToolResponse.NOT_CONFIGURED);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        verifyNoInteractions(tests);
    }

    @Test
    void aBodyOverTheWindowComesCut_withWhereToContinue() throws Exception {
        List<EvalCaseListResponse.EvalCaseItem> many = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            many.add(item(31 + i));
        }
        List<EvalCaseListResponse> lists = List.of(new EvalCaseListResponse(UNIVERSE, many, null, PINNED, true));
        when(tests.getEvalCases(eq(UNIVERSE), eq(PINNED), any())).thenReturn(ok(lists));

        JsonNode first = read("cases", Map.of()).path("data");
        assertThat(first.has("body")).isFalse();
        assertThat(first.path("bodyText").asText()).hasSize(ReadToolResponse.WINDOW);
        assertThat(first.path("nextOffset").asInt()).isEqualTo(ReadToolResponse.WINDOW);
        StringBuilder joined = new StringBuilder(first.path("bodyText").asText());
        JsonNode next = first;
        while (!next.path("nextOffset").isNull()) {
            next = read("cases", Map.of("offset", next.path("nextOffset").asInt())).path("data");
            joined.append(next.path("bodyText").asText());
        }
        assertThat(spring.readTree(joined.toString())).isEqualTo(screen(lists));
    }

    @Test
    void whereEvalToolsStand_aHeldOutCaseIsInNoViewButCounted() throws Exception {
        EvalCase train = EvalCase.builder().id(31).versionId(PINNED).displayNo(1).caseKey("k31")
                .evalSplit(EvalSplit.TRAIN).build();
        EvalCase held = EvalCase.builder().id(32).versionId(PINNED).displayNo(2).caseKey("k32")
                .evalSplit(EvalSplit.HELD_OUT).build();
        when(cases.findAllByIdInWithToolLimits(any())).thenReturn(List.of(train, held));
        ReadEvalHandler eval = tool(splits);

        when(tests.getEvalCases(eq(UNIVERSE), eq(PINNED), any())).thenReturn(ok(List.of(new EvalCaseListResponse(
                UNIVERSE, List.of(item(31), item(32)), null, PINNED, true))));
        JsonNode list = read(eval, "cases", Map.of()).path("data");
        assertThat(list.path("body").get(0).path("tests")).hasSize(1);
        assertThat(list.path("body").get(0).path("tests").get(0).path("id").asInt()).isEqualTo(31);
        assertThat(list.path("heldOutNotShown").asInt()).isEqualTo(1);
        assertThat(list.toString()).doesNotContain("k32");

        when(tests.getLatestResults(UNIVERSE, PINNED)).thenReturn(ok(List.of(result(31), result(32))));
        JsonNode latest = read(eval, "latestResults", Map.of()).path("data");
        assertThat(latest.path("body")).hasSize(1);
        assertThat(latest.path("heldOutNotShown").asInt()).isEqualTo(1);

        when(tests.getRunCases(RUN, null, null, null)).thenReturn(ok(EvalRunCaseComparisonDto.builder().runId(RUN)
                .rows(List.of(row(31), row(32))).build()));
        when(evalRuns.targetsOf(RUN)).thenReturn(List.of());
        JsonNode pairing = read(eval, "runCases", Map.of("runId", RUN)).path("data");
        assertThat(pairing.path("body").path("rows")).hasSize(1);
        assertThat(pairing.path("heldOutNotShown").asInt()).isEqualTo(1);

        when(tests.getRunResults(RUN, 0L, 20)).thenReturn(ok(EvalRunResultsPageDto.builder()
                .results(List.of(result(31), result(32))).total(2).hasMore(false).build()));
        JsonNode page = read(eval, "runResults", Map.of("runId", RUN)).path("data");
        assertThat(page.path("body").path("results")).hasSize(1);
        assertThat(page.path("body").path("total").asInt()).as("counts still count it").isEqualTo(2);

        EvalCaseClassifyResponse groups = EvalCaseClassifyResponse.builder().axis(ClassifyAxis.HETEROGENEOUS)
                .versionId(PINNED).groups(List.of(
                        EvalCaseClassifyResponse.EvalGroup.builder().groupKey("a").testCount(2)
                                .evalCaseIds(new ArrayList<>(List.of(31, 32))).build(),
                        EvalCaseClassifyResponse.EvalGroup.builder().groupKey("b").testCount(1)
                                .evalCaseIds(new ArrayList<>(List.of(32))).build()))
                .evalCaseIdToGroupKey(new HashMap<>(Map.of(31, "a", 32, "b"))).build();
        when(tests.classifyEvalCases(any())).thenReturn(ok(groups));
        JsonNode classified = read(eval, "classify", Map.of("axis", "HETEROGENEOUS")).path("data");
        assertThat(classified.path("body").path("groups")).hasSize(1);
        assertThat(classified.path("body").path("groups").get(0).path("evalCaseIds")).hasSize(1);
        assertThat(classified.path("body").path("groups").get(0).path("testCount").asInt()).isEqualTo(1);
        assertThat(classified.path("body").path("evalCaseIdToGroupKey").has("32")).isFalse();
        assertThat(classified.path("heldOutNotShown").asInt()).isEqualTo(2);

        when(tests.reachOfBranchChange(PINNED)).thenReturn(ok(new EvalCaseImpactService.Reach(List.of("m"),
                new ArrayList<>(List.of(31, 32)))));
        JsonNode reach = read(eval, "reach", Map.of()).path("data");
        assertThat(reach.path("body").path("evalCaseIds")).hasSize(1);

        EffortPresetVerdictService.Table table = new EffortPresetVerdictService.Table(RUN, "low", List.of(
                new EffortPresetVerdictService.PresetRow("low", RUN, AT, Map.of("low",
                        new EffortPresetVerdictService.LevelCount(4, 3, List.of(3), List.of(2))), List.of("low"),
                        1L, EffortPresetVerdictService.Verdict.FAIL)));
        when(tests.getPresetVerdict(RUN)).thenReturn(ok(table));
        JsonNode preset = read(eval, "presetVerdict", Map.of("runId", RUN)).path("data");
        JsonNode level = preset.path("body").path("rows").get(0).path("byLevel").path("low");
        assertThat(level.path("total").asInt()).isEqualTo(4);
        assertThat(level.path("notPassed").isNull()).isTrue();
        assertThat(preset.path("caseNumbersNotShown").asBoolean()).isTrue();

        for (Map.Entry<String, Map<String, Object>> asked : Map.of(
                "caseHistory", Map.<String, Object>of("evalCaseId", 32),
                "slReferences", Map.<String, Object>of("evalCaseIds", List.of(31, 32)),
                "result", Map.<String, Object>of("resultId", 9032)).entrySet()) {
            when(tests.getResultDetail(9032L)).thenReturn(ok(result(32)));
            JsonNode refused = read(eval, asked.getKey(), asked.getValue());
            assertThat(refused.path("error").path("code").asText()).as(asked.getKey())
                    .isEqualTo(ToolResponse.INVALID_ARGUMENT);
            assertThat(refused.path("error").path("message").asText()).contains("heldOut");
        }
        verify(tests, never()).getCaseHistory(any(), anyInt());
        verify(tests, never()).getEvalCaseSlReferences(any());
    }

    @Test
    void whereEvalToolsStand_aPairingRowOfTheBaseAlone_isShownOnlyWhenItsCaseIsKnownToBeTrain() throws Exception {
        // 31·34 는 지금 train, 32 는 지금 heldOut. 33 은 지금 train 이지만 기준 run 을 연 때 heldOut 이었다.
        when(cases.findAllByIdInWithToolLimits(any())).thenReturn(List.of(evalCase(31, EvalSplit.TRAIN),
                evalCase(32, EvalSplit.HELD_OUT), evalCase(33, EvalSplit.TRAIN), evalCase(34, EvalSplit.TRAIN)));
        when(evalRuns.targetsOf(RUN)).thenReturn(List.of(
                new AgentDrivenEvalRunService.Target(31, 1, EvalSplit.TRAIN)));
        when(evalRuns.targetsOf(500L)).thenReturn(List.of(
                new AgentDrivenEvalRunService.Target(31, 1, EvalSplit.TRAIN),
                new AgentDrivenEvalRunService.Target(33, 3, EvalSplit.HELD_OUT)));
        EvalRunCaseComparisonDto.Row movedToMain = EvalRunCaseComparisonDto.Row.builder().openEvalCaseId(34)
                .question("question 34").build();
        EvalRunCaseComparisonDto.Row movedToMainHeldOut = EvalRunCaseComparisonDto.Row.builder().openEvalCaseId(32)
                .question("moved heldOut").build();
        EvalRunCaseComparisonDto.Row gone = EvalRunCaseComparisonDto.Row.builder().question("gone").build();
        when(tests.getRunCases(RUN, 500L, null, null)).thenReturn(ok(EvalRunCaseComparisonDto.builder().runId(RUN)
                .baseRunId(500L).rows(List.of(row(31), row(32), row(33), movedToMain, movedToMainHeldOut, gone))
                .build()));

        JsonNode pairing = read(tool(splits), "runCases", Map.of("runId", RUN, "base", 500)).path("data");

        assertThat(pairing.path("body").path("rows")).extracting(r -> r.path("question").asText())
                .containsExactly("question 31", "question 34");
        assertThat(pairing.path("heldOutNotShown").asInt()).isEqualTo(4);
    }

    @Test
    void whereEvalToolsStand_aResultWhoseCaseIsDeleted_isLeftOutAndCounted_andRefusedAlone() throws Exception {
        when(cases.findAllByIdInWithToolLimits(any())).thenReturn(List.of(evalCase(31, EvalSplit.TRAIN)));
        // 삭제는 결과의 evalCaseId 를 비운다. 33 은 id 가 남았지만 Eval Case 가 없다.
        EvalRunResultDto unlinked = result(32);
        unlinked.setEvalCaseId(null);
        when(tests.getRunResults(RUN, 0L, 20)).thenReturn(ok(EvalRunResultsPageDto.builder()
                .results(List.of(result(31), unlinked, result(33))).total(3).hasMore(false).build()));
        when(tests.getResultDetail(9031L)).thenReturn(ok(result(31)));
        when(tests.getResultDetail(9032L)).thenReturn(ok(unlinked));
        when(tests.getResultDetail(9033L)).thenReturn(ok(result(33)));
        ReadEvalHandler eval = tool(splits);

        JsonNode page = read(eval, "runResults", Map.of("runId", RUN)).path("data");
        assertThat(page.path("body").path("results")).extracting(r -> r.path("inputQuestion").asText())
                .containsExactly("question 31");
        assertThat(page.path("heldOutNotShown").asInt()).isEqualTo(2);

        assertThat(read(eval, "result", Map.of("resultId", 9031)).path("data").path("body").path("evalCaseId").asInt())
                .isEqualTo(31);
        for (int resultId : List.of(9032, 9033)) {
            JsonNode refused = read(eval, "result", Map.of("resultId", resultId));
            assertThat(refused.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
            assertThat(refused.toString()).doesNotContain("question", "SELECT");
        }
        assertThat(body("result", Map.of("resultId", 9032))).as("without Eval tools it is shown")
                .isEqualTo(screen(unlinked));
    }

    @Test
    void whereEvalToolsStand_aRunWhoseBranchMerged_stillShowsItsTrainResults() throws Exception {
        // run 은 Branch 의 31·32·33 으로 열렸고, merge 가 31·32 의 결과를 새 main 의 41·42 로 옮겼다.
        // 33 은 지금 train 이지만 연 때 heldOut 이었다.
        when(evalRuns.targetsOf(RUN)).thenReturn(List.of(
                new AgentDrivenEvalRunService.Target(31, 1, EvalSplit.TRAIN),
                new AgentDrivenEvalRunService.Target(32, 2, EvalSplit.HELD_OUT),
                new AgentDrivenEvalRunService.Target(33, 3, EvalSplit.HELD_OUT)));
        when(cases.findAllByIdInWithToolLimits(any())).thenReturn(List.of(evalCase(41, EvalSplit.TRAIN),
                evalCase(42, EvalSplit.HELD_OUT), evalCase(33, EvalSplit.TRAIN)));
        when(tests.getRunResults(RUN, 0L, 20)).thenReturn(ok(EvalRunResultsPageDto.builder()
                .results(List.of(result(41), result(42), result(33))).total(3).hasMore(false).build()));

        JsonNode page = read(tool(splits), "runResults", Map.of("runId", RUN)).path("data");

        assertThat(page.path("body").path("results")).extracting(r -> r.path("inputQuestion").asText())
                .containsExactly("question 41");
        assertThat(page.path("heldOutNotShown").asInt()).isEqualTo(2);
    }

    @Test
    void whereEvalToolsStand_theSettingsDiffLeavesOutACaseHeldOutOnAnySide_andKeepsTheOtherChanges() throws Exception {
        // k33 은 뒤 run 에서, k34 는 앞 run 에서, k35 는 지금 대화의 Version 에서만 heldOut 이다. k36 은 어느 쪽에도 없다.
        when(cases.findByVersionIdOrderByIdAsc(80L)).thenReturn(List.of(evalCase(31, EvalSplit.TRAIN),
                evalCase(33, EvalSplit.TRAIN), evalCase(34, EvalSplit.HELD_OUT), evalCase(35, EvalSplit.TRAIN)));
        when(cases.findByVersionIdOrderByIdAsc(81L)).thenReturn(List.of(evalCase(31, EvalSplit.TRAIN),
                evalCase(32, EvalSplit.HELD_OUT), evalCase(33, EvalSplit.HELD_OUT), evalCase(35, EvalSplit.TRAIN)));
        when(cases.findByVersionIdOrderByIdAsc(PINNED)).thenReturn(List.of(evalCase(35, EvalSplit.HELD_OUT)));
        List<SlDiffResult.DiffEntry> entries = List.of(
                SlDiffResult.DiffEntry.builder().category(DiffCategory.PROMPT).name("planner").entryKey("prompt:planner")
                        .status(DiffStatus.MODIFIED).changes(List.of()).build(),
                caseChange(31, DiffStatus.MODIFIED), caseChange(32, DiffStatus.ADDED),
                caseChange(33, DiffStatus.MODIFIED), caseChange(34, DiffStatus.DELETED),
                caseChange(35, DiffStatus.MODIFIED), caseChange(36, DiffStatus.DELETED));
        EvalRunSettingsDiffDto diff = EvalRunSettingsDiffDto.builder().runId(RUN).baseRunId(500L)
                .status(EvalRunSettingsDiffDto.Status.AVAILABLE).fromVersionId(80L).toVersionId(81L)
                .diff(SlDiffResult.builder().summary(SlDiffResult.DiffSummary.of(entries)).entries(entries).build())
                .build();
        when(tests.getRunSettingsDiff(RUN, 500L, null)).thenReturn(ok(diff));
        Map<String, Object> asked = Map.of("runId", RUN, "base", 500);

        JsonNode data = read(tool(splits), "runSettingsDiff", asked).path("data");

        JsonNode shown = data.path("body").path("diff");
        assertThat(shown.path("entries")).extracting(e -> e.path("name").asText())
                .containsExactly("planner", "question 31");
        assertThat(shown.path("summary")).isEqualTo(screen(new SlDiffResult.DiffSummary(0, 2, 0)));
        assertThat(data.path("heldOutNotShown").asInt()).isEqualTo(5);
        assertThat(data.path("body").path("baseRunId").asLong()).isEqualTo(500L);
        assertThat(data.toString()).doesNotContain("gold 32", "gold 33", "gold 34", "gold 35", "gold 36");
        assertThat(body("runSettingsDiff", asked)).as("elsewhere the whole diff").isEqualTo(screen(diff));
    }

    private static SlDiffResult.DiffEntry caseChange(int id, DiffStatus status) {
        return SlDiffResult.DiffEntry.builder().category(DiffCategory.EVAL_CASE).name("question " + id)
                .entryKey(EvalCaseVersionService.entryKey("k" + id)).status(status)
                .changes(List.of(SlDiffResult.FieldChange.builder().field("goldSql").newValue("gold " + id).build()))
                .build();
    }

    private static EvalCase evalCase(int id, EvalSplit split) {
        return EvalCase.builder().id(id).versionId(PINNED).displayNo(id - 30).caseKey("k" + id).evalSplit(split).build();
    }

    private JsonNode screen(Object data) throws Exception {
        return spring.readTree(spring.writeValueAsString(data));
    }

    private JsonNode body(String view, Map<String, Object> args) throws Exception {
        JsonNode out = read(view, args);
        assertThat(out.path("success").asBoolean()).as("%s", out).isTrue();
        assertThat(out.path("data").path("view").asText()).isEqualTo(view);
        return out.path("data").path("body");
    }

    private JsonNode read(String view, Map<String, Object> args) throws Exception {
        return read(tool(null), view, args);
    }

    private JsonNode read(ReadEvalHandler handler, String view, Map<String, Object> args) throws Exception {
        Map<String, Object> call = new HashMap<>(args);
        call.put("view", view);
        String name = ToolName.READ_EVAL.wire();
        return JsonMappers.DEFAULT.readTree(whenSuccess(name, handler.execute(state, name, call)));
    }
}
