package com.daquv.quviagent.customcontext;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 사람 소유 줄의 저장된 자리 두 칸 — 줄의 칸을 먼저 보고, 비었으면 quvi-data 가 칸으로 옮기기 전의 긴 글 칸({@code pipelineTypes}·
 * {@code nodes})을 본다. 칸마다 따로 고른다(quvi-data 의 옮기기와 같다). quvi-data 가 아직 옮기지 못한 배포에서도 같은 줄이 같은 자리에 실린다.
 */
final class PersonPlacements {

    // quvi-data 가 칸으로 옮기기 전의 긴 글 칸 이름 — 옮기기 전 배포에 남은 키라 바꾸지 않는다.
    static final String FORMER_AGENT_TYPES = "pipelineTypes";
    static final String FORMER_NODES = "nodes";

    record Stored(String agentTypes, String nodes) {

        CustomContextPlacement.Scope read() {
            return CustomContextPlacement.read(agentTypes, nodes);
        }
    }

    private PersonPlacements() {
    }

    static Map<Long, Stored> of(List<PersonCustomContext> rows, QuviTexts texts) {
        List<String> unmoved = rows.stream().filter(r -> r.getAgentTypes() == null || r.getNodes() == null)
                .map(r -> String.valueOf(r.getId())).toList();
        Map<String, String> formerTypes = unmoved.isEmpty() ? Map.of()
                : texts.readMany(QuviTexts.CUSTOM_CONTEXT, unmoved, FORMER_AGENT_TYPES);
        Map<String, String> formerNodes = unmoved.isEmpty() ? Map.of()
                : texts.readMany(QuviTexts.CUSTOM_CONTEXT, unmoved, FORMER_NODES);
        Map<Long, Stored> out = new HashMap<>();
        for (PersonCustomContext r : rows) {
            String id = String.valueOf(r.getId());
            out.put(r.getId(), new Stored(
                    r.getAgentTypes() != null ? r.getAgentTypes() : strippedOrNull(formerTypes.get(id)),
                    r.getNodes() != null ? r.getNodes() : strippedOrNull(formerNodes.get(id))));
        }
        return out;
    }

    private static String strippedOrNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
