package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.codemapping.CandidateTableColumnDto;
import com.daquv.quvi.dto.codemapping.CodeMappingSearchResultDto;
import com.daquv.quvi.dto.codemapping.CodeValueDto;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.VersionCacheTtl;
import com.daquv.quvi.service.sl.columnlabel.ColumnHintResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * versionId 단위 Code Mapping 메모리 캐시.
 *
 * <p>계약: 한 entry 는 그 version 의 mapping 행 + 수기 값과, version 들이 함께 쓰는 수집 값을 합친 것이다.
 * 그래서 무효화 단위가 둘이다 — version 의 정의가 바뀌면 그 versionId 하나, 수집이 바뀌면 그 Universe 의
 * 모든 versionId({@code universeId → Set<versionId>} 역인덱스로 sweep).
 *
 * <p>다른 instance 의 쓰기는 event 로 오지 않는다 — entry 는 {@link VersionCacheTtl} 안에서만 산다.
 *
 * <p>{@code load*} 가 돌려주는 맵은 캐시 인스턴스 자신이고, 안쪽 맵까지 고칠 수 없다 — 요청끼리 공유하므로
 * 내용 변경은 오직 {@link #clearCache} / {@link #clearCacheByUniverse} 로 버리고 다시 빌드하는 경로뿐이다.
 */
@Slf4j
@Service
public class CodeMappingService {

    private final CodeMappingRepository codeMappingRepository;
    private final CodeAutoValueStore codeAutoValueStore;
    private final UniverseService universeService;
    private final LayerVersionRepository layerVersionRepository;
    private final SlVersionService slVersionService;
    private final ColumnHintResolver columnHintResolver;
    // load* 의 cache hit 는 DB 를 읽지 않는다 — 공개 메서드에 @Transactional 을 달면 hit 마다 transaction 을 열고
    // connection 을 빌린다. miss 의 빌드만 이것으로 감싼다(같은 클래스 self-call 이라 private 에 @Transactional 은 안 먹는다).
    private final TransactionTemplate readOnlyTx;

    // 순방향: versionId → Map<columnHint, Map<name, codeValues>> — 코드가 하나인 name 도 원소 하나의 목록이다.
    private final ConcurrentHashMap<Long, Map<String, Map<String, List<String>>>> forwardCache = new ConcurrentHashMap<>();

    // 역방향: versionId → Map<columnHint, Map<codeKey(codeValue), name>>
    private final ConcurrentHashMap<Long, Map<String, Map<String, String>>> reversedCache = new ConcurrentHashMap<>();

    // CodeRetriever: versionId → CodeRetriever (인덱스 빌드 1회)
    private final ConcurrentHashMap<Long, CodeRetriever> retrieverCache = new ConcurrentHashMap<>();

    // 조합 컬럼이 등록된 mapping: versionId → 역방향 사전 키 + 조각들
    private final ConcurrentHashMap<Long, List<CombinedMapping>> combinedCache = new ConcurrentHashMap<>();

    // Universe 단위 sweep용 역인덱스: universeId → Set<versionId>
    private final ConcurrentHashMap<Long, Set<Long>> universeIndex = new ConcurrentHashMap<>();

    private final VersionCacheTtl ttl = new VersionCacheTtl();

    public CodeMappingService(CodeMappingRepository codeMappingRepository, CodeAutoValueStore codeAutoValueStore,
                              UniverseService universeService, LayerVersionRepository layerVersionRepository,
                              SlVersionService slVersionService, ColumnHintResolver columnHintResolver,
                              PlatformTransactionManager transactionManager) {
        this.codeMappingRepository = codeMappingRepository;
        this.codeAutoValueStore = codeAutoValueStore;
        this.universeService = universeService;
        this.layerVersionRepository = layerVersionRepository;
        this.slVersionService = slVersionService;
        this.columnHintResolver = columnHintResolver;
        this.readOnlyTx = new TransactionTemplate(transactionManager);
        this.readOnlyTx.setReadOnly(true);
    }

    public Map<String, Map<String, List<String>>> loadCodeMappingsByVersion(Long versionId) {
        if (versionId == null) {
            throw new IllegalArgumentException("versionId must not be null");
        }
        expireIfStale(versionId);
        return forwardCache.computeIfAbsent(versionId, id -> readOnlyTx.execute(s -> buildAndIndex(id)));
    }

    /** 조합 컬럼이 등록된 mapping 하나 — {@code key} 는 {@link #loadReversedCodeMappingsByVersion} 의 키다. */
    public record CombinedMapping(String key, List<CombinedColumns.Part> parts) {
    }

    /** 그 version 에서 조합 컬럼이 등록된 mapping 들. 반환 목록을 고치지 말 것 — cache 다. */
    public List<CombinedMapping> loadCombinedByVersion(Long versionId) {
        if (versionId == null) {
            throw new IllegalArgumentException("versionId must not be null");
        }
        expireIfStale(versionId);
        return combinedCache.computeIfAbsent(versionId, id -> readOnlyTx.execute(s -> buildCombined(id)));
    }

    public Map<String, Map<String, String>> loadReversedCodeMappingsByVersion(Long versionId) {
        if (versionId == null) {
            throw new IllegalArgumentException("versionId must not be null");
        }
        expireIfStale(versionId);
        return reversedCache.computeIfAbsent(versionId, id -> reverseMapping(loadCodeMappingsByVersion(id)));
    }

    /** {@code RetrieveCodeMapping} 이 사용자 말에 맞는 등록 이름 후보를 찾는 색인. */
    public CodeRetriever loadRetrieverByVersion(Long versionId) {
        if (versionId == null) {
            throw new IllegalArgumentException("versionId must not be null");
        }
        expireIfStale(versionId);
        // bundle 은 slot 을 쥔 compute 안에서 읽는다 — 밖에서 읽으면 그 사이 evict·sweep 가 빈 slot 만 지우고
        // 지나가, 무효화된 bundle 로 만든 index 가 다음 event 까지 남는다. 안에서 읽으면 event 의 remove 가
        // 이 compute 를 기다렸다가 지운다.
        return retrieverCache.computeIfAbsent(versionId, id -> new CodeRetriever(loadCodeMappingsByVersion(id)));
    }

    public void clearCache(Long versionId) {
        if (versionId == null) return;
        // 역인덱스를 먼저 푼다 — 뒤에 풀면 그 사이 lazy 빌드가 다시 등록하고 cache 한 entry 의 등록만 지워져,
        // 이후 Universe sweep 이 그 entry 를 건너뛴다.
        for (Map.Entry<Long, Set<Long>> e : universeIndex.entrySet()) {
            e.getValue().remove(versionId);
        }
        ttl.forget(versionId);
        forwardCache.remove(versionId);
        reversedCache.remove(versionId);
        retrieverCache.remove(versionId);
        combinedCache.remove(versionId);
        log.info("Code Mapping 캐시 무효화: versionId={}", versionId);
    }

    /** 수집처럼 그 Universe 의 모든 version 이 함께 보는 것이 바뀐 뒤에 부른다. */
    public void clearCacheByUniverse(Long universeId) {
        if (universeId == null) return;
        Set<Long> versionIds = universeIndex.remove(universeId);
        if (versionIds == null || versionIds.isEmpty()) {
            return;
        }
        for (Long vid : versionIds) {
            ttl.forget(vid);
            forwardCache.remove(vid);
            reversedCache.remove(vid);
            retrieverCache.remove(vid);
            combinedCache.remove(vid);
        }
        log.info("Code Mapping 캐시 Universe sweep: universeId={}, versions={}",
                universeId, versionIds.size());
    }

    @Transactional(readOnly = true)
    public void eagerLoad(Long versionId) {
        if (versionId == null) return;
        Map<String, Map<String, List<String>>> forward = buildAndIndex(versionId);
        forwardCache.put(versionId, forward);
        reversedCache.put(versionId, reverseMapping(forward));
        ttl.stamp(versionId);
    }

    // ⚠️ @Transactional 을 달지 말 것 — 모든 Universe 가 한 transaction 에 묶이면, 한 Universe 의 실패가 참여 중인
    // transaction 을 rollback-only 로 만들어 아래 catch 를 지나서도 끝의 commit 이 UnexpectedRollbackException 을
    // 던지고 기동이 멈춘다. 지금은 repository·service 호출이 저마다 자기 transaction 에서 끝난다.
    public void eagerLoadAll() {
        int loaded = 0;
        for (Universe universe : universeService.listAll()) {
            Long universeId = universe.getUniverseId();
            if (universeId == null) continue;
            try {
                Long mainVersionId = slVersionService.findMainVersionForUniverse(universeId)
                        .map(LayerVersion::getVersionId)
                        .orElse(null);
                if (mainVersionId == null) {
                    log.debug("Code Mapping eager load 스킵 (main version 없음): universeId={}", universeId);
                    continue;
                }
                eagerLoad(mainVersionId);
                loaded++;
            } catch (Exception e) {
                log.error("Code Mapping eager load 실패: universeId={}", universeId, e);
            }
        }
        log.info("Code Mapping eager load 전체 완료: {}건 (main versionId 기준)", loaded);
    }

    // ==================== Search Test ====================

    /** 계약: {@code versionId} NotNull — 호출자가 명시 resolve 한다(대개 그 mapping 이 속한 version). */
    @Transactional(readOnly = true)
    public List<CodeMappingSearchResultDto> searchTest(Long mappingId, String query, int topN, Long versionId) {
        if (versionId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "versionId는 필수입니다. 호출자가 main 또는 branch versionId를 명시 전달해야 합니다.");
        }
        CodeMapping mapping = codeMappingRepository.findById(mappingId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        CodeRetriever codeRetriever = loadRetrieverByVersion(versionId);

        String userColumnHint = mapping.getColumnHint();
        Map<String, String> columnHintToColumn = resolveColumnHintsToColumns(Set.of(userColumnHint), versionId);
        String key = columnHintToColumn.getOrDefault(userColumnHint, userColumnHint);

        List<CodeRetriever.SearchResult> searchResults =
                codeRetriever.searchTopN(key, query, topN);

        // 화면(web_quvi)이 받는 codeValue 모양은 그대로 둔다 — 코드가 하나면 문자열, 여럿이면 목록.
        return searchResults.stream()
                .map(r -> CodeMappingSearchResultDto.builder()
                        .rank(r.rank())
                        .name(r.name())
                        .codeValue(r.codeValues().size() == 1 ? r.codeValues().get(0) : r.codeValues())
                        .score(r.score())
                        .build())
                .toList();
    }

    // ==================== Agent lookup ====================

    /** 그 version 에 등록된 mapping 들 — columnHint 순. */
    @Transactional(readOnly = true)
    public List<CodeMapping> listMappings(Long versionId) {
        if (versionId == null) {
            return List.of();
        }
        return codeMappingRepository.findByVersionIdOrderByColumnHint(versionId);
    }

    /**
     * 등록 columnHint 로 mapping 하나를 찾는다. 대소문자는 가리지 않는다 — agent 가 SQL 의 컬럼 표기를 그대로
     * 옮겨 넣는다.
     */
    @Transactional(readOnly = true)
    public Optional<CodeMapping> findMapping(Long versionId, String columnHint) {
        if (versionId == null || columnHint == null || columnHint.isBlank()) {
            return Optional.empty();
        }
        String wanted = columnHint.strip();
        return listMappings(versionId).stream()
                .filter(m -> m.getColumnHint() != null && m.getColumnHint().equalsIgnoreCase(wanted))
                .findFirst();
    }

    /** 그 mapping 의 name → codeValues 전부 — 수집값 위에 수기값. */
    @Transactional(readOnly = true)
    public Map<String, List<String>> entriesOf(Long versionId, CodeMapping mapping) {
        return loadCodeMappingsByVersion(versionId).getOrDefault(retrieverKey(mapping), Map.of());
    }

    /** 여러 mapping 의 {@link #entriesOf} — 키는 등록 columnHint. */
    @Transactional(readOnly = true)
    public Map<String, Map<String, List<String>>> entriesByColumnHint(Long versionId, List<CodeMapping> mappings) {
        if (mappings.isEmpty()) {
            return Map.of();
        }
        Map<String, Map<String, List<String>>> forward = loadCodeMappingsByVersion(versionId);
        Map<String, Map<String, List<String>>> out = new LinkedHashMap<>();
        for (CodeMapping m : mappings) {
            out.put(m.getColumnHint(), forward.getOrDefault(retrieverKey(m), Map.of()));
        }
        return out;
    }

    /** {@link #entriesOf} 와 같은 값 위의 유사도 상위 K — 후보를 좁히는 참고일 뿐 같은 대상인지 정하지 않는다. */
    @Transactional(readOnly = true)
    public List<CodeRetriever.SearchResult> search(Long versionId, CodeMapping mapping, String query, int topK) {
        return loadRetrieverByVersion(versionId).searchTopN(retrieverKey(mapping), query, topK);
    }

    // cache·retriever 의 키는 SL 로 풀린 DB column 인데, 풀린 column 은 columnHint 와 같은 문자열이다(풀리지 않으면
    // columnHint 그대로) — 그래서 SL column 전부를 읽는 해석을 tool 호출마다 돌리지 않고 columnHint 를 그대로 쓴다.
    // 해석이 다른 이름을 내게 바뀌면 여기서 그 해석을 version 마다 한 번 cache 해 써야 한다 — 아니면 키가 빗나간다.
    private static String retrieverKey(CodeMapping mapping) {
        return mapping.getColumnHint();
    }

    // ---- private ----

    // 중첩 load(retriever·reversed 의 compute 안에서 forward 를 읽는 경로)는 바깥 진입점이 방금 stamp 를 갱신해 여기서 true 가 되지 않는다.
    private void expireIfStale(Long versionId) {
        if (ttl.renew(versionId)) {
            clearCache(versionId);
            // clearCache 가 renew 의 stamp 까지 지운다 — 다시 찍지 않으면 곧 build 될 entry 는 다음 lookup 때에야
            // stamp 가 찍혀, lookup 사이 공백만큼 수명이 늘어난다.
            ttl.stamp(versionId);
        }
    }

    // 키는 역방향 사전과 같은 규칙으로 잡는다(SL 로 풀리는 columnHint 는 DB column) — 다르면 사전을 못 찾는다.
    private List<CombinedMapping> buildCombined(Long versionId) {
        indexVersion(versionId);
        List<CodeMapping> combined = codeMappingRepository.findByVersionIdOrderByColumnHint(versionId).stream()
                .filter(m -> !CombinedColumns.parse(m.getCombinedColumns()).isEmpty())
                .toList();
        if (combined.isEmpty()) {
            return List.of();
        }
        Set<String> hints = new HashSet<>();
        combined.forEach(m -> hints.add(m.getColumnHint()));
        Map<String, String> hintToColumn = resolveColumnHintsToColumns(hints, versionId);
        List<CombinedMapping> out = new ArrayList<>(combined.size());
        for (CodeMapping m : combined) {
            out.add(new CombinedMapping(hintToColumn.getOrDefault(m.getColumnHint(), m.getColumnHint()),
                    CombinedColumns.parse(m.getCombinedColumns())));
        }
        return List.copyOf(out);
    }

    private Map<String, Map<String, List<String>>> buildAndIndex(Long versionId) {
        // versionId → Universe 가 데이터 조회의 anchor 이자 sweep 역인덱스의 키다 (한 번만 읽는다).
        Long universeId = indexVersion(versionId);
        return unmodifiable(buildForwardMapByVersionId(versionId, universeId));
    }

    // cache 를 채우는 빌드는 모두 이것을 거친다(역방향·retriever 는 forward 를 통해) — 역인덱스에 없는 entry 는
    // Universe sweep 이 닿지 않아 TTL 까지 남는다. 어느 cache 가 먼저 다시 빌드되든 sweep 이 빠지지 않으려면 각 빌드가
    // 스스로 등록해야 한다. 없는 Version 을 빈 결과로 접지 않는다 — "등록된 Code Mapping 없음" 과 구별되지 않아
    // 후보·라벨이 조용히 빠진다. 던지면 cache 에 남지 않는다.
    private Long indexVersion(Long versionId) {
        Long universeId = layerVersionRepository.findById(versionId)
                .map(LayerVersion::getUniverseId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Version not found: " + versionId));
        universeIndex.computeIfAbsent(universeId, k -> ConcurrentHashMap.newKeySet()).add(versionId);
        return universeId;
    }

    private Map<String, Map<String, List<String>>> buildForwardMapByVersionId(Long versionId, Long universeId) {
        List<CodeMapping> mappings = codeMappingRepository.findByVersionIdOrderByColumnHint(versionId);
        if (mappings.isEmpty()) {
            log.debug("Code Mapping 데이터 없음: versionId={}", versionId);
            return new HashMap<>();
        }

        Map<Long, List<CodeValueDto>> valuesByMapping = codeAutoValueStore.effectiveValues(mappings);

        Map<String, Map<String, List<String>>> columnHintKeyed = buildForwardMapFromMappings(mappings, valuesByMapping);

        // 조합 mapping 의 anchor 는 조합 컬럼이라 columnHint 가 SL column 이 아니어도 된다 — 키는 columnHint 그대로.
        Map<String, Map<String, List<String>>> combinedKeyed = new HashMap<>();
        for (CodeMapping m : mappings) {
            if (!CombinedColumns.parse(m.getCombinedColumns()).isEmpty()) {
                combinedKeyed.put(m.getColumnHint(), columnHintKeyed.remove(m.getColumnHint()));
            }
        }

        // 단일 column mapping 은 SL 로 해석되는 columnHint 만 싣는다 — 해석되지 않는 것은 inert 로 빠진다.
        Set<String> anchorColumns = columnHintResolver.buildAnchorColumns(versionId);
        Map<String, String> columnHintToColumn = columnHintResolver
                .resolveColumnHintsToColumns(columnHintKeyed.keySet(), anchorColumns);
        Map<String, Map<String, List<String>>> result = new HashMap<>(
                columnHintResolver.rekeyByColumn(columnHintKeyed, columnHintToColumn));
        result.putAll(combinedKeyed);

        Set<String> inert = new TreeSet<>(columnHintKeyed.keySet());
        inert.removeAll(columnHintToColumn.keySet());
        if (!inert.isEmpty()) {
            log.info("Code Mapping columnHint 가 SL column 으로 해석되지 않아 매칭에서 빠짐: versionId={}, columnHints={}",
                    versionId, inert);
        }
        log.info("Code Mapping 로드 완료: versionId={}, universeId={}, mapping 수={} → 키 수={}",
                versionId, universeId, mappings.size(), result.size());
        return result;
    }

    /**
     * user 가 등록한 columnHint → canonical DB column.
     *
     * <p>⚠️ {@code public} 이지만 실제 호출자는 같은 클래스의 {@link #searchTest}·{@code buildCombined} 뿐이다 —
     * agent 조회 경로는 {@code retrieverKey} 로 columnHint 를 그대로 쓴다.
     * 캐시 빌드 경로({@link #buildForwardMapByVersionId})는 {@code columnHintResolver} 를 직접
     * 부르는데, 그쪽은 이미 만들어 둔 {@code anchorColumns} 를 재사용해야 하기 때문이다 —
     * 여기로 합치면 조회가 columnHint 마다 한 번씩 다시 돈다.
     */
    @Transactional(readOnly = true)
    public Map<String, String> resolveColumnHintsToColumns(Set<String> columnHints, Long versionId) {
        if (columnHints == null || columnHints.isEmpty() || versionId == null) {
            return Map.of();
        }
        Set<String> anchorColumns = columnHintResolver.buildAnchorColumns(versionId);
        return columnHintResolver.resolveColumnHintsToColumns(columnHints, anchorColumns);
    }

    /** TUI 의 columnHint 입력 자동완성 후보. */
    @Transactional(readOnly = true)
    public List<String> listCandidateColumns(Long versionId) {
        return columnHintResolver.listCandidateColumns(versionId);
    }

    public List<CandidateTableColumnDto> listCandidateTableColumns(Long versionId) {
        return columnHintResolver.listCandidateTableColumns(versionId);
    }

    /**
     * 코드값을 서로 대조할 때의 표기 — 역방향 사전의 키다. 결과 셀·SQL literal·agent 가 넘긴 코드를 등록 코드와 견주는
     * 자리는 모두 이것으로 맞춘다. {@code RetrieveCodeMapping} 이 agent 에게 내는 코드는 등록 표기 그대로다.
     */
    public static String codeKey(Object codeValue) {
        // Oracle NUMBER 는 10 을 scale<0 BigDecimal(1E+1)로 줘 toString() 이 "1E+1" 이 된다 — 숫자는 평문 표기로 읽는다.
        if (codeValue instanceof BigDecimal exact) {
            return exact.stripTrailingZeros().toPlainString();
        }
        // FLOAT·DOUBLE 컬럼은 10 을 "10.0", 10^10 을 "1.0E10" 으로 준다. Float 는 Float.toString 을 거친다 —
        // double 로 넓히면 0.1f 가 0.10000000149011612 가 된다.
        if (codeValue instanceof Double d && Double.isFinite(d)) {
            return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
        }
        if (codeValue instanceof Float f && Float.isFinite(f)) {
            return new BigDecimal(Float.toString(f)).stripTrailingZeros().toPlainString();
        }
        return codeValue.toString().trim();
    }

    private Map<String, Map<String, List<String>>> buildForwardMapFromMappings(
            List<CodeMapping> mappings, Map<Long, List<CodeValueDto>> valuesByMapping) {
        Map<String, Map<String, List<String>>> result = new HashMap<>();
        for (CodeMapping mapping : mappings) {
            List<CodeValueDto> values = valuesByMapping.getOrDefault(mapping.getId(), List.of());

            Map<String, List<String>> nameToValues = new LinkedHashMap<>();
            for (CodeValueDto value : values) {
                nameToValues.computeIfAbsent(value.getName(), k -> new ArrayList<>()).add(value.getCodeValue());
            }

            Map<String, List<String>> nameToCodeMap = new HashMap<>();
            nameToValues.forEach((name, codes) -> nameToCodeMap.put(name, List.copyOf(codes)));
            result.put(mapping.getColumnHint(), nameToCodeMap);
        }
        return result;
    }

    private Map<String, Map<String, String>> reverseMapping(Map<String, Map<String, List<String>>> forwardMap) {
        Map<String, Map<String, String>> reversed = new HashMap<>();
        forwardMap.forEach((columnHint, nameToCodes) -> {
            Map<String, String> codeToName = new HashMap<>();
            nameToCodes.forEach((name, codes) -> codes.forEach(code -> putLabel(codeToName, codeKey(code), name)));
            reversed.put(columnHint, codeToName);
        });
        return unmodifiable(reversed);
    }

    // Map.copyOf 로 바꾸지 말 것 — 그 맵은 get(null)·containsKey(null) 에서 NPE 를 던져, null 일 수 있는 키로 찾는 호출자 쪽에서 깨진다.
    private static <V> Map<String, Map<String, V>> unmodifiable(Map<String, Map<String, V>> nested) {
        Map<String, Map<String, V>> out = new HashMap<>();
        nested.forEach((k, inner) -> out.put(k, Collections.unmodifiableMap(inner)));
        return Collections.unmodifiableMap(out);
    }

    /**
     * 동의어(코드명 여러 개 → 같은 코드값)일 때 결과 라벨로 쓸 이름을 고른다 — <b>더 긴 이름</b>.
     * 길이가 같으면 사전순 앞쪽.
     *
     * <p>why 길이: "카뱅"/"카카오뱅크" 처럼 축약형과 정식 명칭이 함께 등록되는 게 흔한데,
     * 사용자에게 보여줄 라벨은 정식 명칭 쪽이고 그게 대개 더 길다. forward 는 어느 이름으로
     * 물어도 같은 코드로 변환되므로 조회 정확도에는 영향이 없다.
     *
     * <p>why tie-break: 이 함수가 없으면 승자가 forward map(HashMap)의 순회 순서로 정해져
     * 같은 데이터인데 라벨이 달라 보일 수 있다. 결정적이어야 운영자가 결과를 재현할 수 있다.
     */
    private static void putLabel(Map<String, String> codeToName, String code, String name) {
        codeToName.merge(code, name, (a, b) -> {
            if (a.length() != b.length()) return a.length() > b.length() ? a : b;
            return a.compareTo(b) <= 0 ? a : b;
        });
    }
}
