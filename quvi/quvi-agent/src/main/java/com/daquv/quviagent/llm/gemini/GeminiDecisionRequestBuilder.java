package com.daquv.quviagent.llm.gemini;

import java.util.LinkedHashMap;
import java.util.Map;

import com.daquv.quviagent.llm.common.DecisionAsk;

/** {@link DecisionAsk} → Gemini Decisions API({@code POST /v1beta/decisions}) 요청 body. 질문은 이름을 key 로 한 map 이다. */
class GeminiDecisionRequestBuilder {

    /** 판정 모델 — node 의 LLM 모델과 따로다. */
    static final String MODEL = "gemini-decision-1";

    Map<String, Object> build(DecisionAsk ask) {
        Map<String, Object> questions = new LinkedHashMap<>();
        for (DecisionAsk.Question q : ask.questions()) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("instructions", q.instructions());
            Map<String, String> options = q.options() == null ? Map.of() : q.options();
            if (q.type() == DecisionAsk.Type.YES_NO) {
                out.put("type", "noul");
                Map<String, Object> criteria = new LinkedHashMap<>();
                if (options.get(DecisionAsk.TRUE) != null) {
                    criteria.put("true_description", options.get(DecisionAsk.TRUE));
                }
                if (options.get(DecisionAsk.FALSE) != null) {
                    criteria.put("false_description", options.get(DecisionAsk.FALSE));
                }
                if (!criteria.isEmpty()) {
                    out.put("criteria", criteria);
                }
            } else {
                out.put("type", "choice");
                Map<String, Object> criteria = new LinkedHashMap<>();
                options.forEach((value, description) -> criteria.put(value, description == null ? "" : description));
                out.put("criteria", criteria);
            }
            questions.put(q.name(), out);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", MODEL);
        body.put("input", ask.input());
        body.put("questions", questions);
        return body;
    }
}
