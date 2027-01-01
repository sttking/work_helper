package com.daquv.quvi.controller;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.AltGoldSql;
import com.daquv.quvi.dto.eval.FollowUpTurn;
import com.daquv.quvi.dto.eval.OutcomeType;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.service.eval.EvalCaseClassificationService;
import com.daquv.quvi.service.eval.EvalCaseReferenceService;
import com.daquv.quvi.service.eval.EvalCaseSearchService;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.eval.EvalProfileService;
import com.daquv.quvi.service.eval.EffortPresetVerdictService;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.service.eval.casefile.EvalCaseFileService;
import com.daquv.quvi.service.eval.casefile.EvalCaseSheets;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: boundary — Eval Case 파일 반입·반출 endpoint 의 HTTP 계약(web_quvi 가 이 경로를 그대로 중계한다):
 * 반입은 multipart 로 받아 {@code POST /sql/eval-cases} 와 같은 응답을 내되 거절 행의 {@code index} 는 파일의 행 번호이고,
 * 파일 오류는 아무것도 저장하기 전에 행별 사유와 함께 4xx 로 모인다. 반출은 받은 {@code evalCaseIds} 만 내보내고(비면 0건,
 * 안 보내면 전부) 그 파일은 같은 endpoint 로 다시 올리면 멀티턴·케이스별 평가 옵션·toolLimits·대체 gold 까지 복원된다.
 * 같은 질문 덮어쓰기는 반입만 켤 수 있다 — 수동 등록 본문에 실어 보내도 같은 질문은 거부된다.
 *
 * Rule: TI-I36, TI-I36b, TI-I59
 */
class EvalCaseFileEndpointsTest extends BaseUniverseIntegrationTest {

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    @Autowired private EvalCrudService evalCrudService;
    @Autowired private EvalCaseFileService evalCaseFileService;
    @Autowired private SlVersionService versionService;
    @Autowired private TextStoreService textStoreService;

    private Long universeId;
    private Long branch;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        branch = newBranch();
        // 범위 게이트는 UniverseScopeGuardCoverageTest 가 잠근다 — 여기서는 통과로 둔다.
        EvalExecutionController controller = new EvalExecutionController(
                mock(GlobalEvalSettingsService.class), evalCrudService,
                mock(EvalRunService.class), mock(EvalRunComparisonService.class), mock(EffortPresetVerdictService.class),
                mock(EvalCaseClassificationService.class), mock(EvalCaseReferenceService.class),
                mock(UniverseScopeGuard.class), mock(EvalProfileService.class), evalCaseFileService,
                mock(EvalCaseImpactService.class), mock(EvalCaseSearchService.class));
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    // ── 반입 ──

    @Test
    void import_positionalXlsx_addsCases_andFormValuesRideAlong() throws Exception {
        byte[] file = xlsx(
                new String[]{"question", "col1", "후속질문", "후속gold"},   // 이름이 장식인 옛 헤더 → 위치 모드
                new String[]{"질문1", "SELECT 1", "그 중 상위", "SELECT 11"},
                new String[]{"질문2", "SELECT 2"});

        mvc.perform(importRequest("cases.xlsx", XLSX, file).param("tolerance", "0.25").param("ignoreRowOrder", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.addedCount").value(2))
                .andExpect(jsonPath("$.data.details[0].index").value(2))
                .andExpect(jsonPath("$.data.details[1].index").value(3));

        List<EvalCaseItem> items = items(branch);
        assertThat(items).extracting(EvalCaseItem::getInputQuestion).containsExactly("질문1", "질문2");
        assertThat(items.get(0).getFollowUpTurns()).hasSize(1);
        assertThat(items).allSatisfy(i -> {
            assertThat(i.getTolerance()).isEqualTo(0.25);
            assertThat(i.getIgnoreRowOrder()).isTrue();
            assertThat(i.getIgnoreColumnOrder()).as("안 보낸 폼 값은 전역 따름(NULL)으로 저장된다").isNull();
        });
    }

    @Test
    void import_headerCsv_cellValueBeatsFormValue_blankCellTakesFormValue() throws Exception {
        String csv = "question,goldSql,tolerance\n질문1,SELECT 1,0.05\n질문2,SELECT 2,\n";

        mvc.perform(importRequest("cases.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8))
                        .param("tolerance", "0.5"))
                .andExpect(status().isOk());

        assertThat(items(branch)).extracting(EvalCaseItem::getTolerance).containsExactly(0.05, 0.5);
    }

    @Test
    void import_json_arrayAndWrapperAndAliases() throws Exception {
        String body = "{\"evalCases\": [{\"inputQuestion\": \"질문\", \"sql\": \"SELECT 1\", \"conditionCols\": [1, 3]}]}";

        mvc.perform(importRequest("cases.json", "application/json", body.getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.addedCount").value(1));

        assertThat(items(branch).get(0).getConditionCols()).containsExactly(1, 3);
    }

    @Test
    void import_rowErrors_areAggregatedWithFileRowNumbers_andNothingIsSaved() throws Exception {
        byte[] file = xlsx(
                new String[]{"question", "goldSql"},
                new String[]{"질문1", ""},          // 2행: gold 없음
                new String[]{"질문2", "SELECT 2"},   // 3행: 정상
                new String[]{"", "SELECT 3"});       // 4행: 질문 없음

        mvc.perform(importRequest("cases.xlsx", XLSX, file))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("오류가 2개")))
                .andExpect(jsonPath("$.data.details.length()").value(2))
                .andExpect(jsonPath("$.data.details[0].index").value(2))
                .andExpect(jsonPath("$.data.details[0].inputQuestion").value("질문1"))
                .andExpect(jsonPath("$.data.details[0].errorMessage").value("question 또는 goldSql이 비어있습니다."))
                .andExpect(jsonPath("$.data.details[1].index").value(4));

        assertThat(items(branch)).as("정상 행도 저장되지 않는다").isEmpty();
    }

    @Test
    void import_jsonErrors_pointAtArrayPosition() throws Exception {
        String body = "[{\"question\": \"q\", \"goldSql\": \"\"}, 7, {\"question\": \"r\", \"goldSql\": \"SELECT 1\", \"tolerence\": 1}]";

        mvc.perform(importRequest("cases.json", "application/json", body.getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.details.length()").value(3))
                .andExpect(jsonPath("$.data.details[1].errorMessage").value("객체가 아닙니다."))
                .andExpect(jsonPath("$.data.details[2].index").value(3))
                .andExpect(jsonPath("$.data.details[2].errorMessage")
                        .value(org.hamcrest.Matchers.containsString("tolerence")));
    }

    @Test
    void import_rejectionsFromRegistration_pointAtFileRowsToo() throws Exception {
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch,
                List.of(caseOf("질문1", "SELECT 1"), caseOf("질문2", "SELECT 2"))));
        // 1행은 빈 행(건너뜀) — 등록 단계가 보는 1·2번째 케이스는 파일의 3·4행이다.
        byte[] file = xlsx(
                new String[]{"question", "goldSql"},
                new String[]{"", ""},
                new String[]{"질문1", "SELECT 10"},
                new String[]{"질문2", "SELECT 20"});

        mvc.perform(importRequest("cases.xlsx", XLSX, file))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.details[0].index").value(3))
                .andExpect(jsonPath("$.data.details[0].errorMessage").exists())
                .andExpect(jsonPath("$.data.details[1].index").value(4));
    }

    @Test
    void import_partialRejection_succeeds_andDetailsUseFileRows() throws Exception {
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch,
                List.of(caseOf("질문1", "SELECT 1"))));
        byte[] file = xlsx(
                new String[]{"question", "goldSql"},
                new String[]{"", ""},
                new String[]{"질문1", "SELECT 10"},    // 3행: 이미 있음 → 거절
                new String[]{"질문3", "SELECT 30"});   // 4행: 등록

        mvc.perform(importRequest("cases.xlsx", XLSX, file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.addedCount").value(1))
                .andExpect(jsonPath("$.data.details[0].index").value(3))
                .andExpect(jsonPath("$.data.details[0].errorMessage").exists())
                .andExpect(jsonPath("$.data.details[1].index").value(4))
                .andExpect(jsonPath("$.data.details[1].errorMessage").doesNotExist());
    }

    @Test
    void import_overwriteExisting_rewritesTheCaseWithTheSameQuestion() throws Exception {
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch,
                List.of(caseOf("질문1", "SELECT 1"))));
        String csv = "question,goldSql\n질문1,SELECT 99\n";

        mvc.perform(importRequest("cases.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8))
                        .param("overwriteExisting", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.updatedCount").value(1));

        assertThat(items(branch)).extracting(EvalCaseItem::getGoldSql).containsExactly("SELECT 99");
    }

    @Test
    void manualRegistration_overwriteFlagInBody_isIgnored_andTheDuplicateIsRejected() throws Exception {
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch,
                List.of(caseOf("질문1", "SELECT 1"))));
        String body = "{\"universeId\": " + universeId + ", \"versionId\": " + branch
                + ", \"overwriteExisting\": true, \"evalCases\": [{\"inputQuestion\": \"질문1\", \"goldSql\": \"SELECT 99\"}]}";

        mvc.perform(post("/api/eval/sql/eval-cases").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());

        assertThat(items(branch)).extracting(EvalCaseItem::getGoldSql).containsExactly("SELECT 1");
    }

    @Test
    void import_unreadableWorkbook_saysWhy() throws Exception {
        mvc.perform(importRequest("drm.xlsx", XLSX, "NOT-A-WORKBOOK".getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("문서보안")));
    }

    @Test
    void import_jsonSyntaxError_pointsAtPositionWithoutParserText() throws Exception {
        String body = "[{\"question\": \"질문\",\n  \"goldSql\" \"SELECT 1\"}]";

        MvcResult result = mvc.perform(importRequest("cases.json", "application/json",
                        body.getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("2번째 줄")))
                .andReturn();
        assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain("Source").doesNotContain("Unexpected character");
    }

    @Test
    void import_notAnArray_emptyFile_andMixedHeader_areRefused() throws Exception {
        mvc.perform(importRequest("cases.json", "application/json", "{\"foo\": 1}".getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("JSON 형식이 올바르지 않습니다")));
        mvc.perform(importRequest("cases.xlsx", XLSX, xlsx(new String[]{"question", "goldSql"})))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("등록할 수 있는 Eval Case")));
        mvc.perform(importRequest("cases.csv", "text/csv",
                        "question,goldSql,tolerance,tolerence\nq,SELECT 1,0.1,0.2\n".getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("tolerence")));
        assertThat(items(branch)).isEmpty();
    }

    // ── 반출 ──

    @Test
    void export_filtersByGivenIds_blankMeansNone_absentMeansAll() throws Exception {
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch,
                List.of(caseOf("질문1", "SELECT 1"), caseOf("질문2", "SELECT 2"), caseOf("질문3", "SELECT 3"))));
        List<EvalCaseItem> items = items(branch);
        int a = items.get(0).getId(), b = items.get(1).getId(), c = items.get(2).getId();

        assertThat(exportedQuestions(get(exportPath()).param("evalCaseIds", a + "," + c))).containsExactly("질문1", "질문3");
        assertThat(exportedQuestions(get(exportPath()).param("evalCaseIds", Math.min(a, c) + "-" + Math.max(a, c))))
                .containsExactly("질문1", "질문2", "질문3");
        assertThat(exportedQuestions(get(exportPath()).param("evalCaseIds", ""))).isEmpty();
        assertThat(exportedQuestions(get(exportPath()))).containsExactly("질문1", "질문2", "질문3");
        assertThat(b).isNotEqualTo(a);
    }

    @Test
    void export_filteredIdsInTheBody_selectTheSameCasesAsTheQueryParameter() throws Exception {
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch,
                List.of(caseOf("질문1", "SELECT 1"), caseOf("질문2", "SELECT 2"), caseOf("질문3", "SELECT 3"))));
        List<EvalCaseItem> items = items(branch);
        int a = items.get(0).getId(), c = items.get(2).getId();

        // 거른 id 는 데이터에 달려 수를 셀 수 없다 — URI 가 아니라 본문으로 싣는다(UX-I23).
        String body = "{\"universeId\":" + universeId + ",\"versionId\":" + branch
                + ",\"evalCaseIds\":\"" + a + "," + c + "\",\"format\":\"xlsx\"}";
        assertThat(exportedQuestions(post("/api/eval/sql/eval-cases/export")
                .contentType(MediaType.APPLICATION_JSON).content(body)))
                .containsExactly("질문1", "질문3");
    }

    @Test
    void export_setsContentTypeAndDownloadFilename() throws Exception {
        mvc.perform(get(exportPath()).param("format", "csv"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/csv;charset=UTF-8"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.matchesPattern("attachment; filename=\"eval-cases-\\d{4}-\\d{2}-\\d{2}\\.csv\"")));
        mvc.perform(get(exportPath()).param("format", "json"))
                .andExpect(header().string("Content-Type", "application/json;charset=UTF-8"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.endsWith(".json\"")));
        mvc.perform(get(exportPath()))
                .andExpect(header().string("Content-Type", XLSX))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.endsWith(".xlsx\"")));
    }

    @Test
    void export_badFormatOrIds_areRefused() throws Exception {
        mvc.perform(get(exportPath()).param("format", "pdf")).andExpect(status().isBadRequest());
        mvc.perform(get(exportPath()).param("evalCaseIds", "1,x")).andExpect(status().isBadRequest());
        mvc.perform(get(exportPath()).param("evalCaseIds", "5-1")).andExpect(status().isBadRequest());
    }

    /**
     * 시트는 turn-0 의 기대 종류를 나르지 못한다 — turn-0 에 되묻기를 선언한 케이스는 gold 가 없으면 반입이 거절하고, gold 가
     * 있으면 SQL 케이스로 읽혀 다른 케이스가 된다. 그래서 gold 유무와 상관없이 파일에서 빼고 건수를 알려, 받은 파일은 그대로
     * 다시 올라가고 다른 케이스로 둔갑하지 않는다.
     */
    @Test
    void export_leavesOutATurn0ClarificationCase_withOrWithoutGold_andTellsHowManyWereLeftOut() throws Exception {
        EvalCaseRequest clarify = caseOf("모호한 질문", "");
        clarify.setOutcomeType(OutcomeType.ASKS_CLARIFICATION);
        // 저작 화면은 turn-0 을 되묻기로 바꿔도 감춘 Gold SQL 칸의 값을 그대로 보낸다
        EvalCaseRequest clarifyWithGold = caseOf("되묻기인데 gold 가 남은 질문", "SELECT 2");
        clarifyWithGold.setOutcomeType(OutcomeType.ASKS_CLARIFICATION);
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch,
                List.of(caseOf("질문1", "SELECT 1"), clarify, clarifyWithGold)));

        var exported = mvc.perform(get(exportPath()).param("format", "csv")).andExpect(status().isOk())
                .andExpect(header().string("X-Skipped-Cases", "2")).andReturn().getResponse();

        assertThat(exported.getContentAsString(StandardCharsets.UTF_8)).contains("질문1")
                .doesNotContain("모호한 질문").doesNotContain("되묻기인데 gold 가 남은 질문");
        mvc.perform(multipart("/api/eval/sql/eval-cases/import")
                        .file(new MockMultipartFile("file", "exported.csv", null, exported.getContentAsByteArray()))
                        .param("universeId", String.valueOf(universeId))
                        .param("versionId", String.valueOf(newBranch())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.addedCount").value(1));
        // 빼지 않은 반출에는 헤더가 없다
        evalCrudService.deleteEvalCases(items(branch).stream()
                .filter(i -> i.getOutcomeType() == OutcomeType.ASKS_CLARIFICATION)
                .map(EvalCaseItem::getId).collect(Collectors.toSet()));
        mvc.perform(get(exportPath())).andExpect(status().isOk()).andExpect(header().doesNotExist("X-Skipped-Cases"));
    }

    /**
     * 이유 없이 저장된 옛 대체 Gold 는 다른 Version 에 새로 등록될 때 이유를 요구받아 그 행이 거절된다. 그래서 그 케이스는
     * 파일에서 빼고 건수를 알려, 받은 파일은 다른 Version 에 그대로 다시 올라간다.
     */
    @Test
    void export_leavesOutACaseWithAReasonlessAlternativeGold_soTheFileImportsIntoAnotherVersion() throws Exception {
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch,
                List.of(caseOf("질문1", "SELECT 1"), caseOf("옛 대체 Gold 질문", "SELECT 2"))));
        Integer legacy = items(branch).stream().filter(i -> i.getInputQuestion().equals("옛 대체 Gold 질문"))
                .findFirst().orElseThrow().getId();
        // 이유 칸이 생기기 전의 저장 모양(문자열 배열) — 지금의 등록 경로로는 만들 수 없다
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(legacy),
                EvalCrudService.FIELD_ALT_GOLD_SQLS, "[\"SELECT 3\"]");

        var exported = mvc.perform(get(exportPath()).param("format", "csv")).andExpect(status().isOk())
                .andExpect(header().string("X-Skipped-Cases", "1")).andReturn().getResponse();

        assertThat(exported.getContentAsString(StandardCharsets.UTF_8)).contains("질문1")
                .doesNotContain("옛 대체 Gold 질문");
        mvc.perform(multipart("/api/eval/sql/eval-cases/import")
                        .file(new MockMultipartFile("file", "exported.csv", null, exported.getContentAsByteArray()))
                        .param("universeId", String.valueOf(universeId))
                        .param("versionId", String.valueOf(newBranch())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.addedCount").value(1));
    }

    @Test
    void export_thenImport_restoresTheCases_inEveryFormat() throws Exception {
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch,
                List.of(richCase(), caseOf("단순 질문", "SELECT 7"))));
        List<EvalCaseItem> original = items(branch);

        for (String format : List.of("xlsx", "csv", "json")) {
            Long target = newBranch();
            byte[] exported = mvc.perform(get(exportPath()).param("format", format))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();

            mvc.perform(multipart("/api/eval/sql/eval-cases/import")
                            .file(new MockMultipartFile("file", "exported." + format, null, exported))
                            .param("universeId", String.valueOf(universeId))
                            .param("versionId", String.valueOf(target)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.addedCount").value(2));

            assertThat(items(target)).as(format)
                    .usingRecursiveComparison()
                    .ignoringFields("id", "caseKey", "displayNo")
                    .isEqualTo(original);
        }
    }

    // ── 준비물 ──

    private EvalCaseRequest richCase() {
        EvalCaseRequest c = caseOf("올해 매출 알려줘", "SELECT sum(amt)\nFROM sales\nWHERE yr = 2026");
        c.setAltGoldSqls(List.of(new AltGoldSql("SELECT sum(amount) FROM sales WHERE year = 2026", "달력연도 기준")));
        c.setConditionCols(List.of(1, 3));
        c.setIgnoreRowOrder(false);
        c.setIgnoreColumnOrder(true);
        c.setAllowExtraColumn(false);
        c.setAllowWiderRange(true);
        c.setTolerance(0.05);
        c.setMaxNl2sqlTimeMs(30000L);
        c.setMaxSqlExecTimeMs(5000L);
        c.setMaxTotalToolCalls(12);
        c.setToolLimits(List.of(new EvalCaseRequest.ToolLimit("get_schema", 3)));
        c.setDescription("분기 마감 리허설용, 쉼표·따옴표\" 포함");
        c.setFollowUpTurns(List.of(
                new FollowUpTurn("작년은?", "SELECT sum(amt) FROM sales WHERE yr = 2025"),
                new FollowUpTurn("그럼 그거는?", null, OutcomeType.ASKS_CLARIFICATION)));
        return c;
    }

    private static EvalCaseRequest caseOf(String question, String goldSql) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql(goldSql);
        return c;
    }

    private Long newBranch() {
        return versionService.createBranchForUniverse(universeId, "b-" + System.nanoTime(), "b", "tester").getVersionId();
    }

    private List<EvalCaseItem> items(Long versionId) {
        return evalCrudService.getEvalCases(universeId, versionId).get(0).getTests();
    }

    private MockHttpServletRequestBuilder importRequest(
            String filename, String contentType, byte[] bytes) {
        return multipart("/api/eval/sql/eval-cases/import")
                .file(new MockMultipartFile("file", filename, contentType, bytes))
                .param("universeId", String.valueOf(universeId))
                .param("versionId", String.valueOf(branch));
    }

    private String exportPath() {
        return "/api/eval/sql/eval-cases/export?universeId=" + universeId + "&versionId=" + branch;
    }

    /** 반출한 xlsx 의 질문 열 — 파일을 다시 읽어 확인한다. */
    private List<String> exportedQuestions(MockHttpServletRequestBuilder req)
            throws Exception {
        byte[] bytes = mvc.perform(req).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return EvalCaseSheets.read("x.xlsx", bytes).rows().stream().map(r -> r.cells().get(0)).toList();
    }

    private static byte[] xlsx(String[]... rows) throws Exception {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Sheet1");
            for (int r = 0; r < rows.length; r++) {
                Row row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    row.createCell(c).setCellValue(rows[r][c]);
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }
}
