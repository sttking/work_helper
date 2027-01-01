package com.daquv.quvi.service.agent;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * Effort Preset 으로 돈 turn·Eval Run 에서 node 하나가 실제로 건 생각 수준.
 *
 * <p>계약: text_store 에 JSON 으로 굳어 남으므로 칸 이름을 바꾸지 않는다.
 *
 * @param node 저장된 node 이름({@code NodeType} 의 이름)
 * @param effort null 이면 모델의 기본값이다
 * @param byPreset 그 단계가 이 node 에 정한 생각 수준이 걸렸는가. false 면 node 의 effort(없으면 version 의 LLM 설정)다
 */
@Slf4j
public record NodeEffort(String node, String effort, boolean byPreset) {

    private static final TypeReference<List<NodeEffort>> LIST = new TypeReference<>() {
    };

    public static String toJson(List<NodeEffort> efforts) {
        try {
            return JsonMappers.DEFAULT.writeValueAsString(efforts);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 기록이 없거나 읽히지 않으면 null — 빈 목록과 가른다. */
    public static List<NodeEffort> parse(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return JsonMappers.DEFAULT.readValue(json, LIST);
        } catch (Exception e) {
            log.debug("node 별 생각 수준 기록 파싱 실패: {}", e.getMessage());
            return null;
        }
    }
}
