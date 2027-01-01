package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.codemapping.CodeValueDto;
import com.daquv.quvi.dto.codemapping.CodeValuePageDto;
import com.daquv.quvi.entity.CodeAutoValue;
import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.repository.CodeAutoValueQueryRepository;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.InListChunks;
import com.daquv.quvi.util.ListSort;
import com.daquv.quvi.util.PageBounds;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Code Mapping 의 값을 읽는 단일 자리 — version 의 수기 값과 version 들이 함께 쓰는 수집 값을 합친다.
 *
 * <p>계약: <b>수기 값이 같은 이름의 수집 값을 가린다 — 읽을 때.</b> 어느 쓰기도 수집 값을 지우지 않는다. 지우면
 * branch 의 수기 등록이 main 이 읽는 수집 행을 지우는 축 교차 쓰기가 된다. 공존을 읽기에서 접어야 forward map 이
 * {@code 이름 → [코드A, 코드B]} 로 벌어지지 않는다.
 */
@Service
@RequiredArgsConstructor
public class CodeAutoValueStore {

    public static final String MANUAL = "manual";
    public static final String AUTO = "auto";

    private static final String SORT_CODE = "code";

    public static final ListSort<ListSort.Property> VALUE_SORT = ListSort.of("name", Sort.Direction.ASC, Map.of(
            "name", ListSort.Property.of("name", "codeValue"),
            SORT_CODE, ListSort.Property.of("codeValue", "name")));

    private final CodeValueRepository codeValueRepository;
    private final CodeCollectionRepository codeCollectionRepository;
    private final CodeAutoValueRepository codeAutoValueRepository;
    private final CodeAutoValueQueryRepository codeAutoValueQueryRepository;
    private final CodeCollectionLog collectionLog;

    /**
     * 수집 한 벌의 key. 쿼리가 비면 null — 직접 입력 mapping 은 수집이 없다.
     *
     * <p>담당자가 key 에 드는 이유: 같은 문장도 누구의 권한으로 나가느냐에 따라 읽히는 행이 다르다.
     * 쿼리 앞뒤 공백만 접는다 — 그 밖의 글자 차이는 다른 문장으로 본다(같은 뜻인지 판정하지 않는다).
     */
    public static String fingerprint(String operatorUserId, String collectionQuery) {
        String query = normalizedQuery(collectionQuery);
        if (query == null) return null;
        String operator = operatorUserId == null ? "" : operatorUserId.trim();
        return Hashes.sha256Hex(operator + "\n" + query);
    }

    /** {@link #fingerprint} 가 보는 쿼리 — 두 쿼리가 같은 수집을 가리키는지는 이 값으로 견준다. 비면 null. */
    public static String normalizedQuery(String collectionQuery) {
        return collectionQuery == null || collectionQuery.isBlank() ? null : collectionQuery.strip();
    }

    public static String fingerprintOf(CodeMapping mapping) {
        return fingerprint(mapping.getCollectionOperatorUserId(), mapping.getCollectionQuery());
    }

    /** mapping id → 그 mapping 의 수집 한 벌. 수집 쿼리가 없거나 아직 한 번도 수집하지 않은 mapping 은 없다. */
    @Transactional(readOnly = true)
    public Map<Long, CodeCollection> collectionsOf(List<CodeMapping> mappings) {
        Map<Long, CodeCollection> result = new HashMap<>();
        Map<Long, List<CodeMapping>> byUniverse = mappings.stream()
                .filter(m -> m.getUniverseId() != null && fingerprintOf(m) != null)
                .collect(Collectors.groupingBy(CodeMapping::getUniverseId));
        for (Map.Entry<Long, List<CodeMapping>> e : byUniverse.entrySet()) {
            Set<String> fingerprints = e.getValue().stream()
                    .map(CodeAutoValueStore::fingerprintOf).collect(Collectors.toCollection(LinkedHashSet::new));
            Map<String, CodeCollection> byFingerprint = InListChunks.query(fingerprints,
                            chunk -> codeCollectionRepository.findByUniverseIdAndQueryFingerprintIn(e.getKey(), chunk))
                    .stream()
                    .collect(Collectors.toMap(CodeCollection::getQueryFingerprint, c -> c, (a, b) -> a));
            for (CodeMapping m : e.getValue()) {
                CodeCollection c = byFingerprint.get(fingerprintOf(m));
                if (c != null) result.put(m.getId(), c);
            }
        }
        return result;
    }

    /** mapping id → 그 mapping 이 지금 쓰는 값(수기 + 가려지지 않은 수집), 이름순. */
    @Transactional(readOnly = true)
    public Map<Long, List<CodeValueDto>> effectiveValues(List<CodeMapping> mappings) {
        return values(mappings, false);
    }

    /** {@link #effectiveValues(CodeMapping)} 에 가려진 수집 값을 {@code shadowed=true} 로 더한 것 — 화면용. */
    @Transactional(readOnly = true)
    public List<CodeValueDto> valuesWithShadowed(CodeMapping mapping) {
        return values(List.of(mapping), true).getOrDefault(mapping.getId(), List.of());
    }

    private Map<Long, List<CodeValueDto>> values(List<CodeMapping> mappings, boolean withShadowed) {
        if (mappings.isEmpty()) return Map.of();
        List<Long> mappingIds = mappings.stream().map(CodeMapping::getId).toList();
        Map<Long, List<CodeValue>> manualByMapping = InListChunks
                .query(mappingIds, codeValueRepository::findByCodeMappingIdIn).stream()
                .collect(Collectors.groupingBy(CodeValue::getCodeMappingId));

        Map<Long, CodeCollection> collections = collectionsOf(mappings);
        Set<Long> collectionIds = collections.values().stream().map(CodeCollection::getId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, List<CodeAutoValue>> autoByCollection = collectionIds.isEmpty() ? Map.of()
                : InListChunks.query(collectionIds, codeAutoValueRepository::findByCollectionIdIn).stream()
                        .collect(Collectors.groupingBy(CodeAutoValue::getCollectionId));

        Map<Long, List<CodeValueDto>> result = new LinkedHashMap<>();
        for (CodeMapping mapping : mappings) {
            CodeCollection collection = collections.get(mapping.getId());
            List<CodeAutoValue> auto = collection == null ? List.of()
                    : autoByCollection.getOrDefault(collection.getId(), List.of());
            result.put(mapping.getId(), merge(mapping.getId(),
                    manualByMapping.getOrDefault(mapping.getId(), List.of()), auto, withShadowed));
        }
        return result;
    }

    /**
     * 값 화면의 한 페이지 — 가려진 수집 값도 {@code shadowed=true} 로 싣는다. 직접 입력 값이 앞에, 수집 값이 뒤에 선다.
     *
     * <p>계약: {@code source} 는 {@link #MANUAL}·{@link #AUTO} 이거나 null(둘 다). {@code query} 는 이름·코드에 든 글자를
     * 대소문자 없이 찾는다. {@code page} 는 0부터.
     */
    @Transactional(readOnly = true)
    public CodeValuePageDto valuePage(CodeMapping mapping, String query, String source, int page, int size) {
        return valuePage(mapping, query, source, null, page, size);
    }

    /** {@code sort} 는 요청에 실려 온 {@code 열,방향} 그대로다 — 모르는 값은 이름순. 정렬은 두 묶음 안에서 각자 건다. */
    @Transactional(readOnly = true)
    public CodeValuePageDto valuePage(CodeMapping mapping, String query, String source, String sort,
                                      int page, int size) {
        ListSort.Resolved<ListSort.Property> resolved = VALUE_SORT.resolve(sort);
        // 직접 입력 값은 사람이 하나씩 넣은 것이라 적다 — 통째로 읽어 앞에 세우고, 수십만이 될 수 있는 수집 값만 DB 가 자른다.
        // 둘을 이름순으로 섞지 않는 것은 그러려면 DB 정렬(collation)과 Java 정렬이 같아야 해서다 — DBMS 마다 다르다.
        String q = query == null || query.isBlank() ? null : query.strip().toLowerCase(Locale.ROOT);
        List<CodeValue> manualAll = codeValueRepository.findByCodeMappingIdOrderByName(mapping.getId());
        Map<String, String> manualCodeByName = new LinkedHashMap<>();
        manualAll.forEach(v -> manualCodeByName.putIfAbsent(v.getName(), v.getCodeValue()));

        List<CodeValueDto> manual = AUTO.equals(source) ? List.of()
                : merge(mapping.getId(), manualAll.stream().filter(v -> matches(v.getName(), v.getCodeValue(), q)).toList(),
                        List.of());
        if (!resolved.isDefault()) {
            manual = new ArrayList<>(manual);
            manual.sort(manualOrder(resolved));
        }
        CodeCollection collection = collectionsOf(List.of(mapping)).get(mapping.getId());
        long autoTotal = collection == null || MANUAL.equals(source) ? 0
                : codeAutoValueQueryRepository.count(collection.getId(), q);

        int from = PageBounds.offset(page, size);
        List<CodeValueDto> items = new ArrayList<>(size);
        if (from < manual.size()) {
            items.addAll(manual.subList(from, Math.min(manual.size(), from + size)));
        }
        int autoLimit = size - items.size();
        if (autoLimit > 0 && autoTotal > 0) {
            int autoOffset = Math.max(0, from - manual.size());
            for (CodeAutoValue v : codeAutoValueQueryRepository.find(collection.getId(), q, resolved, autoOffset,
                    autoLimit)) {
                String shadowedBy = manualCodeByName.get(v.getName());
                boolean shadowed = manualCodeByName.containsKey(v.getName());
                items.add(CodeValueDto.builder()
                        .id(v.getId()).codeMappingId(mapping.getId())
                        .name(v.getName()).codeValue(v.getCodeValue()).source(AUTO)
                        .shadowed(shadowed ? Boolean.TRUE : null)
                        .shadowedBy(shadowed ? shadowedBy : null)
                        .createdAt(v.getCreatedAt()).updatedAt(v.getCreatedAt())
                        .build());
            }
        }

        long autoAll = collection == null ? 0 : codeAutoValueRepository.countByCollectionId(collection.getId());
        long shadowedAll = collection == null ? 0 : InListChunks.query(manualCodeByName.keySet(),
                        chunk -> List.of(codeAutoValueQueryRepository.countNamed(collection.getId(), chunk)))
                .stream().mapToLong(Long::longValue).sum();
        return CodeValuePageDto.builder()
                .items(items)
                .total(manual.size() + autoTotal)
                .page(page)
                .size(size)
                .liveCount(manualAll.size() + autoAll - shadowedAll)
                .manualCount(manualAll.size())
                .sort(resolved.param())
                .build();
    }

    // 직접 입력 값의 순서 — 수집 값 질의(VALUE_SORT 의 속성 순서)와 같은 열을 같은 차례로 본다.
    private static Comparator<CodeValueDto> manualOrder(ListSort.Resolved<ListSort.Property> sort) {
        Function<CodeValueDto, Comparable<?>> name = CodeValueDto::getName;
        Function<CodeValueDto, Comparable<?>> code = CodeValueDto::getCodeValue;
        boolean byCode = SORT_CODE.equals(sort.key());
        return ListSort.comparator(new ListSort.Resolved<>(sort.key(), sort.direction(), byCode ? code : name, false),
                byCode ? name : code);
    }

    /** 계약: {@code query} 는 소문자로 접은 값이거나 null(모두 맞음). */
    static boolean matches(String name, String codeValue, String query) {
        return query == null
                || (name != null && name.toLowerCase(Locale.ROOT).contains(query))
                || (codeValue != null && codeValue.toLowerCase(Locale.ROOT).contains(query));
    }

    @Transactional(readOnly = true)
    public List<CodeValueDto> effectiveValues(CodeMapping mapping) {
        return effectiveValues(List.of(mapping)).getOrDefault(mapping.getId(), List.of());
    }

    /** {@link #effectiveValues} 의 건수 — 직접 입력 값 수와, 가려지지 않은 수집 값 수. */
    public record ValueCounts(long manual, long auto) {
        public long total() {
            return manual + auto;
        }
    }

    /**
     * mapping id → {@link #effectiveValues} 의 건수. 목록처럼 개수만 쓰는 자리용 — 수집 값은 행을 읽지 않고 DB 가 센다
     * (한 수집이 수십만 행일 수 있다). 모든 mapping 이 결과에 든다.
     */
    @Transactional(readOnly = true)
    public Map<Long, ValueCounts> valueCounts(List<CodeMapping> mappings) {
        if (mappings.isEmpty()) return Map.of();
        List<Long> mappingIds = mappings.stream().map(CodeMapping::getId).toList();
        // 직접 입력 값은 적다 — 가린 수집 값을 세는 데 이름이 들어 통째로 읽는다.
        Map<Long, List<CodeValue>> manualByMapping = InListChunks
                .query(mappingIds, codeValueRepository::findByCodeMappingIdIn).stream()
                .collect(Collectors.groupingBy(CodeValue::getCodeMappingId));

        Map<Long, CodeCollection> collections = collectionsOf(mappings);
        Set<Long> collectionIds = collections.values().stream().map(CodeCollection::getId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, Long> autoByCollection = InListChunks
                .query(collectionIds, codeAutoValueQueryRepository::countByCollection).stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

        Map<Long, ValueCounts> result = new LinkedHashMap<>();
        for (CodeMapping mapping : mappings) {
            List<CodeValue> manual = manualByMapping.getOrDefault(mapping.getId(), List.of());
            CodeCollection collection = collections.get(mapping.getId());
            long auto = 0;
            if (collection != null) {
                Set<String> manualNames = manual.stream().map(CodeValue::getName)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
                long shadowed = InListChunks.query(manualNames,
                                chunk -> List.of(codeAutoValueQueryRepository.countNamed(collection.getId(), chunk)))
                        .stream().mapToLong(Long::longValue).sum();
                auto = autoByCollection.getOrDefault(collection.getId(), 0L) - shadowed;
            }
            result.put(mapping.getId(), new ValueCounts(manual.size(), auto));
        }
        return result;
    }

    /** 이 mapping 의 수집 값 수 — 수기 값이 가린 것도 센다(안내용). */
    @Transactional(readOnly = true)
    public long autoValueCount(CodeMapping mapping) {
        CodeCollection collection = collectionsOf(List.of(mapping)).get(mapping.getId());
        return collection == null ? 0 : codeAutoValueRepository.countByCollectionId(collection.getId());
    }

    /** 그 Universe 의 수집 값 수 — 지금 어느 mapping 도 쓰지 않는 수집 한 벌의 것도 센다. */
    @Transactional(readOnly = true)
    public long countInUniverse(Long universeId) {
        return codeAutoValueRepository.countByCollectionUniverseId(universeId);
    }

    /** 범위 해체 — 수집 한 벌과 그 값을 전부. */
    @Transactional
    public void deleteUniverse(Long universeId) {
        for (CodeCollection collection : codeCollectionRepository.findByUniverseId(universeId)) {
            codeAutoValueRepository.deleteByCollectionId(collection.getId());
            collectionLog.delete(collection.getId());
            codeCollectionRepository.delete(collection);
        }
    }

    static List<CodeValueDto> merge(Long mappingId, List<CodeValue> manual, List<CodeAutoValue> auto) {
        return merge(mappingId, manual, auto, false);
    }

    static List<CodeValueDto> merge(Long mappingId, List<CodeValue> manual, List<CodeAutoValue> auto,
                                    boolean withShadowed) {
        Set<String> manualNames = new HashSet<>();
        List<CodeValueDto> out = new ArrayList<>(manual.size() + auto.size());
        for (CodeValue v : manual) {
            manualNames.add(v.getName());
            out.add(CodeValueDto.builder()
                    .id(v.getId()).codeMappingId(mappingId)
                    .name(v.getName()).codeValue(v.getCodeValue()).source(MANUAL)
                    .createdAt(v.getCreatedAt()).updatedAt(v.getUpdatedAt())
                    .build());
        }
        for (CodeAutoValue v : auto) {
            boolean shadowed = manualNames.contains(v.getName());
            if (shadowed && !withShadowed) continue;
            out.add(CodeValueDto.builder()
                    .id(v.getId()).codeMappingId(mappingId)
                    .name(v.getName()).codeValue(v.getCodeValue()).source(AUTO)
                    .shadowed(shadowed ? Boolean.TRUE : null)
                    .createdAt(v.getCreatedAt()).updatedAt(v.getCreatedAt())
                    .build());
        }
        out.sort(Comparator.comparing(CodeValueDto::getName, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(CodeValueDto::getCodeValue, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(d -> Objects.equals(d.getSource(), AUTO)));
        return out;
    }
}
