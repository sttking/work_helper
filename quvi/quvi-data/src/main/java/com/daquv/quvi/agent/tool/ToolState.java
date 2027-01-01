package com.daquv.quvi.agent.tool;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.daquv.quvi.agent.common.tool.workspace.WorkspaceToolState;
import com.daquv.quvi.agent.tool.settings.IssuedSecret;
import com.daquv.quvi.service.tool.BranchWriteTarget;

/** agent 의 도구 핸들러가 state 에서 읽고 쓰는 면 — {@code AgentState} 가 구현한다. 루프 쪽 멤버는 싣지 않는다. */
public interface ToolState extends ExecuteSqlState, BranchWriteTarget, WorkspaceToolState {

    String getInputQuestion();

    String getMcpSessionId();

    String getCallingWorkflowId();

    boolean isViaMcp();

    boolean hasScreenForCards();

    /** MCP 로 온 Eval Case Suggest 를 큐에 남기지 않고 확인 카드로 세우는가 — 거짓이면 큐다. 콘솔에서는 늘 거짓이다. */
    boolean isEvalCaseApplyOnConfirm();

    boolean isSuggestionApply();

    boolean isConfirmCardApply();

    /** 사람이 누른 반영일 때만 confirm 을 실행으로 읽는다. */
    boolean confirms(Boolean confirm);

    Map<String, String> getCardSecrets();

    List<IssuedSecret> getIssuedSecrets();

    Supplier<Boolean> getCancellationCheck();

    boolean isTestSequential();

    int getEvalRunCount();

    void incrementEvalRunCount();

    /** main 위면 Branch 를 열어 이 대화를 그리로 옮기고 그 versionId 를, 이미 Branch 위면 null 을 돌려준다. */
    Long openBranch(String branchName, String description);
}
