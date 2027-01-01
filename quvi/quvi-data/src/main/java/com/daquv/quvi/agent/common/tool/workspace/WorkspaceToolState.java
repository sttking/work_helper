package com.daquv.quvi.agent.common.tool.workspace;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.service.workspace.ReadBudget;

/**
 * session 작업 공간의 파일 도구(Bash·WriteFile)가 agent state 에서 읽는 것 — 이 도구들을 쓰는 agent 가 여럿이라
 * 도구는 이 면만 본다.
 */
public interface WorkspaceToolState extends AgentDomainState {

    String getUserId();

    /** null 이면 session 이 없는 대화라 파일을 둘 곳이 없다. */
    String getSessionId();

    /** null 이면 도구가 들고 있는 fallback 을 쓴다. */
    ReadBudget getReadBudget();

    /** 이 모델이 그림을 받는가. false 면 Bash 의 view 는 그림을 열지 않고 그렇게 답한다. */
    boolean isImageInput();

    /** 다음 모델 호출에 얹을 메시지 — {@link #isImageInput()} 이 false 인 agent 에는 불리지 않는다. */
    void addFollowUpMessage(ConversationMessage message);
}
