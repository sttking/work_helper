package com.daquv.quviagent.adapter;

import java.util.Set;

import com.daquv.quviagent.runtime.tool.AskUserQuestionTool;
import com.daquv.quviagent.runtime.tool.SkillTool;
import com.daquv.quviagent.runtime.tool.UpdatePlanTool;

/**
 * 한 대화가 쓸 도구를 고른 것 — 고르지 않은 도구는 내놓지도 부르지도 않는다. 사람에게 묻고 그 답을 적고 사람을 부르고 기다리는 것을 적고 skill 을
 * 읽고 계획을 적는 도구는 일을 하는 도구가 아니라서 고르지 않아도 남는다.
 */
public record ToolChoice(Set<String> names) {

    // session 패키지의 도구라 이름으로 적는다.
    private static final String CALL_HUMAN = "CallHuman";
    private static final String WAIT_FOR = "WaitFor";
    private static final String ANSWER_CARD = "AnswerCard";
    private static final Set<String> ALWAYS = Set.of(AskUserQuestionTool.NAME, SkillTool.NAME, UpdatePlanTool.NAME,
            CALL_HUMAN, WAIT_FOR, ANSWER_CARD);

    public ToolChoice {
        names = Set.copyOf(names);
    }

    public static ToolChoice of(Set<String> names) {
        return names == null ? null : new ToolChoice(names);
    }

    public boolean keeps(String tool) {
        return names.contains(tool) || ALWAYS.contains(tool);
    }
}
