package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.extern.slf4j.Slf4j;

/**
 * node 행의 {@code node_override} 칸을 읽고 쓰는 한 자리. 항목이 하나도 없는 묶음은 읽을 때도 쓸 때도 {@code null} 이다 —
 * 편집기와 실행이 같은 칸을 두고 "override 가 있는가" 를 달리 답하지 않게.
 */
@Slf4j
public final class NodeOverrideJson {

    private NodeOverrideJson() {}

    /** 읽지 못하는 칸은 경고만 남기고 {@code null} — 칸 하나가 깨졌다고 그 node 의 실행이나 편집 화면이 서지 않으면 안 된다. */
    public static NodeOverride parse(NodeConfig nc) {
        return parse(nc.getNodeOverride(), nc);
    }

    static NodeOverride parse(String json) {
        return parse(json, null);
    }

    private static NodeOverride parse(String json, NodeConfig owner) {
        if (json == null || json.isBlank()) return null;
        try {
            NodeOverride override = JsonMappers.DEFAULT.readValue(json, NodeOverride.class);
            return override != null && override.hasAnyNodeOverride() ? override : null;
        } catch (JsonProcessingException e) {
            // 어느 행인지 없으면 운영자가 모든 version 의 node 를 하나씩 열어 봐야 고칠 행을 찾는다.
            log.warn("node override 파싱 실패 — 미지정으로 본다 universeId={} versionId={} nodeType={}: {}",
                    owner == null ? null : owner.getUniverseId(),
                    owner == null ? null : owner.getVersionId(),
                    owner == null ? null : owner.getNodeType(),
                    e.toString());
            return null;
        }
    }

    public static String serialize(NodeOverride override) {
        if (override == null || !override.hasAnyNodeOverride()) return null;
        try {
            return JsonMappers.DEFAULT.writeValueAsString(override);
        } catch (JsonProcessingException e) {
            // 조용히 null 로 떨어뜨리면 사람이 지정한 조정이 사라진 것을 아무도 모른다.
            throw new IllegalArgumentException("node override 직렬화 실패: " + e.getMessage(), e);
        }
    }
}
