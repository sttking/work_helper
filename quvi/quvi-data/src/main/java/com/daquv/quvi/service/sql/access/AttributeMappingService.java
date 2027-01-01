package com.daquv.quvi.service.sql.access;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.daquv.quvi.dto.attribute.AttributeMappingDto;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.VersionItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.checkpoint.VersionState;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.util.Strings;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 속성 이름 매핑 — 배포 전체에 한 칸이다. 범위(Universe)로 나뉘지 않는다(IdP 가 배포마다 하나다).
 *
 * <p>Universe 설정의 배포 행 {@code attribute_mapping} 컬럼에 JSON 한 칸으로 둔다. IdP 속성 몇 줄이라 칸을 넘는 매핑은 저장
 * 전에 거부한다.
 *
 * <p><b>겹침은 저장 시점에 거부한다.</b> 정규화 후 두 항목이 한 키로 접히면 런타임에 어느 쪽이
 * 이길지가 생기는데, 이 domain 에서 틀리는 방향은 <b>더 많이 보이는</b> 쪽일 수 있다. 한 IdP 가 같은
 * 속성을 두 표기로 보낼 이유가 없으므로 겹침은 설정 오류의 신호이고, 여기서 막으면 운영자가 화면에서
 * 바로 안다.
 *
 * <p><b>읽기는 요청마다 돈다.</b> 그래서 한 벌을 메모리에 들고, 저장한 instance 는 커밋에 버리고 다른 instance 는
 * {@link #CACHE_MILLIS} 안에 다시 읽는다 — 요청마다 DB 를 한 번 더 보게 하면 매핑을 안 쓰는 배포까지 비용을 문다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AttributeMappingService {

    static final long CACHE_MILLIS = 30_000;
    public static final int MAX_JSON_BYTES = 4000;

    private final UniverseConfigRepository universeConfigRepository;
    private final ObjectMapper objectMapper;
    private final CheckpointVersionService versions;
    private final NamedLock namedLock;

    private record Cached(AttributeMappingDto mapping, long loadedAtNanos) {
    }

    /** {@code null} = 아직 안 읽음. 저장의 커밋이 이것을 비운다. */
    private volatile Cached cached;

    // 테스트가 TTL 만료를 기다리지 않고 시계를 앞당기는 자리 — final 로 묶으면 그 테스트가 TTL 만큼 잔다.
    LongSupplier nanoClock = System::nanoTime;

    // 비울 때마다 오른다. 읽기가 시작할 때 본 값과 다르면 그 사이 저장이 커밋된 것이니 읽은 것을 캐시하지 않는다.
    private long invalidations;

    @Transactional(readOnly = true)
    public AttributeMappingDto current() {
        Cached hit = cached;
        long now = nanoClock.getAsLong();
        // 다른 instance 의 저장은 이 instance 의 캐시를 비우지 못한다 — 나이로 버려야 옛 매핑이 재기동까지 남지 않는다.
        if (hit != null && now - hit.loadedAtNanos() < TimeUnit.MILLISECONDS.toNanos(CACHE_MILLIS)) {
            return hit.mapping();
        }
        long seen;
        synchronized (this) {
            seen = invalidations;
        }
        AttributeMappingDto loaded = load();
        synchronized (this) {
            if (invalidations == seen) {
                cached = new Cached(loaded, now);
            }
        }
        return loaded;
    }

    // 커밋 전에 비우면 그 사이 들어온 읽기가 아직 커밋 안 된 옛 값을 다시 캐시하고, 그 값은 다음 저장까지 남는다.
    private void invalidateAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    invalidate();
                }
            });
        } else {
            invalidate();
        }
    }

    private synchronized void invalidate() {
        invalidations++;
        cached = null;
    }

    private AttributeMappingDto load() {
        String json = universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID)
                .map(UniverseConfig::getAttributeMapping).orElse(null);
        if (json == null || json.isBlank()) {
            return new AttributeMappingDto(List.of());
        }
        try {
            return objectMapper.readValue(json, AttributeMappingDto.class);
        } catch (JsonProcessingException e) {
            // 읽을 수 없는 칸 때문에 모든 요청이 죽으면 안 된다 — 매핑이 없는 것으로 친다.
            // 매핑이 없으면 이름은 표기 정규화만으로 맞춰지고, 안 맞으면 fail-closed 다.
            log.warn("[AttributeMapping] 저장된 매핑을 읽을 수 없어 무시한다", e);
            return new AttributeMappingDto(List.of());
        }
    }

    @Transactional
    public AttributeMappingDto save(AttributeMappingDto dto) {
        // 한 칸을 통째로 다시 쓴다 — 울타리 뒤에서 읽어야 다른 instance 의 저장을 덮지 않고, Version 의 이전 상태가 실제 이전이다.
        namedLock.fence(SchedulerLock.LOCK_ATTRIBUTE_MAPPING);
        AttributeMappingDto previous = load();
        List<AttributeMappingDto.Entry> given = dto != null ? dto.entries() : List.of();
        List<AttributeMappingDto.Entry> folded = new ArrayList<>(given.size());
        Set<String> seenSources = new LinkedHashSet<>();
        Set<String> seenNames = new LinkedHashSet<>();
        for (AttributeMappingDto.Entry entry : given) {
            String source = Strings.stripToNull(entry.source());
            String name = entry.name() == null ? null : Strings.stripToNull(camelCase(entry.name()));
            if (source == null || name == null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "속성 이름 매핑에는 받는 이름과 쓸 이름이 둘 다 있어야 합니다.");
            }
            if (!seenSources.add(RequestAttributes.normalize(source))) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "받는 이름이 겹칩니다(표기 차이는 같은 이름으로 봅니다): " + source);
            }
            if (!seenNames.add(RequestAttributes.normalize(name))) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "쓸 이름이 겹칩니다(표기 차이는 같은 이름으로 봅니다): " + name);
            }
            folded.add(new AttributeMappingDto.Entry(entry.source(), name, entry.list()));
        }
        AttributeMappingDto incoming = new AttributeMappingDto(folded);
        String json;
        try {
            json = incoming.entries().isEmpty() ? null : objectMapper.writeValueAsString(incoming);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("속성 이름 매핑 직렬화 실패", e);
        }
        if (json != null && Utf8Text.exceedsBytes(json, MAX_JSON_BYTES)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "속성 이름 매핑이 너무 깁니다. 항목 수나 이름을 줄여 주세요.");
        }
        universeConfigRepository.editRow(UniverseConfig.DEPLOYMENT_ROW_ID, row -> row.setAttributeMapping(json));
        invalidateAfterCommit();
        recordChanges(previous, incoming);
        return incoming;
    }

    // 받는 이름은 IdP 가 정한 것이라 적힌 그대로 둔다(URI 모양 claim 이름도 있다). 접어도 정규화 키는 그대로다 —
    // 구분자만 떼고 글자는 대소문자만 바뀌므로 규칙·실려 온 이름과의 비교 결과가 달라지지 않는다.
    private static String camelCase(String name) {
        StringBuilder out = new StringBuilder(name.length());
        int i = 0;
        while (i < name.length()) {
            if (!Character.isLetterOrDigit(name.charAt(i))) {
                i++;
                continue;
            }
            int end = i;
            while (end < name.length() && Character.isLetterOrDigit(name.charAt(end))) {
                end++;
            }
            String word = name.substring(i, end);
            // 전부 대문자인 조각(DEPT, ID)은 한 단어로 읽는다 — 그대로 두면 DEPT_CD 가 dEPTCD 가 된다.
            if (word.equals(word.toUpperCase(Locale.ROOT))) {
                word = word.toLowerCase(Locale.ROOT);
            }
            out.append(out.isEmpty()
                    ? word.substring(0, 1).toLowerCase(Locale.ROOT)
                    : word.substring(0, 1).toUpperCase(Locale.ROOT));
            out.append(word, 1, word.length());
            i = end;
        }
        return out.toString();
    }

    /**
     * 받는 이름이 같은(표기 무시) 항목을 이 항목으로 바꾸고, 없으면 덧붙인다 — 나머지 항목은 그대로다. 겹침 검사는
     * {@link #save} 가 그대로 한다.
     */
    @Transactional
    public AttributeMappingDto putEntry(AttributeMappingDto.Entry entry) {
        namedLock.fence(SchedulerLock.LOCK_ATTRIBUTE_MAPPING);
        String key = RequestAttributes.normalize(entry.source());
        List<AttributeMappingDto.Entry> entries = new ArrayList<>();
        boolean replaced = false;
        for (AttributeMappingDto.Entry existing : load().entries()) {
            if (!replaced && key.equals(RequestAttributes.normalize(existing.source()))) {
                entries.add(entry);
                replaced = true;
            } else {
                entries.add(existing);
            }
        }
        if (!replaced) {
            entries.add(entry);
        }
        return save(new AttributeMappingDto(entries));
    }

    /** Resources Version 에서 이 항목을 가리키는 key — 받는 이름의 표기 차이는 같은 항목이다. */
    public static String versionKey(String source) {
        return "attribute:" + RequestAttributes.normalize(source);
    }

    // 매핑은 한 칸이지만 항목은 받는 이름 하나다 — 되돌리기가 항목 하나씩이어야 무관한 이름이 함께 돌아가지 않는다.
    private void recordChanges(AttributeMappingDto before, AttributeMappingDto after) {
        Map<String, AttributeMappingDto.Entry> beforeByKey = byKey(before);
        Map<String, AttributeMappingDto.Entry> afterByKey = byKey(after);
        Set<String> keys = new TreeSet<>(beforeByKey.keySet());
        keys.addAll(afterByKey.keySet());
        for (String key : keys) {
            AttributeMappingDto.Entry was = beforeByKey.get(key);
            AttributeMappingDto.Entry now = afterByKey.get(key);
            String label = (now != null ? now : was).source().strip();
            versions.record(VersionItem.of(VersionItemKind.ATTRIBUTE_MAPPING, key, label),
                    stateOf(was), stateOf(now));
        }
    }

    private static Map<String, AttributeMappingDto.Entry> byKey(AttributeMappingDto dto) {
        Map<String, AttributeMappingDto.Entry> out = new LinkedHashMap<>();
        for (AttributeMappingDto.Entry entry : dto.entries()) {
            if (entry.source() != null) {
                out.put(versionKey(entry.source()), entry);
            }
        }
        return out;
    }

    private static Map<String, Object> stateOf(AttributeMappingDto.Entry entry) {
        return entry == null ? null : VersionState.of("attributeSource", entry.source().strip(),
                "attributeName", entry.name() == null ? null : entry.name().strip(), "multiValued", entry.list());
    }

    /**
     * 실려 온 이름을 매핑된 이름으로 바꾼다. 매핑에 없는 이름은 <b>그대로 통과</b>한다 — 제품이
     * 이름을 예약하지 않으므로 운영자가 쓰는 이름을 여기서 고를 이유가 없다.
     */
    public Map<String, Object> applyNames(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        AttributeMappingDto mapping = current();
        if (mapping.entries().isEmpty()) {
            return raw;
        }
        Map<String, String> bySource = new LinkedHashMap<>();
        for (AttributeMappingDto.Entry entry : mapping.entries()) {
            bySource.put(RequestAttributes.normalize(entry.source()), entry.name());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        Set<String> collided = new HashSet<>();
        for (Map.Entry<String, Object> attribute : raw.entrySet()) {
            String renamed = bySource.get(RequestAttributes.normalize(attribute.getKey()));
            String name = renamed != null ? renamed : attribute.getKey();
            // 바꾼 이름이 같은 요청의 다른 이름과 겹치면 둘 다 버린다 — 덮어쓰면 실려 온 순서가 우선순위가 된다.
            if (collided.contains(name)) {
                continue;
            }
            if (out.containsKey(name)) {
                out.remove(name);
                collided.add(name);
                continue;
            }
            out.put(name, attribute.getValue());
        }
        return out;
    }

    /** 이 이름이 목록값으로 표시돼 있는가 — 규칙 등록 검증이 {@code =} 자리를 막는 데 쓴다. */
    public boolean isList(String name) {
        String key = RequestAttributes.normalize(name);
        for (AttributeMappingDto.Entry entry : current().entries()) {
            if (key.equals(RequestAttributes.normalize(entry.name())) && entry.list()) {
                return true;
            }
        }
        return false;
    }
}
