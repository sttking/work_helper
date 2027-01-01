package com.daquv.quvi.dto.setting;

import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Agent Test → Eval 로 이름이 바뀐 설정 항목의 옛 키. 옛 키는 Version 에 저장된 설정 JSON·내보낸 파일·남은 확인 카드가 들고 있어
 * 서버가 고치지 못하고 읽기만 한다 — 읽는 자리마다 이 표로 지금 키로 접고, 새 키가 이미 있으면 새 키가 이긴다.
 */
public final class FormerSettingKeys {

    private static final Map<String, String> KEYS = Map.ofEntries(
            Map.entry("agentTestGlobalTolerance", "evalGlobalTolerance"),
            Map.entry("agentTestGlobalIgnoreRowOrder", "evalGlobalIgnoreRowOrder"),
            Map.entry("agentTestGlobalIgnoreColumnOrder", "evalGlobalIgnoreColumnOrder"),
            Map.entry("agentTestGlobalAllowExtraColumn", "evalGlobalAllowExtraColumn"),
            Map.entry("agentTestGlobalAllowWiderRange", "evalGlobalAllowWiderRange"),
            Map.entry("agentTestGlobalCodeLabelEquivalent", "evalGlobalCodeLabelEquivalent"),
            Map.entry("agentTestGlobalMaxNl2sqlTimeMs", "evalGlobalMaxNl2sqlTimeMs"),
            Map.entry("agentTestGlobalMaxSqlExecTimeMs", "evalGlobalMaxSqlExecTimeMs"),
            Map.entry("agentTestGlobalMaxTotalToolCalls", "evalGlobalMaxTotalToolCalls"),
            Map.entry("agentTestRetentionDays", "evalRetentionDays"),
            Map.entry("agentTestRetentionMaxRuns", "evalRetentionMaxRuns"));

    private FormerSettingKeys() {
    }

    /** 옛 키면 지금 키, 아니면 받은 그대로. */
    public static String current(String key) {
        return key == null ? null : KEYS.getOrDefault(key, key);
    }

    /** 옛 키가 든 객체면 지금 키로 옮긴 사본, 아니면 받은 그대로(null·객체가 아닌 값 포함). */
    public static JsonNode current(JsonNode incoming) {
        if (!(incoming instanceof ObjectNode object) || KEYS.keySet().stream().noneMatch(object::has)) {
            return incoming;
        }
        return currentObject(object);
    }

    public static ObjectNode currentObject(ObjectNode object) {
        if (KEYS.keySet().stream().noneMatch(object::has)) {
            return object;
        }
        ObjectNode out = object.objectNode();
        object.fields().forEachRemaining(e -> {
            String key = current(e.getKey());
            if (key.equals(e.getKey()) || !object.has(key)) {
                out.set(key, e.getValue());
            }
        });
        return out;
    }
}
