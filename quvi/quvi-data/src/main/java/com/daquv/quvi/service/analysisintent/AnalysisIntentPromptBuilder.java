package com.daquv.quvi.service.analysisintent;

import com.daquv.quvi.agent.common.prompt.AbstractPromptBuilder;
import com.daquv.quvi.agent.common.prompt.PromptTemplate;
import com.daquv.quvi.agent.common.prompt.PromptType;

/** 끝난 질문의 분석 의도을 묻는 프롬프트 빌더. per-call instance 패턴 — thread-safety 는 인스턴스 격리로 보장한다. */
public class AnalysisIntentPromptBuilder extends AbstractPromptBuilder {

    public PromptTemplate build(String userQuestion, String earlierQuestions, String earlierAnswer) {
        PromptTemplate template = getPrompt(PromptType.ANALYSIS_INTENT);
        return substituteAll(PromptType.ANALYSIS_INTENT, template,
                "{user_question}", userQuestion,
                "{earlier_questions}", earlierQuestions == null || earlierQuestions.isBlank() ? "(none)" : earlierQuestions,
                "{earlier_answer}", earlierAnswer == null || earlierAnswer.isBlank() ? "(none)" : earlierAnswer);
    }
}
