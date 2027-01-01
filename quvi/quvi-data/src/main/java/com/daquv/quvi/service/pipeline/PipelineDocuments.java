package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineNotification;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.entity.Pipeline;
import com.daquv.quvi.service.checkpoint.VersionItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.checkpoint.VersionState;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pipeline 정의 한 벌(행의 칸 + 정의 본문)의 모양 — 행에 들이기, Resources Version 의 모양, 의존의 고리. 정의 문서는 저장 요청에서
 * 원천 key·켬/끔을 뺀 것이다.
 */
final class PipelineDocuments {

    // 같은 정의가 늘 같은 글이 되게 — map 은 key 순, 비운 칸은 싣지 않는다.
    private static final ObjectMapper CANONICAL = JsonMappers.DEFAULT.copy()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    private PipelineDocuments() {
    }

    /** 정의 문서 — 원천 key·켬/끔은 뺀다. 알림은 고른 것이 없으면 없다. */
    static PipelineSaveRequest document(PipelineSaveRequest r) {
        PipelineNotification n = r.notification();
        if (n != null) {
            n = n.chosen() ? new PipelineNotification(n.universeId(), n.recipient(),
                    Boolean.TRUE.equals(n.onFailure()) ? Boolean.TRUE : null,
                    n.afterFailures() != null && n.afterFailures() > 0 ? n.afterFailures() : null,
                    Boolean.TRUE.equals(n.onStale()) ? Boolean.TRUE : null) : null;
        }
        return new PipelineSaveRequest(r.name(), r.sourceKind(), r.targetDbSourceId(), r.targetSchema(),
                r.scheduleCron(), null, r.definition(), null, r.upstreamPipelineId(), r.operatorUserId(), n,
                r.freshnessMinutes());
    }

    /** 행의 칸과 정의 본문 — 저장된 정의의 문서. */
    static PipelineSaveRequest inForce(Pipeline p, PipelineDefinition def) {
        PipelineNotification n = p.getNotifyRecipient() == null ? null : new PipelineNotification(p.getNotifyUniverseId(),
                p.getNotifyRecipient(), p.getNotifyOnFailure(), p.getNotifyAfterFailures(), p.getNotifyOnStale());
        return document(new PipelineSaveRequest(p.getName(), p.getSourceKind(), p.getTargetDbSourceId(),
                p.getTargetSchema(), p.getScheduleCron(), null, def, null, p.getUpstreamPipelineId(),
                p.operator(), n, p.getFreshnessMinutes()));
    }

    /** 문서를 행의 칸에 들인다 — 정의 본문은 부르는 쪽이 따로 쓴다. 원천 key·켬/끔은 건드리지 않는다. */
    static void apply(Pipeline p, PipelineSaveRequest d) {
        p.setName(d.name());
        p.setSourceKind(d.sourceKind());
        p.setTargetDbSourceId(d.targetDbSourceId());
        p.setTargetSchema(d.targetSchema());
        p.setScheduleCron(d.scheduleCron());
        p.setUpstreamPipelineId(d.upstreamPipelineId());
        p.setOperatorUserId(d.operatorUserId());
        PipelineNotification n = d.notification();
        p.setNotifyUniverseId(n == null ? null : n.universeId());
        p.setNotifyRecipient(n == null ? null : n.recipient());
        p.setNotifyOnFailure(n == null ? null : n.onFailure());
        p.setNotifyAfterFailures(n == null ? null : n.afterFailures());
        p.setNotifyOnStale(n == null ? null : n.onStale());
        p.setFreshnessMinutes(d.freshnessMinutes());
    }

    static VersionItem versionItem(Pipeline p) {
        return VersionItem.of(VersionItemKind.PIPELINE, "pipeline:" + p.getPipelineId(), p.getName());
    }

    // 원천 key 는 싣지 않는다 — 바뀌었는지만 따로 남는다(RV-I4).
    static Map<String, Object> versionState(Pipeline p, PipelineDefinition def) {
        PipelineSaveRequest d = inForce(p, def);
        String definition;
        try {
            definition = CANONICAL.writeValueAsString(d.definition());
        } catch (JsonProcessingException e) {
            definition = null;
        }
        String notification;
        try {
            notification = d.notification() == null ? null : CANONICAL.writeValueAsString(d.notification());
        } catch (JsonProcessingException e) {
            notification = null;
        }
        return VersionState.of("name", d.name(), "sourceKind", d.sourceKind() == null ? null : d.sourceKind().name(),
                "targetDbSourceId", d.targetDbSourceId(), "targetSchema", d.targetSchema(),
                "scheduleCron", d.scheduleCron(), "upstreamPipelineId", d.upstreamPipelineId(),
                "operatorUserId", d.operatorUserId(), "notification", notification,
                "freshnessMinutes", d.freshnessMinutes(), "enabled", p.isEnabled(), "definition", definition);
    }

    /**
     * 이 Pipeline 이 {@code upstream} 뒤에 돌면 자기에게 돌아오는 사슬 — 없으면 null(DP-I17).
     *
     * @param edges Pipeline 마다 그 앞 Pipeline 들
     */
    static List<Long> cycle(Long self, Long upstream, Map<Long, Set<Long>> edges) {
        if (upstream == null) return null;
        if (upstream.equals(self)) return List.of(self, self);
        Map<Long, Long> from = new HashMap<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        Set<Long> seen = new HashSet<>();
        queue.add(upstream);
        seen.add(upstream);
        while (!queue.isEmpty()) {
            Long at = queue.poll();
            for (Long next : edges.getOrDefault(at, Set.of())) {
                if (Objects.equals(next, self)) {
                    LinkedList<Long> chain = new LinkedList<>();
                    chain.add(self);
                    for (Long x = at; x != null; x = from.get(x)) chain.addFirst(x);
                    chain.addFirst(self);
                    return chain;
                }
                if (seen.add(next)) {
                    from.put(next, at);
                    queue.add(next);
                }
            }
        }
        return null;
    }
}
