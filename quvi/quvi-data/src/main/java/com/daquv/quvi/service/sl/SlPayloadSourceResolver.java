package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.util.DbSourceDisplay;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * export payload 가 밝힌 소스 좌표와 대상 Universe 의 binding 을 잇는다.
 *
 * <p><b>계약</b>: 짝짓기는 좌표가 완전히 일치할 때만 자동이다. 근사 매칭은 하지 않는다 —
 * 배포를 넘는 이동에서는 주소가 으레 다르고, "비슷한 소스" 에 붙는 것이 이 층이 막으려는 사고
 * 그 자체다. 맞는 게 없거나 둘 이상 맞으면 미해결로 두고 운영자가 짝짓게 한다.
 *
 * <p><b>계약</b>: 파일에 싣는 것은 좌표이지 {@link DbSourceDisplay} 의 한 줄이 아니다.
 * 그 줄은 카탈로그 전체를 놓고 내린 중복 해소 판정이라 무관한 연결이 하나 늘면 문자열이 변한다.
 * 라벨은 사람에게 보일 때 그 자리에서 다시 조합한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlPayloadSourceResolver {

    /** payload 의 소스 목록 키. */
    public static final String SOURCES_KEY = "sources";
    /** semantic table 이 소스를 지목하는 키. */
    public static final String SOURCE_REF_KEY = "sourceRef";
    /** 요청 본문이 운영자의 짝짓기를 싣는 키 — export 는 이 키를 쓰지 않는다. */
    public static final String SOURCE_MAPPING_KEY = "sourceMapping";

    private final UniverseService universeService;
    private final DbSourceService dbConnectionService;

    /** 파일이 밝힌 소스 하나. {@code ref} 는 그 파일 안에서만 뜻이 있는 손잡이다. */
    public record PayloadSource(String ref, DbSourceDisplay.Coordinate coordinate) {
    }

    /**
     * 짝짓기 제안 한 줄 — 화면이 그대로 그린다.
     *
     * @param universeSourceId 자동으로 정해졌으면 그 binding, 아니면 {@code null}(운영자가 고를 자리)
     */
    public record SourceProposal(String ref, String label, Long dbConnectionId, Long universeSourceId) {
    }

    /**
     * @param bindingByRef   ref → binding. 미해결 ref 는 없다
     * @param unresolved     짝을 못 지은 ref
     * @param declared       payload 가 소스를 밝혔나 — 안 밝힌 옛 파일과 구분한다
     */
    public record Resolution(Map<String, Long> bindingByRef, List<String> unresolved, boolean declared) {

        public boolean complete() {
            return unresolved.isEmpty();
        }

        /** 이 payload 가 덮는다고 선언한 binding 들. */
        public Set<Long> coveredBindings() {
            return new LinkedHashSet<>(bindingByRef.values());
        }
    }

    @SuppressWarnings("unchecked")
    public List<PayloadSource> read(Map<String, Object> payload) {
        if (payload == null) return List.of();
        Object raw = payload.get(SOURCES_KEY);
        if (!(raw instanceof List<?> list)) return List.of();
        List<PayloadSource> sources = new ArrayList<>();
        int index = 0;
        for (Object item : list) {
            index++;
            if (!(item instanceof Map<?, ?> map)) continue;
            Map<String, Object> m = (Map<String, Object>) map;
            String ref = asString(m.get("ref"));
            sources.add(new PayloadSource(
                    ref == null ? "s" + index : ref,
                    new DbSourceDisplay.Coordinate(
                            parseDbType(asString(m.get("dbType"))),
                            asString(m.get("host")),
                            asInteger(m.get("port")),
                            asString(m.get("databaseName")),
                            asString(m.get("sid")),
                            asString(m.get("schemaName")))));
        }
        return sources;
    }

    /** export 가 싣는 소스 블록 — 좌표 그대로. */
    public List<Map<String, Object>> describe(Map<Long, String> refByBinding) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        for (Map.Entry<Long, String> entry : refByBinding.entrySet()) {
            DbSource conn = universeService.dbConnectionForBinding(entry.getKey()).orElse(null);
            if (conn == null) continue;
            Map<String, Object> block = new LinkedHashMap<>();
            block.put("ref", entry.getValue());
            block.put("dbType", conn.getDbType() == null ? null : conn.getDbType().name());
            block.put("host", conn.getHost());
            block.put("port", conn.getPort());
            block.put("databaseName", conn.getDatabaseName());
            block.put("sid", conn.getSid());
            block.put("schemaName", conn.getSchemaName());
            blocks.add(block);
        }
        return blocks;
    }

    /**
     * @param overrides 운영자가 지목한 ref → dbConnectionId. 그 Universe 가 안 묶은 연결은 무시한다
     */
    public Resolution resolve(Long universeId, List<PayloadSource> sources, Map<String, Long> overrides) {
        if (sources.isEmpty()) {
            return new Resolution(Map.of(), List.of(), false);
        }
        List<Long> connectionIds = universeService.dbSourceIdsOf(universeId);
        Map<String, Long> bindingByRef = new LinkedHashMap<>();
        List<String> unresolved = new ArrayList<>();

        for (PayloadSource source : sources) {
            Long connectionId = overrides == null ? null : overrides.get(source.ref());
            if (connectionId == null) {
                connectionId = soleCoordinateMatch(connectionIds, source.coordinate());
            }
            Long binding = universeService.universeSourceIdFor(universeId, connectionId);
            if (binding == null) {
                unresolved.add(source.ref());
            } else {
                bindingByRef.put(source.ref(), binding);
            }
        }
        return new Resolution(bindingByRef, unresolved, true);
    }

    /** 가져오기 화면이 짝짓기 칸을 그리기 위해 읽는 제안. */
    public List<SourceProposal> propose(Long universeId, Map<String, Object> payload) {
        List<PayloadSource> sources = read(payload);
        List<Long> connectionIds = universeService.dbSourceIdsOf(universeId);
        List<String> labels = DbSourceDisplay.labels(sources.stream().map(PayloadSource::coordinate).toList());
        List<SourceProposal> proposals = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            PayloadSource source = sources.get(i);
            Long connectionId = soleCoordinateMatch(connectionIds, source.coordinate());
            proposals.add(new SourceProposal(source.ref(), labels.get(i), connectionId,
                    universeService.universeSourceIdFor(universeId, connectionId)));
        }
        return proposals;
    }

    /** 요청 본문이 실은 짝짓기. 값이 숫자로 안 읽히면 그 줄은 없는 것으로 본다. */
    @SuppressWarnings("unchecked")
    public Map<String, Long> readOverrides(Map<String, Object> payload) {
        if (payload == null) return Map.of();
        Object raw = payload.get(SOURCE_MAPPING_KEY);
        if (!(raw instanceof Map<?, ?> map)) return Map.of();
        Map<String, Long> overrides = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : ((Map<String, Object>) map).entrySet()) {
            Long connectionId = asLong(entry.getValue());
            if (connectionId != null) overrides.put(entry.getKey(), connectionId);
        }
        return overrides;
    }

    /** 좌표가 그대로 맞는 연결이 <b>정확히 하나</b>일 때만 그것. 둘 이상이면 가를 근거가 없다. */
    private Long soleCoordinateMatch(List<Long> connectionIds, DbSourceDisplay.Coordinate coordinate) {
        Long hit = null;
        for (Long connectionId : connectionIds) {
            DbSource conn = dbConnectionService.findById(connectionId).orElse(null);
            if (conn == null) continue;
            if (!sameCoordinate(DbSourceService.coordinateOf(conn), coordinate)) continue;
            if (hit != null) return null;
            hit = connectionId;
        }
        return hit;
    }

    static boolean sameCoordinate(DbSourceDisplay.Coordinate a, DbSourceDisplay.Coordinate b) {
        if (a == null || b == null) return false;
        return a.dbType() == b.dbType()
                && Objects.equals(a.port(), b.port())
                && sameText(a.host(), b.host())
                && sameText(a.databaseName(), b.databaseName())
                && sameText(a.sid(), b.sid())
                && sameText(a.schemaName(), b.schemaName());
    }

    /** 빈 슬롯과 없는 슬롯은 같은 것으로 본다 — 좌표는 값이 없으면 없는 것이다. */
    private static boolean sameText(String a, String b) {
        String x = a == null ? "" : a.trim();
        String y = b == null ? "" : b.trim();
        return x.equalsIgnoreCase(y);
    }

    private static DbType parseDbType(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return DbType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.warn("[sl-import] 모르는 dbType 좌표 — raw={}", raw);
            return null;
        }
    }

    private static String asString(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static Integer asInteger(Object v) {
        Long value = asLong(v);
        return value == null ? null : value.intValue();
    }

    private static Long asLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v == null) return null;
        try {
            return Long.parseLong(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
