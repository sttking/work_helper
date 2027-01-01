package com.daquv.quvi.service.sl;

import org.springframework.context.ApplicationEventPublisher;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.dto.sl.SlBulkColumnStatusResultDto;
import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.dto.sl.SlJoinDto;
import com.daquv.quvi.dto.sl.SlExpressionDto;
import com.daquv.quvi.dto.sl.SlTableDto;
import com.daquv.quvi.dto.sl.SlSourceCommentsDto;
import com.daquv.quvi.dto.sl.ReferenceGraphDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.dto.sl.TableColumnDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.document.DocumentMaskingGuard;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.util.SingleFlight;
import com.google.common.collect.Lists;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Semantic Layer 카탈로그 CRUD.
 *
 * <p>expression `expr`은 raw SQL fragment이며, semantic column/semantic table 삭제 시 dependent 산출은
 * SQL 분석 결과 기반의 join + expression 양쪽 references 분석으로 처리한다.
 *
 * <p>⚠️ expr 을 다루는 메서드들이 받는 {@code analysisOverride} 는 <b>async worker 에서 필수</b>다 —
 * non-null 이면 ThreadLocal(userId) 해석을 건너뛰고 그 client 를 쓴다. null 로 넘기면 요청 스레드가
 * 아닌 곳에서는 SL 컨텍스트가 조용히 빈 값으로 떨어진다. admin CRUD 경로만 null 이 안전하다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SemanticLayerService {

    private final SemanticTableRepository tableRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final UniverseService universeService;
    private final SemanticColumnRepository columnRepository;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final SemanticAccessRuleRepository accessRuleRepository;
    private final SlCascadeService cascadeService;
    private final SlValidationService validationService;
    private final VersionWriteGuard versionWriteGuard;
    private final ColumnDescriptionHelper columnDescriptionHelper;
    private final TableSourceCommentHelper tableSourceCommentHelper;
    private final TransactionTemplate transactionTemplate;
    // Masking 을 켤 수 있는지(=키가 있는지)의 판정. 기동 가드와 같은 근거를 본다.
    private final StoredValueCipher storedValueCipher;
    // 화면을 다시 열 때마다 같은 버전의 참조 수 계산이 겹쳐 쌓였다 — 겹치면 하나로 접는다.
    private final SingleFlight<Long, ReferenceGraphDto> referenceGraphFlight = new SingleFlight<>();
    private final DescriptionCitationChecker descriptionCitationChecker;
    private final SemanticTablePhysicalTables physicalTables;
    private final SemanticContexts semanticContexts;
    private final SemanticNamespace semanticNamespace;
    private final ApplicationEventPublisher eventPublisher;
    private final DocumentMaskingGuard documentMaskingGuard;

    // ========== Reference graph ==========

    // 트랜잭션을 걸지 않는다 — 계산 대부분이 SQL 분석(CPU)이라, 바깥 트랜잭션이 있으면 분석 내내
    // 커넥션 하나를 쥔다. DB 가 느려지면 이 부수 계산이 공용 풀을 바닥낸다. 읽기는 repository·
    // TextStoreService·manifest 로드가 각자 짧은 트랜잭션으로 한다(읽는 entity 에 lazy 연관 접근 없음).
    public ReferenceGraphDto getReferenceGraph(Long versionId) {
        return referenceGraphFlight.run(versionId, () -> cascadeService.computeReferenceGraph(versionId));
    }

    /**
     * 저장한 설명의 인용 경고 — 저장을 막지 않으므로 저장 뒤 저작 표면(agent·화면)이 사람에게 보인다.
     *
     * @param ownerColumnId 컬럼 설명이면 그 컬럼 — 자기 이름은 인용 없이 써도 경고하지 않는다. 아니면 null
     */
    @Transactional(readOnly = true)
    public List<DescriptionCitationChecker.Finding> checkDescriptionCitations(Long versionId, String description,
                                                                             Long ownerColumnId) {
        return descriptionCitationChecker.check(versionId, description, ownerColumnId);
    }

    @Transactional(readOnly = true)
    public Set<String> getSemanticContextMemoryTitles(Long versionId) {
        return descriptionCitationChecker.memoryTitles(versionId);
    }

    // ========== Semantic Table CRUD ==========

    @Transactional(readOnly = true)
    public List<SemanticTable> getSemanticTables(Long versionId) {
        return tableRepository.findByVersionIdOrderByNameAsc(versionId);
    }

    @Transactional(readOnly = true)
    public SlSourceCommentsDto getSourceComments(Long versionId, Long tableId) {
        return tableSourceCommentHelper.read(versionId, tableId)
                .map(c -> SlSourceCommentsDto.builder().tracked(true).table(c.table()).columns(c.columns()).build())
                .orElseGet(() -> SlSourceCommentsDto.builder().tracked(false).columns(Map.of()).build());
    }

    @Transactional(readOnly = true)
    public List<TableColumnDto> getPhysicalColumns(Long versionId, Long tableId) {
        return columnRepository.findByVersionIdAndTableIdOrderByNameAsc(versionId, tableId).stream()
                .filter(el -> el.getColumn() != null && !el.getColumn().isBlank())
                .map(el -> TableColumnDto.builder()
                        .columnName(el.getColumn())
                        .dataType(el.getType())
                        .mappedType(el.getType())
                        .build())
                .toList();
    }

    @Transactional
    public SemanticTable createTable(Long versionId, SlTableDto dto) {
        versionWriteGuard.rejectIfNotWritable(versionId);
        semanticLayerChanged(versionId);
        Long universeId = layerVersionRepository.findById(versionId)
                .map(LayerVersion::getUniverseId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Version not found: " + versionId));
        DescriptionTextLimits.require(dto.getDescription(), "Semantic Table 설명");
        rejectIfTableNameShadowsPhysical(versionId, null, dto.getName(), dto.getTableName());
        // 비운 name 은 @PrePersist 가 tableName 으로 채운다 — 그 경우 tableName 하나만 보면 된다.
        SemanticNameRules.rejectIfTableNameTaken(expressionRepository, joinRepository,
                semanticContexts.citableTitles(versionId), versionId,
                dto.getName(), dto.getTableName());
        Long universeSourceId = resolveSourceCoordinate(universeId, dto.getConnectionId());
        rejectIfPhysicalTableTaken(versionId, null, universeSourceId,
                dto.getDbName(), dto.getSchemaName(), dto.getTableName());
        SemanticTable table = tableRepository.save(SemanticTable.builder()
                .versionId(versionId)
                .universeSourceId(universeSourceId)
                .name(dto.getName())
                .description(dto.getDescription())
                .dbName(dto.getDbName())
                .schemaName(dto.getSchemaName())
                .tableName(dto.getTableName())
                .build());
        return table;
    }

    /**
     * 물리 테이블에서 오지 않은 semantic table 의 소스 좌표. 소스가 하나면 유도하고, 여럿이면 <b>지목</b>을
     * 요구한다 — 아무거나 고르면 그 오류는 질의가 빈 결과를 낼 때에야 드러난다.
     *
     * <p>지목은 DB Source 로 받아 version 의 Universe 로 binding 을 푼다. binding id 를 받아 쓰면 다른
     * Universe 의 binding 이 들어와도 DB 제약도 타입도 잡지 않아, semantic table 이 자기 version 의 Universe 밖을 가리킨다.
     */
    private Long resolveSourceCoordinate(Long universeId, Long connectionId) {
        if (connectionId == null) {
            Long derived = universeService.findSoleDbBindingIdForUniverse(universeId);
            if (derived == null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "이 Universe 는 DB Source 를 하나로 좁힐 수 없습니다 — 어느 DB Source 의 테이블인지 지목해야 합니다");
            }
            return derived;
        }
        Long universeSourceId = universeService.universeSourceIdFor(universeId, connectionId);
        if (universeSourceId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "지목한 DB Source 가 이 Semantic Layer 의 Universe 에 묶여 있지 않습니다: " + connectionId);
        }
        return universeSourceId;
    }

    /**
     * 논리 name 이 다른 semantic table 의 물리 tableName 을 가리는 편집을 저장 전에 막는다
     * ({@link SemanticIdentityHelper#findTableNameShadowConflict} 가 판정과 근거를 갖는다).
     *
     * <p>여기서 막아도 import / version 복사 경로는 지나지 않으므로,
     * {@code SlValidationService.validateVersion} 이 같은 규칙을 version 전체에 다시 건다.
     */
    private void rejectIfTableNameShadowsPhysical(Long versionId, Long selfTableId,
                                                  String name, String tableName) {
        SemanticIdentityHelper.findTableNameShadowConflict(
                        tableRepository.findByVersionIdOrderByNameAsc(versionId),
                        selfTableId, name, tableName)
                .ifPresent(conflict -> {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                            "이 이름은 다른 Semantic Table 의 Physical Table 이름과 같습니다: '"
                                    + SemanticIdentityHelper.forTable(conflict) + "' 의 Physical Table '"
                                    + conflict.getTableName() + "'. 그대로 두면 그 Physical Table 을 가리켜 쓴 SQL 이"
                                    + " 이 Semantic Table 로 풀립니다 — 다른 이름을 쓰세요.");
                });
    }

    /**
     * 그 물리 테이블을 이미 다른 semantic table 이 가리키면 거부한다. 빈 database·schema 는 소스의 기본값이라 적은 값과 같은
     * 테이블일 수 있다 — DB 제약으로는 이것을 표현할 수 없어 여기서 막는다.
     */
    private void rejectIfPhysicalTableTaken(Long versionId, Long selfTableId, Long universeSourceId,
                                            String dbName, String schemaName, String tableName) {
        if (universeSourceId == null || tableName == null || tableName.isBlank()) return;
        List<SemanticTable> sameName = tableRepository
                .findAllByVersionIdAndUniverseSourceIdAndTableNameIgnoreCase(versionId, universeSourceId, tableName)
                .stream()
                .filter(m -> !Objects.equals(m.getTableId(), selfTableId))
                .toList();
        // 기본 schema 를 푸는 데 소스 접속 정보를 읽으므로 동명 테이블이 없으면 거기까지 가지 않는다.
        if (sameName.isEmpty()) return;
        SemanticTablePhysicalTables.Defaults defaults = physicalTables.defaults();
        SemanticTablePhysicalTables.Coordinate wanted = defaults.of(universeSourceId, dbName, schemaName, tableName);
        sameName.stream()
                .filter(m -> defaults.of(m).equals(wanted))
                .findFirst()
                .ifPresent(taken -> {
                    throw new BusinessException(ExceptionMessage.DUPLICATE_RESOURCE,
                            "Physical Table '" + qualifiedTableName(dbName, schemaName, tableName)
                                    + "' 은 이미 Semantic Table '" + SemanticIdentityHelper.forTable(taken)
                                    + "' 이 가리키고 있습니다 — 한 Physical Table 에는 Semantic Table 하나만 둡니다.");
                });
    }

    private static String qualifiedTableName(String dbName, String schemaName, String tableName) {
        StringBuilder sb = new StringBuilder();
        if (dbName != null && !dbName.isBlank()) sb.append(dbName).append('.');
        if (schemaName != null && !schemaName.isBlank()) sb.append(schemaName).append('.');
        return sb.append(tableName).toString();
    }

    @Transactional
    public Object updateTable(Long versionId, Long tableId, SlTableDto dto, boolean cascade) {
        SemanticTable table = tableRepository.findById(new SemanticTable.PK(tableId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Semantic Table not found: " + tableId));
        versionWriteGuard.rejectIfNotWritable(table.getVersionId());
        semanticLayerChanged(table.getVersionId());
        DescriptionTextLimits.require(dto.getDescription(), "Semantic Table 설명");

        // semantic table name 변경 시 그 semantic table 의 식별자(name 또는 tableName)를 본문에 박은
        // expression / join / evalCase 를 식별자 치환으로 OLD → NEW 자동 변경.
        // cascade=false 면 preview 만 반환해 운영자에게 modal 로 confirm 받는다.
        // dto.name 을 비우면 @PrePersist 가 tableName 으로 채우므로, resolveNextTableName 으로
        // 그 fallback 까지 미리 반영한 newName 을 계산해 cascade 에 넘긴다.
        String oldName = SemanticIdentityHelper.forTable(table);
        String newName = SemanticIdentityHelper.resolveNextTableName(table, dto.getName(), dto.getTableName());
        rejectIfTableNameShadowsPhysical(table.getVersionId(), table.getTableId(), newName,
                dto.getTableName() != null ? dto.getTableName() : table.getTableName());
        // update() 는 null 을 "그대로" 로 읽는다 — 바뀐 뒤의 좌표로 본다.
        String nextDb = dto.getDbName() != null ? dto.getDbName() : table.getDbName();
        String nextSchema = dto.getSchemaName() != null ? dto.getSchemaName() : table.getSchemaName();
        String nextTable = dto.getTableName() != null ? dto.getTableName() : table.getTableName();
        // 바뀌는 이름만 본다 — 이 규칙 전에 저장된 겹침이 설명 수정까지 막지 않게.
        SemanticNameRules.rejectIfTableNameTaken(expressionRepository, joinRepository,
                semanticContexts.citableTitles(table.getVersionId()), table.getVersionId(),
                newName == null || newName.equalsIgnoreCase(oldName) ? null : newName,
                nextTable == null || nextTable.equalsIgnoreCase(table.getTableName()) ? null : nextTable);
        if (!Objects.equals(nextDb, table.getDbName()) || !Objects.equals(nextSchema, table.getSchemaName())
                || !Objects.equals(nextTable, table.getTableName())) {
            rejectIfPhysicalTableTaken(table.getVersionId(), table.getTableId(), table.getUniverseSourceId(),
                    nextDb, nextSchema, nextTable);
        }
        if (oldName != null && newName != null && !oldName.equals(newName)) {
            SlCascadeService.RenameCascadeImpact impact = cascadeService.computeRenameImpact(
                    table.getVersionId(), SlCascadeService.RenameKind.TABLE, table, null, oldName);
            if (!impact.isEmpty()) {
                if (!cascade) {
                    return cascadeService.buildPreview(impact);
                }
                cascadeService.executeRenameCascade(impact, newName);
            }
            // 화면·agent 는 설명을 함께 실어 보낸다 — 그 글의 자기 인용도 새 이름으로 맞춘다. 안 그러면 방금
            // cascade 가 고친 자기 설명을 옛 이름 인용으로 다시 덮는다.
            dto.setDescription(SlCascadeService.renameCitations(impact, dto.getDescription(), newName));
        }

        // 이름 치환이 인용을 늘려 폭을 넘길 수 있다 — 치환 뒤의 글로도 본다.
        DescriptionTextLimits.require(dto.getDescription(), "Semantic Table 설명");
        table.update(dto.getName(), dto.getDescription(), dto.getDbName(), dto.getSchemaName(), dto.getTableName());
        return tableRepository.save(table);
    }

    @Transactional
    public CascadeDeletePreviewDto deleteTable(Long versionId, Long tableId, boolean cascade) {
        SemanticTable table = tableRepository.findById(new SemanticTable.PK(tableId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Semantic Table not found: " + tableId));
        versionWriteGuard.rejectIfNotWritable(table.getVersionId());
        semanticLayerChanged(table.getVersionId());
        String tableKey = SemanticIdentityHelper.forTable(table);

        SlCascadeService.InactiveCascadeImpact impact = cascadeService.computeImpactForTable(versionId, table);

        if (!cascade && !impact.isEmpty()) {
            return cascadeService.buildPreview(impact);
        }

        cascadeService.executeInactiveCascade(impact);
        columnDescriptionHelper.deleteByTable(versionId, tableId);
        columnRepository.deleteByVersionIdAndTableId(versionId, tableId);
        // Access Rule 은 semantic table 의 자식이나 enforced FK 가 없어(논리 참조) app 이 명시 정리.
        // version cascade(SlVersionDeletionService) 와 동일 — standalone semantic table 삭제에도 적용.
        accessRuleRepository.deleteByVersionIdAndTableId(versionId, tableId);
        tableSourceCommentHelper.delete(versionId, tableId);
        tableRepository.deleteById(new SemanticTable.PK(tableId, versionId));

        log.info("Deleted semantic table '{}' (id={}) with cascade: {} joins, {} expressions",
                tableKey, tableId, impact.dependentJoins().size(), impact.dependentExpressions().size());
        return null;
    }

    /**
     * {@link #deleteTable} 이 함께 지울 것 — 아무것도 지우지 않는다. 걷을 것이 없어도 빈 preview 다(null 이 아니다):
     * semantic table 삭제는 걷을 것이 없어도 사람이 확인하는 자리이기 때문이다.
     */
    @Transactional(readOnly = true)
    public CascadeDeletePreviewDto previewTableDeletion(Long versionId, Long tableId) {
        SemanticTable table = tableRepository.findById(new SemanticTable.PK(tableId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Semantic Table not found: " + tableId));
        return cascadeService.buildPreview(cascadeService.computeImpactForTable(versionId, table));
    }

    // ========== Semantic Column CRUD ==========

    @Transactional(readOnly = true)
    public List<SemanticColumn> getColumns(Long versionId, Long tableId) {
        List<SemanticColumn> columns =
                columnRepository.findByVersionIdAndTableIdOrderByNameAsc(versionId, tableId);
        columnDescriptionHelper.populate(columns);
        return columns;
    }

    // SQL 입력의 자동완성 후보처럼 version 의 모든 semantic column 이 한 번에 필요한 화면용 — semantic table 마다
    // 따로 읽으면 semantic table 수만큼 왕복한다.
    @Transactional(readOnly = true)
    public List<SemanticColumn> getAllColumns(Long versionId) {
        List<SemanticColumn> columns = columnRepository.findByVersionIdOrderByNameAsc(versionId);
        columnDescriptionHelper.populate(columns);
        return columns;
    }

    @Transactional(readOnly = true)
    public List<SemanticColumn> getColumnsByType(Long versionId, Long tableId, ColumnVisibility type) {
        List<SemanticColumn> columns = columnRepository
                .findByVersionIdAndTableIdAndVisibilityOrderByNameAsc(versionId, tableId, type);
        columnDescriptionHelper.populate(columns);
        return columns;
    }

    /** 이 배포가 Masking 을 켤 수 있는가 — at-rest 키가 있어야 한다. {@link #updateColumn} 가 같은 근거로 거부한다. */
    public boolean maskingAvailable() {
        return storedValueCipher.keyPresent();
    }

    /** 저장했거나, 다시 쓰일 dependent 가 있어 confirm 없이는 아무것도 저장하지 않고 미리보기만 돌려준다. */
    public sealed interface ColumnUpdate permits ColumnSaved, ColumnCascadePreview {
        // 화면은 이 둘을 응답 모양(hasDependencies)으로 가른다 — 감싸서 내보내면 미리보기를 저장 결과로 읽는다.
        Object responseBody();
    }

    public record ColumnSaved(SemanticColumn column) implements ColumnUpdate {
        @Override
        public Object responseBody() {
            return column;
        }
    }

    public record ColumnCascadePreview(CascadeDeletePreviewDto preview) implements ColumnUpdate {
        @Override
        public Object responseBody() {
            return preview;
        }
    }

    @Transactional
    public ColumnUpdate updateColumn(Long versionId, Long columnId, SlColumnDto dto, boolean cascade) {
        SemanticColumn column = columnRepository.findById(new SemanticColumn.PK(columnId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Semantic Column not found: " + columnId));
        SemanticTable guardTable = tableRepository.findById(new SemanticTable.PK(column.getTableId(), versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Semantic Table not found: " + column.getTableId()));
        versionWriteGuard.rejectIfNotWritable(guardTable.getVersionId());
        semanticLayerChanged(guardTable.getVersionId());

        // 거부는 전부 아래 rename·EXCLUDED cascade <b>앞</b>이다 — 뒤에 두면 거부 전에 파생 정의를 이미 고쳐 쓴다.
        rejectColumnFieldsThatDoNotFit(column, dto);
        ColumnMaskingRequest masking = ColumnMaskingRequest.of(dto);
        rejectMaskingTheColumnCannotTake(guardTable, column, masking, dto);
        ColumnVisibility currentType = column.getVisibility();
        ColumnVisibility requestedType = dto.getVisibility();
        // DEPRECATED 는 import-from-db 만 마킹할 수 있는 lifecycle invariant.
        if (requestedType == ColumnVisibility.DEPRECATED && currentType != ColumnVisibility.DEPRECATED) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "DEPRECATED status can only be set by import-from-db (DDL diff). "
                            + "Re-import the table to mark stale Semantic Columns.");
        }

        // 질의 표면에서 내려가는 전이의 dependent 는 rename <b>전</b>에 잰다 — rename 이 본문을 새 이름으로
        // 먼저 고쳐 쓰면, 아직 옛 이름을 든 semantic column 과 더는 맞지 않아 걷어야 할 식이 숨긴 컬럼을 가리킨 채 남는다.
        SlCascadeService.InactiveCascadeImpact inactiveImpact =
                requestedType == ColumnVisibility.EXCLUDED && currentType != requestedType
                        ? cascadeService.computeImpactForColumns(guardTable.getVersionId(), guardTable, List.of(column))
                                .withAccessRules(cascadeService.accessRulesUsing(
                                        guardTable.getVersionId(), guardTable, List.of(column)))
                        : null;

        CascadeDeletePreviewDto preview = applyRenameCascade(guardTable, column, dto, inactiveImpact, cascade);
        if (preview == null && inactiveImpact != null) {
            preview = applyInactiveCascade(inactiveImpact, cascade);
        }
        if (preview != null) {
            return new ColumnCascadePreview(preview);
        }

        column.update(dto.getName(), requestedType, null, dto.getDescription(), dto.getLabel());
        column.updatePolicyKeys(dto.getEncKey(), dto.getDecKey());
        column.updateAdditivity(dto.getAdditivity());
        column.updateNotation(dto.getNotation());
        column.updateDisplayType(dto.getDisplayType());
        masking.applyTo(column);
        SemanticColumn saved = columnRepository.save(column);
        if (dto.getDescription() != null && dto.getDescription().isEmpty()) {
            // 화면이 설명을 비우면 "" 가 온다. write("") 는 no-op 이라 text_store 행을 지워야 실제로 비워진다.
            columnDescriptionHelper.delete(saved.getVersionId(), saved.getColumnId());
        } else {
            columnDescriptionHelper.write(saved.getVersionId(), saved.getColumnId(), dto.getDescription());
        }
        return new ColumnSaved(saved);
    }

    private static void rejectColumnFieldsThatDoNotFit(SemanticColumn column, SlColumnDto dto) {
        // 이름은 바뀔 때만 본다 — 이미 저장된 이름(DB 에서 가져온 물리 이름 포함)을 그대로 두는 저장까지 막지 않는다.
        // 빈 이름은 검사 대상이 아니다 — resolveNextColumnName 이 기존대로 다룬다.
        if (SemanticIdentityHelper.normalizeName(dto.getName()) != null
                && !SemanticIdentityHelper.nameEquals(dto.getName(), SemanticIdentityHelper.forColumn(column))) {
            dto.setName(SemanticNameRules.validated(dto.getName()));
        }
        ColumnFieldLimits.require(dto.getLabel(), ColumnFieldLimits.LABEL_MAX_BYTES, "label");
        ColumnFieldLimits.require(stripped(dto.getEncKey()), ColumnFieldLimits.KEY_NAME_MAX_BYTES, "Encryption Key Name");
        ColumnFieldLimits.require(stripped(dto.getDecKey()), ColumnFieldLimits.KEY_NAME_MAX_BYTES, "Decryption Key Name");
    }

    private static String stripped(String value) {
        return value == null ? null : value.strip();
    }

    /** {@link #updateColumn} 가 이 Masking·키 이름을 거절할 것이면 같은 예외를 던진다. 아무것도 쓰지 않는다. */
    @Transactional(readOnly = true)
    public void rejectMaskingItWouldRefuse(Long versionId, Long columnId, SlColumnDto dto) {
        SemanticColumn column = columnRepository.findById(new SemanticColumn.PK(columnId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Semantic Column not found: " + columnId));
        SemanticTable table = tableRepository.findById(new SemanticTable.PK(column.getTableId(), versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Semantic Table not found: " + column.getTableId()));
        rejectMaskingTheColumnCannotTake(table, column, ColumnMaskingRequest.of(dto), dto);
    }

    private void rejectMaskingTheColumnCannotTake(SemanticTable table, SemanticColumn column,
                                                  ColumnMaskingRequest masking, SlColumnDto dto) {
        // Masking 을 켜려면 at-rest 키가 있어야 한다 — 없으면 켜는 것 자체를 여기서 막는다. 막지 않으면
        // 저장은 성공하고 다음 재기동에서 기동 가드(SensitiveAtRestKeyGuard)가 앱을 세운다: 원인(이
        // 체크박스)과 결과(기동 실패)가 재기동 하나를 사이에 두고 떨어져, 운영자가 둘을 잇지 못한다.
        if (ColumnMaskingRequest.turnsOnRecordMasking(masking.level(), column) && !storedValueCipher.keyPresent()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Hide from everyone needs an at-rest encryption key, and this deployment has none."
                            + " Set QUVI_AT_REST_KEY (base64, 32 bytes) and restart, then turn it on.");
        }
        // 문서 문장이 읽는 컬럼에는 Masking 을 켤 수 없다 — 문서 텍스트는 가리지 않아 켜도 값이 그대로 나간다.
        if (ColumnMaskingRequest.turnsOnUserMasking(masking.level(), column)) {
            documentMaskingGuard.rejectIfReadByDocumentQuery(table.getVersionId(), table, column);
        }
        // 키 이름도 같다 — 걸면 풀린 값이 문서 텍스트로 나간다. 이미 걸린 컬럼은 막지 않는다(키 이름을 지우는 저장의 탈출구).
        if (column.wouldGainKeyName(dto.getEncKey(), dto.getDecKey())) {
            documentMaskingGuard.rejectKeyNameIfReadByDocumentQuery(table.getVersionId(), table, column);
        }
        // PROXY 가 아닌 DB Source 에는 키 이름을 받아 줄 게이트웨이가 없다 — 걸어도 값은 평문으로 나가는데 운영자는 가려졌다고
        // 믿는다. 새로 걸거나 바꾸는 저장만 막는다: 저장된 이름(JSON import·연결 종류가 바뀌기 전)을 두거나 지우는 저장은 된다.
        if (column.wouldSetKeyName(dto.getEncKey(), dto.getDecKey())
                && !universeService.dbConnectionForBinding(table.getUniverseSourceId())
                        .map(DbSource::isProxy).orElse(false)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "This semantic table's DB Source is not a gateway (PROXY) connection, so an Encryption Key Name"
                            + " or Decryption Key Name cannot be set — queries run with plain values. A stored name"
                            + " can still be kept or cleared.");
        }
    }

    /**
     * semantic column 이름을 박은 expression / join 본문을 OLD → NEW 로 고쳐 쓰고 {@code dto} 설명의 자기 인용도
     * 새 이름으로 맞춘다. 다시 쓰일 본문이 있는데 {@code cascade} 가 아니면 아무것도 고치지 않고 미리보기를
     * 돌려준다 — 그 미리보기에는 {@code inactiveImpact}(nullable) 도 함께 싣는다. 그 밖에는 null.
     */
    private CascadeDeletePreviewDto applyRenameCascade(SemanticTable table, SemanticColumn column, SlColumnDto dto,
                                                       SlCascadeService.InactiveCascadeImpact inactiveImpact,
                                                       boolean cascade) {
        // dto.name 을 비우면 @PrePersist 가 column 으로 채우므로 resolveNextColumnName 으로 그 fallback 까지
        // 미리 반영한 newName 을 계산해 cascade 에 넘긴다.
        String oldName = SemanticIdentityHelper.forColumn(column);
        String newName = SemanticIdentityHelper.resolveNextColumnName(column, dto.getName());
        if (oldName == null || newName == null || oldName.equals(newName)) {
            return null;
        }
        SlCascadeService.RenameCascadeImpact impact = cascadeService.computeRenameImpact(
                table.getVersionId(), SlCascadeService.RenameKind.COLUMN, table, column, oldName);
        if (!impact.isEmpty()) {
            if (!cascade) {
                return inactiveImpact == null || inactiveImpact.isEmpty()
                        ? cascadeService.buildPreview(impact)
                        : cascadeService.buildPreview(impact, inactiveImpact);
            }
            cascadeService.executeRenameCascade(impact, newName);
        }
        dto.setDescription(SlCascadeService.renameCitations(impact, dto.getDescription(), newName));
        return null;
    }

    /**
     * 질의 표면에서 내려가는 전이는 그 컬럼을 가리키던 SQL 식과 semantic table 간 관계를 함께 걷는다. 걷을 것이
     * 있는데 {@code cascade} 가 아니면 아무것도 걷지 않고 미리보기를 돌려준다. 그 밖에는 null.
     */
    private CascadeDeletePreviewDto applyInactiveCascade(SlCascadeService.InactiveCascadeImpact inactiveImpact,
                                                         boolean cascade) {
        // EXCLUDED 를 "가역 숨김이니 dependent 는 남긴다" 로 두었던 적이 있는데, 그 가역은 dependent
        // 쪽에 존재할 수 없다: expression·join 에는 상태 축이 없어 <b>가려질 방법이 없다</b>. 남기면
        // 숨긴 컬럼의 이름이 그 식을 통해 프롬프트로 그대로 새고, 그건 숨긴 것이 아니다. 되돌릴 수
        // 있는 중간 상태가 없으므로 남기거나 지우거나 둘뿐이고, 남기는 쪽은 숨김이 아니다.
        if (!inactiveImpact.stopsExclusion()) {
            return null;
        }
        if (!cascade) {
            return cascadeService.buildPreview(inactiveImpact);
        }
        cascadeService.executeInactiveCascade(inactiveImpact);
        return null;
    }

    /**
     * 한 semantic table 안의 semantic column 여럿을 질의 표면에 올리거나 내린다.
     *
     * <p>계약: {@code targetType} 은 {@code INCLUDED}/{@code EXCLUDED} 만. 대상 semantic column 은 전부
     * {@code (versionId, tableId)} 소속이며 현재 종류도 그 둘 중 하나여야 한다 — 하나라도 어긋나면
     * <b>한 건도 바꾸지 않고</b> 거절한다.
     *
     * <p>why: {@link #updateColumn} 를 N 번 부르지 않는다. 그 경로는 매번 description 을 text store 에
     * 다시 쓰고 rename 영향을 계산하는데, 종류만 바뀌는 전환에는 둘 다 할 일이 없고 description
     * 왕복은 그 자체가 손실 위험이다.
     *
     * <p>계약: {@code → EXCLUDED} 는 {@link #updateColumn} 와 같은 status cascade 를 대상 집합에 한 번
     * 건다 — 내려가는 컬럼들을 참조하는 expression / join 을 한 impact 로 모아,
     * {@code cascade=false} 면 {@link CascadeDeletePreviewDto} 를 돌려주고 아무것도 바꾸지 않는다.
     * 걷을 것이 없으면 preview 없이 바로 전환한다. 반환은 그래서 preview 아니면
     * {@link SlBulkColumnStatusResultDto} 다.
     */
    @Transactional
    public Object setColumnStatuses(Long versionId, Long tableId,
            List<Long> columnIds, ColumnVisibility targetType, boolean cascade) {
        return setColumnStatuses(versionId, tableId, columnIds, targetType, cascade, false);
    }

    /**
     * @param stopOnCitations 걷힐 것 없이 내리는 컬럼을 인용한 설명만 있어도 {@code cascade=false} 면 preview 로 멈춘다
     */
    @Transactional
    public Object setColumnStatuses(Long versionId, Long tableId,
            List<Long> columnIds, ColumnVisibility targetType, boolean cascade, boolean stopOnCitations) {
        if (targetType != ColumnVisibility.INCLUDED && targetType != ColumnVisibility.EXCLUDED) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "일괄 전환의 목표 종류는 INCLUDED 또는 EXCLUDED 만 가능합니다: " + targetType
                            + ". DEPRECATED 는 import-from-db 만 마킹합니다.");
        }
        if (columnIds == null || columnIds.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "대상 Semantic Column 이 없습니다.");
        }
        versionWriteGuard.rejectIfNotWritable(versionId);
        semanticLayerChanged(versionId);

        // 요청이 실어 온 id 를 그대로 믿지 않고 이 semantic table 의 semantic column 에서 고른다 — 남의 semantic table 것이
        // 섞여 오면 아래에서 통째로 거절된다.
        Set<Long> requested = new LinkedHashSet<>(columnIds);
        Map<Long, SemanticColumn> owned = columnRepository
                .findByVersionIdAndTableIdOrderByNameAsc(versionId, tableId).stream()
                .filter(e -> requested.contains(e.getColumnId()))
                .collect(Collectors.toMap(SemanticColumn::getColumnId, e -> e));

        List<Long> foreign = requested.stream().filter(id -> !owned.containsKey(id)).toList();
        if (!foreign.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 Semantic Table 의 Semantic Column 이 아닙니다: " + foreign);
        }

        // 조용히 건너뛰지 않는 이유: DEPRECATED(물리 부재)는 다른 처분을 받는 종류다. 섞인 채로
        // 일부만 처리하면 성공 응답 뒤에 처리되지 않은 선택이 남는다.
        List<String> ineligible = owned.values().stream()
                .filter(e -> e.getVisibility() != ColumnVisibility.INCLUDED
                        && e.getVisibility() != ColumnVisibility.EXCLUDED)
                .map(e -> SemanticIdentityHelper.forColumn(e) + "(" + e.getVisibility() + ")")
                .toList();
        if (!ineligible.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "INCLUDED/EXCLUDED 가 아닌 Semantic Column 은 일괄 전환 대상이 아닙니다: " + ineligible);
        }

        List<SemanticColumn> dirty = owned.values().stream()
                .filter(e -> e.getVisibility() != targetType)
                .toList();

        // 질의 표면에서 내려가는 컬럼들의 dependent 는 단건 경로와 같은 이유로 함께 걷는다 — 남기면
        // 숨긴 컬럼 이름이 그 식을 통해 프롬프트로 샌다. 걷힐 것이 있거나 그 컬럼을 쓰는 Access Rule 이 있을 때만 확인을
        // 요구한다 — Access Rule 은 걷지 않는다(내린 뒤 고칠 때까지 결함으로 남는다).
        if (targetType == ColumnVisibility.EXCLUDED && !dirty.isEmpty()) {
            SemanticTable table = tableRepository.findById(new SemanticTable.PK(tableId, versionId))
                    .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Semantic Table not found: " + tableId));
            SlCascadeService.InactiveCascadeImpact impact =
                    cascadeService.computeImpactForColumns(versionId, table, dirty)
                            .withAccessRules(cascadeService.accessRulesUsing(versionId, table, dirty));
            // 화면은 운영자 자신이 내리니 인용 설명만으로는 멈추지 않는다. agent 의 호출은 숨긴 대상을 가리키게 될 설명을
            // 운영자가 카드로 먼저 보게 한다 — 그 전환은 agent 혼자 정하지 않는다.
            boolean stopsForCitations = stopOnCitations && !impact.citingDescriptions().isEmpty();
            if (impact.stopsExclusion() || stopsForCitations) {
                if (!cascade) {
                    return cascadeService.buildPreview(impact);
                }
                cascadeService.executeInactiveCascade(impact);
            }
        }

        int changed = dirty.size();
        for (SemanticColumn column : dirty) {
            column.setVisibility(targetType);
        }
        if (!dirty.isEmpty()) {
            columnRepository.saveAll(dirty);
        }

        log.info("Bulk semantic column status: version={}, table={}, target={}, changed={}, unchanged={}",
                versionId, tableId, targetType, changed, owned.size() - changed);
        return new SlBulkColumnStatusResultDto(changed, owned.size() - changed);
    }

    @Transactional
    public CascadeDeletePreviewDto deleteColumn(Long versionId, Long columnId, boolean cascade) {
        SemanticColumn column = columnRepository.findById(new SemanticColumn.PK(columnId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Semantic Column not found: " + columnId));
        SemanticTable table = tableRepository.findById(new SemanticTable.PK(column.getTableId(), versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Semantic Table not found: " + column.getTableId()));
        versionWriteGuard.rejectIfNotWritable(table.getVersionId());
        semanticLayerChanged(table.getVersionId());

        // Lifecycle invariant: 물리 삭제는 DEPRECATED 상태에서만. EXCLUDED 등 활성 lifecycle 단계의
        // semantic column 은 자료 영향이 크고, "import-from-db 가 컬럼 소실을 확정한 후" delete 하는 것이
        // safe path.
        if (column.getVisibility() != ColumnVisibility.DEPRECATED) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Semantic Column must be DEPRECATED before delete. EXCLUDE the Semantic Column first, "
                            + "then re-import the table from DB to mark it DEPRECATED.");
        }

        String tableKey = SemanticIdentityHelper.forTable(table);
        String columnKey = SemanticIdentityHelper.forColumn(column);

        SlCascadeService.InactiveCascadeImpact impact = cascadeService.computeImpactForColumns(
                versionId, table, List.of(column));

        if (!cascade && !impact.isEmpty()) {
            return cascadeService.buildPreview(impact);
        }

        cascadeService.executeInactiveCascade(impact);
        columnDescriptionHelper.delete(versionId, columnId);
        columnRepository.deleteById(new SemanticColumn.PK(columnId, versionId));

        log.info("Deleted semantic column '{}.{}' (id={}) with cascade: {} joins, {} expressions",
                tableKey, columnKey, columnId,
                impact.dependentJoins().size(), impact.dependentExpressions().size());
        return null;
    }

    /**
     * {@link #deleteColumn} 이 함께 지울 것과 남길 것 — 아무것도 지우지 않는다. 걷을 것이 없으면 목록이 빈 preview 다(null 이
     * 아니다).
     */
    @Transactional(readOnly = true)
    public CascadeDeletePreviewDto previewColumnDeletion(Long versionId, Long columnId) {
        SemanticColumn column = columnRepository.findById(new SemanticColumn.PK(columnId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Semantic Column not found: " + columnId));
        SemanticTable table = tableRepository.findById(new SemanticTable.PK(column.getTableId(), versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Semantic Table not found: " + column.getTableId()));
        return cascadeService.buildPreview(cascadeService.computeImpactForColumns(versionId, table, List.of(column)));
    }

    // ========== Expression CRUD ==========

    @Transactional(readOnly = true)
    public List<SemanticExpression> getExpressions(Long versionId) {
        return expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);
    }

    public SemanticExpression createExpression(Long versionId, SlExpressionDto dto) {
        return createExpression(versionId, dto, null);
    }

    public SemanticExpression createExpression(Long versionId, SlExpressionDto dto,
            SqlAnalysisService analysisOverride) {
        versionWriteGuard.checkWritable(versionId);
        String name = SemanticNameRules.validated(dto.getName());
        String expr = dto.getExpr() == null ? null : dto.getExpr().trim();
        boolean referenceable = Boolean.TRUE.equals(dto.getReferenceable());
        validationService.validateExpressionExpr(versionId, expr, analysisOverride);
        validationService.validateExpressionCalls(versionId, null, name, expr, referenceable);

        return transactionTemplate.execute(status -> {
            versionWriteGuard.rejectIfNotWritable(versionId);
            assertNameFree(versionId, name, null, null);
            SemanticExpression expression = expressionRepository.save(SemanticExpression.builder()
                    .versionId(versionId)
                    .name(name)
                    .expr(expr)
                    .referenceable(referenceable)
                    .build());
            semanticLayerChanged(versionId);
            return expression;
        });
    }

    public SemanticExpression updateExpression(Long versionId, Long expressionId, SlExpressionDto dto) {
        return updateExpression(versionId, expressionId, dto, null);
    }

    public SemanticExpression updateExpression(Long versionId, Long expressionId, SlExpressionDto dto,
            SqlAnalysisService analysisOverride) {
        SemanticExpression expression = expressionRepository
                .findById(new SemanticExpression.PK(expressionId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Expression not found: " + expressionId));
        versionWriteGuard.checkWritable(expression.getVersionId());
        String previousName = expression.getName();
        String newName = dto.getName() == null ? null : SemanticNameRules.validated(dto.getName());
        boolean nameChanged = newName != null && !SemanticIdentityHelper.nameEquals(newName, previousName);
        String newExpr = null;
        boolean exprChanged = false;
        if (dto.getExpr() != null) {
            newExpr = dto.getExpr().trim();
            if (!Objects.equals(newExpr, expression.getExpr())) {
                validationService.validateExpressionExpr(expression.getVersionId(), newExpr, analysisOverride);
                exprChanged = true;
            }
        }
        boolean referenceableChanged = dto.getReferenceable() != null
                && dto.getReferenceable() != expression.isReferenceable();
        boolean referenceable = referenceableChanged ? dto.getReferenceable() : expression.isReferenceable();
        if (exprChanged || nameChanged || referenceableChanged) {
            validationService.validateExpressionCalls(expression.getVersionId(), expression,
                    nameChanged ? newName : previousName, exprChanged ? newExpr : expression.getExpr(), referenceable);
        }

        final String finalNewName = newName;
        final String finalNewExpr = newExpr;
        final boolean finalNameChanged = nameChanged;
        final boolean finalExprChanged = exprChanged;
        final boolean finalReferenceableChanged = referenceableChanged;
        return transactionTemplate.execute(status -> {
            versionWriteGuard.rejectIfNotWritable(expression.getVersionId());
            if (finalNameChanged) {
                assertNameFree(expression.getVersionId(), finalNewName, SemanticNamespace.Holder.EXPRESSION, expressionId);
            }
            expression.update(finalNameChanged ? finalNewName : null, finalExprChanged ? finalNewExpr : null);
            if (finalReferenceableChanged) {
                expression.setReferenceable(referenceable);
            }
            SemanticExpression saved = expressionRepository.save(expression);
            if (finalNameChanged) {
                cascadeService.renameNameCitations(saved.getVersionId(), previousName, finalNewName);
                cascadeService.renameExpressionCalls(saved.getVersionId(), previousName, finalNewName);
            }
            semanticLayerChanged(saved.getVersionId());
            return saved;
        });
    }

    @Transactional
    public CascadeDeletePreviewDto deleteExpression(Long versionId, Long expressionId, boolean cascade) {
        SemanticExpression expression = expressionRepository
                .findById(new SemanticExpression.PK(expressionId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Expression not found: " + expressionId));
        versionWriteGuard.rejectIfNotWritable(expression.getVersionId());
        String expressionName = expression.getName();

        List<SemanticExpression> callers = expressionsDeletedWith(versionId, expressionName);
        // 부르는 식이 없어도 인용이 있으면 미리보기가 선다. 인용 조회는 버전 전체 설명을 훑는다 — 확인된 삭제에서는 쓰지
        // 않으니 돌리지 않는다.
        if (!cascade) {
            SlCascadeService.CitingDescriptions citing = citingExpression(versionId, expression, callers);
            if (!callers.isEmpty() || !citing.isEmpty()) {
                return cascadeService.buildPreview(callers, List.of(), citing);
            }
        }

        if (!callers.isEmpty()) {
            expressionRepository.deleteAllInBatch(callers);
        }
        expressionRepository.deleteById(new SemanticExpression.PK(expressionId, versionId));
        semanticLayerChanged(versionId);

        log.info("Deleted expression '{}' (id={}) with cascade: {} callers",
                expressionName, expressionId, callers.size());
        return null;
    }


    /**
     * 확인된 삭제({@code cascade=true})를 여럿에 한 번에 한다 — expression 을 한 번 읽고 호출 그래프를 한 번 지어, 지울 것과
     * 그것을 (거슬러) 부르는 것을 함께 지운다. 이미 없는 id 는 건너뛴다.
     */
    @Transactional
    public void deleteExpressions(Long versionId, Set<Long> expressionIds) {
        versionWriteGuard.rejectIfNotWritable(versionId);
        List<SemanticExpression> all = expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);
        List<SemanticExpression> targets = all.stream().filter(e -> expressionIds.contains(e.getExpressionId())).toList();
        if (targets.isEmpty()) {
            return;
        }
        Set<String> targetNames = targets.stream().map(SemanticExpression::getName).collect(Collectors.toSet());
        List<SemanticExpression> callers = cascadeService.callGraph(versionId, all).transitiveCallers(targetNames);
        for (List<SemanticExpression> chunk : Lists.partition(callers, TextStoreService.IN_CHUNK)) {
            expressionRepository.deleteAllInBatch(chunk);
        }
        // 지울 것은 영속성 컨텍스트에서도 빠져야 이어서 읽는 쪽이 지운 행을 되살려 읽지 않는다(deleteExpression 의 deleteById 와 같다)
        expressionRepository.deleteAll(targets);
        semanticLayerChanged(versionId);

        log.info("Deleted {} expressions of version {} with cascade: {} callers",
                targets.size(), versionId, callers.size());
    }

    /**
     * {@link #deleteExpression} 이 함께 지울 것과 남길 인용 — 아무것도 지우지 않는다. 걷을 것도 남는 인용도 없으면 목록이 빈
     * preview 다(null 이 아니다).
     */
    @Transactional(readOnly = true)
    public CascadeDeletePreviewDto previewExpressionDeletion(Long versionId, Long expressionId) {
        SemanticExpression expression = expressionRepository
                .findById(new SemanticExpression.PK(expressionId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Expression not found: " + expressionId));
        List<SemanticExpression> callers = expressionsDeletedWith(versionId, expression.getName());
        return cascadeService.buildPreview(callers, List.of(), citingExpression(versionId, expression, callers));
    }

    // 다른 expression 이 EXPRESSION('이름') 으로 부르면 그것도(거슬러 올라가며) 함께 사라진다 — 남기면 부를 것이
    // 없어 실행마다 거부되는 조각이 프롬프트에 남는다. Eval Case 의 Gold SQL 은 편 뒤의 문장으로 저장돼 호출이 없다.
    @Transactional(readOnly = true)
    public List<SemanticExpression> expressionsDeletedWith(Long versionId, String name) {
        return cascadeService.callGraph(versionId, expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId))
                .transitiveCallers(Set.of(name));
    }

    // 이 식이나 함께 지워질 부르는 식을 [[이름]] 으로 인용한 설명은 고치지 않고 남는다 — 지우기 전에 보인다(SL-I42).
    // 함께 지워질 식(자기·부르는 식)의 주석은 같이 사라지므로 뺀다.
    private SlCascadeService.CitingDescriptions citingExpression(Long versionId, SemanticExpression expression,
                                                                 List<SemanticExpression> callers) {
        Set<Long> removedIds = new HashSet<>();
        removedIds.add(expression.getExpressionId());
        callers.forEach(c -> removedIds.add(c.getExpressionId()));
        SlCascadeService.CitingDescriptions found = cascadeService.findCitingDescriptions(versionId,
                SlCascadeService.orCitesGone(text -> DescriptionCitations.citesName(text, expression.getName()),
                        callers),
                Set.of(), Set.of());
        return new SlCascadeService.CitingDescriptions(found.semanticTables(), found.semanticColumns(),
                found.expressions().stream().filter(e -> !removedIds.contains(e.getExpressionId())).toList(),
                found.joins(), found.contexts());
    }

    /** 이 이름을 {@code EXPRESSION('name')} 으로 바로 부르는 expression 의 이름 — 이름을 바꾸면 이것들이 함께 고쳐진다. */
    @Transactional(readOnly = true)
    public List<String> expressionCallers(Long versionId, String name) {
        return cascadeService.callGraph(versionId, expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId))
                .directCallers(name).stream().map(SemanticExpression::getName).toList();
    }

    // ========== Join CRUD ==========

    @Transactional(readOnly = true)
    public List<SemanticJoin> getJoins(Long versionId) {
        return joinRepository.findByVersionIdOrderByNameAsc(versionId);
    }

    /**
     * 새 Expression 의 식을 저장하지 않고 {@link #createExpression} 의 검사만 돌린다 — 막히면 그 거절 문구, 통과하면 null. 이름이
     * 이미 있는지와 Version 이 쓰기 가능한지는 보지 않는다: main 에 대고 "반영하면 식이 통과할까" 를 미리 보는 용도다.
     */
    public String refusalOfNewExpression(Long versionId, String name, String expr, boolean referenceable) {
        try {
            String validName = SemanticNameRules.validated(name);
            String trimmed = expr == null ? null : expr.trim();
            validationService.validateExpressionExpr(versionId, trimmed, null);
            validationService.validateExpressionCalls(versionId, null, validName, trimmed, referenceable);
            return null;
        } catch (BusinessException e) {
            return e.getMessage();
        }
    }

    /** 새 Join 의 식을 저장하지 않고 {@link #createJoin} 의 검사만 돌린다 — {@link #refusalOfNewExpression} 과 같은 계약. */
    public String refusalOfNewJoin(Long versionId, String name, String expr) {
        try {
            SemanticNameRules.validated(name);
            validationService.validateJoinExpr(versionId, expr == null ? null : expr.trim(), null);
            return null;
        } catch (BusinessException e) {
            return e.getMessage();
        }
    }

    public SemanticJoin createJoin(Long versionId, SlJoinDto dto) {
        return createJoin(versionId, dto, null);
    }

    public SemanticJoin createJoin(Long versionId, SlJoinDto dto, SqlAnalysisService analysisOverride) {
        versionWriteGuard.checkWritable(versionId);
        String name = SemanticNameRules.validated(dto.getName());
        String expr = dto.getExpr() == null ? null : dto.getExpr().trim();
        validationService.validateJoinExpr(versionId, expr, analysisOverride);

        return transactionTemplate.execute(status -> {
            versionWriteGuard.rejectIfNotWritable(versionId);
            assertNameFree(versionId, name, null, null);
            SemanticJoin created = joinRepository.save(SemanticJoin.builder()
                    .versionId(versionId)
                    .name(name)
                    .expr(expr)
                    .build());
            semanticLayerChanged(versionId);
            return created;
        });
    }

    public SemanticJoin updateJoin(Long versionId, Long joinId, SlJoinDto dto) {
        return updateJoin(versionId, joinId, dto, null);
    }

    public SemanticJoin updateJoin(Long versionId, Long joinId, SlJoinDto dto,
            SqlAnalysisService analysisOverride) {
        SemanticJoin join = joinRepository.findById(new SemanticJoin.PK(joinId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Join not found: " + joinId));
        versionWriteGuard.checkWritable(join.getVersionId());
        String previousName = join.getName();
        String newName = dto.getName() == null ? null : SemanticNameRules.validated(dto.getName());
        boolean nameChanged = newName != null && !SemanticIdentityHelper.nameEquals(newName, previousName);
        String newExpr = null;
        boolean exprChanged = false;
        if (dto.getExpr() != null) {
            newExpr = dto.getExpr().trim();
            if (!Objects.equals(newExpr, join.getExpr())) {
                validationService.validateJoinExpr(join.getVersionId(), newExpr, analysisOverride);
                exprChanged = true;
            }
        }

        final String finalNewName = newName;
        final String finalNewExpr = newExpr;
        final boolean finalNameChanged = nameChanged;
        final boolean finalExprChanged = exprChanged;
        return transactionTemplate.execute(status -> {
            versionWriteGuard.rejectIfNotWritable(join.getVersionId());
            if (finalNameChanged) {
                assertNameFree(join.getVersionId(), finalNewName, SemanticNamespace.Holder.JOIN, joinId);
            }
            join.update(finalNameChanged ? finalNewName : null, finalExprChanged ? finalNewExpr : null);
            SemanticJoin updated = joinRepository.save(join);
            if (finalNameChanged) {
                cascadeService.renameNameCitations(updated.getVersionId(), previousName, finalNewName);
            }
            semanticLayerChanged(updated.getVersionId());
            return updated;
        });
    }

    @Transactional
    public void deleteJoin(Long versionId, Long joinId) {
        SemanticJoin join = joinRepository.findById(new SemanticJoin.PK(joinId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Join not found: " + joinId));
        versionWriteGuard.rejectIfNotWritable(join.getVersionId());
        joinRepository.delete(join);
        semanticLayerChanged(join.getVersionId());
    }

    private void assertNameFree(Long versionId, String name, SemanticNamespace.Holder self, Long selfId) {
        Set<SemanticNamespace.Holder> holders = semanticNamespace.holders(versionId, name, self, selfId);
        if (!holders.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "같은 이름의 " + SemanticNamespace.labels(holders) + " 이 이미 있습니다 — Expression·Join·Skill·테이블은 [["
                            + name + "]] 인용이 가리키는 한 이름공간입니다: " + name);
        }
    }

    // 이 Version 의 Semantic Layer 를 읽어 지은 cache(검색·참조·label·join 인접 색인, Code Mapping)는 이 Version 변경 하나로
    // 커밋 뒤에 비운다. 트랜잭션 안에서 loader 를 직접 비우면 비운 뒤 커밋 전에 다른 트랜잭션이 옛 데이터로 다시 채우고,
    // 수명이 없는 cache(label·참조 색인)는 다음 무효화까지 그대로 남는다 — 그래서 이 서비스는 loader 를 쥐지 않는다.
    // 되돌려진 쓰기는 비우지 않고, 바꾸지 않고 끝난 호출(cascade 미리보기)은 한 번 더 지어질 뿐이다.
    private void semanticLayerChanged(Long versionId) {
        eventPublisher.publishEvent(new SemanticCacheEvents.VersionChanged(versionId));
    }
}
