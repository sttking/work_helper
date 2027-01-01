package com.daquv.quvi.service.sl.columnlabel;

import com.daquv.quvi.agent.common.prompt.AbstractPromptBuilder;
import com.daquv.quvi.agent.common.prompt.PromptTemplate;
import com.daquv.quvi.agent.common.prompt.PromptType;

/**
 * 한 turn 의 Column Label 을 저장할지 묻는 프롬프트 빌더. per-call instance 패턴 — thread-safety 는 인스턴스 격리로 보장한다.
 */
public class LabelReviewPromptBuilder extends AbstractPromptBuilder {

    public PromptTemplate build(String columns, String userQuestion, String sql, String semanticReferences) {
        PromptTemplate template = getPrompt(PromptType.LABEL_REVIEW);
        return substituteAll(PromptType.LABEL_REVIEW, template,
                "{columns}", columns,
                "{user_question}", userQuestion,
                "{sql}", sql,
                "{semantic_references}", semanticReferences);
    }
}
