package com.daquv.quvi.service.workflow;

import java.time.LocalDateTime;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.daquv.quvi.service.agent.NodeEffort;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 한 turn 을 어떻게 조립했는지의 기록({@link TurnRecords.Kind#ASSEMBLY}). 재개는 기록을 하나 더 쓰고, 읽는 쪽은 가장 늦게
 * 조립된 것을 그 시도의 조립으로 읽는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TurnAssemblyRecord {

    public static final String SCHEMA_FIELD = "_schema";
    /**
     * 쓰는 판. 모양을 바꾸면 올리고 {@link #KNOWN_SCHEMAS} 도 같이 고친다 — 키를 더하는 것은 판을 올리지 않는다.
     */
    public static final int SCHEMA = 3;
    /** 읽는 쪽이 모양을 아는 판. 모르는 판은 해석을 포기한다 — 다른 모양을 지금 모양으로 읽으면 틀린 표식이 굳는다. */
    private static final Set<Integer> KNOWN_SCHEMAS = Set.of(3);

    private final TurnRecords turnRecords;

    /**
     * @param body  못 읽는 본문이면 null
     * @param known 본문이 아는 판이다. 모르는 판·못 읽는 본문이어도 {@code recordedAt} 은 시도의 경계로 쓴다
     */
    public record Assembly(JsonNode body, LocalDateTime recordedAt, boolean known) {
    }

    /** 실행 전 한 번. 던지면 호출자가 warn 만 남긴다 — 관측이 turn 을 막지 않는다. */
    public TurnRecords.Handle begin(String workflowId, Map<String, Object> body) {
        return turnRecords.append(workflowId, TurnRecords.Kind.ASSEMBLY, LocalDateTime.now(), json(body));
    }

    /** 같은 칸을 통째로 덧쓴다 — 조립 시각은 처음 것 그대로다. */
    public void rewrite(TurnRecords.Handle handle, Map<String, Object> body) {
        turnRecords.rewrite(handle, json(body));
    }

    /** 가장 늦게 조립된 시도의 기록. 기록 이전의 turn, 조립까지 못 온 turn 이면 empty. */
    public Optional<Assembly> latest(String workflowId) {
        TurnRecords.Body latest = turnRecords.latest(workflowId, TurnRecords.Kind.ASSEMBLY).orElse(null);
        if (latest == null) {
            return Optional.empty();
        }
        LocalDateTime recordedAt = latest.entry().recordedAt();
        if (latest.text() == null) {
            return Optional.of(new Assembly(null, recordedAt, false));
        }
        try {
            JsonNode body = JsonMappers.DEFAULT.readTree(latest.text());
            return Optional.of(new Assembly(body, recordedAt, KNOWN_SCHEMAS.contains(body.path(SCHEMA_FIELD).asInt(-1))));
        } catch (Exception e) {
            log.debug("조립 기록 파싱 실패 (판독 생략) - workflowId={}, msg={}", workflowId, e.toString());
            return Optional.of(new Assembly(null, recordedAt, false));
        }
    }

    /**
     * 가장 늦은 시도의 {@code nodeSkips} — node 종류 이름 → 사유 wire 값, 기록 순서 그대로. 모르는 판이거나 종료 기록까지 못
     * 온 turn 이면 null 이다(빈 map 은 "건너뛴 node 없음" 이다).
     */
    public Map<String, String> latestNodeSkips(String workflowId) {
        Assembly assembly = latest(workflowId).orElse(null);
        if (assembly == null || !assembly.known() || !assembly.body().path("nodeSkips").isObject()) {
            return null;
        }
        Map<String, String> skips = new LinkedHashMap<>();
        assembly.body().path("nodeSkips").fields()
                .forEachRemaining(e -> skips.put(e.getKey(), e.getValue().asText("")));
        return skips;
    }

    /** 가장 늦은 시도가 Effort Preset 으로 node 마다 건 생각 수준. 단계 없이 돌았거나 모르는 판·기록 이전의 turn 이면 null. */
    public List<NodeEffort> latestNodeEfforts(String workflowId) {
        Assembly assembly = latest(workflowId).orElse(null);
        if (assembly == null || !assembly.known() || !assembly.body().path("nodeEfforts").isArray()) {
            return null;
        }
        return NodeEffort.parse(assembly.body().get("nodeEfforts").toString());
    }

    private static String json(Map<String, Object> body) {
        try {
            return JsonMappers.DEFAULT.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("조립 기록 직렬화 실패", e);
        }
    }
}
