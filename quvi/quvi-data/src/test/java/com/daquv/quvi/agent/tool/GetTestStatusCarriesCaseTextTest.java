package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.TurnOutcome;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.SqlRewriteAnnotator;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: incident — 2026-10-11 큐비봇이 "주거래계좌 관련 케이스가 몇 개냐" 에 64건 중 최근 실행한
 *          3건만 보고 "3개" 라고 답했다. ReadEvalStatus 가 질문을 실행 결과에서만 가져와 안 돌린 61건은
 *          번호·unknown 만 왔기 때문이다. 질문·gold SQL 은 케이스의 속성이라 실행 여부와 무관하게 실려야 하고
 *          (withQuestions 는 모집단 전부, evalCaseIds 는 고른 케이스), 돌린 케이스도 실행 당시 문구가 아닌 케이스의
 *          현재 문구가 보여야 한다.
 *
 * Rule: TI-C24, TI-C7, TI-C10
 */
@ExtendWith(MockitoExtension.class)
class GetTestStatusCarriesCaseTextTest {

    private static final Long UNIVERSE = 7L;

    // 실행 당시 gold 는 날짜 template 이 그날 값으로 풀리고 실행 직전 변형 주석이 붙어 저장된다
    private static final String CASE_GOLD = "SELECT 1 FROM T WHERE D = '{{today - 1}}' AND C = '카카오뱅크'";
    private static final List<ExecutionRewrite> RUN_REWRITES = List.of(
            ExecutionRewrite.date("{{today - 1}}", "2026-10-10"), new ExecutionRewrite(ExecutionRewrite.Kind.CODE, "카카오뱅크", "090", "C"));
    private static final String RUN_GOLD = "SELECT 1 FROM T WHERE D = '2026-10-10' AND C = '카카오뱅크'";
    private static final String FOLLOW_UP_GOLD = "SELECT 1 FROM T WHERE B = '강남점'";

    @Mock private EvalRunService evalRunService;
    @Mock private SettingService quviSettingService;
    @Mock private EvalCaseRepository quviEvalCaseRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private GlobalEvalSettingsService evalExecutionService;
    @Mock private EvalRunComparisonService evalRunComparisonService;

    private ReadEvalStatusHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        List<EvalCase> cases = List.of(
                EvalCase.builder().id(101).versionId(1L).displayNo(1).build(),
                EvalCase.builder().id(102).versionId(1L).displayNo(2).build(),
                EvalCase.builder().id(103).versionId(1L).displayNo(3).build(),
                EvalCase.builder().id(104).versionId(1L).displayNo(4).build());
        handler = new ReadEvalStatusHandler(
                evalRunService, quviSettingService, quviEvalCaseRepository, textStoreService,
                EvalCaseVersionFixtures.oneVersion(1L, cases), evalExecutionService, evalRunComparisonService);
        state = new AgentState();
        state.setUserId("u1");
        given(quviSettingService.universeIdOf(any())).willReturn(UNIVERSE);
        given(quviEvalCaseRepository.findByVersionIdWithToolLimits(1L)).willReturn(cases);
        given(textStoreService.readBatch(eq(TextStoreEntityType.EVAL_CASE), any(), eq("inputQuestion")))
                .willReturn(Map.of("101", "주거래계좌 수", "102", "주거래계좌 잔액", "103", "지점별 고객 수",
                        "104", "지점별 예금 잔액"));
        // 1 은 돌렸고(실행 당시 질문은 옛 문구), 2·3 은 이 version·base 어디서도 안 돌렸다. 4 는 멀티턴 케이스다 —
        // 결과의 top-level gold 는 마지막 턴 것이고, 케이스의 gold 는 turn-0 것이다
        given(evalRunService.getLatestResultsPerTestWithBaseline(any(), any(), any())).willReturn(List.of(
                EvalRunResultDto.builder().evalCaseId(101).overallPassed(true).origin("current")
                        .inputQuestion("주거래 계좌 갯수")
                        .goldSql(SqlRewriteAnnotator.annotate(RUN_GOLD, RUN_REWRITES)).goldRewrites(RUN_REWRITES)
                        .build(),
                EvalRunResultDto.builder().evalCaseId(104).overallPassed(true).origin("current")
                        .inputQuestion("지점별 예금 잔액")
                        .goldSql(FOLLOW_UP_GOLD)
                        .turnResults(List.of(
                                TurnOutcome.builder().turnIndex(0).question("지점별 예금 잔액")
                                        .goldSql(SqlRewriteAnnotator.annotate(RUN_GOLD, RUN_REWRITES))
                                        .goldRewrites(RUN_REWRITES).build(),
                                TurnOutcome.builder().turnIndex(1).question("그 중 강남점만")
                                        .goldSql(FOLLOW_UP_GOLD).build()))
                        .build()));
    }

    @Test
    void withQuestions_carriesEveryCaseCurrentQuestion_evenWhenNeverRun() throws Exception {
        JsonNode data = data(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("withQuestions", true))));

        // 안 돌린 케이스도 질문이 보인다 — 번호·notRun 만 오면 목록 질문에 일부만 보고 답한다
        assertThat(data.path("cases").path("notRun")).extracting(JsonNode::asInt).containsExactly(2, 3);
        assertThat(data.path("questions").path("2").asText()).isEqualTo("주거래계좌 잔액");
        assertThat(data.path("questions").path("3").asText()).isEqualTo("지점별 고객 수");
        // 돌린 케이스는 실행 당시 문구가 아니라 케이스의 현재 문구다
        assertThat(data.path("questions").path("1").asText()).isEqualTo("주거래계좌 수");
        // 케이스를 고르지 않은 조회에는 케이스 내용이 실리지 않는다
        assertThat(data.has("details")).isFalse();
    }

    @Test
    void evalCaseIds_carryTheCaseGold_andNoRunGoldWhenTheCaseIsUnchanged() throws Exception {
        given(textStoreService.readBatch(eq(TextStoreEntityType.EVAL_CASE), any(), eq("goldSql")))
                .willReturn(Map.of("101", CASE_GOLD, "102", "SELECT 2"));

        JsonNode data = data(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("evalCaseIds", List.of(1, 2)))));

        assertThat(detail(data, 2).path("question").asText()).isEqualTo("주거래계좌 잔액");
        assertThat(detail(data, 2).path("goldSql").asText()).isEqualTo("SELECT 2");
        assertThat(detail(data, 2).has("goldSqlAtRun")).isFalse();
        // 날짜 값·변형 주석만 다른 것은 고친 게 아니다 — 매번 붙으면 "그 뒤 고친 케이스" 신호가 잡음이 된다
        assertThat(detail(data, 1).path("question").asText()).isEqualTo("주거래계좌 수");
        assertThat(detail(data, 1).path("goldSql").asText()).isEqualTo(CASE_GOLD);
        assertThat(detail(data, 1).has("goldSqlAtRun")).isFalse();
    }

    @Test
    void evalCaseIds_carryTheRunGoldWhenTheCaseWasEditedAfterTheRun() throws Exception {
        String edited = "SELECT 1 FROM T WHERE D = '{{today - 2}}' AND C = '카카오뱅크'";
        given(textStoreService.readBatch(eq(TextStoreEntityType.EVAL_CASE), any(), eq("goldSql")))
                .willReturn(Map.of("101", edited));

        JsonNode data = data(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("evalCaseIds", List.of(1)))));

        assertThat(detail(data, 1).path("goldSql").asText()).isEqualTo(edited);
        assertThat(detail(data, 1).path("goldSqlAtRun").asText())
                .isEqualTo(SqlRewriteAnnotator.annotate(RUN_GOLD, RUN_REWRITES));
    }

    @Test
    void multiTurnCase_comparesTheCaseGoldWithTurnZerosGold_notTheLastTurns() throws Exception {
        String edited = "SELECT 1 FROM T WHERE D = '{{today - 2}}' AND C = '카카오뱅크'";
        given(textStoreService.readBatch(eq(TextStoreEntityType.EVAL_CASE), any(), eq("goldSql")))
                .willReturn(Map.of("101", edited, "104", CASE_GOLD));

        JsonNode data = data(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("evalCaseIds", List.of(1, 4)))));

        // 고치지 않은 멀티턴 케이스 — 마지막 턴의 gold 와 견주면 매번 "그 뒤 고친 케이스" 로 읽힌다
        assertThat(detail(data, 4).path("goldSql").asText()).isEqualTo(CASE_GOLD);
        assertThat(detail(data, 4).has("goldSqlAtRun")).isFalse();
        // 같은 조회의 단일 턴 케이스는 고친 것이 그대로 드러난다
        assertThat(detail(data, 1).path("goldSqlAtRun").asText())
                .isEqualTo(SqlRewriteAnnotator.annotate(RUN_GOLD, RUN_REWRITES));
    }

    private static JsonNode data(String response) throws Exception {
        JsonNode root = JsonMappers.DEFAULT.readTree(response);
        assertThat(root.path("success").asBoolean()).as(response).isTrue();
        return root.path("data");
    }

    private static JsonNode detail(JsonNode data, int displayNo) {
        for (JsonNode d : data.path("details")) {
            if (d.path("displayNo").asInt() == displayNo) return d;
        }
        throw new AssertionError("no detail " + displayNo + " in " + data.path("details"));
    }
}
