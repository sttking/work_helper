package com.daquv.quviagent.ops;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.store.WorkflowRecords;

/**
 * quring 이 자기 자신을 운영하는 내장 도구 — 로그·턴 이력·운영 상태. 모두 System Admin 만 읽고 아무것도 바꾸지 않는다. 오케스트레이터가
 * 가져오지 않는 quring 고유 도구라 어느 오케스트레이터의 턴에나 같은 이름·같은 규칙으로 선다.
 */
public final class OperationTools {

    public static final Set<String> NAMES = Set.of(GetAgentLogTool.NAME, ListAgentWorkflowsTool.NAME,
            GetAgentWorkflowTraceTool.NAME, GetAgentStatusTool.NAME);

    private final QuringLogs logs;
    private final WorkflowRecords records;
    private final GetAgentStatusTool.StatusSources status;
    private final Clock clock;

    OperationTools(QuringLogs logs, WorkflowRecords records, GetAgentStatusTool.StatusSources status, Clock clock) {
        this.logs = logs;
        this.records = records;
        this.status = status;
        this.clock = clock;
    }

    public List<ToolDefinition> definitions() {
        return List.of(GetAgentLogTool.definition(), ListAgentWorkflowsTool.definition(),
                GetAgentWorkflowTraceTool.definition(), GetAgentStatusTool.definition());
    }

    /**
     * @param person      그 턴을 연 계정 — null 이면 도구마다 거절한다
     * @param systemAdmin 부를 때마다 그 계정이 System Admin 인지 다시 묻는다 — 서 있던 도구라도 역할이 바뀌면 거절한다
     * @param zone        내놓는 시각과 날짜 인자의 시간대
     * @param budgetChars 읽는 모델 창의 몫(글자)
     */
    public List<ToolHandler> handlers(String person, Predicate<String> systemAdmin, ZoneId zone,
                                      IntSupplier budgetChars) {
        return List.of(new GetAgentLogTool(logs, person, systemAdmin, budgetChars),
                new ListAgentWorkflowsTool(records, person, zone, systemAdmin, budgetChars, clock),
                new GetAgentWorkflowTraceTool(records, logs, person, zone, systemAdmin, budgetChars),
                new GetAgentStatusTool(status, person, systemAdmin));
    }
}
