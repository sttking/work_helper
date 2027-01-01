package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.dto.agent.UserQuestion;

/**
 * 사람에게 묻고 이 turn 을 거기서 끝낸다 — orchestrator 와 운영자 agent 의 것. 대기 상태를 따로 세우지 않는다: 질문이 이
 * turn 의 답이고, 사람의 답은 다음 발화로 와서 새 turn 이 된다.
 *
 * <p>계약: 도구 결과는 모델이 이 turn 안에서 다시 읽지 않는다 — 질문이 서면 루프가 끝난다({@code getPendingQuestions}).
 * 결과 글은 다음 turn 에 대화로 이어 읽힐 때를 위한 것이다. 질의 agent 는 이 핸들러가 아니라 대기 기계가 있는
 * {@code AskUserQuestionWaitHandler} 가 받는다.
 */
public class AskUserQuestionHandler extends AbstractToolHandler<AgentDomainState, AskUserQuestionArgs> {

    public AskUserQuestionHandler() {
        super(AskUserQuestionArgs.class);
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.ASK_USER_QUESTION.matches(toolName);
    }

    @Override
    protected String handle(AgentDomainState state, String toolName, AskUserQuestionArgs args) {
        List<UserQuestion> questions = args == null ? null : args.questions();
        String invalid = UserQuestions.invalidReason(questions);
        if (invalid != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, invalid);
        }
        List<UserQuestion> asked = UserQuestions.normalized(questions);
        if (state.outsideAgentCalls()) {
            // quvi 에는 질문을 그릴 화면이 없다 — 사람과 이야기하는 쪽은 부른 agent 이므로 질문을 그 agent 에게 돌려준다
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("questions", asked);
            data.put("next", "This server shows nothing to the user on this surface. Put these questions to the user yourself,"
                    + " then go on with their answer.");
            return ToolResponse.success(data);
        }
        state.setPendingQuestions(asked);
        state.setFinalAnswer(UserQuestions.renderText(asked));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("asked", asked.size());
        data.put("next", "The question is on the user's screen. Their reply is the next message.");
        return ToolResponse.success(data);
    }
}
