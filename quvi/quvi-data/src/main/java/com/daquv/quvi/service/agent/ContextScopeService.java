package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * prompt·response format·custom context 의 {@code agentTypes} 와 custom context 가 실릴 node — <b>version 에
 * 하나, 이름이 키</b>. 배선이라 node 배선과 같이 branch 에서 고치고 PR 로 main 에 오른다.
 *
 * <p>계약: {@code versionId} 는 non-null. 이름 비교는 대소문자를 가리지 않는다 — 이름의 존재
 * 판정(seed·핸들러 match)이 그렇기 때문이다. 빈 set 은 universal 이고, 키가 없는 것도 universal 로
 * 읽히지만 {@link #seedIfAbsent} 에는 다르다: 빈 set 으로 적힌 이름은 운영자가 그렇게 정한 것이라
 * seed 가 덮지 않는다. 쓰기의 branch 게이트는 호출자가 진다 — 이 저장소는 fork·merge·seed 도 쓴다.
 *
 * <p>캐시하지 않는다 — 이중화 배포에서 다른 인스턴스의 쓰기가 안 보이는 쪽이 조회 한 번보다 비싸다. 쓰기는 version 행을
 * 잠가 같은 version 의 다른 쓰기와 줄을 선다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ContextScopeService {

    private static final TypeReference<Map<String, List<String>>> SHAPE = new TypeReference<>() {};
    private static final TextStoreEntityType STORE = TextStoreEntityType.CONTEXT_SCOPE_VERSION;

    private final TextStoreService textStoreService;
    private final LayerVersionRepository layerVersionRepository;

    /** 이름 → 태그. 키가 없는 이름은 universal 이다. 대소문자 무시 조회용 map 을 돌려준다. */
    @Transactional(readOnly = true)
    public Map<String, Set<AgentType>> scopes(ContextScopeKind kind, Long versionId) {
        return Collections.unmodifiableMap(load(kind, versionId));
    }

    @Transactional(readOnly = true)
    public Set<AgentType> scopeOf(ContextScopeKind kind, Long versionId, String name) {
        return scopeOf(load(kind, versionId), name);
    }

    /** {@link #scopes} 로 한 번 읽은 map 에서 이름을 찾는다 — 목록 조립이 항목마다 조회하지 않게. */
    public static Set<AgentType> scopeOf(Map<String, Set<AgentType>> scopes, String name) {
        Set<AgentType> found = name == null ? null : scopes.get(name);
        return found == null ? EnumSet.noneOf(AgentType.class) : EnumSet.copyOf(found);
    }

    /** 운영자가 보낸 태그 이름 → 태그. null·빈 목록은 universal(빈 set). 모르는 이름은 {@link IllegalArgumentException}. */
    public static Set<AgentType> parseAgentTypes(List<String> values) {
        Set<AgentType> out = EnumSet.noneOf(AgentType.class);
        if (values == null) return out;
        for (String v : values) {
            if (v == null || v.isBlank()) continue;
            out.add(AgentType.valueOf(v));
        }
        return out;
    }

    /** {@code types} 가 null 이거나 비면 universal 로 적는다 — 키를 지우지 않는다(seed 가 다시 채우지 않게). */
    @Transactional
    public void set(ContextScopeKind kind, Long versionId, String name, Collection<AgentType> types) {
        requireName(name);
        // 저장된 map 에서 그 키만 바꾼다 — 읽은 모양(load)으로 다시 적으면 다른 이름의 은퇴한·모르는 값까지 지금
        // 이름으로 고쳐 적혀, 아무도 손대지 않은 이름이 branch ↔ main diff 에 바뀐 것으로 선다. seedIfAbsent 도 같다.
        Map<String, Set<String>> raw = loadRawForWrite(kind, versionId);
        raw.put(name, storedNames(types));
        storeRaw(kind, versionId, raw);
        log.info("[ContextScope] {} {}={} versionId={}", kind, name, raw.get(name), versionId);
    }

    /** @return 적었으면 true. 이미 이름이 있으면(빈 set 이어도) 손대지 않는다. */
    @Transactional
    public boolean seedIfAbsent(ContextScopeKind kind, Long versionId, String name,
                                Collection<AgentType> types) {
        requireName(name);
        Map<String, Set<String>> raw = loadRawForWrite(kind, versionId);
        if (raw.containsKey(name)) return false;
        raw.put(name, storedNames(types));
        storeRaw(kind, versionId, raw);
        return true;
    }

    /** seed 가 적을 이름 중 아직 없는 것이 있는가 — main 에 쓰기 전에 커밋이 필요한지 묻는다. */
    @Transactional(readOnly = true)
    public boolean missingAny(ContextScopeKind kind, Long versionId, Collection<String> names) {
        Map<String, Set<String>> raw = loadRaw(kind, versionId);
        return names.stream().anyMatch(n -> !raw.containsKey(n));
    }

    /** 있는 그대로 통째로 적는다 — 이행·import 처럼 여러 이름을 한 번에 정할 때. */
    @Transactional
    public void replaceAll(ContextScopeKind kind, Long versionId, Map<String, Set<AgentType>> scopes) {
        Map<String, Set<String>> raw = newMap();
        scopes.forEach((name, types) -> raw.put(name, storedNames(types)));
        lockVersion(versionId);
        storeRaw(kind, versionId, raw);
    }

    /**
     * 태그가 {@code AgentType} 이 아닌 종류({@link ContextScopeKind#CUSTOM_CONTEXT_NODES})의 읽기 — 이름 → 값 이름 집합.
     * 저장 모양은 같고 값의 해석만 호출자가 한다.
     */
    @Transactional(readOnly = true)
    public Map<String, Set<String>> names(ContextScopeKind kind, Long versionId) {
        return Collections.unmodifiableMap(loadRaw(kind, versionId));
    }

    /** {@link #names} 의 쓰기. {@code values} 가 null 이거나 비면 빈 집합으로 적는다 — 키를 지우지 않는다. */
    @Transactional
    public void setNames(ContextScopeKind kind, Long versionId, String name, Collection<String> values) {
        requireName(name);
        Map<String, Set<String>> raw = loadRawForWrite(kind, versionId);
        raw.put(name, values == null ? new TreeSet<>() : new TreeSet<>(values));
        storeRaw(kind, versionId, raw);
        log.info("[ContextScope] {} {}={} versionId={}", kind, name, raw.get(name), versionId);
    }

    /** {@link #setNames} 를 여러 이름에 — 한 번 읽고 한 번 적는다. 주지 않은 이름은 그대로 둔다. */
    @Transactional
    public void setNamesAll(ContextScopeKind kind, Long versionId, Map<String, ? extends Collection<String>> byName) {
        if (byName.isEmpty()) return;
        byName.keySet().forEach(ContextScopeService::requireName);
        Map<String, Set<String>> raw = loadRawForWrite(kind, versionId);
        byName.forEach((name, values) -> raw.put(name, values == null ? new TreeSet<>() : new TreeSet<>(values)));
        storeRaw(kind, versionId, raw);
        log.info("[ContextScope] {} {}건 versionId={}", kind, byName.size(), versionId);
    }

    /** 키를 지운다 — 다음 읽기는 그 이름을 기본값으로 본다. merge 가 branch 에서 지운 키를 옮길 때. */
    @Transactional
    public void remove(ContextScopeKind kind, Long versionId, String name) {
        Map<String, Set<String>> raw = loadRawForWrite(kind, versionId);
        if (raw.remove(name) != null) {
            storeRaw(kind, versionId, raw);
        }
    }

    /** 이 version 에 그 종류의 키가 적힌 적이 있는가 — 빈 map 도 "적혔다" 다. */
    @Transactional(readOnly = true)
    public boolean exists(ContextScopeKind kind, Long versionId) {
        requireVersion(versionId);
        return textStoreService.read(STORE, String.valueOf(versionId), kind.field()) != null;
    }

    /** version 복사 — 종류마다 그대로 옮겨 심는다. 적힌 적이 없는 종류는 대상에서도 적힌 적이 없다. */
    @Transactional
    public void copyAll(Long fromVersionId, Long toVersionId) {
        for (ContextScopeKind kind : ContextScopeKind.values()) {
            String json = textStoreService.read(STORE, String.valueOf(fromVersionId), kind.field());
            if (json != null) {
                textStoreService.write(STORE, String.valueOf(toVersionId), kind.field(), json);
            }
        }
    }

    @Transactional
    public void deleteScope(Long versionId) {
        requireVersion(versionId);
        textStoreService.deleteByEntity(STORE, String.valueOf(versionId));
    }

    /** 옛 Universe 단위 저장소의 그 종류 — 이행만 읽는다. 적힌 적이 없으면 null. */
    @Transactional(readOnly = true)
    public String legacyJson(ContextScopeKind kind, Long universeId) {
        return textStoreService.read(TextStoreEntityType.CONTEXT_SCOPE, String.valueOf(universeId), kind.field());
    }

    /** 옛 저장소의 JSON 을 그 version 에 그대로 적는다 — 이미 적힌 종류는 덮지 않는다. */
    @Transactional
    public void adoptLegacy(ContextScopeKind kind, Long versionId, String json) {
        lockVersion(versionId);
        if (textStoreService.existsLocked(STORE, String.valueOf(versionId), kind.field())) return;
        textStoreService.write(STORE, String.valueOf(versionId), kind.field(), json);
    }

    /** 옛 저장소에 그 종류가 적힌 적이 있는가 — 더 옛 구조에서 옛 저장소로 옮기는 이행이 묻는다. */
    @Transactional(readOnly = true)
    public boolean legacyExists(ContextScopeKind kind, Long universeId) {
        return legacyJson(kind, universeId) != null;
    }

    /** 더 옛 구조에서 옮긴 값을 옛 저장소에 적는다 — 그 뒤 version 으로 옮기는 이행이 이어 받는다. */
    @Transactional
    public void legacyReplaceAll(ContextScopeKind kind, Long universeId, Map<String, Set<AgentType>> scopes) {
        Map<String, Set<String>> raw = new LinkedHashMap<>();
        scopes.forEach((name, types) -> raw.put(name, storedNames(types)));
        write(TextStoreEntityType.CONTEXT_SCOPE, String.valueOf(universeId), kind, raw);
    }

    @Transactional
    public void deleteLegacy(Long universeId) {
        textStoreService.deleteByEntity(TextStoreEntityType.CONTEXT_SCOPE, String.valueOf(universeId));
    }

    private Map<String, Set<AgentType>> load(ContextScopeKind kind, Long versionId) {
        Map<String, Set<AgentType>> out = newMap();
        loadRaw(kind, versionId).forEach((name, names) -> {
            Set<AgentType> types = EnumSet.noneOf(AgentType.class);
            // 모르는 이름은 버린다 — 저장된 행을 스치기만 해도 읽기가 터지면 안 된다. 은퇴한 이름은 지금 이름으로 읽는다.
            for (String n : names) {
                types.addAll(AgentType.fromStored(n));
            }
            out.put(name, types);
        });
        return out;
    }

    private Map<String, Set<String>> loadRaw(ContextScopeKind kind, Long versionId) {
        requireVersion(versionId);
        return parse(textStoreService.read(STORE, String.valueOf(versionId), kind.field()),
                "versionId=" + versionId + " kind=" + kind);
    }

    private Map<String, Set<String>> loadRawForWrite(ContextScopeKind kind, Long versionId) {
        lockVersion(versionId);
        // 잠그며 읽는다 — 보통 읽기는 REPEATABLE READ 에서 락을 얻기 전의 스냅숏을 봐, 앞선 쓰기를 모른 채 덮는다.
        return parse(textStoreService.readLocked(STORE, String.valueOf(versionId), kind.field()),
                "versionId=" + versionId + " kind=" + kind);
    }

    // version·종류마다 JSON 하나라, 두 쓰기가 같은 map 을 읽어 각자 한 키를 바꿔 적으면 나중 커밋이 먼저 쓴 키를 지운다.
    // 값이 아직 없으면 잠글 조각이 없으니 version 행을 잠근다.
    private void lockVersion(Long versionId) {
        requireVersion(versionId);
        layerVersionRepository.lockForWiringWrite(versionId);
    }

    /** JSON → 이름 → 값 집합. 비었거나 null 이면 빈 map. */
    static Map<String, Set<String>> parse(String json, String where) {
        Map<String, Set<String>> out = newMap();
        if (json == null || json.isBlank()) return out;
        try {
            Map<String, List<String>> raw = JsonMappers.DEFAULT.readValue(json, SHAPE);
            raw.forEach((name, names) -> {
                Set<String> values = new TreeSet<>();
                if (names != null) {
                    for (String n : names) {
                        if (n != null && !n.isBlank()) values.add(n.trim());
                    }
                }
                out.put(name, values);
            });
        } catch (JsonProcessingException e) {
            // 조용히 빈 map 으로 떨어뜨리면 다음 쓰기가 전부를 지운다.
            throw new IllegalStateException("context scope JSON 파싱 실패: " + where + " — " + e.getMessage(), e);
        }
        return out;
    }

    private static Set<String> storedNames(Collection<AgentType> types) {
        Set<String> out = new TreeSet<>();
        if (types != null) {
            types.forEach(t -> out.add(t.name()));
        }
        return out;
    }

    private void storeRaw(ContextScopeKind kind, Long versionId, Map<String, Set<String>> scopes) {
        write(STORE, String.valueOf(versionId), kind, scopes);
    }

    private void write(TextStoreEntityType entityType, String entityId, ContextScopeKind kind,
                       Map<String, Set<String>> scopes) {
        Map<String, List<String>> raw = new LinkedHashMap<>();
        scopes.forEach((name, values) -> raw.put(name, values.stream().sorted().toList()));
        try {
            textStoreService.write(entityType, entityId, kind.field(), JsonMappers.DEFAULT.writeValueAsString(raw));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("context scope JSON 직렬화 실패: " + e.getMessage(), e);
        }
    }

    private static <V> Map<String, V> newMap() {
        return new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    }

    private static void requireVersion(Long versionId) {
        if (versionId == null) {
            throw new IllegalArgumentException("agentTypes 는 version 의 값이다 — versionId 가 필요하다.");
        }
    }

    private static void requireName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("agentTypes 를 적을 이름이 비어 있다.");
        }
    }
}
