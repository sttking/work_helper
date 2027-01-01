package com.daquv.quvi.service.schemalinking;

import com.daquv.quvi.agent.common.prompt.AbstractPromptBuilder;
import com.daquv.quvi.agent.common.prompt.PromptTemplate;
import com.daquv.quvi.agent.common.prompt.PromptType;

/**
 * 후보 테이블 전체가 질문에 필요한지 묻는 프롬프트 빌더. SCHEMA_LINKING 의 prompt 를 그대로 쓰되 {@code {table_list}} 자리에는 후보
 * 전체를 싣는다. per-call instance 패턴 — thread-safety 는 인스턴스 격리로 보장한다.
 */
public class SchemaLinkingDecisionPromptBuilder extends AbstractPromptBuilder {

    public PromptTemplate build(String userQuestion, String candidates) {
        PromptTemplate template = getPrompt(PromptType.SCHEMA_LINKING);
        // custom context 는 판정 경로에서 읽지 않는다 — 배포처 지식은 prompt 와 Training Set 으로만 head 에 닿는다
        return substituteAll(PromptType.SCHEMA_LINKING, template,
                "{table_list}", candidates,
                "{user_question}", userQuestion,
                "{custom_context}", "");
    }
}
