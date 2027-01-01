package com.daquv.quvi.service.sl.io;

import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.DescriptionTextLimits;
import com.daquv.quvi.service.sl.SemanticNameRules;
import com.daquv.quvi.service.sl.SemanticTablePhysicalTables;
import com.daquv.quvi.service.sl.SlCascadeService;
import com.daquv.quvi.service.sl.TableSourceCommentHelper;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.util.Utf8Text;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.dto.sl.SlImportPreviewDto;
import com.daquv.quvi.dto.sl.SlImportRequest;
import com.daquv.quvi.dto.sl.SlImportResultDto;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.service.sl.drift.TablesImportedFromDb;
import com.daquv.quvi.util.Strings;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

@Slf4j
@Service
@RequiredArgsConstructor
public class SlImportService {

    private final InformationSchemaService introspectionService;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final SlCascadeService cascadeService;
    private final ColumnDescriptionHelper columnDescriptionHelper;
    private final TableSourceCommentHelper tableSourceCommentHelper;

    private final LayerVersionRepository layerVersionRepository;
    private final UniverseService universeService;
    private final VersionWriteGuard versionWriteGuard;
    private final ApplicationEventPublisher eventPublisher;
    private final SemanticTablePhysicalTables physicalTables;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final SemanticContexts semanticContexts;
    private final DbSourceService dbConnectionService;
    private final PlatformTransactionManager transactionManager;

    /** 미리보기에서 조회한 컬럼을 가져오기가 다시 쓰는 시간. */
    static final Duration PREVIEWED_COLUMNS_TTL = Duration.ofMinutes(5);

    /**
     * 미리보기가 조회한 컬럼 — 가져오기가 같은 테이블을 DB 에 다시 묻지 않게. 인스턴스 로컬이라 다른 인스턴스로
     * 간 가져오기는 그냥 다시 조회한다. 가져오기가 쓰면 비우고, 만료분은 미리보기 때 청소한다.
     */
    private final Map<PreviewedColumnsKey, PreviewedColumns> previewedColumns = new ConcurrentHashMap<>();

    // 테스트가 TTL 만료를 기다리지 않고 시계를 앞당기는 자리 — final 로 묶으면 그 테스트가 5분을 잔다.
    LongSupplier nanoClock = System::nanoTime;

    private record PreviewedColumnsKey(Long connectionId, String schema, String tableName) {
    }

    private record PreviewedColumns(List<DbColumnMetadataDto> columns, long expiresAtNanos) {
    }

    /** 트랜잭션은 안에서 연다 — 바깥 트랜잭션 안에서 부르면 고객 DB 카탈로그 조회가 그 안에서 돈다. */
    public SlImportResultDto importFromDb(Long versionId, SlImportRequest request) {
        // 카탈로그 조회는 고객 DB 응답을 기다린다 — 트랜잭션 안에서 돌면 그동안 quvi DB 연결과 쓴 사람 기록이 붙들린다.
        // 살아 있는 Branch 가 아니면 조회 전에 거절하고, 쓴 사람·시각은 커밋될 트랜잭션 안에서 다시 판정하며 남긴다.
        versionWriteGuard.checkWritable(versionId);
        rejectIfCatalogNotRead(request);
        TableComments tableComments = buildTableCommentMap(request);
        Map<String, List<DbColumnMetadataDto>> columnsByTable = loadColumnsForImport(request);
        SlImportResultDto result = inTransaction(false, () -> {
            versionWriteGuard.rejectIfNotWritable(versionId);
            return importFromDb(versionId, request, tableComments, columnsByTable);
        });
        eventPublisher.publishEvent(tablesRead(versionId, request, tableComments, columnsByTable));
        return result;
    }

    // Drift Watch 가 이 읽기로 그 table 들의 표시를 main 과 다시 견준다. comment 를 모르는 table 은 뺀다 — 모르는 comment 를
    // "comment 없음" 으로 넘기면 기록이 비어 있던 comment 변경을 되돌아간 것으로 읽는다.
    private TablesImportedFromDb tablesRead(Long versionId, SlImportRequest request, TableComments tableComments,
                                            Map<String, List<DbColumnMetadataDto>> columnsByTable) {
        List<DbTableMetadataDto> tables = new ArrayList<>();
        Map<String, List<DbColumnMetadataDto>> columns = new HashMap<>();
        for (Map.Entry<String, List<DbColumnMetadataDto>> e : columnsByTable.entrySet()) {
            if (!tableComments.knows(e.getKey()) || e.getValue() == null || e.getValue().isEmpty()) continue;
            if (e.getValue().stream().anyMatch(DbColumnMetadataDto::isCommentUnread)) continue;
            tables.add(DbTableMetadataDto.builder().tableName(e.getKey()).comment(tableComments.of(e.getKey())).build());
            columns.put(e.getKey(), e.getValue());
        }
        return new TablesImportedFromDb(versionId, resolveSourceCoordinate(versionId, request.getConnectionId()),
                Strings.blankToNull(request.getSchema()), tables, columns);
    }

    private SlImportResultDto importFromDb(Long versionId, SlImportRequest request, TableComments tableComments,
                                           Map<String, List<DbColumnMetadataDto>> columnsByTable) {
        int tablesCreated = 0;
        int tablesSkipped = 0;
        int tablesVerified = 0;
        int columnsCreated = 0;
        int columnsSkipped = 0;
        int columnsDeprecated = 0;
        int commentsChanged = 0;
        Set<Long> tablesTouched = new LinkedHashSet<>();
        Map<SemanticTable, List<SemanticColumn>> cascadeByTable = new LinkedHashMap<>();

        // 가져오려는 DbSource 가 이 version 의 Universe 안에서 어느 binding 인가 — 그것이 좌표다.
        Long universeSourceId = resolveSourceCoordinate(versionId, request.getConnectionId());

        for (String tableName : request.getTableNames()) {
            Optional<SemanticTable> existingOpt = physicalTables.find(versionId, universeSourceId,
                    request.getDatabase(), request.getSchema(), tableName);

            List<DbColumnMetadataDto> columns = columnsByTable.getOrDefault(tableName, List.of());

            if (existingOpt.isPresent()) {
                SemanticTable semanticTable = existingOpt.get();
                // semantic table 조회는 IgnoreCase 인데 컬럼 조회는 DB 표기 그대로다 — DB 가 ORDERS 인데
                // tableName 이 orders 로 들어오면 semantic table 은 찾히고 컬럼만 빈 리스트로 돌아온다.
                // 예외가 아니라 정상 결과의 모양이라, 그대로 진행하면 전 컬럼이 "사라진 컬럼"으로
                // 판정되어 DEPRECATED + dependent expression/join cascade 삭제까지 간다.
                if (columns.isEmpty()) throw noColumnsRead(tableName, semanticTable);
                rejectIfSpellingUnknown(semanticTable, tableComments, tableName);
                if (semanticTable.isUnverified()) {
                    semanticTable.clearUnverified();
                    adoptPhysicalAxis(semanticTable, tableComments.catalogSpelling(tableName), columns);
                    tablesVerified++;
                    tablesTouched.add(semanticTable.getTableId());
                }
                // 새 컬럼을 붙이기 전에 센다 — 방금 들어온 컬럼은 기록이 없어서 전부 "comment 가 생겼다"로 읽힌다.
                commentsChanged += recordSourceComments(semanticTable, tableComments, tableName, columns);

                int[] counts = addNewColumnsOnly(semanticTable, columns);
                columnsCreated += counts[0];
                columnsSkipped += counts[1];
                tablesSkipped++;

                DeprecatedColumns deprecation = deprecateMissingColumns(semanticTable, columns);
                List<SemanticColumn> deprecated = deprecation.all();
                columnsDeprecated += deprecated.size();
                if (!deprecation.wereIncluded().isEmpty()) {
                    cascadeByTable.put(semanticTable, deprecation.wereIncluded());
                }

                if (counts[0] > 0 || !deprecated.isEmpty()) {
                    tablesTouched.add(semanticTable.getTableId());
                }

                log.info("Semantic table '{}' (table {}) already exists: {} new, {} skipped, {} deprecated",
                        semanticTable.getName(), tableName, counts[0], counts[1], deprecated.size());
            } else {
                // 컬럼 조회는 dialect 에 따라 대소문자를 접어 찾기도 한다(Oracle 은 대문자로 다시 찾는다) — 읽혔다고 요청
                // 표기가 DB 표기인 것은 아니다. 저장은 카탈로그의 표기로 한다.
                String physicalName = tableComments.catalogSpelling(tableName);
                rejectIfNewTableNameTaken(versionId, physicalName);
                // 빈 컬럼으로 만들면 DB 에 없는 표기의 빈 semantic table 이 남는다 — 다음 가져오기는 대소문자를 접어 이것을
                // 찾고 컬럼만 붙이므로 그 표기는 끝내 고쳐지지 않는다.
                if (columns.isEmpty()) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                            "테이블 '" + tableName + "' 에서 컬럼을 하나도 읽지 못했다."
                                    + " 테이블 이름의 대소문자가 DB 표기와 다르거나 스키마가 맞지 않는지 확인할 것");
                }

                // saveAndFlush: 부모 semantic table 을 자식 semantic column INSERT 전에 즉시 DB 에 반영.
                // hibernate.order_inserts=true + batch_size 환경에서, semantic column 은 semantic table 과
                // @ManyToOne 연관이 아니라 scalar tableId 라 Hibernate 가 semantic column→semantic table 의존성을
                // 모른다. flush 시 child(quvi_semantic_element) 배치가 parent 보다 먼저 실행되면
                // fk_qse_model 위반이 나므로 즉시 flush 로 차단 (SlExportImportService 동일 패턴).
                SemanticTable semanticTable = tableRepository.saveAndFlush(SemanticTable.builder()
                        .versionId(versionId)
                        .universeSourceId(universeSourceId)
                        .tableName(physicalName)
                        .schemaName(request.getSchema())
                        .dbName(request.getDatabase())
                        .description(resolveTableDescription(tableComments, tableName))
                        .build());
                tablesCreated++;
                tablesTouched.add(semanticTable.getTableId());
                observedComments(null, tableComments, tableName, columns).ifPresent(observed ->
                        tableSourceCommentHelper.write(semanticTable.getVersionId(), semanticTable.getTableId(), observed));

                for (DbColumnMetadataDto col : columns) {
                    createColumn(semanticTable, col.getColumnName(), col.getMappedType(), col.getComment());
                    columnsCreated++;
                }

                log.info("Imported table {} → semantic table '{}' with {} semantic columns",
                        physicalName, semanticTable.getName(), columns.size());
            }
        }

        DriftCascade cascade = cascadeDeprecated(versionId, cascadeByTable);

        // db import 는 versionId 를 그대로 두고 semantic table/semantic column 설명을 in-place 갱신하므로, warmed 된
        // retriever 색인이 stale 된다. 데이터 변경(import/merge)도 retriever 색인을 무효화해야 하며,
        // SemanticCacheEvents 의 이벤트 일원화 의도대로 로더를 직접 호출하지 않고 이 이벤트로 위임한다
        // (SemanticCacheInvalidator.onVersionChanged 가 수신). 진입부 rejectIfNotWritable 때문에
        // import 대상은 항상 branch 라 versionId 를 쥐고 있고, surgical VersionChanged 로 충분하다.
        eventPublisher.publishEvent(new SemanticCacheEvents.VersionChanged(versionId));

        return SlImportResultDto.builder()
                .tablesCreated(tablesCreated)
                .tablesSkipped(tablesSkipped)
                .tablesVerified(tablesVerified)
                .columnsCreated(columnsCreated)
                .columnsSkipped(columnsSkipped)
                .columnsDeprecated(columnsDeprecated)
                .commentsChanged(commentsChanged)
                .cascadeExpressions(cascade.expressions())
                .cascadeJoins(cascade.joins())
                .cascadeTests(0) // EvalCase 는 Semantic Layer 를 따라 지우지 않는다
                .build();
    }

    private static BusinessException noColumnsRead(String tableName, SemanticTable semanticTable) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "테이블 '" + tableName + "' 에서 컬럼을 하나도 읽지 못했다"
                        + " (Semantic Table '" + semanticTable.getName() + "' 는 이미 존재)."
                        + " 테이블 이름의 대소문자가 DB 표기와 다르거나 스키마가 맞지 않는지 확인할 것");
    }

    // 컬럼이 읽혔다고 요청 표기가 DB 표기인 것은 아니다(Oracle 은 대문자로 다시 찾는다). 모르는 표기로 Unverified 를 풀면
    // 뒤의 어떤 가져오기도 그 표기를 고치지 않는다 — Unverified 인 semantic table 만 확인하기 때문이다.
    private static void rejectIfSpellingUnknown(SemanticTable semanticTable, TableComments tableComments,
                                                String tableName) {
        if (!semanticTable.isUnverified() || tableComments.knowsSpelling(tableName)) return;
        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                "테이블 '" + tableName + "' 의 DB 표기를 테이블 목록에서 확인하지 못해"
                        + " Unverified Semantic Table '" + semanticTable.getName() + "' 를 확인할 수 없다."
                        + " 테이블 목록이 읽히는지, 대소문자만 다른 테이블이 여럿이면 이름을 DB 표기대로 적었는지 확인한 뒤"
                        + " 다시 가져올 것");
    }

    /**
     * 새 semantic table 의 논리 이름은 tableName 에서 유도되는데(@PrePersist), 그 이름을 다른 테이블(다른 소스, 또는 같은
     * 소스의 다른 schema)의 semantic table 이 이미 쓰고 있으면 agent 가 쓰는 핸들이 겹친다. 자동 순번을 붙이면 뜻 없는
     * 이름이 agent 표면까지 흘러가므로 등록을 막고 운영자에게 이름을 요구한다.
     */
    public void rejectIfNewTableNameTaken(Long versionId, String tableName) {
        // 대소문자는 접어서 본다 — 이름 유일 제약은 DB collation 을 따라 ORDERS 와 orders 를 PostgreSQL·Oracle 에선
        // 통과시키고 MySQL _ci 에선 막는데, 둘은 이미 같은 핸들로 읽힌다.
        tableRepository.findAllByVersionIdAndNameIgnoreCase(versionId, tableName).stream()
                .findFirst().ifPresent(clash -> {
            throw new BusinessException(ExceptionMessage.DUPLICATE_RESOURCE,
                    "테이블 '" + tableName + "' 의 이름이 이미 쓰이고 있다"
                            + " (" + placeOf(clash) + "Semantic Table '" + clash.getName() + "')."
                            + " 먼저 한쪽에 다른 이름을 붙인 뒤 가져올 것");
        });
        SemanticNameRules.rejectIfTableNameTaken(expressionRepository, joinRepository,
                semanticContexts.citableTitles(versionId), versionId, tableName);
    }

    /**
     * @throws BusinessException 그 version 의 Universe 가 이 DbSource 를 안 묶었을 때 — 좌표가 없으면
     *                           semantic table 을 만들 수 없고, 조용히 다른 소스로 넣으면 질의가 엉뚱한 DB 로 간다
     */
    public Long resolveSourceCoordinate(Long versionId, Long connectionId) {
        Long universeId = layerVersionRepository.findById(versionId)
                .map(LayerVersion::getUniverseId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Version not found: " + versionId));
        Long universeSourceId = universeService.universeSourceIdFor(universeId, connectionId);
        if (universeSourceId == null) {
            String connection = dbConnectionService.labelsByConnectionId().get(connectionId);
            String universe = universeService.nameOf(universeId);
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    (connection == null ? "고른 DB Source" : "DB Source " + connection) + " 는 이 Semantic Layer 의 Universe"
                            + (universe == null ? "" : " '" + universe + "'") + " 에 묶여 있지 않다");
        }
        return universeSourceId;
    }

    // 운영자에게 소스는 연결 좌표 한 줄로만 보인다 — binding id 는 어느 화면에도 없는 번호다.
    private String placeOf(SemanticTable holder) {
        String source = universeService.dbConnectionForBinding(holder.getUniverseSourceId())
                .map(conn -> dbConnectionService.labelsByConnectionId().get(conn.getId()))
                .map(label -> "DB Source " + label + " ")
                .orElse("");
        String schema = holder.getSchemaName() == null || holder.getSchemaName().isBlank()
                ? "" : "schema " + holder.getSchemaName() + " ";
        return source.isEmpty() && schema.isEmpty() ? "" : source + schema + "의 ";
    }

    /**
     * Unverified semantic table 의 physical 축(테이블·컬럼 표기, type)을 DB 가 본 값으로 바꾼다. 대조는 대소문자를 접고,
     * 저장은 DB 표기다 — DDL 을 소문자로 옮겨 적었어도 확인 뒤에는 quoted identifier DB 에서 실재하는 이름이 된다. DDL 에만
     * 있던 컬럼은 여기서 손대지 않는다: 뒤따르는 {@link #deprecateMissingColumns} 가 DEPRECATED 로 내린다.
     */
    private void adoptPhysicalAxis(SemanticTable semanticTable, String physicalName, List<DbColumnMetadataDto> columns) {
        // 감싸지 않은 이름(name == tableName)은 표기를 같이 따라간다 — 남기면 철자만 다른 이름이 wrapping 으로 보인다.
        // 비교는 접지 않는다: 운영자가 대소문자만 바꾼 이름(orders → Orders)도 wrapping 이라 운영자의 것이다.
        boolean unwrapped = semanticTable.getName().equals(semanticTable.getTableName());
        semanticTable.update(unwrapped ? physicalName : null, null, null, null, physicalName);
        tableRepository.save(semanticTable);

        Map<String, DbColumnMetadataDto> byColumn = new HashMap<>();
        for (DbColumnMetadataDto col : columns) {
            if (col.getColumnName() != null) byColumn.put(col.getColumnName().toLowerCase(Locale.ROOT), col);
        }
        List<SemanticColumn> semanticColumns = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(
                semanticTable.getVersionId(), semanticTable.getTableId());
        for (SemanticColumn semanticColumn : semanticColumns) {
            if (semanticColumn.getColumn() == null) continue;
            DbColumnMetadataDto seen = byColumn.get(semanticColumn.getColumn().toLowerCase(Locale.ROOT));
            if (seen == null) continue;
            boolean columnUnwrapped = semanticColumn.getName() == null
                    || semanticColumn.getName().equals(semanticColumn.getColumn());
            semanticColumn.adoptPhysical(seen.getColumnName(), seen.getMappedType());
            if (columnUnwrapped) semanticColumn.update(seen.getColumnName(), null, null, null, null);
        }
        columnRepository.saveAll(semanticColumns);
    }

    /** @return {@code int[2] = {added, skipped}} */
    int[] addNewColumnsOnly(SemanticTable semanticTable, List<DbColumnMetadataDto> columns) {
        int added = 0, skipped = 0;

        List<SemanticColumn> existingSemanticColumns = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(semanticTable.getVersionId(), semanticTable.getTableId());
        Set<String> existingColumns = buildExistingColumnSet(existingSemanticColumns);

        for (DbColumnMetadataDto col : columns) {
            if (existingColumns.contains(col.getColumnName().toLowerCase(Locale.ROOT))) {
                skipped++;
            } else {
                createColumn(semanticTable, col.getColumnName(), col.getMappedType(), col.getComment());
                added++;
            }
        }

        return new int[]{added, skipped};
    }

    public SlImportPreviewDto previewImport(Long versionId, SlImportRequest request) {
        // 가져오기와 같은 까닭으로 카탈로그 조회를 읽기 트랜잭션보다 먼저 한다.
        rejectIfCatalogNotRead(request);
        TableComments tableComments = buildTableCommentMap(request);
        Map<String, List<DbColumnMetadataDto>> columnsByTable = loadColumnsForPreview(request);
        return inTransaction(true, () -> previewImport(versionId, request, tableComments, columnsByTable));
    }

    private SlImportPreviewDto previewImport(Long versionId, SlImportRequest request, TableComments tableComments,
                                             Map<String, List<DbColumnMetadataDto>> columnsByTable) {
        List<SlImportPreviewDto.TablePreview> tablePreviews = new ArrayList<>();
        int newTables = 0, updateTables = 0, unchangedTables = 0;
        int totalNewColumns = 0, totalSkippedColumns = 0;
        int totalDeprecatedColumns = 0;
        int totalCommentChanges = 0;
        int untrackedTables = 0;
        int totalCascadeExpressions = 0;
        int totalCascadeJoins = 0;
        int totalCascadeTests = 0;

        Long previewSourceId = resolveSourceCoordinate(versionId, request.getConnectionId());

        // 사라질 컬럼을 테이블 전부에서 먼저 모은다 — cascade 수는 그 전체를 한 벌의 참조 캐시로 센다.
        Map<String, Optional<SemanticTable>> existingByTable = new LinkedHashMap<>();
        Map<Long, List<SemanticColumn>> columnsByTableId = new HashMap<>();
        Map<SemanticTable, List<SemanticColumn>> staleByTable = new LinkedHashMap<>();
        Map<SemanticTable, List<SemanticColumn>> cascadeByTable = new LinkedHashMap<>();
        for (String tableName : request.getTableNames()) {
            Optional<SemanticTable> existingOpt = physicalTables.find(versionId, previewSourceId,
                    request.getDatabase(), request.getSchema(), tableName);
            existingByTable.put(tableName, existingOpt);
            existingOpt.ifPresent(semanticTable -> {
                List<DbColumnMetadataDto> dbColumns = columnsByTable.getOrDefault(tableName, List.of());
                // 가져오기가 거절하는 테이블이다 — 여기서 drift 로 읽으면 일어나지 않을 전 컬럼 DEPRECATED 와 cascade 를 보인다.
                if (dbColumns.isEmpty()) throw noColumnsRead(tableName, semanticTable);
                rejectIfSpellingUnknown(semanticTable, tableComments, tableName);
                List<SemanticColumn> tableColumns = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(semanticTable.getVersionId(), semanticTable.getTableId());
                columnsByTableId.put(semanticTable.getTableId(), tableColumns);
                List<SemanticColumn> stale = findStaleColumns(tableColumns, dbColumns);
                if (!stale.isEmpty()) staleByTable.put(semanticTable, stale);
                List<SemanticColumn> wereIncluded = wereIncluded(stale);
                if (!wereIncluded.isEmpty()) cascadeByTable.put(semanticTable, wereIncluded);
            });
        }
        Map<Long, SlCascadeService.ColumnImpacts> impactsByTableId =
                cascadeService.computeImpactsPerColumn(versionId, cascadeByTable);

        for (String tableName : request.getTableNames()) {
            Optional<SemanticTable> existingOpt = existingByTable.get(tableName);

            List<DbColumnMetadataDto> columns = columnsByTable.getOrDefault(tableName, List.of());

            List<SlImportPreviewDto.ColumnPreview> newColumns = new ArrayList<>();
            List<SlImportPreviewDto.ColumnPreview> existingSemanticColumns = new ArrayList<>();
            List<SlImportPreviewDto.DeprecatedPreview> deprecatedColumns = new ArrayList<>();
            List<SlImportPreviewDto.CommentChange> commentChanges = new ArrayList<>();

            if (existingOpt.isPresent()) {
                SemanticTable semanticTable = existingOpt.get();
                List<SemanticColumn> tableColumns = columnsByTableId.get(semanticTable.getTableId());
                Set<String> existingColumns = buildExistingColumnSet(tableColumns);

                for (DbColumnMetadataDto col : columns) {
                    SlImportPreviewDto.ColumnPreview ep = buildColumnPreview(col);
                    if (existingColumns.contains(col.getColumnName().toLowerCase(Locale.ROOT))) {
                        existingSemanticColumns.add(ep);
                    } else {
                        newColumns.add(ep);
                    }
                }

                List<SemanticColumn> staleColumns = staleByTable.getOrDefault(semanticTable, List.of());
                if (!staleColumns.isEmpty()) {
                    // 조용히 비면 cascade 수가 0 으로 보고돼 "의존 없음" 으로 오판된다.
                    SlCascadeService.ColumnImpacts impacts = cascadeByTable.containsKey(semanticTable)
                            ? Objects.requireNonNull(impactsByTableId.get(semanticTable.getTableId()),
                                    () -> "cascade 결과에 semantic table 이 없습니다: " + semanticTable.getName())
                            : null;

                    for (SemanticColumn stale : staleColumns) {
                        // wereIncluded 에서 빠진 semantic column — cascade 대상이 아니다.
                        SlCascadeService.InactiveCascadeImpact impact =
                                stale.getVisibility() == ColumnVisibility.EXCLUDED
                                        ? SlCascadeService.InactiveCascadeImpact.empty(versionId)
                                        : Objects.requireNonNull(impacts.byColumnId().get(stale.getColumnId()),
                                                () -> "cascade 결과에 원소가 없습니다: " + stale.getName());
                        deprecatedColumns.add(SlImportPreviewDto.DeprecatedPreview.builder()
                                .columnId(stale.getColumnId())
                                .columnName(stale.getColumn())
                                .semanticColumnName(stale.getName())
                                .currentVisibility(stale.getVisibility() != null
                                        ? stale.getVisibility().name() : null)
                                .dataType(stale.getType())
                                .cascadeExpressions(impact.dependentExpressions().size())
                                .cascadeJoins(impact.dependentJoins().size())
                                .cascadeTests(0) // EvalCase 는 Semantic Layer 를 따라 지우지 않는다
                                .build());
                    }
                    if (impacts != null) {
                        totalCascadeExpressions += impacts.total().dependentExpressions().size();
                        totalCascadeJoins += impacts.total().dependentJoins().size();
                    }
                    // totalCascadeTests 는 같은 이유로 증가시키지 않는다.
                }

                Optional<TableSourceCommentHelper.SourceComments> recorded =
                        tableSourceCommentHelper.read(semanticTable.getVersionId(), semanticTable.getTableId());
                Optional<TableSourceCommentHelper.SourceComments> observed =
                        observedComments(recorded.orElse(null), tableComments, tableName, columns);
                if (recorded.isPresent()) {
                    if (!recorded.equals(observed)) {
                        columnDescriptionHelper.populate(tableColumns);
                        commentChanges = commentChanges(semanticTable, tableColumns, recorded.get(), observed.orElseThrow(), columns);
                    }
                } else {
                    untrackedTables++;
                }

                String status;
                if (newColumns.isEmpty() && deprecatedColumns.isEmpty() && commentChanges.isEmpty()) {
                    status = "UNCHANGED";
                    unchangedTables++;
                } else {
                    status = "UPDATE";
                    updateTables++;
                }

                tablePreviews.add(SlImportPreviewDto.TablePreview.builder()
                        .tableName(tableName)
                        .semanticTableName(semanticTable.getName())
                        .status(status)
                        .newColumns(newColumns)
                        .existingSemanticColumns(existingSemanticColumns)
                        .deprecatedColumns(deprecatedColumns)
                        .commentChanges(commentChanges)
                        .commentTrackingStarts(recorded.isEmpty() && observed.isPresent())
                        .build());
            } else {
                for (DbColumnMetadataDto col : columns) {
                    newColumns.add(buildColumnPreview(col));
                }
                newTables++;

                tablePreviews.add(SlImportPreviewDto.TablePreview.builder()
                        .tableName(tableName)
                        .semanticTableName(tableName)
                        .tableDescription(resolveTableDescription(tableComments, tableName))
                        .status("NEW")
                        .nameRefusal(nameRefusalOf(versionId, tableComments.catalogSpelling(tableName)))
                        .newColumns(newColumns)
                        .existingSemanticColumns(existingSemanticColumns)
                        .deprecatedColumns(deprecatedColumns)
                        .commentChanges(commentChanges)
                        .build());
            }

            totalNewColumns += newColumns.size();
            totalSkippedColumns += existingSemanticColumns.size();
            totalDeprecatedColumns += deprecatedColumns.size();
            totalCommentChanges += commentChanges.size();
        }

        return SlImportPreviewDto.builder()
                .summary(SlImportPreviewDto.Summary.builder()
                        .newTables(newTables)
                        .updateTables(updateTables)
                        .unchangedTables(unchangedTables)
                        .newColumns(totalNewColumns)
                        .skippedColumns(totalSkippedColumns)
                        .deprecatedColumns(totalDeprecatedColumns)
                        .commentChanges(totalCommentChanges)
                        .untrackedTables(untrackedTables)
                        .cascadeExpressions(totalCascadeExpressions)
                        .cascadeJoins(totalCascadeJoins)
                        .cascadeTests(totalCascadeTests)
                        .build())
                .tables(tablePreviews)
                .build();
    }

    // 실행이 새 테이블마다 부르는 이름 검사를 그대로 돌린다 — 미리보기가 따로 판정하면 실행과 어긋난다.
    private String nameRefusalOf(Long versionId, String physicalName) {
        try {
            rejectIfNewTableNameTaken(versionId, physicalName);
            return null;
        } catch (BusinessException e) {
            return e.getMessage();
        }
    }

    private <T> T inTransaction(boolean readOnly, Supplier<T> work) {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.setReadOnly(readOnly);
        return transaction.execute(status -> work.get());
    }

    /**
     * Find SL semantic columns whose backing column no longer exists in the imported table.
     * Skip semantic columns that are already DEPRECATED, or semantic columns without a physical column
     * (derived/computed). EXCLUDED semantic columns are included — they should be promoted to
     * DEPRECATED when the underlying column is gone.
     */
    private List<SemanticColumn> findStaleColumns(List<SemanticColumn> tableColumns,
                                                     List<DbColumnMetadataDto> dbColumns) {
        Set<String> dbColumnSet = new HashSet<>();
        for (DbColumnMetadataDto col : dbColumns) {
            if (col.getColumnName() != null) {
                dbColumnSet.add(col.getColumnName().toLowerCase(Locale.ROOT));
            }
        }
        List<SemanticColumn> stale = new ArrayList<>();
        for (SemanticColumn el : tableColumns) {
            String column = el.getColumn();
            if (column == null || column.isBlank()) continue;
            if (el.getVisibility() == ColumnVisibility.DEPRECATED) continue;
            if (!dbColumnSet.contains(column.toLowerCase(Locale.ROOT))) {
                stale.add(el);
            }
        }
        return stale;
    }

    /** dependent cascade 는 {@link #cascadeDeprecated} 가 {@code wereIncluded} 만 모아 한 번에 돈다. */
    private DeprecatedColumns deprecateMissingColumns(SemanticTable semanticTable,
                                                      List<DbColumnMetadataDto> dbColumns) {
        List<SemanticColumn> tableColumns = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(semanticTable.getVersionId(), semanticTable.getTableId());
        List<SemanticColumn> stale = findStaleColumns(tableColumns, dbColumns);
        if (stale.isEmpty()) return new DeprecatedColumns(stale, stale);
        // 내리기 전에 고른다 — 내린 뒤에는 전부 DEPRECATED 라 EXCLUDED 였는지 알 수 없다.
        List<SemanticColumn> wereIncluded = wereIncluded(stale);

        // 비정형이던 semantic column 의 원천은 여기서 거두지 않는다 — import 도 Branch 에서만 돌므로(활성 main 은
        // 쓰기 불가) 여기서 은퇴시키면 Branch 사건이 domain 직속 원천을 흔든다. DEPRECATED 가 merge 로
        // main 에 닿는 순간 reconcile 이 거둔다.
        for (SemanticColumn el : stale) {
            el.setVisibility(ColumnVisibility.DEPRECATED);
        }
        columnRepository.saveAll(stale);
        return new DeprecatedColumns(stale, wereIncluded);
    }

    private record DeprecatedColumns(List<SemanticColumn> all, List<SemanticColumn> wereIncluded) {
    }

    // EXCLUDED → DEPRECATED 는 dependent 를 지우지도 세지도 않는다: 제외될 때 이미 떠났다. 그래도 남은 dependent 를
    // 여기서 지우면 운영자가 미리보기에서 보지 못한 것이 지워진다.
    private static List<SemanticColumn> wereIncluded(List<SemanticColumn> stale) {
        return stale.stream().filter(el -> el.getVisibility() != ColumnVisibility.EXCLUDED).toList();
    }

    // 테이블마다 따로 산출하면 version 의 join·expression 분석이 테이블 수만큼 반복된다 — 요청 전체를 한 배치로.
    private DriftCascade cascadeDeprecated(Long versionId, Map<SemanticTable, List<SemanticColumn>> staleByTable) {
        if (staleByTable.isEmpty()) return new DriftCascade(0, 0);
        // 한 식이 여러 테이블의 사라진 컬럼을 가리키면 여러 impact 에 함께 잡힌다 — 한 번씩만 센다.
        Set<Long> expressions = new HashSet<>();
        Set<Long> joins = new HashSet<>();
        for (SlCascadeService.InactiveCascadeImpact impact
                : cascadeService.computeImpactsForColumns(versionId, staleByTable)) {
            impact.dependentExpressions().forEach(e -> expressions.add(e.getExpressionId()));
            impact.dependentJoins().forEach(j -> joins.add(j.getJoinId()));
            cascadeService.executeInactiveCascade(impact);
        }
        log.info("Deprecated stale semantic columns in {} semantic table(s) — cascade: {} expressions, {} joins (Eval Case: deferred to merge)",
                staleByTable.size(), expressions.size(), joins.size());
        return new DriftCascade(expressions.size(), joins.size());
    }

    private record DriftCascade(int expressions, int joins) {
    }

    /**
     * @return 바뀐 comment 수. 기록이 없던 semantic table 은 0 이다 — 첫 기록은 기준점이지 변경이 아니다
     */
    private int recordSourceComments(SemanticTable semanticTable, TableComments tableComments, String tableName,
                                     List<DbColumnMetadataDto> columns) {
        Optional<TableSourceCommentHelper.SourceComments> recorded =
                tableSourceCommentHelper.read(semanticTable.getVersionId(), semanticTable.getTableId());
        Optional<TableSourceCommentHelper.SourceComments> observed =
                observedComments(recorded.orElse(null), tableComments, tableName, columns);
        if (observed.isEmpty() || recorded.equals(observed)) return 0;

        int changed = recorded.map(r -> commentChanges(semanticTable,
                columnRepository.findByVersionIdAndTableIdOrderByNameAsc(semanticTable.getVersionId(), semanticTable.getTableId()),
                r, observed.get(), columns).size()).orElse(0);
        tableSourceCommentHelper.write(semanticTable.getVersionId(), semanticTable.getTableId(), observed.get());
        return changed;
    }

    // comment 조회는 best-effort 라 실패할 수 있다. 그때 null 을 관측값으로 쓰면 "comment 가
    // 지워졌다"가 되어 기록된 값을 덮으므로, 모를 때는 기록된 값을 그대로 든다. 기록이 없으면 하나라도 모르는 동안은
    // 비운다 — 모르는 comment 로 기준점을 세우면 다음에 읽힌 comment 가 전부 "생겼다"로 읽힌다.
    private Optional<TableSourceCommentHelper.SourceComments> observedComments(
            TableSourceCommentHelper.SourceComments recorded, TableComments tableComments,
            String tableName, List<DbColumnMetadataDto> columns) {
        if (recorded == null && (!tableComments.knows(tableName)
                || columns.stream().anyMatch(DbColumnMetadataDto::isCommentUnread))) {
            return Optional.empty();
        }
        Map<String, String> columnComments = new LinkedHashMap<>();
        for (DbColumnMetadataDto col : columns) {
            if (col.getColumnName() == null) continue;
            columnComments.put(col.getColumnName(),
                    col.isCommentUnread() ? recorded.columnComment(col.getColumnName()) : col.getComment());
        }
        String table = tableComments.knows(tableName) ? tableComments.of(tableName) : recorded.table();
        return Optional.of(new TableSourceCommentHelper.SourceComments(table, columnComments));
    }

    /**
     * 계약: {@code semanticColumns} 의 description 을 실어 보내려면 호출자가 먼저 populate 한다.
     * SL 에 semantic column 이 없는 컬럼은 세지 않는다 — 그것은 새 컬럼이지 comment 변경이 아니다.
     * DB 에서 사라진 컬럼도 세지 않는다 — DDL drift 가 이미 그 컬럼을 말한다.
     */
    private List<SlImportPreviewDto.CommentChange> commentChanges(
            SemanticTable semanticTable, List<SemanticColumn> semanticColumns,
            TableSourceCommentHelper.SourceComments recorded,
            TableSourceCommentHelper.SourceComments observed,
            List<DbColumnMetadataDto> columns) {
        List<SlImportPreviewDto.CommentChange> changes = new ArrayList<>();
        if (!Objects.equals(recorded.table(), observed.table())) {
            changes.add(SlImportPreviewDto.CommentChange.builder()
                    .previousComment(recorded.table())
                    .currentComment(observed.table())
                    .description(semanticTable.getDescription())
                    .build());
        }
        Map<String, SemanticColumn> byColumn = new HashMap<>();
        for (SemanticColumn el : semanticColumns) {
            if (el.getColumn() != null && !el.getColumn().isBlank()) {
                byColumn.putIfAbsent(el.getColumn().toLowerCase(Locale.ROOT), el);
            }
        }
        for (DbColumnMetadataDto col : columns) {
            if (col.getColumnName() == null) continue;
            SemanticColumn semanticColumn = byColumn.get(col.getColumnName().toLowerCase(Locale.ROOT));
            if (semanticColumn == null) continue;
            String previous = recorded.columnComment(col.getColumnName());
            String current = observed.columnComment(col.getColumnName());
            if (Objects.equals(previous, current)) continue;
            changes.add(SlImportPreviewDto.CommentChange.builder()
                    .columnName(col.getColumnName())
                    .previousComment(previous)
                    .currentComment(current)
                    .description(semanticColumn.getDescription())
                    .build());
        }
        return changes;
    }

    private SlImportPreviewDto.ColumnPreview buildColumnPreview(DbColumnMetadataDto col) {
        return SlImportPreviewDto.ColumnPreview.builder()
                .columnName(col.getColumnName())
                .semanticColumnName("")
                .visibility(ColumnVisibility.INCLUDED.name())
                .dataType(col.getMappedType())
                .description(col.getComment())
                .build();
    }

    /**
     * 비교 전용 키 집합 — 소문자다. 저장값(semantic column 의 column)은 원본 표기이므로 이 집합을 쓰는 쪽은
     * 양변을 모두 소문자로 눕혀야 한다.
     */
    private Set<String> buildExistingColumnSet(List<SemanticColumn> semanticColumns) {
        Set<String> columns = new HashSet<>();
        for (SemanticColumn el : semanticColumns) {
            String col = el.getColumn();
            if (col != null && !col.isBlank()) {
                columns.add(col.toLowerCase(Locale.ROOT));
            }
        }
        return columns;
    }

    /** Semantic Column 을 새로 만드는 단일 자리 — DB 가져오기와 DDL 가져오기가 같은 기본값(가시성, label)으로 만든다. */
    void createColumn(SemanticTable semanticTable, String column, String type, String comment) {
        // 저장은 원본 표기 그대로다. 정규화는 비교 축에만 산다
        // (buildExistingColumnSet / findStaleColumns). 여기서 소문자로 눕히면
        // quoted identifier 를 쓰는 DB 에서 실행 시점에 없는 컬럼이 된다.
        SemanticColumn saved = columnRepository.save(SemanticColumn.builder()
                .versionId(semanticTable.getVersionId())
                .tableId(semanticTable.getTableId())
                .visibility(ColumnVisibility.INCLUDED)
                .type(type)
                .column(column)
                .label(column)
                .build());
        if (comment != null && !comment.isBlank()) {
            columnDescriptionHelper.write(saved.getVersionId(), saved.getColumnId(), comment);
        }
    }

    /**
     * 선택한 테이블의 컬럼 (키는 요청한 이름) — 가져오기용.
     * <ul>
     *   <li>{@link #PREVIEWED_COLUMNS_TTL} 안에 미리보기가 조회한 테이블이면 그 컬럼을 쓰고 보관분을 소진한다 —
     *       사용자가 미리보기에서 확인한 그대로 반영된다. 서버가 DB 에서 받은 값만 쓰고, 요청 본문의 컬럼은
     *       받지 않는다(가져오기는 사라진 컬럼을 DEPRECATED + cascade 삭제하므로 출처가 DB 여야 한다).</li>
     *   <li>나머지는 테이블마다 조회한다.</li>
     * </ul>
     * 미리보기용({@link #loadColumnsForPreview})은 항상 DB 에서 조회하고 결과를 보관한다. 빈 결과는 보관하지
     * 않는다 — 가져오기가 다시 확인하게.
     */
    private Map<String, List<DbColumnMetadataDto>> loadColumnsForImport(SlImportRequest request) {
        Map<String, List<DbColumnMetadataDto>> result = new HashMap<>();
        long now = nanoClock.getAsLong();
        for (String tableName : request.getTableNames()) {
            if (tableName == null || result.containsKey(tableName)) continue;
            List<DbColumnMetadataDto> previewed = takePreviewedColumns(request, tableName, now);
            result.put(tableName, previewed != null ? previewed : introspectColumns(request, tableName));
        }
        return result;
    }

    private Map<String, List<DbColumnMetadataDto>> loadColumnsForPreview(SlImportRequest request) {
        Map<String, List<DbColumnMetadataDto>> result = new HashMap<>();
        long now = nanoClock.getAsLong();
        for (String tableName : request.getTableNames()) {
            if (tableName == null || result.containsKey(tableName)) continue;
            result.put(tableName, introspectColumns(request, tableName));
        }
        rememberPreviewedColumns(request, new ArrayList<>(result.keySet()), result, now);
        return result;
    }

    private void rejectIfCatalogNotRead(SlImportRequest request) {
        // 테이블·컬럼 조회는 연결의 catalog 만 본다 — 요청한 database 가 다른 catalog 면 연결 catalog 의 같은 schema·이름
        // 테이블이 읽혀, 사라진 컬럼 DEPRECATED(+ cascade 삭제)·새 컬럼 추가·Unverified 확인이 다른 테이블을 근거로 일어난다.
        DbSource connection = dbConnectionService.findById(request.getConnectionId()).orElse(null);
        if (connection == null || DbSource.catalogCovered(request.getDatabase(), connection.readCatalog())) return;
        String readCatalog = connection.readCatalog();
        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                "Database '" + request.getDatabase().strip() + "' 는 이 DB Source 가 읽는 catalog"
                        + (readCatalog == null ? "" : " '" + readCatalog + "'") + " 가 아니라 컬럼을 읽을 수 없다."
                        + " Database 를 비우거나 그 database 를 가리키는 DB Source 로 가져올 것");
    }

    private List<DbColumnMetadataDto> introspectColumns(SlImportRequest request, String tableName) {
        return introspectionService.getColumns(request.getConnectionId(), tableName, request.getSchema());
    }

    private List<DbColumnMetadataDto> takePreviewedColumns(SlImportRequest request, String tableName, long now) {
        PreviewedColumns p = previewedColumns.remove(
                new PreviewedColumnsKey(request.getConnectionId(), request.getSchema(), tableName));
        return p != null && p.expiresAtNanos() - now > 0 ? p.columns() : null;
    }

    private void rememberPreviewedColumns(SlImportRequest request, List<String> tableNames,
                                          Map<String, List<DbColumnMetadataDto>> columnsByTable, long now) {
        previewedColumns.values().removeIf(p -> p.expiresAtNanos() - now <= 0);
        long expiresAt = now + PREVIEWED_COLUMNS_TTL.toNanos();
        for (String tableName : tableNames) {
            List<DbColumnMetadataDto> columns = columnsByTable.get(tableName);
            if (columns != null && !columns.isEmpty()) {
                previewedColumns.put(
                        new PreviewedColumnsKey(request.getConnectionId(), request.getSchema(), tableName),
                        new PreviewedColumns(List.copyOf(columns), expiresAt));
            }
        }
    }

    /**
     * 요청에 {@code tableComments} 가 있으면(화면이 목록에서 받은 값) DB 에 묻지 않는다. 없으면 dialect별
     * introspection으로 schema 내 모든 테이블의 comment를 한 번에 받아와 lowercase tableName → comment 맵으로 빌드. introspection 실패는 여기서 import를 막지 않는다
     * (description 은 운영자가 admin 화면에서 채울 수 있는 보조 정보다) — DB 표기가 있어야 하는 Unverified 확인만 {@link #rejectIfSpellingUnknown} 이 거절한다.
     */
    private TableComments buildTableCommentMap(SlImportRequest request) {
        Map<String, String> map = new HashMap<>();
        Map<String, List<String>> catalogNames = new HashMap<>();
        if (request.getTableNames() == null || request.getTableNames().isEmpty()) {
            return new TableComments(map, catalogNames);
        }
        Set<String> wanted = new HashSet<>();
        for (String name : request.getTableNames()) {
            if (name != null) wanted.add(name.toLowerCase(Locale.ROOT));
        }
        if (request.getTableComments() != null) {
            // 화면이 목록에서 받은 값이다 — 고른 테이블은 모두 "봤다". 항목이 없으면 comment 가 없는 테이블이다.
            Map<String, String> sent = new HashMap<>();
            request.getTableComments().forEach((name, comment) -> {
                if (name != null) sent.put(name.toLowerCase(Locale.ROOT), comment);
            });
            for (String key : wanted) {
                map.put(key, TableSourceCommentHelper.normalize(sent.get(key)));
            }
            // 그 목록에서 고른 이름이라 이미 DB 표기다.
            for (String name : request.getTableNames()) {
                if (name != null) {
                    catalogNames.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(name);
                }
            }
            return new TableComments(map, catalogNames);
        }
        try {
            List<DbTableMetadataDto> tables = introspectionService.getTables(
                    request.getConnectionId(), request.getSchema());
            if (tables == null) return new TableComments(map, catalogNames);
            for (DbTableMetadataDto t : tables) {
                if (t == null || t.getTableName() == null) continue;
                String key = t.getTableName().toLowerCase(Locale.ROOT);
                if (!wanted.contains(key)) continue;
                if (!t.isCommentUnread()) map.put(key, TableSourceCommentHelper.normalize(t.getComment()));
                catalogNames.computeIfAbsent(key, k -> new ArrayList<>()).add(t.getTableName());
            }
        } catch (Exception e) {
            log.warn("Failed to fetch table comments for connectionId={}, schema={}: {}",
                    request.getConnectionId(), request.getSchema(), e.getMessage());
        }
        return new TableComments(map, catalogNames);
    }

    /**
     * 키가 있으면 그 테이블을 <b>봤다</b>는 뜻이고 값 null 은 comment 가 없다는 뜻이다. 키가 없으면
     * 조회가 실패했거나 목록에 없던 것이라 comment 를 모른다 — 둘을 같은 null 로 읽으면 안 된다.
     * {@code catalogNames} 에 키가 없으면 그 테이블의 DB 표기를 모른다.
     */
    private record TableComments(Map<String, String> byTable, Map<String, List<String>> catalogNames) {
        boolean knows(String tableName) {
            return tableName != null && byTable.containsKey(tableName.toLowerCase(Locale.ROOT));
        }

        String of(String tableName) {
            return tableName == null ? null : byTable.get(tableName.toLowerCase(Locale.ROOT));
        }

        boolean knowsSpelling(String tableName) {
            if (tableName == null) return false;
            List<String> names = catalogNames.getOrDefault(tableName.toLowerCase(Locale.ROOT), List.of());
            return names.size() == 1 || names.contains(tableName);
        }

        /** 대소문자만 다른 테이블이 카탈로그에 둘 이상이면 요청 표기와 같은 것을 고르고, 그런 것이 없으면 요청 표기 그대로다. */
        String catalogSpelling(String tableName) {
            if (tableName == null) return null;
            List<String> names = catalogNames.getOrDefault(tableName.toLowerCase(Locale.ROOT), List.of());
            if (names.contains(tableName)) return tableName;
            return names.size() == 1 ? names.get(0) : tableName;
        }
    }

    private String resolveTableDescription(TableComments tableComments, String tableName) {
        String comment = tableComments.of(tableName);
        if (comment == null) return null;
        String truncated = Utf8Text.truncateToBytes(comment, DescriptionTextLimits.MAX_BYTES);
        if (truncated.length() < comment.length()) {
            log.debug("Truncating table comment for '{}' to {} bytes", tableName, DescriptionTextLimits.MAX_BYTES);
        }
        return truncated;
    }

}
