package com.daquv.quvi.service.pipeline;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

/**
 * 레코드 간 변환이 다루는 레코드 하나 — {@code values} 는 받은 쪽의 값 조각의 값이고, {@code page}·{@code no} 는 받은 자리다(변환이
 * 만든 레코드는 0). 단계는 {@code node} 를 고치지 않고 복사해 고친다.
 */
record StepRow(JsonNode node, Map<String, String> values, int page, int no) {

    StepRow withNode(JsonNode changed) {
        return new StepRow(changed, values, page, no);
    }
}
