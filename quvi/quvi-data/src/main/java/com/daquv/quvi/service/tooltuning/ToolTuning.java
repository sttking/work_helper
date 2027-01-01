package com.daquv.quvi.service.tooltuning;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 한 version 의 Tool Tuning — 도구별 설명과 응답 규칙. 정의(parameters)는 핸들러 코드와 묶여 있어 담지 않는다.
 *
 * <p>없는 칸은 제품 소유 값 그대로라는 뜻이다. 생성자는 null 을 빈 값으로 고른다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ToolTuning(Map<String, String> descriptions, List<ResponseRule> responses) {

    public static final ToolTuning EMPTY = new ToolTuning(Map.of(), List.of());

    // Map.copyOf·List.copyOf 로 바꾸지 말 것 — null 칸·null 규칙에서 NPE 를 던져, 요청 본문을 읽는 단계에서 일반 오류로
    // 끝나고 ToolTuningService.validated 가 어느 칸이 비었는지 말하지 못한다. 칸 안의 null 은 validated 가 거절한다.
    public ToolTuning {
        descriptions = descriptions == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(descriptions));
        responses = responses == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(responses));
    }

    public boolean isEmpty() {
        return descriptions.isEmpty() && responses.isEmpty();
    }
}
