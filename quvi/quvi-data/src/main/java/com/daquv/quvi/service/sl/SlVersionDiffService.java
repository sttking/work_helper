package com.daquv.quvi.service.sl;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.dto.context.Prompt;
import com.daquv.quvi.dto.context.ResponseFormat;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.dto.context.Tool;
import com.daquv.quvi.repository.TableScopedQueries;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.service.agent.WiringVersioning;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.responseformat.ResponseFormatService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.LineDiffType;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffSummary;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.service.decision.DecisionExampleVersionService;
import com.daquv.quvi.service.decoding.DecodingRuleVersionService;
import com.daquv.quvi.service.document.DocumentVersionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingVersionService;
import com.daquv.quvi.service.sl.spec.FieldSpec;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.JsonMappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@Service
@RequiredArgsConstructor
public class SlVersionDiffService {

    private final LayerVersionRepository versionRepository;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final PromptService promptService;
    private final ToolService toolService;
    private final ResponseFormatService responseFormatService;
    private final SemanticAccessRuleRepository accessRuleRepository;
    private final PromptContentHelper promptContentHelper;
    private final ColumnDescriptionHelper columnDescriptionHelper;
    private final TableSourceCommentHelper tableSourceCommentHelper;
    private final WiringVersioning wiringVersioning;
    private final AgentCustomContextService agentCustomContextService;
    private final CodeMappingVersionService codeMappingVersionService;
    private final DocumentVersionService documentVersionService;
    private final DecodingRuleVersionService decodingRuleVersionService;
    private final DecisionExampleVersionService decisionExampleVersionService;
    private final EvalCaseVersionService evalCaseVersionService;
    private final VersionSettingService versionSettingService;
    private final ToolTuningService toolTuningService;
    private final SemanticTablePhysicalTables physicalTables;
    private final SeedOwnership seedOwnership;

    /**
     * semantic table 별 Access Rule 묶음 투영. RLS 행은 자연키가 없고(semantic table 당 N행, 편집은 full-replace) immutable
     * 이라 행 단위 diff 가 성립하지 않는다 — semantic table(tableName) 단위 스냅샷 1건에 규칙 전체를 줄 단위
     * 문자열로 담아 자식을 부모에 접는다. 그래야 리뷰어가 "어떤
     * mandatory 필터가 약화·삭제됐는지"를 line-diff 로 본다.
     */
    private record AccessRuleSnapshot(String rules) {}

    private static final List<FieldSpec<SemanticTable>> TABLE_FIELDS = SemanticTable.VERSIONED_FIELDS;

    private static final List<FieldSpec<SemanticColumn>> COLUMN_FIELDS = SemanticColumn.VERSIONED_FIELDS;

    private static final List<FieldSpec<SemanticExpression>> EXPRESSION_FIELDS = SemanticExpression.VERSIONED_FIELDS;

    private static final List<FieldSpec<SemanticJoin>> JOIN_FIELDS = SemanticJoin.VERSIONED_FIELDS;

    // readOnly — RLS 행은 immutable 이라 apply 는 scalar 쓰기가 아니라 source version 에서 규칙 전량 재복사다.
    private static final List<FieldSpec<AccessRuleSnapshot>> ACCESS_RULE_FIELDS = List.of(
            FieldSpec.readOnly("rules", AccessRuleSnapshot::rules));

    private static final List<FieldSpec<String>> SETTING_FIELDS = List.of(
            FieldSpec.readOnly(VersionSettingService.VALUE, value -> value));

    private static final List<FieldSpec<String>> TOOL_TUNING_FIELDS = List.of(
            FieldSpec.readOnly(ToolTuningService.VALUE, value -> value));

    public static final String CUSTOM_CONTEXT_KIND = "kind";
    /** 적용 조건 — skill 만 갖는다. */
    public static final String CUSTOM_CONTEXT_WHEN = "when";
    private static final String CUSTOM_CONTEXT_PRIORITY = "priority";

    // ===== Diff =====

    @Transactional(readOnly = true)
    public SlDiffResult diffVersions(Long fromVersionId, Long toVersionId) {
        return SlDiffMemo.diff(fromVersionId, toVersionId, () -> computeDiff(fromVersionId, toVersionId));
    }

    private SlDiffResult computeDiff(Long fromVersionId, Long toVersionId) {
        List<DiffEntry> entries = new ArrayList<>();

        TableMaps tableMaps = buildTableMaps(fromVersionId, toVersionId);
        Map<String, SemanticTable> fromTables = tableMaps.from();
        Map<String, SemanticTable> toTables = tableMaps.to();
        diffTables(fromTables, toTables, entries);

        Map<String, SemanticColumn> fromColumns = buildColumnMap(fromVersionId, fromTables);
        Map<String, SemanticColumn> toColumns = buildColumnMap(toVersionId, toTables);
        diffColumns(fromColumns, toColumns, entries);

        // RLS 는 semantic table 자식이므로 이미 만든 semantic table map 을 재사용(재조회 회피).
        diffAccess(fromTables, toTables, entries);
        labelTableEntries(entries, tableMaps.crowded());

        Map<String, SemanticExpression> fromExpressions = buildExpressionMap(fromVersionId);
        Map<String, SemanticExpression> toExpressions = buildExpressionMap(toVersionId);
        diffExpressions(fromExpressions, toExpressions, entries);

        Map<String, SemanticJoin> fromJoins = buildJoinMap(fromVersionId);
        Map<String, SemanticJoin> toJoins = buildJoinMap(toVersionId);
        diffJoins(fromJoins, toJoins, entries);

        diffPrompts(fromVersionId, toVersionId, entries);
        diffTools(fromVersionId, toVersionId, entries);
        diffResponseFormats(fromVersionId, toVersionId, entries);
        // custom context도 프롬프트에 실리는 텍스트라 같은 자리에서 비교한다 — 빠지면 Branch 에서
        // diff 에 안 나타나고, 그러면 merge 가 그것을 옮기지 않는다(변경이 조용히 유실된다).
        diffCustomContexts(fromVersionId, toVersionId, entries);
        // 배선은 위 행들을 이름으로 가리킨다 — 본문과 같은 PR 에 같이 오른다.
        diffAgent(fromVersionId, toVersionId, entries);
        // Code Mapping 은 사람이 쓴 것(정의·수기 값)만 비교한다 — 수집 값은 version 들이 함께 쓰므로 두 쪽이 같다.
        diffMaps(codeMappingVersionService.snapshotForDiff(fromVersionId),
                codeMappingVersionService.snapshotForDiff(toVersionId),
                DiffCategory.CODE_MAPPING, CodeMappingVersionService.DIFF_FIELDS, entries);
        // Document Query 와 쓴 Document 항목 — 사람이 쓴 것만. 문서 집합·생성 항목은 version 들이 함께 쓰므로 두 쪽이 같다.
        diffMaps(documentVersionService.querySnapshot(fromVersionId), documentVersionService.querySnapshot(toVersionId),
                DiffCategory.DOCUMENT_QUERY, DocumentVersionService.QUERY_FIELDS, entries);
        diffMaps(documentVersionService.entrySnapshot(fromVersionId), documentVersionService.entrySnapshot(toVersionId),
                DiffCategory.DOCUMENT_ENTRY, DocumentVersionService.ENTRY_FIELDS, entries);
        // Decoding Rule — strength 를 바꿔 가며 Eval 로 견주는 실험이 branch 에서 돌고 PR 로 main 에 오른다.
        diffMaps(decodingRuleVersionService.snapshotForDiff(fromVersionId),
                decodingRuleVersionService.snapshotForDiff(toVersionId),
                DiffCategory.DECODING_RULE, DecodingRuleVersionService.DIFF_FIELDS, entries);
        // Training Example — Branch 에서 고친 정답과 학습 데이터가 head 와 함께 PR 로 main 에 오른다.
        diffMaps(decisionExampleVersionService.snapshotForDiff(fromVersionId),
                decisionExampleVersionService.snapshotForDiff(toVersionId),
                DiffCategory.DECISION_EXAMPLE, DecisionExampleVersionService.DIFF_FIELDS, entries);
        // Eval Case 도 version 축에 산다 — Semantic Layer 변경과 그것이 요구하는 gold 수정이 한 PR 로 간다.
        diffEvalCases(fromVersionId, toVersionId, entries);
        // LLM·agent·채점 기본값도 version 의 값이다 — 바꿔 가며 test 로 견주는 실험이 branch 에서 돌고 PR 로 main 에 오른다.
        diffMaps(versionSettingService.snapshot(fromVersionId), versionSettingService.snapshot(toVersionId),
                DiffCategory.SETTING, SETTING_FIELDS, entries);
        // Tool Tuning 은 Branch 의 실험이라 diff 에는 보이지만 main 으로는 오르지 않는다 — 그 선은 merge 가 긋는다.
        diffMaps(toolTuningService.snapshot(fromVersionId), toolTuningService.snapshot(toVersionId),
                DiffCategory.TOOL_TUNING, TOOL_TUNING_FIELDS, entries);

        // 모든 DiffEntry에 entryKey 후처리로 통일 세팅
        for (DiffEntry e : entries) {
            if (e.getEntryKey() == null) {
                e.setEntryKey(buildEntryKey(e, false));
            }
        }

        // Branch 와 견줄 때는 제품 소유 행을 뺀다 — 기동이 main 과 살아 있는 Branch 를 같은 표준값으로 맞추지만 fork
        // 지점(옛 main 커밋)은 옛 표준값 그대로라, 남기면 표준값이 바뀐 기동마다 그 변경이 Branch 의 변경으로 보이고
        // merge·PR 에 실린다. 운영자는 Branch 에서도 이 행을 못 고치므로 빼서 잃는 편집은 없다. main 커밋끼리의 비교
        // (이력)는 그 기동이 무엇을 바꿨는지 보여야 하니 남긴다.
        List<String> productOwnedKeys = new ArrayList<>();
        if (isBranch(fromVersionId) || isBranch(toVersionId)) {
            entries.removeIf(e -> {
                if (!isProductOwned(e)) return false;
                productOwnedKeys.add(e.getEntryKey());
                return true;
            });
        }

        List<String> blankAddressKeys = dropBlankAddressChanges(entries);

        return SlDiffResult.builder()
                .summary(DiffSummary.of(entries))
                .entries(entries)
                .productOwnedKeys(productOwnedKeys)
                .blankAddressKeys(blankAddressKeys)
                .build();
    }

    /**
     * 칸을 비워 저장하면 빈 글, 채운 적이 없으면 null 이지만 database·schema 에서는 둘 다 소스의 기본값이다. 그 차이뿐인 변경을 빼고,
     * 남는 변경이 없어 빠진 항목의 키를 돌려준다. 다른 필드는 견주지 않는다 — 빈 글과 null 이 같은 뜻이라는 보장이 없다.
     */
    private static List<String> dropBlankAddressChanges(List<DiffEntry> entries) {
        List<String> droppedKeys = new ArrayList<>();
        entries.removeIf(e -> {
            if (e.getCategory() != DiffCategory.TABLE || e.getStatus() != DiffStatus.MODIFIED) return false;
            e.getChanges().removeIf(c -> isAddressField(c.getField())
                    && nullToEmpty(c.getOldValue()).isBlank() && nullToEmpty(c.getNewValue()).isBlank());
            if (!e.getChanges().isEmpty()) return false;
            droppedKeys.add(e.getEntryKey());
            return true;
        });
        return droppedKeys;
    }

    private static boolean isAddressField(String field) {
        return SemanticTable.DB_NAME_FIELD.name().equals(field) || SemanticTable.SCHEMA_NAME_FIELD.name().equals(field);
    }

    private boolean isBranch(Long versionId) {
        return versionRepository.findById(versionId)
                .map(v -> !LayerVersion.MAIN_BRANCH_NAME.equalsIgnoreCase(v.getBranchName()))
                .orElse(false);
    }

    boolean isProductOwned(DiffEntry e) {
        return switch (e.getCategory()) {
            // 옛 description 의 표준 prompt 도 기동이 seed 이름으로 옮긴다 — 도구의 옛 이름과 같다.
            case PROMPT -> seedOwnership.ownsPrompt(e.getDescription())
                    || (e.getStatus() == DiffStatus.DELETED && seedOwnership.isStockLegacyPrompt(
                            e.getName(), e.getDescription(), oldContent(e)));
            // 옛 이름의 행은 기동이 지금 이름으로 바꾼다 — Branch 에선 옛 이름이 지워지고 지금 이름이 생긴 것으로 보인다.
            case TOOL -> seedOwnership.ownsTool(e.getName())
                    || (e.getStatus() == DiffStatus.DELETED && seedOwnership.ownsFormerTool(e.getName()));
            case RESPONSE_FORMAT -> seedOwnership.ownsResponseFormat(e.getName());
            default -> false;
        };
    }

    private static String oldContent(DiffEntry e) {
        if (e.getChanges() == null) return null;
        return e.getChanges().stream().filter(c -> "content".equals(c.getField()))
                .map(FieldChange::getOldValue).findFirst().orElse(null);
    }

    /**
     * DiffEntry의 통합 식별자. UI/backend 모두 블랙박스로 사용.
     * - non-prompt: {@code "category:name"}
     * - 소스를 드는 항목(semantic table·semantic column·rls): {@code "category:<소스>:name"} — 이름만으로는 소스 둘의
     *   동명 테이블이 같은 키가 돼 부분 merge 선택이 둘을 함께 집는다. 한 소스에 동명 테이블이 여럿이면
     *   {@code "category:<소스>:<database>.<schema>:name"} — 하나뿐이면 database·schema 를 달지 않아 이 구분이
     *   생기기 전의 키(열려 있는 PR 이 든 선택)가 그대로 맞는다
     * - prompt (description 포함): {@code "prompt:name:<sha256hex10>"} — 이름만으로는 유일하지 않다
     *
     * <p>custom context는 {@code description} 에 ownerKey 를 싣지만 키에 붙이지 않는다: diff 표면이
     * version 축에 앉는 universe 소유 전용이라 ownerKey 가 언제나 sentinel 하나이고, 붙이면 그 상수의
     * 해시가 모든 키에 똑같이 달릴 뿐이다.
     */
    public static String buildEntryKey(DiffEntry e, boolean withTable) {
        if (e.getSourceId() != null && withTable) {
            return e.getCategory().getValue() + ":" + e.getSourceId() + ":"
                    + nullToEmpty(e.getDbName()) + "." + nullToEmpty(e.getSchemaName()) + ":" + e.getName();
        }
        return buildEntryKey(e.getCategory(), e.getName(), e.getDescription(), e.getSourceId());
    }

    private static String buildEntryKey(DiffCategory category, String name, String description, Long sourceId) {
        if (sourceId != null) {
            return category.getValue() + ":" + sourceId + ":" + name;
        }
        if (description == null || category != DiffCategory.PROMPT) {
            return category.getValue() + ":" + name;
        }
        return category.getValue() + ":" + name + ":" + shortHash(description);
    }

    private static String shortHash(String text) {
        return Hashes.sha256Hex(text).substring(0, 10);
    }

    // ===== diff helpers =====

    /**
     * 소스 한정 키의 구분자. 표시되지 않는 제어문자를 쓴다 — 물리 테이블명에 나타날 수 없어야
     * {@link #nameOf} 가 이름을 되잘라 낼 때 어긋나지 않는다.
     */
    private static final char SOURCE_SEP = '\u0001';

    /** 한정 키에서 database 와 schema 를 가르는 구분자 — 소스 구분자와 같은 이유로 제어문자다. */
    private static final char TABLE_SEP = '\u0002';

    private static String qualify(Long sourceId, String name) {
        return sourceId + String.valueOf(SOURCE_SEP) + name;
    }

    /** database·schema 까지 한정한 키 — 소스 구분자 둘 사이에 database 와 schema 가 앉는다. */
    private static String qualify(Long sourceId, SemanticTablePhysicalTables.Coordinate table, String name) {
        return sourceId + String.valueOf(SOURCE_SEP)
                + nullToEmpty(table.database()) + TABLE_SEP + nullToEmpty(table.schema()) + SOURCE_SEP
                + name;
    }

    /** 한정 키에서 database·schema 부분. 테이블까지 한정되지 않은 키면 null. */
    private static String[] tableOf(String key) {
        int first = key.indexOf(SOURCE_SEP);
        int second = first < 0 ? -1 : key.indexOf(SOURCE_SEP, first + 1);
        if (second < 0) return null;
        String[] parts = key.substring(first + 1, second).split(String.valueOf(TABLE_SEP), -1);
        return new String[]{emptyToNull(parts[0]), parts.length > 1 ? emptyToNull(parts[1]) : null};
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /** 한정 키에서 소스만. 한정되지 않은 키(다른 카테고리)면 null. */
    private static Long sourceOf(String key) {
        int i = key.indexOf(SOURCE_SEP);
        if (i < 0) return null;
        try {
            return Long.valueOf(key.substring(0, i));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 한정 키에서 표시 이름만 — {@code DiffEntry.name} 은 소스·schema 를 달지 않는다. */
    private static String nameOf(String key) {
        int i = key.lastIndexOf(SOURCE_SEP);
        return i < 0 ? key : key.substring(i + 1);
    }

    /** @param crowded 어느 한쪽 version 에 semantic table 이 둘 이상인 {@code (소스, tableName)} — {@link #sourceTableOf(Long, String)} 꼴 */
    private record TableMaps(Map<String, SemanticTable> from, Map<String, SemanticTable> to, Set<String> crowded) {}

    /**
     * semantic table 은 그것이 가리키는 물리 테이블로 짝짓는다 — {@code (소스, database, schema, tableName)}. 소스가
     * 여럿이면 같은 tableName 이 소스마다, 한 소스 안에서도 schema 마다 있을 수 있다. 덜 한정한 키로 잡으면
     * 그중 하나가 map 에서 덮여 <b>diff 에 아예 안 나타나고</b>, 그 변경이 merge 에서 조용히 유실된다.
     * 의미적 name 은 identity 가 아니라 일반 versioned field 다(편집되면 MODIFIED 로 보여야 한다).
     *
     * <p>소스·tableName 이 같은 semantic table 이 양쪽에 하나씩이면 database·schema 가 달라도 같은 semantic table 로 짝짓는다
     * (to 쪽을 from 쪽 키에 앉힌다). schema 편집은 같은 semantic table 의 MODIFIED 여야 한다 — 삭제+추가로 갈리면
     * merge 가 그 semantic table 을 딛는 expression·join 을 걷는다.
     */
    private TableMaps buildTableMaps(Long fromVersionId, Long toVersionId) {
        List<SemanticTable> fromList = tableRepository.findByVersionIdOrderByNameAsc(fromVersionId);
        List<SemanticTable> toList = tableRepository.findByVersionIdOrderByNameAsc(toVersionId);
        tableSourceCommentHelper.populate(fromList);
        tableSourceCommentHelper.populate(toList);
        Map<String, List<SemanticTable>> fromBySourceTable = groupBySourceTable(fromList);
        Map<String, List<SemanticTable>> toBySourceTable = groupBySourceTable(toList);

        SemanticTablePhysicalTables.Defaults defaults = physicalTables.defaults();
        Map<String, SemanticTable> from = new LinkedHashMap<>();
        for (SemanticTable m : fromList) {
            from.put(qualify(m.getUniverseSourceId(), defaults.of(m), m.getTableName()), m);
        }
        // 테이블 이름은 대소문자를 가리지 않는다(SL-I6) — 대소문자만 다른 to 쪽은 from 쪽 키(그 표기)에 앉혀 같은 semantic table 로 짝짓는다.
        Map<String, String> fromKeyByFolded = new HashMap<>();
        from.keySet().forEach(k -> fromKeyByFolded.putIfAbsent(k.toLowerCase(Locale.ROOT), k));
        Map<String, SemanticTable> to = new LinkedHashMap<>();
        for (SemanticTable m : toList) {
            String sourceTable = sourceTableOf(m);
            List<SemanticTable> before = fromBySourceTable.getOrDefault(sourceTable, List.of());
            SemanticTable counterpart = before.size() == 1 && toBySourceTable.get(sourceTable).size() == 1
                    ? before.get(0) : m;
            String key = qualify(m.getUniverseSourceId(), defaults.of(counterpart), m.getTableName());
            if (!from.containsKey(key)) {
                key = fromKeyByFolded.getOrDefault(key.toLowerCase(Locale.ROOT), key);
            }
            to.put(key, m);
        }

        Set<String> crowded = new HashSet<>();
        Stream.of(fromBySourceTable, toBySourceTable).forEach(groups -> groups.forEach((sourceTable, tables) -> {
            if (tables.size() > 1) crowded.add(sourceTable);
        }));
        return new TableMaps(from, to, crowded);
    }

    private static Map<String, List<SemanticTable>> groupBySourceTable(List<SemanticTable> tables) {
        return tables.stream().collect(Collectors.groupingBy(
                SlVersionDiffService::sourceTableOf, LinkedHashMap::new, Collectors.toList()));
    }

    /** {@code (소스, tableName)} — tableName 은 대소문자를 접는다. */
    private static String sourceTableOf(SemanticTable m) {
        return sourceTableOf(m.getUniverseSourceId(), m.getTableName());
    }

    private static String sourceTableOf(Long sourceId, String tableName) {
        return qualify(sourceId, tableName == null ? null : tableName.toLowerCase(Locale.ROOT));
    }

    /** semantic table·semantic column·rls 항목의 entryKey — 동명 테이블이 여럿인 묶음만 database·schema 를 단다. */
    private static void labelTableEntries(List<DiffEntry> entries, Set<String> crowded) {
        for (DiffEntry e : entries) {
            if (e.getSourceId() == null) continue;
            String name = e.getName();
            int dot = e.getCategory() == DiffCategory.COLUMN ? name.indexOf('.') : -1;
            String tableName = dot > 0 ? name.substring(0, dot) : name;
            e.setEntryKey(buildEntryKey(e, crowded.contains(sourceTableOf(e.getSourceId(), tableName))));
        }
    }

    /**
     * description 채우기를 semantic column 전량에 <b>한 번</b> 건다 — semantic table 마다 걸면 그 자리가 text store 를
     * semantic table 수만큼 왕복하고, diff 는 그것을 두 version 에 대해 한다.
     */
    private Map<String, SemanticColumn> buildColumnMap(Long versionId,
                                                         Map<String, SemanticTable> tableMap) {
        Map<String, SemanticColumn> map = new LinkedHashMap<>();
        if (tableMap.isEmpty()) {
            return map;
        }
        List<Long> tableIds = tableMap.values().stream().map(SemanticTable::getTableId).toList();
        List<SemanticColumn> columns =
                TableScopedQueries.columns(columnRepository, versionId, tableIds);
        columnDescriptionHelper.populate(columns);
        Map<Long, List<SemanticColumn>> bySemanticTable = columns.stream()
                .collect(Collectors.groupingBy(SemanticColumn::getTableId));

        for (Map.Entry<String, SemanticTable> entry : tableMap.entrySet()) {
            for (SemanticColumn el : bySemanticTable.getOrDefault(entry.getValue().getTableId(), List.of())) {
                // semantic column 의 물리 identity 는 column. column null 은 비-물리 semantic column (드뭄) — name fallback.
                String columnKey = el.getColumn() != null ? el.getColumn() : el.getName();
                map.put(entry.getKey() + "." + columnKey, el);
            }
        }
        return map;
    }

    private Map<String, SemanticExpression> buildExpressionMap(Long versionId) {
        // identity = name — expr(주석 포함)이 바뀌면 같은 항목의 수정으로 보인다.
        Map<String, SemanticExpression> map = new LinkedHashMap<>();
        for (SemanticExpression m : expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId)) {
            map.put(m.getName(), m);
        }
        return map;
    }

    private Map<String, SemanticJoin> buildJoinMap(Long versionId) {
        // identity = name.
        Map<String, SemanticJoin> map = new LinkedHashMap<>();
        for (SemanticJoin j : joinRepository.findByVersionIdOrderByNameAsc(versionId)) {
            map.put(j.getName(), j);
        }
        return map;
    }

    private void diffTables(Map<String, SemanticTable> from, Map<String, SemanticTable> to, List<DiffEntry> entries) {
        diffMaps(from, to, DiffCategory.TABLE, TABLE_FIELDS, entries);
    }

    private void diffColumns(Map<String, SemanticColumn> from, Map<String, SemanticColumn> to, List<DiffEntry> entries) {
        diffMaps(from, to, DiffCategory.COLUMN, COLUMN_FIELDS, entries);
    }

    private void diffExpressions(Map<String, SemanticExpression> from, Map<String, SemanticExpression> to, List<DiffEntry> entries) {
        diffMaps(from, to, DiffCategory.EXPRESSION, EXPRESSION_FIELDS, entries);
    }

    private void diffJoins(Map<String, SemanticJoin> from, Map<String, SemanticJoin> to, List<DiffEntry> entries) {
        diffMaps(from, to, DiffCategory.JOIN, JOIN_FIELDS, entries);
    }

    // ===== RLS diff (semantic table 자식 투영) =====

    private void diffAccess(Map<String, SemanticTable> fromTables, Map<String, SemanticTable> toTables,
                         List<DiffEntry> entries) {
        diffMaps(buildAccessRuleSnapshots(fromTables), buildAccessRuleSnapshots(toTables),
                DiffCategory.ACCESS_RULE, ACCESS_RULE_FIELDS, entries);
    }

    /**
     * semantic table → 그 semantic table 의 Access Rule 묶음. 규칙 0건인 semantic table 은 스냅샷을 만들지 않는다 — 그래야
     * "규칙 전량 삭제"가 DELETED, "최초 등록"이 ADDED 로 잡히고, RLS 를 한 번도 안 쓴 semantic table 이 빈
     * 엔트리로 diff 를 오염시키지 않는다. 키는 semantic table map 의 키를 그대로 쓴다(= 소스 한정 물리 identity).
     */
    private Map<String, AccessRuleSnapshot> buildAccessRuleSnapshots(Map<String, SemanticTable> tableMap) {
        Map<String, AccessRuleSnapshot> map = new LinkedHashMap<>();
        if (tableMap.isEmpty()) return map;
        Long versionId = tableMap.values().iterator().next().getVersionId();
        List<Long> tableIds = tableMap.values().stream().map(SemanticTable::getTableId).toList();
        Map<Long, List<SemanticAccessRule>> bySemanticTable = TableScopedQueries
                .accessRules(accessRuleRepository, versionId, tableIds).stream()
                .collect(Collectors.groupingBy(SemanticAccessRule::getTableId, LinkedHashMap::new, Collectors.toList()));
        for (Map.Entry<String, SemanticTable> e : tableMap.entrySet()) {
            List<SemanticAccessRule> rules = bySemanticTable.get(e.getValue().getTableId());
            if (rules == null || rules.isEmpty()) continue;
            map.put(e.getKey(), new AccessRuleSnapshot(accessRulesToString(rules)));
        }
        return map;
    }

    /**
     * 규칙 1건 = 1줄 (저장 순서 rls_id ASC 유지). 여러 줄이면 diff 가 LCS line-diff 를 붙이므로
     * 규칙 단위 증감이 그대로 보인다.
     */
    private String accessRulesToString(List<SemanticAccessRule> rules) {
        return rules.stream()
                .map(r -> r.getRuleType() + " [" + r.getEnforcement() + "] " + r.getExpression()
                        + (r.getCondition() == null ? "" : " · 볼 사람: " + r.getCondition())
                        + (r.getDescription() == null ? "" : " - " + r.getDescription()))
                .collect(Collectors.joining("\n"));
    }

    // ===== diff helpers: context entities =====
    // 넷 다 version 마다 자기 행을 가지므로 SL 핵심과 같은 3-상태 diff 다 — 옛 overlay 방식의
    // "MODIFIED 만" 제약과 main-history 전용 경로는 함께 사라졌다.
    // agentTypes 는 여기 없다 — version 행이 아니라 Universe 의 값이라 Branch 와 main 이 같은 것을 본다.

    /**
     * Prompt diff — {@code (name, description)} 복합 키로 식별. 런타임 해석
     * ({@code NodeConfigResolver} → {@code PromptService#getByName})이 그 두 값으로 찾으므로
     * diff granularity 도 동일하게 맞춘다.
     */
    private void diffPrompts(Long from, Long to, List<DiffEntry> entries) {
        Map<String, Prompt> fromMap = buildPromptDiffMap(promptService.findActiveByScope(from));
        Map<String, Prompt> toMap = buildPromptDiffMap(promptService.findActiveByScope(to));

        // 본문은 prompt 마다 되묻지 않고 양쪽 version 몫을 한 번에 받는다 — text store 키가 promptId
        // 하나라 두 version 을 한 벌로 물어도 섞이지 않는다.
        Map<Long, String> contents = promptContentHelper.readBatch(
                Stream.concat(fromMap.values().stream(), toMap.values().stream())
                        .map(Prompt::getPromptId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList());

        Set<String> allKeys = new HashSet<>(fromMap.keySet());
        allKeys.addAll(toMap.keySet());
        for (String compositeKey : allKeys) {
            Prompt fromPrompt = fromMap.get(compositeKey);
            Prompt toPrompt = toMap.get(compositeKey);
            if (fromPrompt != null && toPrompt != null) {
                List<FieldChange> changes = new ArrayList<>();
                addChange(changes, "content",
                        contents.get(fromPrompt.getPromptId()),
                        contents.get(toPrompt.getPromptId()));
                if (!changes.isEmpty()) {
                    entries.add(DiffEntry.builder()
                            .category(DiffCategory.PROMPT)
                            .name(toPrompt.getPromptName()).description(toPrompt.getDescription())
                            .status(DiffStatus.MODIFIED).changes(changes).build());
                }
            } else if (toPrompt != null) {
                List<FieldChange> changes = new ArrayList<>();
                addChange(changes, "content", null, contents.get(toPrompt.getPromptId()));
                entries.add(DiffEntry.builder()
                        .category(DiffCategory.PROMPT)
                        .name(toPrompt.getPromptName()).description(toPrompt.getDescription())
                        .status(DiffStatus.ADDED).changes(changes).build());
            } else {
                List<FieldChange> changes = new ArrayList<>();
                addOldValue(changes, "content", contents.get(fromPrompt.getPromptId()));
                entries.add(DiffEntry.builder()
                        .category(DiffCategory.PROMPT)
                        .name(fromPrompt.getPromptName()).description(fromPrompt.getDescription())
                        .status(DiffStatus.DELETED).changes(changes).build());
            }
        }
    }

    /**
     * ADDED 에만 실려 행을 세우는 데 쓰이고 MODIFIED 에서는 비교하지 않는 field 인가. 양쪽이 같은 항목을 각각 만든
     * 충돌을 가를 때 이 field 는 보지 않는다 — 고른 값을 적용할 MODIFIED 경로가 없어 골라도 바뀌지 않는다.
     */
    public static boolean isRowBuildOnlyField(DiffCategory category, String field) {
        return category == DiffCategory.CUSTOM_CONTEXT && CUSTOM_CONTEXT_PRIORITY.equals(field);
    }

    /**
     * custom context diff — {@code (ownerKey, title)} 복합 키로 식별하며, 비교하는 것은 <b>본문·
     * 활성 상태·적용 조건 셋</b>이다(실릴 자리는 version 의 배선이라 {@link #diffAgent} 이 배선 항목으로 싣는다). 활성 상태가 빠지면 Branch 에서 켠 사실이 diff 에 안 나타나고,
     * 그러면 merge 가 그것을 옮기지 않는다 — 이 domain 의 변경 대부분이 켜고 끄는 것인데 조용히
     * 유실된다. 적용 조건도 같은 이유로 들어간다: custom skill 변경의 절반이 그 문장이다.
     *
     * <p>ADDED 는 <b>kind·priority 도 함께 싣는다</b> — 대상 version 에 행을 다시 세우기 위한 값이다.
     * 빠지면 apply 가 행을 못 만들어 Branch 에서 새로 만든 항목이 조용히 사라진다.
     */
    private void diffCustomContexts(Long from, Long to, List<DiffEntry> entries) {
        Map<String, AgentCustomContextService.ItemSnapshot> fromMap = customContextMap(from);
        Map<String, AgentCustomContextService.ItemSnapshot> toMap = customContextMap(to);

        Set<String> allKeys = new HashSet<>(fromMap.keySet());
        allKeys.addAll(toMap.keySet());
        for (String key : allKeys) {
            AgentCustomContextService.ItemSnapshot fromItem = fromMap.get(key);
            AgentCustomContextService.ItemSnapshot toItem = toMap.get(key);
            List<FieldChange> changes = new ArrayList<>();
            if (fromItem != null && toItem != null) {
                // kind 는 수정으로 바뀌지 않는다 — 다르면 지우고 다른 kind 로 다시 만든 것이다. 빠지면 merge 가 새 항목의 값을 옛
                // kind 의 행에 덮어, 적용 조건을 든 memory 가 남는다. 적용하는 쪽이 이 값을 보고 행을 갈아 세운다.
                if (fromItem.kind() != toItem.kind()) {
                    addChange(changes, CUSTOM_CONTEXT_KIND, fromItem.kind().name(), toItem.kind().name());
                }
                addChange(changes, "body", fromItem.body(), toItem.body());
                addChange(changes, "status",
                        AgentCustomContextService.statusValue(fromItem.active()),
                        AgentCustomContextService.statusValue(toItem.active()));
                // DiffEntry.description 은 이 카테고리에서 ownerKey 를 나르므로 필드명을 달리한다.
                addChange(changes, CUSTOM_CONTEXT_WHEN, fromItem.description(), toItem.description());
                if (!changes.isEmpty()) {
                    entries.add(customContextEntry(toItem, DiffStatus.MODIFIED, changes));
                }
            } else if (toItem != null) {
                addChange(changes, "body", null, toItem.body());
                addChange(changes, "status", null,
                        AgentCustomContextService.statusValue(toItem.active()));
                addChange(changes, CUSTOM_CONTEXT_WHEN, null, toItem.description());
                addChange(changes, CUSTOM_CONTEXT_KIND, null, toItem.kind().name());
                addChange(changes, CUSTOM_CONTEXT_PRIORITY, null, String.valueOf(toItem.priority()));
                entries.add(customContextEntry(toItem, DiffStatus.ADDED, changes));
            } else {
                addOldValue(changes, "body", fromItem.body());
                entries.add(customContextEntry(fromItem, DiffStatus.DELETED, changes));
            }
        }
    }

    private void diffAgent(Long from, Long to, List<DiffEntry> entries) {
        Map<String, WiringVersioning.Item> fromMap = wiringVersioning.snapshot(from);
        Map<String, WiringVersioning.Item> toMap = wiringVersioning.snapshot(to);
        Set<String> allKeys = new TreeSet<>(fromMap.keySet());
        allKeys.addAll(toMap.keySet());
        for (String key : allKeys) {
            WiringVersioning.Item fromItem = fromMap.get(key);
            WiringVersioning.Item toItem = toMap.get(key);
            List<FieldChange> changes = new ArrayList<>();
            DiffStatus status;
            WiringVersioning.Item shown;
            if (fromItem != null && toItem != null) {
                toItem.fields().forEach((field, value) -> addChange(changes, field, fromItem.fields().get(field), value));
                if (changes.isEmpty()) continue;
                status = DiffStatus.MODIFIED;
                shown = toItem;
            } else if (toItem != null) {
                toItem.fields().forEach((field, value) -> addNewValue(changes, field, value));
                status = DiffStatus.ADDED;
                shown = toItem;
            } else {
                fromItem.fields().forEach((field, value) -> addOldValue(changes, field, value));
                status = DiffStatus.DELETED;
                shown = fromItem;
            }
            entries.add(DiffEntry.builder()
                    .category(DiffCategory.AGENT)
                    .name(shown.name()).description(shown.kind())
                    .entryKey(DiffCategory.AGENT.getValue() + ":" + key)
                    .status(status).changes(changes).build());
        }
    }

    private static DiffEntry customContextEntry(AgentCustomContextService.ItemSnapshot item,
                                                DiffStatus status, List<FieldChange> changes) {
        return DiffEntry.builder()
                .category(DiffCategory.CUSTOM_CONTEXT)
                .name(item.title()).description(item.ownerKey())
                .status(status).changes(changes).build();
    }

    private Map<String, AgentCustomContextService.ItemSnapshot> customContextMap(Long versionId) {
        Map<String, AgentCustomContextService.ItemSnapshot> map = new HashMap<>();
        for (AgentCustomContextService.ItemSnapshot s
                : agentCustomContextService.snapshotForDiff(versionId)) {
            map.put(s.ownerKey() + " " + s.title(), s);
        }
        return map;
    }

    /**
     * Eval Case diff — case_key 로 짝을 짓고(행 id 는 version 마다 다르다) display_no 는 보지 않는다. 항목은
     * 번호 순으로 낸다: ADDED 를 적용하는 쪽이 이 순서대로 다음 번호를 주므로 Branch 의 순서가 이어진다.
     */
    private void diffEvalCases(Long from, Long to, List<DiffEntry> entries) {
        Map<String, EvalCaseVersionService.CaseSnapshot> fromMap = evalCaseVersionService.snapshotForDiff(from);
        Map<String, EvalCaseVersionService.CaseSnapshot> toMap = evalCaseVersionService.snapshotForDiff(to);

        List<String> keys = new ArrayList<>(toMap.keySet());
        keys.sort(Comparator.comparing((String k) -> toMap.get(k).displayNo(),
                Comparator.nullsLast(Comparator.naturalOrder())));
        fromMap.keySet().stream()
                .filter(k -> !toMap.containsKey(k))
                .sorted(Comparator.comparing((String k) -> fromMap.get(k).displayNo(),
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .forEach(keys::add);

        for (String key : keys) {
            EvalCaseVersionService.CaseSnapshot f = fromMap.get(key);
            EvalCaseVersionService.CaseSnapshot t = toMap.get(key);
            List<FieldChange> changes = new ArrayList<>();
            DiffStatus status;
            if (f != null && t != null) {
                for (String field : EvalCaseVersionService.DIFF_FIELDS) {
                    addChange(changes, field, f.fields().get(field), t.fields().get(field));
                }
                if (changes.isEmpty()) continue;
                status = DiffStatus.MODIFIED;
            } else if (t != null) {
                for (String field : EvalCaseVersionService.DIFF_FIELDS) {
                    addNewValue(changes, field, t.fields().get(field));
                }
                status = DiffStatus.ADDED;
            } else {
                for (String field : EvalCaseVersionService.DIFF_FIELDS) {
                    addOldValue(changes, field, f.fields().get(field));
                }
                status = DiffStatus.DELETED;
            }
            entries.add(DiffEntry.builder()
                    .category(DiffCategory.EVAL_CASE)
                    .name(EvalCaseVersionService.entryName(t != null ? t : f))
                    .entryKey(EvalCaseVersionService.entryKey(key))
                    .status(status).changes(changes).build());
        }
    }

    /** Tool diff — name-only 식별 (런타임도 name+status 로만 조회). */
    private void diffTools(Long from, Long to, List<DiffEntry> entries) {
        Map<String, Tool> fromMap = new LinkedHashMap<>();
        for (Tool t : toolService.findActiveByScope(from)) fromMap.put(t.getToolName(), t);
        Map<String, Tool> toMap = new LinkedHashMap<>();
        for (Tool t : toolService.findActiveByScope(to)) toMap.put(t.getToolName(), t);
        diffMaps(fromMap, toMap, DiffCategory.TOOL, Tool.VERSIONED_FIELDS, entries);
    }

    /** ResponseFormat diff — name-only 식별. */
    private void diffResponseFormats(Long from, Long to, List<DiffEntry> entries) {
        Map<String, ResponseFormat> fromMap = new LinkedHashMap<>();
        for (ResponseFormat rf : responseFormatService.findActiveByScope(from)) {
            fromMap.put(rf.getFormatName(), rf);
        }
        Map<String, ResponseFormat> toMap = new LinkedHashMap<>();
        for (ResponseFormat rf : responseFormatService.findActiveByScope(to)) {
            toMap.put(rf.getFormatName(), rf);
        }
        diffMaps(fromMap, toMap, DiffCategory.RESPONSE_FORMAT, ResponseFormat.VERSIONED_FIELDS, entries);
    }

    /** key 는 {@link #buildEntryKey} 가 만드는 최종 entryKey 와 <b>같은 형식</b>이어야 한다. */
    private Map<String, Prompt> buildPromptDiffMap(List<Prompt> prompts) {
        Map<String, Prompt> map = new LinkedHashMap<>();
        for (Prompt p : prompts) {
            String key = buildEntryKey(DiffCategory.PROMPT, p.getPromptName(), p.getDescription(), null);
            map.put(key, p);
        }
        return map;
    }

    // ===== generic diff helper =====

    private <T> void diffMaps(Map<String, T> from, Map<String, T> to,
                              DiffCategory category, List<FieldSpec<T>> fields,
                              List<DiffEntry> entries) {
        Set<String> allKeys = new HashSet<>(from.keySet());
        allKeys.addAll(to.keySet());

        for (String key : allKeys) {
            T f = from.get(key);
            T t = to.get(key);
            if (f == null) {
                List<FieldChange> changes = new ArrayList<>();
                for (FieldSpec<T> fs : fields) addNewValue(changes, fs.name(), fs.getter().apply(t));
                entries.add(entry(category, key, DiffStatus.ADDED, changes));
            } else if (t == null) {
                List<FieldChange> changes = new ArrayList<>();
                for (FieldSpec<T> fs : fields) addOldValue(changes, fs.name(), fs.getter().apply(f));
                entries.add(entry(category, key, DiffStatus.DELETED, changes));
            } else {
                List<FieldChange> changes = new ArrayList<>();
                for (FieldSpec<T> fs : fields) addChange(changes, fs.name(), fs.getter().apply(f), fs.getter().apply(t));
                if (!changes.isEmpty()) {
                    entries.add(entry(category, key, DiffStatus.MODIFIED, changes));
                }
            }
        }
    }

    /** 키가 소스 한정이면 소스(와 database·schema)를 따로 싣고 이름에서는 뗀다. 아니면 키가 곧 이름이다. */
    private static DiffEntry entry(DiffCategory category, String key, DiffStatus status,
                                   List<FieldChange> changes) {
        String[] table = tableOf(key);
        return DiffEntry.builder()
                .category(category).name(nameOf(key)).sourceId(sourceOf(key))
                .dbName(table == null ? null : table[0]).schemaName(table == null ? null : table[1])
                .status(status).changes(changes).build();
    }

    // ===== field change helpers =====

    private void addChange(List<FieldChange> changes, String field, String oldVal, String newVal) {
        if (!Objects.equals(oldVal, newVal)) {
            // old/new 는 원문이다 — applier·rebase 해소가 이 값을 그대로 저장한다. 펼친 JSON 은 사람이 보는 line diff 에만 쓴다.
            FieldChange fc = FieldChange.builder().field(field).oldValue(oldVal).newValue(newVal).build();
            String normalizedOld = tryPrettyPrintJson(oldVal);
            String normalizedNew = tryPrettyPrintJson(newVal);
            if (normalizedOld != null && normalizedNew != null
                    && (normalizedOld.contains("\n") || normalizedNew.contains("\n"))) {
                fc.setLineDiff(computeLineDiff(normalizedOld, normalizedNew));
            }
            changes.add(fc);
        }
    }

    public static String tryPrettyPrintJson(String value) {
        if (value == null || value.isBlank()) return value;
        String trimmed = value.trim();
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return value;
        try {
            var parsed = JsonMappers.DEFAULT.readTree(trimmed);
            return JsonMappers.DEFAULT.writerWithDefaultPrettyPrinter().writeValueAsString(parsed);
        } catch (Exception e) {
            return value;
        }
    }

    private void addNewValue(List<FieldChange> changes, String field, String newVal) {
        if (newVal != null && !newVal.isEmpty()) {
            changes.add(FieldChange.builder().field(field).newValue(newVal).build());
        }
    }

    private void addOldValue(List<FieldChange> changes, String field, String oldVal) {
        if (oldVal != null && !oldVal.isEmpty()) {
            changes.add(FieldChange.builder().field(field).oldValue(oldVal).build());
        }
    }

    // ===== LCS-based line diff =====

    private static final int CONTEXT_LINES = 3;

    private static List<SlDiffResult.LineDiff> computeLineDiff(String oldText, String newText) {
        String[] oldLines = oldText.split("\n", -1);
        String[] newLines = newText.split("\n", -1);

        // LCS (Longest Common Subsequence) 테이블
        int m = oldLines.length, n = newLines.length;
        int[][] dp = new int[m + 1][n + 1];
        for (int i = m - 1; i >= 0; i--) {
            for (int j = n - 1; j >= 0; j--) {
                dp[i][j] = oldLines[i].equals(newLines[j])
                        ? dp[i + 1][j + 1] + 1
                        : Math.max(dp[i + 1][j], dp[i][j + 1]);
            }
        }

        // Backtrack → raw diff (CONTEXT / REMOVED / ADDED)
        List<SlDiffResult.LineDiff> raw = new ArrayList<>();
        int i = 0, j = 0;
        while (i < m || j < n) {
            if (i < m && j < n && oldLines[i].equals(newLines[j])) {
                raw.add(SlDiffResult.LineDiff.builder().type(LineDiffType.CONTEXT).text(oldLines[i]).build());
                i++;
                j++;
            } else if (j < n && (i >= m || dp[i][j + 1] >= dp[i + 1][j])) {
                raw.add(SlDiffResult.LineDiff.builder().type(LineDiffType.ADDED).text(newLines[j]).build());
                j++;
            } else {
                raw.add(SlDiffResult.LineDiff.builder().type(LineDiffType.REMOVED).text(oldLines[i]).build());
                i++;
            }
        }

        // Context 축약: 변경 주변 CONTEXT_LINES만 남기고 나머지 CONTEXT 생략
        Set<Integer> keepIndices = new HashSet<>();
        for (int idx = 0; idx < raw.size(); idx++) {
            if (raw.get(idx).getType() != LineDiffType.CONTEXT) {
                for (int c = Math.max(0, idx - CONTEXT_LINES); c <= Math.min(raw.size() - 1, idx + CONTEXT_LINES); c++) {
                    keepIndices.add(c);
                }
            }
        }

        List<SlDiffResult.LineDiff> result = new ArrayList<>();
        for (int idx = 0; idx < raw.size(); idx++) {
            if (keepIndices.contains(idx)) {
                result.add(raw.get(idx));
            } else if (!result.isEmpty() && result.get(result.size() - 1).getType() != LineDiffType.SEPARATOR) {
                result.add(SlDiffResult.LineDiff.builder().type(LineDiffType.SEPARATOR).text("...").build());
            }
        }
        return result;
    }

}
