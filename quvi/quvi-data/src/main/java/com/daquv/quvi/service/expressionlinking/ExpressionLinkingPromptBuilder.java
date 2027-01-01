package com.daquv.quvi.service.expressionlinking;

import com.daquv.quvi.agent.common.prompt.AbstractPromptBuilder;
import com.daquv.quvi.agent.common.prompt.PromptTemplate;
import com.daquv.quvi.agent.common.prompt.PromptType;

/** 후보 Expression 전체가 질문에 필요한지 묻는 프롬프트 빌더. per-call instance 패턴 — thread-safety 는 인스턴스 격리로 보장한다. */
public class ExpressionLinkingPromptBuilder extends AbstractPromptBuilder {

    public PromptTemplate build(String userQuestion, String candidates) {
        PromptTemplate template = getPrompt(PromptType.EXPRESSION_LINKING);
        return substituteAll(PromptType.EXPRESSION_LINKING, template,
                "{expression_list}", candidates,
                "{user_question}", userQuestion);
    }
}
