package com.daquv.quvi.dto.decision;

import java.util.List;

/** Decision Node 하나 — 선택지의 이름표와 뜻, 판정 입력의 칸, Trace·Eval Case 에서 가져올 수 있는지. */
public record DecisionNodeDto(String nodeType, String questionType, List<Choice> choices, List<String> fields,
                              boolean importsFromTrace, boolean importsFromEvalCases) {

    public record Choice(String label, String meaning) {
    }
}
