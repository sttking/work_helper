package com.daquv.quvi.service.tool;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Agent Test → Eval 로 이름이 바뀐 도구와 그 인자의 옛 이름. 옛 이름은 밖의 MCP client 의 설정·스크립트와 저장된
 * Suggestion·Tool Policy·Audit Log 줄에 적혀 있어 서버가 고치지 못하고 읽기만 한다. 핸들러·목록은 지금 이름만 안다.
 *
 * <p>seed manifest 의 {@code formerNames} 는 도구 행·node 배선을 옮기는 쪽이고, 이 표는 이름으로 부르거나 이름을 키로 저장한 쪽의
 * 읽기 별칭이다 — 둘은 같은 목록이어야 한다({@code FormerEvalToolNamesTest}).
 */
public final class FormerEvalToolNames {

    private static final Map<String, String> TOOLS;

    static {
        Map<String, String> m = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        m.put("RunTest", ToolName.EDIT_EVAL.wire());
        m.put("SuggestAddTestCase", ToolName.SUGGEST_ADD_EVAL_CASE.wire());
        m.put("SuggestEditTestCase", ToolName.SUGGEST_EDIT_EVAL_CASE.wire());
        m.put("SuggestDeleteTestCase", ToolName.SUGGEST_DELETE_EVAL_CASE.wire());
        m.put("ReadAgentTest", ToolName.READ_EVAL.wire());
        m.put("GetTestStatus", ToolName.READ_EVAL.wire());
        m.put("ListTestRuns", ToolName.READ_EVAL.wire());
        // MCP App 도구 — apps 는 지금 이름으로 부르고, 옛 이름으로 부르는 밖의 client 도 받는다.
        m.put("ListTestRunPage", "ListEvalRunPage");
        m.put("GetLastCompletedTestRun", "GetLastCompletedEvalRun");
        m.put("GetTestRunSummary", "GetEvalRunSummary");
        m.put("ListTestRunCases", "ListEvalRunCases");
        m.put("GetTestRunSettingsDiff", "GetEvalRunSettingsDiff");
        m.put("GetTestRunPresetVerdict", "GetEvalRunPresetVerdict");
        m.put("ListTestRunResults", "ListEvalRunResults");
        m.put("ListTestCases", "ListEvalCases");
        m.put("ListLatestTestResults", "ListLatestEvalResults");
        m.put("GetTestResult", "GetEvalResult");
        m.put("ListTestCaseHistory", "ListEvalCaseHistory");
        m.put("GetTestEvalSettings", "GetEvalSettings");
        m.put("ClassifyTestCases", "ClassifyEvalCases");
        m.put("ListTestCaseSlReferences", "ListEvalCaseSlReferences");
        m.put("GetBranchChangeTestReach", "GetBranchChangeEvalCaseReach");
        m.put("GetColumnTestReach", "GetColumnEvalCaseReach");
        m.put("PreviewTestCaseCascade", "PreviewEvalCaseCascade");
        TOOLS = Collections.unmodifiableMap(m);
    }

    /** 저장된 인자(Suggestion·카드)의 옛 키 → 지금 키. */
    private static final Map<String, String> ARGUMENTS = Map.of(
            "testId", "evalCaseId",
            "testIds", "evalCaseIds",
            "testRange", "evalCaseRange");

    private FormerEvalToolNames() {
    }

    /** 옛 이름(대소문자 무시) → 지금 이름. 옛 이름이 아니면 받은 그대로. */
    public static String current(String tool) {
        if (tool == null) {
            return null;
        }
        String now = TOOLS.get(tool.strip());
        return now != null ? now : tool;
    }

    /** 옛 이름 → 지금 이름 전부(대소문자 무시 순서). 변경할 수 없는 표다. */
    public static Map<String, String> all() {
        return TOOLS;
    }

    /**
     * 저장된 인자 map 의 옛 키를 지금 키로 옮긴 사본. 옛 키가 없으면 받은 map 그대로다 — 새 키가 이미 있으면 새 키가 이기고 옛 키는
     * 버린다.
     */
    public static Map<String, Object> currentArguments(Map<String, Object> arguments) {
        if (arguments == null || ARGUMENTS.keySet().stream().noneMatch(arguments::containsKey)) {
            return arguments;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        arguments.forEach((k, v) -> {
            String key = ARGUMENTS.getOrDefault(k, k);
            if (key.equals(k) || !arguments.containsKey(key)) {
                out.put(key, v);
            }
        });
        return out;
    }
}
