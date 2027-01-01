package com.daquv.quvi.service.sl.manifest;

import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.SlVersionSerializer;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.dto.query.ColumnMetadata;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.repository.TableScopedQueries;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.sql.mask.MaskPolicyFallbackService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * NL2SQL 이 소비할 semantic layer manifest 조회.
 *
 * <p>{@code findActive*} 계열은 main version 이 없으면 <b>명시적 에러로 거부</b>한다 —
 * spec 상 silent empty result 금지다. 빈 manifest 를 돌려주면 agent 가 카탈로그 없이
 * SQL 을 지어내고, 그 실패는 "테이블을 못 찾음"이 아니라 "이상한 SQL"로 나타난다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SemanticService {

    private final SettingService quviSettingService;
    private final SlVersionSerializer slVersionSerializer;
    private final SemanticTableRepository semanticTableRepository;
    private final SemanticColumnRepository semanticColumnRepository;
    private final SemanticExpressionRepository semanticExpressionRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final ColumnDescriptionHelper columnDescriptionHelper;
    private final ActiveMainManifestCache activeMainManifestCache;
    private final MaskPolicyFallbackService maskPolicyFallbackService;

    private final ObjectMapper objectMapper = JsonMappers.DEFAULT;

    /** 그 DB Source 자리의 Fallback Policy Name. 없으면 null. manifest 캐시를 타지 않는다 — 판정마다 읽는다. */
    @Transactional(readOnly = true)
    public String findMaskPolicyFallback(Long universeSourceId) {
        return maskPolicyFallbackService.read(universeSourceId);
    }

    @Transactional(readOnly = true)
    public String findSemanticLayerJsonByVersionId(Long versionId) {
        // 호출자 대부분은 main 을 versionId 로 풀어 지목한다 — 여기서 캐시를 안 타면 NL2SQL turn·ExecuteSql·
        // 자동완성마다 manifest 를 통째로 다시 직렬화한다. branch 는 같은 id 아래서 편집되므로 매번 읽는다.
        // 캐시에 있으면 main 이라 isMainCommit 을 다시 묻지 않는다.
        if (!insideWriteTransaction()
                && (activeMainManifestCache.contains(versionId) || isMainCommit(versionId))) {
            return activeMainManifestCache.getOrLoad(versionId, slVersionSerializer.sourceFingerprint(versionId),
                    () -> slVersionSerializer.serializeToJson(versionId));
        }
        return slVersionSerializer.serializeToJson(versionId);
    }

    // why: 쓰기 트랜잭션 안의 main 은 아직 커밋 전이라 내용이 바뀔 수 있다. merge 는 새 main 에 옛 main 을
    // 복사한 뒤 diff 를 적용하는데, 그 사이 삭제의 파급을 보려고 새 main 을 읽는다. 여기서 캐시에 넣으면 diff
    // 적용 전 manifest 가 그 versionId 로 남고, 그 뒤 모든 질문이 머지가 빠진 main 을 본다.
    // 단독 호출은 자기 트랜잭션이 readOnly 라 캐시를 그대로 탄다.
    private static boolean insideWriteTransaction() {
        return TransactionSynchronizationManager.isActualTransactionActive()
                && !TransactionSynchronizationManager.isCurrentTransactionReadOnly();
    }

    private boolean isMainCommit(Long versionId) {
        return layerVersionRepository.findById(versionId)
                .map(v -> LayerVersion.MAIN_BRANCH_NAME.equals(v.getBranchName()))
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public String findActiveMainSemanticLayerJson(String userId) {
        Setting quviSetting = quviSettingService.loadSetting(userId);
        Long mainVersionId = resolveMainVersionId(quviSetting);
        if (mainVersionId == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND,
                    "Main version이 초기화되지 않았습니다 (userId=" + userId + ")");
        }
        if (insideWriteTransaction()) {
            return slVersionSerializer.serializeToJson(mainVersionId);
        }
        return activeMainManifestCache.getOrLoad(mainVersionId, slVersionSerializer.sourceFingerprint(mainVersionId),
                () -> slVersionSerializer.serializeToJson(mainVersionId));
    }

    public record LabelWithType(String label, String type) {}

    /**
     * SL 라벨 맵 키 정규화. 결과 header 는 쓴 이름 그대로라 physical column(예 {@code BNK_NM})으로도 semantic column
     * 이름으로도 오고, resolveLabelMap()은 rewrite 전 semantic column 이름으로 조회하므로, 색인과 lookup 양쪽이
     * 동일 규칙(trim + lower)을 써야 대소문자/공백 차이로 미스가 나지 않는다.
     */
    public static String normalizeColumnKey(String s) {
        return s == null ? null : s.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * 라벨 사전 두 벌. {@code byName} 은 컬럼명(·semantic column 이름)만으로 찾고, {@code byTableColumn} 은 소속
     * physical table 까지 맞춰 찾는다 — 같은 컬럼명이 여러 semantic table 에 있으면 {@code byName} 은 그중 하나만
     * 남기므로(순위 규칙은 {@link RankedDictionary}), 소속을 아는 헤더는 {@link #lookup} 으로 먼저 본다.
     * {@code bySemanticTableColumn} 은 semantic table 이름으로 찾는 축이다 — 쿼리 분해는 이름 해소 전 SQL 을 쪼개 테이블이
     * semantic table 이름으로 적혀 있다. 결과 헤더용 {@code byTableColumn} 과 섞으면 한 semantic table 의 이름이 다른 semantic
     * table 의 physical table 이름과 같을 때 헤더가 엉뚱한 semantic table 의 라벨을 받는다. 세 맵 모두
     * {@link #normalizeColumnKey} 로 정규화된 키다.
     */
    public record LabelMaps(Map<String, LabelWithType> byName,
                            Map<String, LabelWithType> byTableColumn,
                            Map<String, LabelWithType> bySemanticTableColumn,
                            Map<String, String> columnByTableColumn) {

        public LabelMaps(Map<String, LabelWithType> byName, Map<String, LabelWithType> byTableColumn) {
            this(byName, byTableColumn, Map.of(), Map.of());
        }

        public LabelMaps(Map<String, LabelWithType> byName, Map<String, LabelWithType> byTableColumn,
                         Map<String, LabelWithType> bySemanticTableColumn) {
            this(byName, byTableColumn, bySemanticTableColumn, Map.of());
        }

        /**
         * 소속 테이블의 그 이름(physical column 이든 semantic column 이름이든)이 가리키는 semantic column 이름. 결과 header 는 쓴
         * 이름 그대로라 같은 column 이 질의마다 다른 header 로 오는데, 이것이 그 둘을 한 이름으로 접는다. 소속을 모르거나
         * 한 소스에 같은 이름의 테이블이 여럿이면 {@code null}.
         */
        public String columnName(ColumnMetadata.SourceTable table, String name) {
            if (table == null) {
                return null;
            }
            String key = tableColumnKey(table.universeSourceId(), table.table(), name);
            return key == null ? null : columnByTableColumn.get(key);
        }

        /** 소속 테이블의 그 컬럼(·semantic column 이름) 라벨. 어느 하나라도 모르면 {@code null}. */
        public LabelWithType lookup(ColumnMetadata.SourceTable table, String name) {
            if (table == null) {
                return null;
            }
            String key = tableColumnKey(table.universeSourceId(), table.table(), name);
            return key == null ? null : byTableColumn.get(key);
        }

        /** 그 semantic table 의 semantic column 라벨. 어느 하나라도 모르면 {@code null}. */
        public LabelWithType lookupTable(String semanticTableName, String name) {
            String key = semanticTableColumnKey(semanticTableName, name);
            return key == null ? null : bySemanticTableColumn.get(key);
        }
    }

    /** {@link LabelMaps#bySemanticTableColumn} 의 키 — semantic table 이름은 version 안에서 하나라 소스를 넣지 않는다. 어느 하나라도 비면 {@code null}. */
    public static String semanticTableColumnKey(String semanticTableName, String name) {
        if (semanticTableName == null || semanticTableName.isBlank() || name == null || name.isBlank()) {
            return null;
        }
        return normalizeColumnKey(semanticTableName) + "." + normalizeColumnKey(name);
    }

    /** {@link LabelMaps#byTableColumn} 의 키. 어느 하나라도 비면 {@code null}. */
    // 테이블 이름은 소스마다 겹칠 수 있다 — 소스 binding 을 키에 넣어 다른 소스의 같은 이름 테이블과 섞지 않는다.
    public static String tableColumnKey(Long universeSourceId, String table, String name) {
        if (universeSourceId == null || table == null || table.isBlank()
                || name == null || name.isBlank()) {
            return null;
        }
        return universeSourceId + "/" + normalizeColumnKey(table) + "." + normalizeColumnKey(name);
    }

    /**
     * <p>한 semantic column 은 두 이름으로 찾힌다: semantic column 이름과 physical column 이름. 결과 헤더는 쓴 이름
     * 그대로라(semantic 이름으로 쓴 bare 열에는 rewrite 가 {@code AS <semantic 이름>} 을 붙이고, physical 이름에는 붙이지
     * 않는다) 어느 쪽으로도 온다. 한 semantic column 의 이름이 다른 semantic column 의 physical column 과 같은 글자로
     * 부딪히면 <b>semantic 이름이 이긴다</b> — semantic schema 의 이름이 에이전트에게 먼저 보이는 이름이라서다.
     * 그보다 위에 운영자가 손댄 라벨이 있다: import 기본값은 {@code label = 컬럼명}이라, 같은 컬럼명을 가진 다른
     * semantic table 의 기본값이 이기면 운영자가 단 한글 라벨이 조용히 사라진다(2026-09-16). 동률은 먼저 온 것(semantic
     * column 이름 asc)이 이긴다.
     *
     * <p>version 컨텍스트(active main 또는 명시 branch)는 NL2SQL 진입점
     * ({@code QuviRuntimeConfigurationProvider.buildConfiguration})이 단일 책임으로 resolve해
     * {@code agentState.getVersionId()}로 운반한다 — 이 메서드는 그 versionId를 받아 순수 lookup만
     * 한다. main 존재·version 결정은 진입점이 이미 강제하므로 여기서 main 재유도/검증을
     * 하지 않는다 (precondition은 진입점에서, 체크 분산 금지). versionId는
     * 호출 시점에 non-null이어야 한다 — userId로 active main을 재해석하던 경로는 customer flow에선
     * 동일 결과지만 branch test에선 wrong-version 라벨을 내는 silent drift였다(제거).
     */
    @Transactional(readOnly = true)
    public Map<String, LabelWithType> findNameLabelMapByVersionId(Long versionId) {
        return findLabelMapsByVersionId(versionId).byName();
    }

    /**
     * {@link #findNameLabelMapByVersionId} 와 같은 사전에 소속 테이블 축을 더한 것.
     *
     * <p>{@code type} 은 semantic column 의 Display Type 이 있으면 그것, 없으면 물리 type 이다. 한 키에 Display Type 이 갈리는
     * semantic column 이 여럿이면(같은 컬럼명을 가진 다른 테이블) 그 키는 물리 type 으로 둔다 — 순위로 이긴 쪽의
     * Display Type 을 다른 테이블 column 에 붙이면 날짜가 아닌 값이 날짜로 나간다.
     */
    @Transactional(readOnly = true)
    public LabelMaps findLabelMapsByVersionId(Long versionId) {
        if (versionId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "versionId is required for label map lookup");
        }
        // 한 turn 이 라벨 사전을 여러 번 읽는다(라벨링·응답 조립·항목마다의 분석 근거). 사전은 version 의 semantic table·semantic column 을
        // 통째로 읽어 만들므로 main 은 manifest 와 같은 조건으로 한 번만 만든다 — 캐시에 있으면 main 이라 isMainCommit 을 다시 묻지 않는다.
        LabelMaps cached = activeMainManifestCache.cachedLabelMaps(versionId);
        if (cached != null) {
            return cached;
        }
        if (isMainCommit(versionId) && !insideWriteTransaction()) {
            return activeMainManifestCache.getOrLoadLabelMaps(versionId, () -> buildLabelMaps(versionId));
        }
        return buildLabelMaps(versionId);
    }

    private LabelMaps buildLabelMaps(Long versionId) {
        RankedDictionary byName = new RankedDictionary();
        RankedDictionary byTable = new RankedDictionary();
        RankedDictionary bySemanticTable = new RankedDictionary();

        // semantic columns (EXCLUDED / DEPRECATED 제외)
        List<SemanticTable> tables = semanticTableRepository.findByVersionIdOrderByNameAsc(versionId);
        List<Long> tableIds = tables.stream().map(SemanticTable::getTableId).toList();
        // 실행 SQL 의 테이블은 이름 해소를 거친 physical 이름이라 semantic table 이름이 아니라 tableName 으로 맞춘다.
        Map<Long, SemanticTable> tableById = new HashMap<>();
        for (SemanticTable m : tables) {
            tableById.put(m.getTableId(), m);
        }
        // 결과 헤더의 소속은 소스와 테이블 이름까지만 온다(schema 를 모른다). 한 소스에 같은 이름의 테이블이
        // 여럿(schema 만 다름)이면 그 이름으로는 어느 semantic table 의 컬럼인지 가를 수 없다.
        Map<String, Integer> tablesPerName = new HashMap<>();
        for (SemanticTable m : tables) {
            String key = sourceTableKey(m);
            if (key != null) tablesPerName.merge(key, 1, Integer::sum);
        }
        SharedTableDictionary bySharedTable = new SharedTableDictionary();
        Map<String, String> columnsByName = new HashMap<>();
        Map<String, String> columnsByPhysical = new HashMap<>();
        if (!tableIds.isEmpty()) {
            List<SemanticColumn> columns = TableScopedQueries.columns(semanticColumnRepository, versionId, tableIds);
            for (SemanticColumn e : columns) {
                if (e.getVisibility().isInactive()) continue;
                boolean hasLabel = e.getLabel() != null && !e.getLabel().isBlank();
                boolean hasDisplayType = e.getDisplayType() != null;
                String label = hasLabel ? e.getLabel() : null;
                LabelWithType physical = new LabelWithType(label, e.getType());
                LabelWithType shown = hasDisplayType ? new LabelWithType(label, e.getDisplayType()) : physical;
                SemanticTable table = tableById.get(e.getTableId());
                String sourceTable = table == null ? null : sourceTableKey(table);
                boolean shared = sourceTable != null && tablesPerName.get(sourceTable) > 1;
                if (table != null && !shared) {
                    putName(columnsByName,
                            tableColumnKey(table.getUniverseSourceId(), table.getTableName(), e.getName()), e.getName());
                    putName(columnsByPhysical,
                            tableColumnKey(table.getUniverseSourceId(), table.getTableName(), e.getColumn()), e.getName());
                }
                if (shared) {
                    // 라벨 없는 컬럼도 센다 — 한쪽에만 라벨이 있을 때 그 라벨을 다른 테이블 컬럼에 붙이지 않으려고.
                    bySharedTable.put(tableColumnKey(table.getUniverseSourceId(), table.getTableName(), e.getColumn()),
                            label, e.getDisplayType(), e.getType());
                    bySharedTable.put(tableColumnKey(table.getUniverseSourceId(), table.getTableName(), e.getName()),
                            label, e.getDisplayType(), e.getType());
                }
                if (!hasLabel && !hasDisplayType) {
                    // 사전에 올릴 라벨·Display Type 은 없어도 "지정 안 함" 은 이름 축의 일치 판정에서 갈리는 값으로 센다.
                    byName.declare(e.getColumn(), "");
                    byName.declare(e.getName(), "");
                    // 테이블 축에는 제 물리 type 으로 올린다 — 비워 두면 소비자가 컬럼명 축으로 내려가 다른 테이블
                    // semantic column 의 라벨·type 을 이 컬럼에 붙인다.
                    if (table != null && !shared) {
                        byTable.put(tableColumnKey(table.getUniverseSourceId(), table.getTableName(), e.getName()),
                                physical, physical, "", 1);
                        byTable.put(tableColumnKey(table.getUniverseSourceId(), table.getTableName(), e.getColumn()),
                                physical, physical, "", 0);
                    }
                    continue;
                }
                String declared = hasDisplayType ? e.getDisplayType() : "";
                // import 기본값은 label = 컬럼명이다. 운영자가 손으로 바꾼 라벨이 그 기본값에 밀리면
                // 같은 이름의 컬럼을 가진 다른 semantic table 때문에 한글이 조용히 사라진다.
                int curated = hasLabel && !e.getLabel().equalsIgnoreCase(e.getColumn()) ? 2 : 0;
                // 헤더는 쓴 이름 그대로라 두 이름이 다 조회 키다. 부딪히면 semantic 이름이 physical column 을 이긴다.
                byName.put(e.getName(), shown, physical, declared, curated + 1);
                byName.put(e.getColumn(), shown, physical, declared, curated);
                // 한 semantic table 안에서도 semantic 이름이 다른 semantic column 의 physical column 과 겹칠 수 있어 테이블 축도
                // 같은 순위 규칙으로 고른다.
                if (table != null && !shared) {
                    byTable.put(tableColumnKey(table.getUniverseSourceId(), table.getTableName(), e.getName()),
                            shown, physical, declared, curated + 1);
                    byTable.put(tableColumnKey(table.getUniverseSourceId(), table.getTableName(), e.getColumn()),
                            shown, physical, declared, curated);
                }
                // semantic table 축(이름 해소 전 SQL 의 어휘)도 같은 순위다.
                if (table != null) {
                    bySemanticTable.put(semanticTableColumnKey(table.getName(), e.getName()), shown, physical, declared, curated + 1);
                    bySemanticTable.put(semanticTableColumnKey(table.getName(), e.getColumn()), shown, physical, declared, curated);
                }
            }
        }

        Map<String, LabelWithType> tableColumns = byTable.build();
        tableColumns.putAll(bySharedTable.build());
        // 캐시된 사전은 호출자들이 공유한다 — 고치지 못하게 잠근다.
        // 한 semantic table 안에서 어떤 semantic column 의 이름이 다른 semantic column 의 physical column 과 같으면 그 글자는
        // 이름 쪽 semantic column 이다 — 라벨 사전의 순위와 같다.
        Map<String, String> columnNames = new HashMap<>(columnsByPhysical);
        columnNames.putAll(columnsByName);
        columnNames.values().removeIf(Objects::isNull);
        return new LabelMaps(Collections.unmodifiableMap(byName.build()), Collections.unmodifiableMap(tableColumns),
                Collections.unmodifiableMap(bySemanticTable.build()), Collections.unmodifiableMap(columnNames));
    }

    // 같은 키에 서로 다른 semantic column 이 오면(대소문자만 다른 이름) 정할 수 없다 — null 로 막아 두고 끝에 걷는다.
    private static void putName(Map<String, String> into, String key, String name) {
        if (key == null) return;
        if (into.containsKey(key) && !name.equals(into.get(key))) {
            into.put(key, null);
            return;
        }
        into.put(key, name);
    }

    private static String sourceTableKey(SemanticTable table) {
        if (table.getUniverseSourceId() == null || table.getTableName() == null || table.getTableName().isBlank()) {
            return null;
        }
        return table.getUniverseSourceId() + "/" + normalizeColumnKey(table.getTableName());
    }

    /**
     * 같은 이름의 테이블 여럿에 걸친 테이블 축 — 라벨과 type 을 따로 가린다. 라벨은 그 테이블들의 값이 모두 같을 때만
     * 두고, type 은 Display Type 이 모두 같으면 그것, 아니면 물리 type 이 모두 같으면 그것을 둔다. 갈린 값은 비운다.
     * 빈 값도 "찾았다" 이므로 소비자는 컬럼명만의 사전으로 내려가지 않는다 — 내려가면 그 사전이 순위로 고른 한
     * 테이블의 라벨이 다른 테이블의 컬럼에 붙는다.
     */
    private static final class SharedTableDictionary {
        private final Map<String, Set<Optional<String>>> labels = new HashMap<>();
        private final Map<String, Set<Optional<String>>> displayTypes = new HashMap<>();
        private final Map<String, Set<Optional<String>>> physicalTypes = new HashMap<>();

        void put(String key, String label, String displayType, String physicalType) {
            if (key == null) return;
            labels.computeIfAbsent(key, k -> new HashSet<>()).add(Optional.ofNullable(label));
            displayTypes.computeIfAbsent(key, k -> new HashSet<>()).add(Optional.ofNullable(displayType));
            physicalTypes.computeIfAbsent(key, k -> new HashSet<>()).add(Optional.ofNullable(physicalType));
        }

        Map<String, LabelWithType> build() {
            Map<String, LabelWithType> out = new HashMap<>();
            labels.forEach((key, seen) -> {
                String type = agreed(displayTypes.get(key));
                if (type == null) type = agreed(physicalTypes.get(key));
                out.put(key, new LabelWithType(agreed(seen), type));
            });
            return out;
        }

        // "지정 안 함" 도 갈리는 값이다 — 한쪽에만 있는 값을 다른 테이블의 컬럼에 붙이지 않는다.
        private static String agreed(Set<Optional<String>> seen) {
            return seen.size() == 1 ? seen.iterator().next().orElse(null) : null;
        }
    }

    /**
     * 키마다 순위로 semantic column 하나를 고르되, Display Type 은 그 키의 semantic column 들이 모두 같을 때만 남긴다.
     * 동률은 먼저 온 것(semantic column 이름 asc)이 이긴다 — 순서 의존을 남기면 같은 질문이 다른 라벨로 끝난다.
     */
    private static final class RankedDictionary {
        private final Map<String, LabelWithType> shown = new HashMap<>();
        private final Map<String, LabelWithType> physical = new HashMap<>();
        // 각 키를 지금 차지한 항목의 순위. 뒤에 온 것이 더 높을 때만 자리를 빼앗는다.
        private final Map<String, Integer> ranks = new HashMap<>();
        private final Map<String, Set<String>> declared = new HashMap<>();

        /** 자리를 차지하지 않고 선언값만 센다 — 라벨 없는 semantic column 이 다른 semantic column 의 라벨을 밀어내지 않게. */
        void declare(String key, String declaredType) {
            if (key == null || key.isBlank()) return;
            declared.computeIfAbsent(normalizeColumnKey(key), k -> new HashSet<>()).add(declaredType);
        }

        void put(String key, LabelWithType shownValue, LabelWithType physicalValue, String declaredType, int rank) {
            if (key == null || key.isBlank()) return;
            String normalized = normalizeColumnKey(key);
            declared.computeIfAbsent(normalized, k -> new HashSet<>()).add(declaredType);
            Integer prev = ranks.get(normalized);
            if (prev != null && prev >= rank) return;
            shown.put(normalized, shownValue);
            physical.put(normalized, physicalValue);
            ranks.put(normalized, rank);
        }

        Map<String, LabelWithType> build() {
            Map<String, LabelWithType> out = new HashMap<>();
            shown.forEach((key, value) -> out.put(key, declared.get(key).size() > 1 ? physical.get(key) : value));
            return out;
        }
    }

    private Long resolveMainVersionId(Setting setting) {
        if (setting.getUniverseId() == null) return null;
        return layerVersionRepository.findByUniverseIdAndBranchNameAndStatus(
                        setting.getUniverseId(), LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE)
                .map(LayerVersion::getVersionId)
                .orElse(null);
    }

    private String serializeColumnsToJson(List<SemanticColumn> columns) {
        List<Map<String, Object>> list = columns.stream()
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", e.getName());
                    m.put("type", e.getType());
                    m.put("label", e.getLabel());
                    m.put("description", Strings.blankToNull(e.getDescription()));
                    m.put("column", Strings.blankToNull(e.getColumn()));
                    return m;
                }).toList();
        try {
            return objectMapper.writeValueAsString(list);
        } catch (JsonProcessingException e) {
            log.warn("Failed to serialize semantic columns to JSON", e);
            return "[]";
        }
    }

    private String serializeExpressionsToJson(List<SemanticExpression> expressions) {
        List<Map<String, Object>> list = expressions.stream().map(m -> {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("name", m.getName());
            map.put("expr", m.getExpr());
            if (m.isReferenceable()) map.put("referenceable", true);
            return map;
        }).toList();
        try {
            return objectMapper.writeValueAsString(list);
        } catch (JsonProcessingException e) {
            log.warn("Failed to serialize expressions to JSON", e);
            return "[]";
        }
    }

}
