package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.eval.ResultPreview;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.eval.AgentDrivenEvalRunService;
import com.daquv.quvi.service.eval.EvalComparisonJudge;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — what the Eval tools hand the driving agent never carries a case's Gold: opening a run gives each
 * case's number, question and split only, and an answer's verdict comes without the Gold SQL or its rows. A train case
 * also gets its reason and the answer's own rows; a heldOut case gets its verdict and nothing else. A reason that would
 * repeat why the Gold did not run only says that it did not.
 *
 * Rule: TI-I97, TI-I98, TI-C20, TI-C21
 */
class EvalToolsHandOutNoGoldTest {

    private static final String USER = "u-1";
    private static final Long UNIVERSE = 3L;
    private static final String GOLD_SQL = "SELECT secret_gold_column FROM sales";
    private static final String GOLD_VALUE = "gold-only-value";

    private final AgentDrivenEvalRunService evalRuns = mock(AgentDrivenEvalRunService.class);
    private final EvalRunService evalRunService = mock(EvalRunService.class);
    private McpEvalToolService tools;
    private McpSession session;

    @BeforeEach
    void setUp() {
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.BOT.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        tools = new McpEvalToolService(evalRuns, evalRunService, policy, settings, mock(AuditLogService.class),
                new McpBranchRead(mock(SlVersionService.class)));
        session = new McpSession("s-1", McpSurface.BOT, USER, UNIVERSE, 0L);
        session.setClientInfo(new McpSession.ClientInfo("claude-code", "2.1.0"));
    }

    @Test
    void openingARunGivesQuestionsOnly() {
        when(evalRuns.start(eq(USER), eq(UNIVERSE), any(), any(), any(), any(), any())).thenReturn(new AgentDrivenEvalRunService.Started(
                40L, 7L, List.of(new AgentDrivenEvalRunService.Case(1, "매출 합계는?", EvalSplit.TRAIN),
                        new AgentDrivenEvalRunService.Case(2, "부서별 인원은?", EvalSplit.HELD_OUT)),
                List.of(9), List.of(new AgentDrivenEvalRunService.NotEligible(3, "multi-turn"))));

        JsonNode data = call(McpEvalCatalog.TOOL_START_EVAL_RUN, Map.of("model", "model-a"));

        assertThat(data.path("runId").asLong()).isEqualTo(40L);
        for (JsonNode c : data.path("cases")) {
            assertThat(fieldNames(c)).containsExactlyInAnyOrder("evalCaseId", "question", "split");
        }
        assertThat(data.path("cases").get(1).path("split").asText()).isEqualTo("heldOut");
        assertThat(data.path("notFound").get(0).asInt()).isEqualTo(9);
        assertThat(data.path("notEligible").get(0).path("reason").asText()).isEqualTo("multi-turn");
    }

    @Test
    void aTrainAnswerGetsItsReasonAndItsOwnRows_neverTheGolds() {
        givenSubmitted(EvalSplit.TRAIN, failedResult("row 1 differs"));

        JsonNode data = call(McpEvalCatalog.TOOL_SUBMIT_EVAL_ANSWER, Map.of("runId", 40, "evalCaseId", 1, "sql", "SELECT 1"));

        assertThat(data.path("verdict").asText()).isEqualTo("failed");
        assertThat(data.path("reason").asText()).isEqualTo("row 1 differs");
        assertThat(data.path("predResult").path("totalRows").asInt()).isEqualTo(1);
        assertThat(data.toString()).doesNotContain(GOLD_SQL).doesNotContain(GOLD_VALUE).doesNotContain("goldResult")
                .doesNotContain("goldSql");
    }

    @Test
    void aHeldOutAnswerGetsItsVerdictOnly() {
        givenSubmitted(EvalSplit.HELD_OUT, failedResult("row 1 differs"));

        JsonNode data = call(McpEvalCatalog.TOOL_SUBMIT_EVAL_ANSWER, Map.of("runId", 40, "evalCaseId", 2, "sql", "SELECT 1"));

        assertThat(fieldNames(data)).containsExactlyInAnyOrder("runId", "evalCaseId", "split", "verdict", "remaining",
                "runCompleted");
        assertThat(data.path("verdict").asText()).isEqualTo("failed");
    }

    @Test
    void aGoldThatDidNotRunIsNamedWithoutItsReason() {
        givenSubmitted(EvalSplit.TRAIN, failedResult(EvalComparisonJudge.GOLD_FAILED_PREFIX
                + "column secret_gold_column does not exist"));

        JsonNode data = call(McpEvalCatalog.TOOL_SUBMIT_EVAL_ANSWER, Map.of("runId", 40, "evalCaseId", 1, "sql", "SELECT 1"));

        assertThat(data.path("reason").asText()).startsWith("The Gold of this case did not run");
        assertThat(data.toString()).doesNotContain("secret_gold_column");
    }

    @Test
    void anAuditorCannotRunAnEval() {
        assertThat(tools.listTools(USER, Set.of(QuviRole.AUDITOR))).isEmpty();
        JsonNode result = tools.callTool(session, Set.of(QuviRole.AUDITOR), McpEvalCatalog.TOOL_START_EVAL_RUN, Map.of());
        assertThat(result.path("isError").asBoolean()).isTrue();
    }

    private void givenSubmitted(EvalSplit split, EvalRunResultDto result) {
        when(evalRuns.submit(eq(USER), eq(UNIVERSE), anyLong(), anyInt(), anyString(), any(), any(), any()))
                .thenReturn(new AgentDrivenEvalRunService.Submitted(77L, split == EvalSplit.TRAIN ? 1 : 2, split, 1, false));
        when(evalRunService.getResultsByIds(anyList(), eq(EvalRunService.ResultLoad.PREVIEW)))
                .thenReturn(List.of(result));
    }

    private static EvalRunResultDto failedResult(String reason) {
        ResultPreview gold = new ResultPreview(1, List.of("secret_gold_column"),
                List.<Object[]>of(new Object[]{GOLD_VALUE}), List.of());
        ResultPreview pred = new ResultPreview(1, List.of("v"), List.<Object[]>of(new Object[]{1}), List.of());
        return EvalRunResultDto.builder().id(77L).evalCaseId(101).resultPassed(false).resultVerdict(Verdict.FAIL)
                .overallPassed(false).resultFailReasonText(reason).errorMessage(reason).goldSql(GOLD_SQL)
                .goldResultPreview(gold).predResultPreview(pred).build();
    }

    private JsonNode call(String tool, Map<String, Object> args) {
        JsonNode result = tools.callTool(session, Set.of(QuviRole.SL_EDITOR), tool, args);
        assertThat(result.path("isError").asBoolean()).as(result.toString()).isFalse();
        return result.path("structuredContent");
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
