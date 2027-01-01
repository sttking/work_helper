package com.daquv.quviagent.llm.gpt;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.common.DecisionAsk;

/** {@link DecisionAsk} → OpenAI Decisions API({@code POST /v1/decisions}) 요청 body. */
class GptDecisionRequestBuilder {

    /** Decisions API 가 받는 유일한 모델 — node 의 LLM 모델과 따로다. */
    static final String MODEL = "gpt-6-luna";

    Map<String, Object> build(DecisionAsk ask) {
        List<Map<String, Object>> questions = new ArrayList<>();
        for (DecisionAsk.Question q : ask.questions()) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("name", q.name());
            if (q.type() == DecisionAsk.Type.YES_NO) {
                out.put("type", "predicate");
                // predicate 는 참·거짓의 뜻을 따로 받지 않는다 — 지시문에 붙인다
                out.put("instructions", withMeanings(q));
            } else {
                out.put("type", "choice");
                out.put("instructions", q.instructions());
                List<Map<String, Object>> choices = new ArrayList<>();
                q.options().forEach((value, description) -> {
                    Map<String, Object> c = new LinkedHashMap<>();
                    c.put("value", value);
                    if (description != null && !description.isBlank()) {
                        c.put("description", description);
                    }
                    choices.add(c);
                });
                out.put("choices", choices);
            }
            questions.add(out);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", MODEL);
        body.put("input", ask.input());
        body.put("questions", questions);
        return body;
    }

    private static String withMeanings(DecisionAsk.Question q) {
        Map<String, String> o = q.options() == null ? Map.of() : q.options();
        String yes = o.get(DecisionAsk.TRUE);
        String no = o.get(DecisionAsk.FALSE);
        if (yes == null && no == null) {
            return q.instructions();
        }
        StringBuilder sb = new StringBuilder(q.instructions());
        if (yes != null) {
            sb.append("\nTrue: ").append(yes);
        }
        if (no != null) {
            sb.append("\nFalse: ").append(no);
        }
        return sb.toString();
    }
}
