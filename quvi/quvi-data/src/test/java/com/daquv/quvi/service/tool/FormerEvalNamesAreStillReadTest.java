package com.daquv.quvi.service.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.tool.dto.ReadEvalArgs;
import com.daquv.quvi.agent.tool.dto.ReadEvalStatusArgs;
import com.daquv.quvi.agent.tool.dto.SuggestDeleteEvalCaseArgs;
import com.daquv.quvi.agent.tool.dto.SuggestEditEvalCaseArgs;
import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.dto.setting.FormerSettingKeys;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.trace.TraceFilter;
import com.daquv.quvi.entity.IssueLinkType;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.audit.AuditActionKind;
import com.daquv.quvi.service.mcp.server.McpServerToolService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — Eval 의 옛 이름(Agent Test 시절)이 있어도 옛 이름은 읽힌다: 도구를 옛 이름으로 부르는 밖의 MCP client, 옛 이름으로
 * 저장된 대기 중 Suggestion, 옛 인자 이름(testIds·testId·testRange)을 보내는 client 와 남은 대화 기록, 옛 설정 키(agentTest…)로
 * 반출한 파일·카드, 옛 Audit Log 줄의 갈래 규칙. 읽을 뿐 쓰지는 않는다 — 새 이름만 나간다.
 *
 * Rule: TI-A104, MSF-EV2
 */
class FormerEvalNamesAreStillReadTest {

    @Test
    void aToolCalledByItsFormerNameIsTheCurrentTool() {
        assertThat(McpServerToolService.currentName("RunTest")).isEqualTo("EditEval");
        assertThat(McpServerToolService.currentName("runtest")).isEqualTo("EditEval");
        assertThat(McpServerToolService.currentName("SuggestAddTestCase")).isEqualTo("SuggestAddEvalCase");
        assertThat(McpServerToolService.currentName("ReadAgentTest")).isEqualTo("ReadEval");
        assertThat(McpServerToolService.currentName("ListTestRunPage")).isEqualTo("ListEvalRunPage");
        assertThat(McpServerToolService.currentName("GetBranchChangeTestReach")).isEqualTo("GetBranchChangeEvalCaseReach");
        assertThat(McpServerToolService.currentName("ReadEval")).isEqualTo("ReadEval");
    }

    @Test
    void theAliasTableAndTheSeedManifestListTheSameFormerNames() {
        Map<String, String> seeded = SeedManifest.readSeededFormerNames();
        FormerEvalToolNames.all().forEach((former, current) -> {
            if (ToolName.of(current).isPresent()) {
                assertThat(seeded.get(former)).as("seed formerNames of " + current + " lists " + former)
                        .isEqualTo(current);
            }
        });
        assertThat(ToolName.canonicalKey("RunTest")).isEqualTo(ToolName.canonicalKey("EditEval"));
    }

    @Test
    void aQueuedSuggestionStoredUnderTheFormerToolNameAndArgumentsReadsAsTheCurrentOne() {
        Suggestion stored = Suggestion.pending(Suggestion.Source.QUVI_BOT, 1L, "wf-1", "user1", "SuggestEditTestCase",
                Map.of("testId", 3, "question", "q"), "place", "reason", "said", List.of());

        assertThat(stored.tool()).isEqualTo("SuggestEditEvalCase");
        assertThat(stored.kind()).isEqualTo(Suggestion.Kind.EVAL_CASE);
        assertThat(stored.arguments()).containsEntry("evalCaseId", 3).doesNotContainKey("testId");
    }

    @Test
    void aToolCallWithTheFormerArgumentNamesIsParsed() throws Exception {
        assertThat(parse("{\"testIds\":[1,2],\"testRange\":\"3-5\"}", ReadEvalArgs.class))
                .extracting(ReadEvalArgs::evalCaseIds, ReadEvalArgs::evalCaseRange)
                .containsExactly(List.of(1, 2), "3-5");
        assertThat(parse("{\"testIds\":[7]}", ReadEvalStatusArgs.class).evalCaseIds()).containsExactly(7);
        assertThat(parse("{\"testId\":4}", SuggestEditEvalCaseArgs.class).evalCaseId()).isEqualTo(4);
        assertThat(parse("{\"testIds\":[1,2]}", SuggestDeleteEvalCaseArgs.class).evalCaseIds()).containsExactly(1, 2);
        assertThat(parse("{\"testId\":9}", SuggestDeleteEvalCaseArgs.class).evalCaseIds()).containsExactly(9);
        assertThat(parse("{\"evalCaseIds\":[5]}", ReadEvalArgs.class).evalCaseIds()).containsExactly(5);
    }

    @Test
    void aSettingPatchOrFileWithTheFormerKeysIsReadUnderTheNewKeys() throws Exception {
        JsonNode patch = JsonMappers.DEFAULT.readTree(
                "{\"agentTestGlobalTolerance\":0.5,\"agentTestRetentionDays\":7,\"llmUrl\":\"u\"}");

        JsonNode current = FormerSettingKeys.current(patch);

        assertThat(current.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("evalGlobalTolerance", "evalRetentionDays", "llmUrl");
        Setting setting = Setting.builder().build();
        setting.mergeScalarFields(patch);
        assertThat(setting.getEvalGlobalTolerance()).isEqualTo(0.5);
        assertThat(setting.getEvalRetentionDays()).isEqualTo(7);
    }

    @Test
    void whenBothSettingKeysArePresentTheNewKeyWins() throws Exception {
        JsonNode both = JsonMappers.DEFAULT.readTree("{\"agentTestRetentionDays\":7,\"evalRetentionDays\":9}");

        assertThat(FormerSettingKeys.current(both).get("evalRetentionDays").asInt()).isEqualTo(9);
        assertThat(FormerSettingKeys.current(both).size()).isEqualTo(1);
    }

    @Test
    void formerEnumValuesOfStoredReferencesAreStillAccepted() {
        assertThat(IssueLinkType.parse("TEST_CASE")).isEqualTo(IssueLinkType.EVAL_CASE);
        assertThat(IssueLinkType.parse("EVAL_CASE")).isEqualTo(IssueLinkType.EVAL_CASE);
        assertThat(DiffCategory.fromValue("test_case")).isEqualTo(DiffCategory.EVAL_CASE);
    }

    @Test
    void aFilterOrArgumentNamingTheFormerEntryTypeFiltersTheCurrentOne() {
        assertThat(WorkflowType.current("AGENT_TEST")).isEqualTo(WorkflowType.EVAL);
        assertThat(WorkflowType.current("agent_test")).isEqualTo(WorkflowType.EVAL);
        assertThat(WorkflowType.current("BOT_TEST")).isEqualTo("BOT_TEST");
        assertThat(WorkflowType.current(null)).isNull();
        TraceFilter filter = new TraceFilter(null, null, null, null, null, "AGENT_TEST", false, false, "AGENT_TEST",
                null, null, null, null);
        assertThat(filter.workflowType()).isEqualTo("EVAL");
        assertThat(filter.channel()).isEqualTo("EVAL");
    }

    @Test
    void auditLinesWrittenUnderTheFormerToolNamesAndPathsKeepTheirKind() {
        assertThat(AuditActionKind.of("tool.ReadAgentTest", null)).isEqualTo(AuditActionKind.of("tool.ReadEval", null));
        assertThat(AuditActionKind.of("tool.RunTest", "op=import")).isEqualTo(AuditActionKind.of("tool.EditEval", "op=import"));
        assertThat(AuditActionKind.of("POST /api/test/sql/test-cases/5", null))
                .isEqualTo(AuditActionKind.of("POST /api/eval/sql/eval-cases/5", null));
        assertThat(AuditActionKind.of("POST /api/test/sql/test-cases/export", null))
                .isEqualTo(AuditActionKind.of("POST /api/eval/sql/eval-cases/export", null));
    }

    private static <T> T parse(String json, Class<T> type) throws Exception {
        return JsonMappers.DEFAULT.readValue(json, type);
    }
}
