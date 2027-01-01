package com.daquv.quvi.service.sl.io;

import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.ColumnFieldLimits;
import com.daquv.quvi.service.sl.ColumnMaskingRequest;
import com.daquv.quvi.service.sl.DescriptionTextLimits;
import com.daquv.quvi.service.sl.ExportScope;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SemanticNameRules;
import com.daquv.quvi.service.sl.SemanticNamespace;
import com.daquv.quvi.service.sl.SlAnalyzerContext;
import com.daquv.quvi.service.sl.SlCascadeService;
import com.daquv.quvi.service.sl.SlPayloadSourceResolver;
import com.daquv.quvi.service.sl.SlValidationService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.service.sl.expr.ExpressionCallGraph;
import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprSynthesizer;
import com.daquv.quvi.service.sl.expr.SlExprSourceResolver;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.service.sl.codemapping.CodeMappingPortabilityService;
import com.daquv.quvi.service.eval.EvalCasePortabilityService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.AccessRuleEnforcement;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.service.document.DocumentMaskingGuard;
import com.daquv.quvi.service.document.DocumentQueryReader;
import com.daquv.quvi.service.document.DocumentQueryService;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.service.sql.mask.MaskPolicyName;
import com.daquv.quvi.service.sql.mask.MaskSamples;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.TableScopedQueries;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.sl.SlValidationResult;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.util.Utf8Text;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static com.daquv.quvi.service.sl.SlPayloadFields.importedRows;
import static com.daquv.quvi.service.sl.SlPayloadFields.importedString;

/**
 * SL version ↔ JSON export/import.
 *
 * <p><b>expression·join 의 identity 는 {@code name}</b>이다 — 이름을 바꾼 파일은 새 항목 추가 + 옛 항목 삭제로
 * 처리된다. name 이 없는 옛 export 는 같은 SQL 의 기존 이름을 잇거나 순번 이름을 붙인다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlExportImportService {

    /** 은퇴한 Analytic Layer 가 옛 export 에 남긴 키 — 들여올 때 읽지 않고 경고만 남긴다. */
    static final String RETIRED_ANALYSIS_CONTEXTS_KEY = "analysisContexts";

    static final String TABLES_KEY = "tables";
    static final String COLUMNS_KEY = "columns";
    /** 물리 컬럼의 참고 목록 — 들여올 때 읽지 않는다. */
    static final String PHYSICAL_COLUMNS_KEY = "physicalColumns";
    // 옛 export 의 키 — 들여올 때만 읽는다. 옛 파일의 `columns` 는 물리 목록이라 새 파일의 `columns` 와 뜻이 다르다:
    // 옛 키 판정은 맨 위 `tables` 의 부재로 한 번만 하고 table 마다 섞어 읽지 않는다.
    static final String LEGACY_TABLES_KEY = "models";
    static final String LEGACY_COLUMNS_KEY = "elements";

    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final SemanticAccessRuleRepository accessRuleRepository;
    // 가져올 Access Rule 의 등록 거부 — 늦게 얻는다(셰이핑 쪽 bean 사슬이 이 서비스보다 넓다).
    private final ObjectProvider<SemanticAccessRuleService> accessRuleRegistration;
    private final SlVersionService slVersionService;
    private final UniverseService universeService;
    private final InformationSchemaService informationSchemaService;
    // 의미 축 삭제는 cascade 를 아는 기존 CRUD 경로를 재사용한다 (expression 을 부르는 expression 의
    // cascade). import 가 자기 손으로 repository.delete 하면 cascade 규칙이 두 곳에 갈린다.
    private final SemanticLayerService semanticLayerService;
    private final SlCascadeService cascadeService;
    private final DocumentQueryRepository documentQueryRepository;
    private final DocumentQueryService documentQueryService;
    private final TextStoreService textStoreService;
    // Masking 을 켤 수 있는지(=키가 있는지)의 판정 — 편집 화면·기동 가드와 같은 근거를 본다.
    private final StoredValueCipher storedValueCipher;
    private final DocumentMaskingGuard documentMaskingGuard;
    private final LayerVersionRepository versionRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final EntityManager entityManager;
    private final ColumnDescriptionHelper columnDescriptionHelper;
    private final SlPayloadSourceResolver sourceResolver;
    private final SlExprSourceResolver exprSourceResolver;
    // expr 저장 관문은 편집 경로(SemanticLayerService)와 같은 것을 쓴다 — 관문이 두 벌이 되면
    // 콘솔에서 거부되는 fragment 가 같은 내용의 JSON import 로는 들어온다.
    private final SlValidationService validationService;
    private final SemanticNamespace semanticNamespace;
    private final SemanticContexts semanticContexts;
    private final SqlServiceFactory sqlServiceFactory;
    private final SlAnalyzerContext slAnalyzerContext;
    private final SemanticService semanticService;
    private final CodeMappingPortabilityService codeMappingPortabilityService;
    private final GlobalScopePortabilityService globalScopePortabilityService;
    private final CustomContextPortabilityService customContextPortability;
    private final EvalCasePortabilityService evalCasePortabilityService;
    private final EvalCaseVersionService evalCaseVersionService;
    private final TransactionTemplate transactionTemplate;
    private final VersionWriteGuard versionWriteGuard;

    @Transactional(readOnly = true)
    public Map<String, Object> exportVersion(Long versionId, ExportScope scope) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("exportedAt", LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));

        if (scope.includesSl()) {
            exportSlBlocks(versionId, result);
        }
        if (scope.includesGlobal()) {
            globalScopePortabilityService.export(versionId, result);
        }
        return result;
    }

    // 한 version 의 semantic column 을 table 별로 묶어 설명까지 채워 준다 — table 마다 읽으면 table 수만큼 왕복이 난다.
    private Map<Long, List<SemanticColumn>> columnsByTable(Long versionId, List<Long> tableIds) {
        List<SemanticColumn> columns = TableScopedQueries.columns(columnRepository, versionId, tableIds);
        columnDescriptionHelper.populate(columns);
        return columns.stream().collect(Collectors.groupingBy(SemanticColumn::getTableId));
    }

    private void exportSlBlocks(Long versionId, Map<String, Object> result) {
        // Semantic Tables + semantic columns
        List<SemanticTable> tables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        Long universeOfVersion = resolveUniverseId(versionId).orElse(null);
        List<DocumentQuery> documentQueries = universeOfVersion == null ? List.of()
                : documentQueryRepository.findByVersionIdOrderByNameAsc(versionId);
        // Document Query 도 소스를 지목한다 — semantic table 이 안 가리키는 소스로 나가는 문장이면 그 소스의 손잡이가
        // 목록에 없어 들여오는 쪽이 짝지을 수 없다.
        // Eval Case 의 gold 실행 좌표도 소스를 지목한다 — 같은 이유로 손잡이 목록에 넣는다.
        EvalCasePortabilityService.Snapshot evalCases = evalCasePortabilityService.read(versionId);
        Map<Long, String> refByBinding = refByBinding(tables, documentQueries, evalCases.bindings());
        result.put(SlPayloadSourceResolver.SOURCES_KEY, sourceResolver.describe(refByBinding));
        Map<Long, String> defaultSchemaByBinding = new LinkedHashMap<>();

        List<Long> tableIds = tables.stream().map(SemanticTable::getTableId).toList();
        Map<Long, List<SemanticColumn>> columnsByTable = columnsByTable(versionId, tableIds);
        Map<Long, List<SemanticAccessRule>> accessRulesByTable = TableScopedQueries
                .accessRules(accessRuleRepository, versionId, tableIds).stream()
                .collect(Collectors.groupingBy(SemanticAccessRule::getTableId));

        List<Map<String, Object>> semanticTableList = new ArrayList<>();
        for (SemanticTable table : tables) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", table.getName());
            m.put(SlPayloadSourceResolver.SOURCE_REF_KEY, refByBinding.get(table.getUniverseSourceId()));
            m.put("description", table.getDescription());
            m.put("dbName", table.getDbName());
            m.put("schemaName", exportedSchemaName(table.getSchemaName(),
                    defaultSchemaOfBinding(table.getUniverseSourceId(), defaultSchemaByBinding)));
            m.put("tableName", table.getTableName());

            List<SemanticColumn> columns = columnsByTable.getOrDefault(table.getTableId(), List.of());
            List<Map<String, Object>> columnList = new ArrayList<>();
            for (SemanticColumn el : columns) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("name", el.getName());
                e.put("visibility", el.getVisibility() != null ? el.getVisibility().name() : null);
                e.put("type", el.getType());
                e.put("label", el.getLabel());
                e.put("description", el.getDescription());
                e.put("column", el.getColumn());
                e.put("encKey", el.getEncKey());
                e.put("decKey", el.getDecKey());
                e.put("additivity", el.getAdditivity() != null ? el.getAdditivity().name() : null);
                e.put("notation", el.getNotation());
                e.put("displayType", el.getDisplayType());
                e.put("maskLevel", el.getMaskLevel().name());
                e.put("maskFormat", el.getMaskFormat() != null ? el.getMaskFormat().token() : null);
                e.put("maskSamples", el.getMaskSamples());
                e.put("maskPolicy", el.getMaskPolicy());
                columnList.add(e);
            }
            m.put(COLUMNS_KEY, columnList);

            List<Map<String, Object>> colList = new ArrayList<>();
            for (SemanticColumn el : columns) {
                if (el.getColumn() != null && !el.getColumn().isBlank()) {
                    Map<String, Object> c = new LinkedHashMap<>();
                    c.put("columnName", el.getColumn());
                    c.put("dataType", el.getType());
                    c.put("mappedType", el.getType());
                    c.put("ordinalPosition", null);
                    colList.add(c);
                }
            }
            m.put(PHYSICAL_COLUMNS_KEY, colList);

            // RLS — semantic table 자식이자 version 관리 대상. 빼면 export/import 왕복에서
            // Access Rule 이 조용히 사라진다(규칙 없는 채 복원 = 행 노출).
            List<Map<String, Object>> accessRuleList = new ArrayList<>();
            for (SemanticAccessRule r : accessRulesByTable.getOrDefault(table.getTableId(), List.of())) {
                Map<String, Object> rr = new LinkedHashMap<>();
                rr.put("ruleType", r.getRuleType() != null ? r.getRuleType().name() : null);
                rr.put("enforcement", r.getEnforcement() != null ? r.getEnforcement().name() : null);
                rr.put("expression", r.getExpression());
                if (r.getCondition() != null) {
                    rr.put("condition", r.getCondition());
                }
                if (r.getDescription() != null) {
                    rr.put("description", r.getDescription());
                }
                accessRuleList.add(rr);
            }
            m.put(AccessRuleType.MANIFEST_KEY, accessRuleList);

            semanticTableList.add(m);
        }
        result.put(TABLES_KEY, semanticTableList);

        // Expressions
        List<SemanticExpression> expressions = expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);
        List<Map<String, Object>> expressionList = new ArrayList<>();
        for (SemanticExpression expression : expressions) {
            Map<String, Object> mt = new LinkedHashMap<>();
            mt.put("name", expression.getName());
            mt.put("expr", expression.getExpr());
            // 꺼진 것도 false 로 싣는다 — import 는 키가 없으면 들여오는 쪽 값을 두므로(이 기능 전의 파일), 빼면
            // main 에서 켜진 expression 이 import Branch 에서 꺼지지 않는다.
            mt.put("referenceable", expression.isReferenceable());
            expressionList.add(mt);
        }
        result.put("expressions", expressionList);

        List<SemanticJoin> joins = joinRepository.findByVersionIdOrderByNameAsc(versionId);
        List<Map<String, Object>> joinList = new ArrayList<>();
        for (SemanticJoin join : joins) {
            Map<String, Object> j = new LinkedHashMap<>();
            j.put("name", join.getName());
            j.put("expr", join.getExpr());
            joinList.add(j);
        }
        result.put("joins", joinList);

        // Code Mapping 도 version 에 산다 — Code Mappings 화면의 JSON 과 같은 모양으로 싣는다.
        result.putAll(codeMappingPortabilityService.export(versionId));

        // Document Queries 도 version 에 산다 — export 하는 version 의 목록이 실린다.
        // 담당자·계약 스냅숏·실행 상태는 싣지 않는다: 담당자는 들여오는 사람이 서고, 계약은 들여오는 쪽이
        // 그 DB 에서 실행해 다시 확인한다.
        List<Map<String, Object>> queryList = new ArrayList<>();
        for (DocumentQuery query : documentQueries) {
            Map<String, Object> dq = new LinkedHashMap<>();
            dq.put("name", query.getName());
            dq.put("description", query.getDescription());
            dq.put("sql", textStoreService.read(TextStoreEntityType.DOCUMENT_QUERY,
                    String.valueOf(query.getId()), DocumentQueryReader.FIELD_SQL));
            dq.put(SlPayloadSourceResolver.SOURCE_REF_KEY, refByBinding.get(query.getUniverseSourceId()));
            queryList.add(dq);
        }
        result.put("documentQueries", queryList);

        result.put(EvalCasePortabilityService.PAYLOAD_KEY, evalCasePortabilityService.toPayload(evalCases, refByBinding));

        // Semantic Context 는 Semantic Layer 설명이 인용하는 정의다 — 테이블·Expression 과 같이 나가야 들여온 곳에서 인용이 선다.
        result.put(CustomContextPortabilityService.SEMANTIC_CONTEXTS_KEY,
                customContextPortability.export(versionId, true));
    }

    /** ⚠️ {@link #exportVersion} 이 내보내는 키를 바꾸면 <b>여기도 같이 고쳐야 한다</b> — 양식이 갈린다. */
    public Map<String, Object> getImportTemplate() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("exportedAt", "...");

        Map<String, Object> source = new LinkedHashMap<>();
        source.put("ref", "s1");
        source.put("dbType", "POSTGRESQL");
        source.put("host", "db.example.com");
        source.put("port", 5432);
        source.put("databaseName", "database_name");
        source.put("sid", null);
        source.put("schemaName", null);
        result.put(SlPayloadSourceResolver.SOURCES_KEY, List.of(source));

        // Semantic Table
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("name", "TableName");
        table.put(SlPayloadSourceResolver.SOURCE_REF_KEY, "s1");
        table.put("description", "");
        table.put("dbName", null);
        table.put("schemaName", null);
        table.put("tableName", "table_name");

        // Semantic Column
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("name", "columnName");
        column.put("visibility", "INCLUDED");
        column.put("type", "VARCHAR");
        column.put("label", "Column Label");
        column.put("description", "");
        column.put("column", "column_name");
        column.put("encKey", null);
        column.put("decKey", null);
        column.put("additivity", null);
        column.put("notation", null);
        column.put("displayType", null);
        column.put("maskLevel", "NONE");
        column.put("maskFormat", null);
        column.put("maskSamples", null);
        column.put("maskPolicy", null);
        table.put(COLUMNS_KEY, List.of(column));
        table.put(PHYSICAL_COLUMNS_KEY, List.of());

        Map<String, Object> accessRule = new LinkedHashMap<>();
        accessRule.put("ruleType", AccessRuleType.WHERE.name());
        accessRule.put("enforcement", AccessRuleEnforcement.MANDATORY.name());
        accessRule.put("expression", "TableName.columnName = '...'");
        accessRule.put("description", "");
        table.put(AccessRuleType.MANIFEST_KEY, List.of(accessRule));

        result.put(TABLES_KEY, List.of(table));

        Map<String, Object> expression = new LinkedHashMap<>();
        expression.put("name", "expressionName");
        expression.put("expr", "/* 설명 */\nsum(TableName.columnName)");
        expression.put("referenceable", false);
        result.put("expressions", List.of(expression));

        Map<String, Object> join = new LinkedHashMap<>();
        join.put("name", "joinName");
        join.put("expr", "/* 설명 */\nLEFT JOIN TableB ON TableA.id = TableB.table_a_id");
        result.put("joins", List.of(join));

        Map<String, Object> codeValue = new LinkedHashMap<>();
        codeValue.put("name", "코드명");
        codeValue.put("codeValue", "01");
        Map<String, Object> codeMapping = new LinkedHashMap<>();
        // Column Hint 는 DB column 이름 그대로여야 닻을 내린다 — semantic column FQN 모양을 보이면 따라 쓴 mapping 이 inert 가 된다.
        codeMapping.put("columnHint", "column_name");
        codeMapping.put("description", "");
        codeMapping.put("collectionQuery", null);
        codeMapping.put("combinedColumns", null);
        codeMapping.put("schedule", null);
        codeMapping.put("manualValues", List.of(codeValue));
        result.put(CodeMappingPortabilityService.PAYLOAD_KEY, List.of(codeMapping));

        Map<String, Object> documentQuery = new LinkedHashMap<>();
        documentQuery.put("name", "documentQueryName");
        documentQuery.put("description", "");
        documentQuery.put("sql", "SELECT ...");
        documentQuery.put(SlPayloadSourceResolver.SOURCE_REF_KEY, "s1");
        result.put("documentQueries", List.of(documentQuery));

        Map<String, Object> evalCase = new LinkedHashMap<>();
        evalCase.put("inputQuestion", "질문 문장");
        evalCase.put("goldSql", "SELECT ...");
        evalCase.put("description", "");
        evalCase.put("goldSourceRef", null);
        // 채점 설정은 비워 둔다(null = 전역 설정을 따른다). 구체 값을 미리 채우면 양식을 채운 케이스가 전역을 따르지 못한다.
        evalCase.put("ignoreRowOrder", null);
        evalCase.put("ignoreColumnOrder", null);
        evalCase.put("allowExtraColumn", null);
        evalCase.put("toolLimits", List.of());
        result.put(EvalCasePortabilityService.PAYLOAD_KEY, List.of(evalCase));

        Map<String, Object> semanticContext = new LinkedHashMap<>();
        semanticContext.put("ownerKey", AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY);
        semanticContext.put("title", "skillName");
        semanticContext.put("kind", AgentCustomContextKind.SKILL.name());
        semanticContext.put("status", "ACTIVE");
        semanticContext.put("body", "...");
        semanticContext.put("when", "...");
        semanticContext.put("pipelineTypes", AgentType.NL2SQL.name());
        semanticContext.put("nodes", NodeType.SQL_AGENT.name());
        result.put(CustomContextPortabilityService.SEMANTIC_CONTEXTS_KEY, List.of(semanticContext));

        return result;
    }

    /** 트랜잭션은 안에서 연다 — 바깥 트랜잭션 안에서 부르면 Document Query 시험 실행이 그 안에서 돈다. */
    public Map<String, Object> importAsNewBranch(Long universeId, String userId,
                                                 Map<String, Object> data, ExportScope scope) {
        // 가져오기는 행을 저장소에 바로 쓴다 — VersionWriteGuard 를 지나지 않으므로 같은 판정을 여기서 건다.
        VersionWriteGuard.requireEditor();
        Map<Integer, DocumentQueryTrial> trials = probeDocumentQueries(universeId, data, scope);
        // 새 Branch 는 트랜잭션 안에서 main 을 복사해 선다 — 그 semantic table 의 물리 좌표는 main 의 것과 같다.
        Long mainVersionId = slVersionService.findMainVersionForUniverse(universeId)
                .map(LayerVersion::getVersionId).orElse(null);
        Map<PhysicalTable, DbColumnsRead> dbColumns = readDbColumns(mainVersionId, data, scope);
        // 새 Branch 는 main 의 사본에서 시작하니 견줄 바꾸기 전은 main 이다.
        SlValidationService.Baseline before = mainVersionId == null ? null : validationService.baseline(mainVersionId);
        Map<String, Object> result = transactionTemplate.execute(
                status -> importAsNewBranch(universeId, userId, data, scope, trials, dbColumns));
        if (before != null && result != null && result.get("branchVersionId") instanceof Long branchVersionId) {
            SlValidationResult introduced = validationService.introducedSince(before, branchVersionId);
            if (introduced != null) {
                result.put("newValidationIssues", introduced);
            }
        }
        return result;
    }

    private Map<String, Object> importAsNewBranch(Long universeId, String userId, Map<String, Object> data,
                                                  ExportScope scope, Map<Integer, DocumentQueryTrial> trials,
                                                  Map<PhysicalTable, DbColumnsRead> dbColumns) {
        // 초 단위 타임스탬프만으로는 같은 초의 두 import 가 같은 이름을 만든다 — requireNameUnused 는
        // check-then-act 라 둘 다 통과하고 그 뒤 (universe_id, branch_name, version) 이 겹친다.
        // 구분자를 붙여 경쟁 자체를 없앤다(uq_quvi_layer_version_… 은 그래도 남는 최후 방어선).
        String branchName = "import-"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + "-" + Integer.toHexString(ThreadLocalRandom.current().nextInt(0x1000, 0x10000));
        LayerVersion branch = slVersionService.createBranchForUniverse(
                universeId, branchName, "Imported data", userId);

        Map<String, Object> result = merge(branch.getVersionId(), data, scope, trials, dbColumns);

        result.put("branchName", branchName);
        result.put("branchVersionId", branch.getVersionId());

        return result;
    }

    /**
     * Section 별 import 결과를 집계하는 누적기. mergeImport 의 8개 section private 메서드가 자기 카운터를
     * 직접 증가시키고 mergeImport 가 마지막에 summary 로 변환한다.
     */
    private static final class ImportStats {
        int tablesUpdated, tablesSkipped;
        int columnsUpdated, columnsAdded, columnsSkipped;
        int expressionsUpdated, expressionsAdded;
        int joinsUpdated, joinsAdded;
        CustomContextPortabilityService.Counts semanticContexts = CustomContextPortabilityService.Counts.NONE;
        GlobalScopePortabilityService.ImportResult global = GlobalScopePortabilityService.ImportResult.NONE;
        int documentQueriesUpdated, documentQueriesAdded, documentQueriesSkipped;
        int codeMappingsAdded, codeMappingsUpdated, codeMappingsDeleted;
        int evalCasesAdded, evalCasesUpdated, evalCasesDeleted;
        /** payload 에 없어서 비활성/삭제된 항목. */
        int columnsExcluded, descriptionsCleared;
        int expressionsDeleted, joinsDeleted;
        final List<String> warnings = new ArrayList<>();
    }

    /** 트랜잭션은 안에서 연다 — 바깥 트랜잭션 안에서 부르면 Document Query 시험 실행이 그 안에서 돈다. */
    public Map<String, Object> mergeImport(Long versionId, Map<String, Object> payload, ExportScope scope) {
        // 가져오기는 행을 저장소에 바로 쓴다 — 살아 있는 Branch 가 아니면(active main·PR 이 열린 Branch·닫힌 version)
        // 시험 실행 전에 거절한다. 쓴 사람·시각은 커밋될 트랜잭션 안에서 다시 판정하며 남긴다.
        versionWriteGuard.checkWritable(versionId);
        Long universeId = versionRepository.findById(versionId).map(LayerVersion::getUniverseId).orElse(null);
        Map<Integer, DocumentQueryTrial> trials = probeDocumentQueries(universeId, payload, scope);
        Map<PhysicalTable, DbColumnsRead> dbColumns = readDbColumns(versionId, payload, scope);
        return transactionTemplate.execute(status -> {
            versionWriteGuard.rejectIfNotWritable(versionId);
            return merge(versionId, payload, scope, trials, dbColumns);
        });
    }

    private Map<String, Object> merge(Long versionId, Map<String, Object> payload, ExportScope scope,
                                      Map<Integer, DocumentQueryTrial> trials,
                                      Map<PhysicalTable, DbColumnsRead> dbColumns) {
        ImportStats stats = new ImportStats();

        LayerVersion version = versionRepository.findById(versionId).orElse(null);
        Long universeId = version == null ? null : version.getUniverseId();

        // scope에 해당하지 않는 group은 payload에 키가 있어도 호출 자체를 건너뛴다 (방어적 무시).
        if (scope.includesSl()) {
            // payload 가 밝힌 소스를 대상 Universe 의 binding 에 짝짓는다. 짝을 못 지으면 추측하지 않고
            // 멈춘다 — 근사 매칭은 payload 를 엉뚱한 소스의 semantic table 에 얹는 바로 그 사고를 만든다. 소스 목록도 SL 의
            // 키라 SL 을 들이지 않는 scope 에서는 다른 SL 키처럼 보지 않는다(SL-I58).
            SlPayloadSourceResolver.Resolution sources = sourceResolver.resolve(
                    universeId, sourceResolver.read(payload), sourceResolver.readOverrides(payload));
            if (sources.declared() && !sources.complete()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "이 파일의 소스 " + String.join(", ", sources.unresolved())
                                + " 이 이 Universe 의 어느 소스인지 정해지지 않았다 — 가져오기 화면에서 짝지을 것");
            }
            Coverage coverage = coverageOf(universeId, sources);
            // 테이블 이름 검사는 테이블을 반영하기 전의 모양으로 본다. expression 쪽은 아래에서 테이블 반영 뒤에 다시 고른다 —
            // 일부 소스만 가져오면 Join 의 소스를 테이블 이름으로 풀므로, mergeJoins 의 삭제와 같은 기준이어야 한다.
            Map<Long, Set<Long>> loweredByTable = mergeTablesAndColumns(versionId, payload, sources, coverage,
                    dbColumns, stats, joinsLeaving(versionId, payload, coverage));
            // 분석 클라이언트는 import 1회당 하나다 — expr 마다 만들면 manifest 를 건수만큼
            // 조립한다(편집 경로는 1건이지만 import 는 수백 건 배치). semantic table/semantic column 을 먼저 반영한
            // 뒤에 만드는 것도 조건이다: loader 는 첫 analyze 때 manifest 를 읽고 캐시한다.
            SqlAnalysisService exprAnalysis = buildExprAnalysisClient(versionId);
            mergeExpressions(versionId, payload, coverage, stats, exprAnalysis,
                    joinsLeaving(versionId, payload, coverage));
            mergeJoins(versionId, payload, coverage, stats, exprAnalysis);
            // expression·join 반영 뒤에 걷는다 — 앞에서 걷으면 payload 가 실어 온 식이 내린 컬럼을
            // 가리킨 채 다시 저장된다.
            cascadeLoweredColumns(versionId, loweredByTable, stats);
            // 옛 export 의 "pipelines" 키는 읽지 않는다 — 배선은 GLOBAL 의 "pipelineNodes" 로 들어온다.
            mergeDocumentQueries(payload, universeId, versionId, sources, trials, stats);
            skipRetiredAnalysisContexts(payload, stats);
            mergeCodeMappings(versionId, payload, coverage, stats);
            mergeEvalCases(universeId, versionId, payload, sources, coverage, stats);
            String key = CustomContextPortabilityService.SEMANTIC_CONTEXTS_KEY;
            List<Map<String, Object>> semanticContextRows = importedRows(payload.get(key), key);
            if (semanticContextRows != null) {
                stats.semanticContexts = customContextPortability.merge(versionId, semanticContextRows, key, true,
                        stats.warnings);
            }
        }
        if (scope.includesGlobal()) {
            stats.global = globalScopePortabilityService.importBlocks(versionId, payload, stats.warnings);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("tables", Map.of("updated", stats.tablesUpdated, "skipped", stats.tablesSkipped));
        summary.put("columns", Map.of("updated", stats.columnsUpdated, "added", stats.columnsAdded,
                "skipped", stats.columnsSkipped, "excluded", stats.columnsExcluded,
                "descriptionsCleared", stats.descriptionsCleared));
        summary.put("expressions", Map.of("updated", stats.expressionsUpdated, "added", stats.expressionsAdded,
                "deleted", stats.expressionsDeleted));
        summary.put("joins", Map.of("updated", stats.joinsUpdated, "added", stats.joinsAdded,
                "deleted", stats.joinsDeleted));
        GlobalScopePortabilityService.ImportResult global = stats.global;
        summary.put("prompts", Map.of("updated", global.promptsUpdated(), "skipped", global.promptsSkipped()));
        summary.put("tools", Map.of("updated", global.toolsUpdated(), "skipped", global.toolsSkipped()));
        summary.put("responseFormats", Map.of("updated", global.formatsUpdated(), "skipped", global.formatsSkipped()));
        summary.put("customContexts", Map.of("updated", global.customContextsUpdated(),
                "added", global.customContextsAdded(), "skipped", global.customContextsSkipped()));
        summary.put(CustomContextPortabilityService.SEMANTIC_CONTEXTS_KEY, Map.of(
                "updated", stats.semanticContexts.updated(), "added", stats.semanticContexts.added(),
                "skipped", stats.semanticContexts.skipped()));
        summary.put("pipelineNodes", Map.of("updated", global.agentNodesUpdated()));
        summary.put("settings", Map.of("updated", global.settingsUpdated()));
        summary.put("documentQueries", Map.of("updated", stats.documentQueriesUpdated,
                "added", stats.documentQueriesAdded, "skipped", stats.documentQueriesSkipped));
        summary.put("codeMappings", Map.of("added", stats.codeMappingsAdded,
                "updated", stats.codeMappingsUpdated, "deleted", stats.codeMappingsDeleted));
        summary.put(EvalCasePortabilityService.PAYLOAD_KEY, Map.of("added", stats.evalCasesAdded,
                "updated", stats.evalCasesUpdated, "deleted", stats.evalCasesDeleted));
        if (!stats.warnings.isEmpty()) {
            summary.put("warnings", stats.warnings);
        }

        log.info("[SlImport] versionId={}, scope={}, tables(updated={}), columns(updated={}, added={}, excluded={}),"
                        + " expressions(updated={}, added={}, deleted={}), joins(updated={}, added={}, deleted={}),"
                        + " codeMappings(added={}, updated={}, deleted={}), evalCases(added={}, updated={}, deleted={}),"
                        + " documentQueries(updated={}, added={}), semanticContexts(updated={}, added={}),"
                        + " prompts={}, tools={}, responseFormats={},"
                        + " customContexts(updated={}, added={}), pipelineNodes={}, settings={}, warnings={}",
                versionId, scope, stats.tablesUpdated, stats.columnsUpdated, stats.columnsAdded, stats.columnsExcluded,
                stats.expressionsUpdated, stats.expressionsAdded, stats.expressionsDeleted,
                stats.joinsUpdated, stats.joinsAdded, stats.joinsDeleted,
                stats.codeMappingsAdded, stats.codeMappingsUpdated, stats.codeMappingsDeleted,
                stats.evalCasesAdded, stats.evalCasesUpdated, stats.evalCasesDeleted,
                stats.documentQueriesUpdated, stats.documentQueriesAdded,
                stats.semanticContexts.updated(), stats.semanticContexts.added(),
                global.promptsUpdated(), global.toolsUpdated(), global.formatsUpdated(),
                global.customContextsUpdated(), global.customContextsAdded(),
                global.agentNodesUpdated(), global.settingsUpdated(), stats.warnings.size());

        // 대상은 언제나 살아 있는 Branch 라(mergeImport 의 게이트, importAsNewBranch 의 새 Branch) 그 version 만 비운다.
        eventPublisher.publishEvent(new SemanticCacheEvents.VersionChanged(versionId));

        return summary;
    }

    /**
     * {@code codeMappings} block — 있으면 그 version 의 Code Mapping 전체 선언이라 payload 에 없는 mapping 은 지운다
     * (다른 의미 축과 같다). 화면 import 의 {@code deleteMissing} 과 달리 기본으로 켜는 이유: 이 경로는 언제나 새
     * branch 에 쓰므로 지워진 것이 diff 에 보이고, 승인 전에는 main 에 닿지 않는다. block 이 없으면 아무것도 안 한다.
     *
     * <p>부분 선언이면 지우지 않는다 — Column Hint 는 source 를 들지 않아 덮은 범위 안인지 가를 수 없다.
     */
    private void mergeCodeMappings(Long versionId, Map<String, Object> payload, Coverage coverage,
                                   ImportStats stats) {
        if (payload.get(CodeMappingPortabilityService.PAYLOAD_KEY) == null) return;
        Map<String, Object> result = codeMappingPortabilityService.importJson(versionId,
                Map.of(CodeMappingPortabilityService.PAYLOAD_KEY,
                        payload.get(CodeMappingPortabilityService.PAYLOAD_KEY)),
                !coverage.partial(), AuthContext.getCurrentUserIdOrNull());
        if (coverage.partialDeclaration() && result.get("keptAbsent") instanceof List<?> kept && !kept.isEmpty()) {
            stats.warnings.add("Code Mapping " + previewNames(kept.stream().map(String::valueOf).toList())
                    + " 은 payload 에 없지만 남겼다 — 일부 소스만 밝힌 payload 라 지우지 않는다. 제거 의도라면 Branch 에서"
                    + " 직접 삭제할 것");
        }
        stats.codeMappingsAdded += ((Number) result.get("added")).intValue();
        stats.codeMappingsUpdated += ((Number) result.get("updated")).intValue();
        stats.codeMappingsDeleted += ((Number) result.get("deleted")).intValue();
        if (result.get("warnings") instanceof List<?> warnings) {
            warnings.forEach(w -> stats.warnings.add("Code Mapping: " + w));
        }
    }

    /**
     * {@code evalCases} block — 있으면 그 version 의 Eval Case 전체 선언이라 payload 에 없는 Eval Case 는 지운다.
     * Code Mapping 과 같은 이유로 기본으로 지우고, 같은 이유로 부분 선언이면 지우지 않는다(Eval Case 는 소스에
     * 묶이지 않아 덮은 범위 안인지 가를 수 없다). block 이 없는 옛 파일은 Branch 의 Eval Case 를 그대로 둔다.
     */
    @SuppressWarnings("unchecked")
    private void mergeEvalCases(Long universeId, Long versionId, Map<String, Object> payload,
                                SlPayloadSourceResolver.Resolution sources, Coverage coverage, ImportStats stats) {
        // "testCases" 는 Agent Test 시절에 반출한 파일의 block 이름 — 고객이 쥔 파일이라 계속 읽는다(반출은 evalCases 만 쓴다).
        Object block = payload.get(EvalCasePortabilityService.PAYLOAD_KEY) != null
                ? payload.get(EvalCasePortabilityService.PAYLOAD_KEY)
                : payload.get(EvalCasePortabilityService.FORMER_PAYLOAD_KEY);
        if (!(block instanceof List<?> entries)) return;
        // 이 메서드는 Branch 를 막 만든 가져오기 밖에서도 불릴 수 있다 — Eval Case 쓰기 관문을 여기서도 지난다.
        evalCaseVersionService.requireWritableVersion(versionId, universeId);
        List<Map<String, Object>> cases = new ArrayList<>();
        for (Object e : entries) {
            if (e instanceof Map<?, ?> m) cases.add((Map<String, Object>) m);
        }
        EvalCasePortabilityService.ImportResult result = evalCasePortabilityService.importCases(
                universeId, versionId, cases, sources.bindingByRef(), !coverage.partial());
        if (coverage.partialDeclaration() && !result.keptAbsent().isEmpty()) {
            stats.warnings.add("Eval Case " + previewNames(result.keptAbsent())
                    + " 은 payload 에 없지만 남겼다 — 일부 소스만 밝힌 payload 라 지우지 않는다. 제거 의도라면 Branch 에서"
                    + " 직접 삭제할 것");
        }
        stats.evalCasesAdded += result.added();
        stats.evalCasesUpdated += result.updated();
        stats.evalCasesDeleted += result.deleted();
        result.warnings().forEach(stats.warnings::add);
    }

    /** 물리 축 필드를 payload 가 다르게 주장할 때만 warning. 같은 값·빈 값은 주장이 아니다. */
    private void warnOnPhysicalAxisClaim(String semanticTableName, String field,
                                         String payloadValue, String storedValue, ImportStats stats) {
        if (payloadValue == null || payloadValue.isBlank()) return;
        if (payloadValue.equals(storedValue)) return;
        stats.warnings.add("Semantic Table '" + semanticTableName + "': payload 의 " + field + "='" + payloadValue
                + "' 는 무시했다 (현재 값 " + (storedValue == null ? "없음" : "'" + storedValue + "'")
                + "). 스키마·DB 는 대상 DB 가 정본이라 'DB에서 가져오기' 또는 Branch 에서 Semantic Table 편집으로만 바꾼다");
    }

    /** @return 이 import 가 INCLUDED 에서 EXCLUDED 로 내린 semantic column — tableId → columnId */
    private Map<Long, Set<Long>> mergeTablesAndColumns(Long versionId, Map<String, Object> payload,
                                        SlPayloadSourceResolver.Resolution sources, Coverage coverage,
                                        Map<PhysicalTable, DbColumnsRead> dbColumns, ImportStats stats,
                                        Set<String> joinsLeaving) {
        Map<Long, Set<Long>> loweredByTable = new LinkedHashMap<>();
        // 물리 대조는 semantic table 마다 그 semantic table 의 소스로 붙는다 — binding 당 한 번만 푼다.
        Map<Long, DbSource> connectionByBinding = new HashMap<>();
        Map<Long, String> pendingColumnDescriptions = new LinkedHashMap<>();
        Set<Long> pendingColumnDescriptionClears = new LinkedHashSet<>();
        // 옛 export(models[].elements[]) 도 받는다 — 키만 다르고 모양은 같다.
        boolean legacyKeys = !payload.containsKey(TABLES_KEY) && payload.containsKey(LEGACY_TABLES_KEY);
        String tablesKey = legacyKeys ? LEGACY_TABLES_KEY : TABLES_KEY;
        List<Map<String, Object>> importTables = importedRows(payload.get(tablesKey), tablesKey);
        if (importTables != null) {
            // payload 가 짚은 semantic table — 아래 남은 semantic table 경고의 근거다. 물리 tableName 은 같은 이름의 테이블이 여럿일 수
            // 있어(다른 소스·다른 schema) 이름으로는 세지 않고, 실제로 붙은 semantic table 과 이름이 가리키는 semantic table 만 센다.
            Set<Long> touchedTableIds = new HashSet<>();
            Set<String> payloadNames = new HashSet<>();
            // 동명 테이블이 여럿이라 붙이지 못한 tableName — 그 테이블들은 "payload 에 없다" 가 아니다.
            Set<String> ambiguousTableNames = new HashSet<>();
            for (Map<String, Object> im : importTables) {
                payloadNames.add(lowerOrEmpty(importedString(im, "name", tablesKey)));
            }
            payloadNames.remove("");

            Map<SemanticTable, List<SemanticAccessRule>> pendingAccessRules = new LinkedHashMap<>();
            // 붙을 semantic table 은 반복 안에서야 정해져, 그 version 의 semantic column 을 한 번에 읽어 둔다. 한 번 꺼낸
            // table 은 지운다 — 같은 table 에 두 번째로 붙는 항목은 앞 항목이 바꾼 상태를 다시 읽어야 한다.
            List<Long> versionTableIds = tableRepository.findByVersionIdOrderByNameAsc(versionId).stream()
                    .map(SemanticTable::getTableId).toList();
            Map<Long, List<SemanticColumn>> preloadedColumns = columnsByTable(versionId, versionTableIds);
            versionTableIds.forEach(id -> preloadedColumns.putIfAbsent(id, List.of()));
            int tableOrdinal = 0;
            for (Map<String, Object> im : importTables) {
                tableOrdinal++;
                // name 은 의미 축이라 없으면 현재 이름 유지다. name 이 없다고 건너뛰면 아래 남은 semantic table 처리가 이
                // Semantic Table 을 payload 부재로 읽어 컬럼을 모두 EXCLUDED 로 내리고 그 위의 expression·join 까지 지운다.
                String givenName = importedString(im, "name", tablesKey);
                String importTableName = importedString(im, "tableName", givenName != null
                        ? "Semantic Table '" + givenName + "'" : tablesKey + " 의 " + tableOrdinal + "번째 항목");
                if ((givenName == null || givenName.isBlank())
                        && (importTableName == null || importTableName.isBlank())) {
                    stats.tablesSkipped++;
                    stats.warnings.add("이 파일의 " + tablesKey + " 의 " + tableOrdinal
                            + "번째 항목에 name 과 tableName 이 모두 없어 skip."
                            + " 어느 Semantic Table 인지 name 이나 tableName 을 적어 다시 가져올 것");
                    continue;
                }
                String semanticTableName = givenName != null ? givenName : importTableName;
                String tableEntry = "Semantic Table '" + semanticTableName + "'";

                // payload 가 소스를 밝혔으면 그 소스 안에서만 붙인다. 이름은 version 안에서 유일하므로
                // 소스를 안 보면 다른 소스의 동명 semantic table 에 정확히 맞는다 — 등록 시 이름 충돌로
                // 한쪽을 rename 한 뒤가 바로 그 상황이고, 그때 붙으면 갱신 성공으로 집계된다.
                Long payloadBinding = sources.declared()
                        ? sources.bindingByRef().get(stringOrNull(im.get(SlPayloadSourceResolver.SOURCE_REF_KEY)))
                        : null;
                Optional<SemanticTable> byName = givenName == null ? Optional.empty()
                        : tableRepository.findByVersionIdAndName(versionId, givenName);
                boolean nameInOtherSource = payloadBinding != null && byName.isPresent()
                        && !payloadBinding.equals(byName.get().getUniverseSourceId());
                Optional<SemanticTable> existingOpt = nameInOtherSource ? Optional.empty() : byName;

                boolean matchedByTableName = false;
                boolean ambiguousTable = false;
                if (existingOpt.isEmpty() && importTableName != null) {
                    existingOpt = payloadBinding == null
                            ? SemanticIdentityHelper.resolveTableByTableName(tableRepository, versionId, importTableName)
                            : SemanticIdentityHelper.resolveTableInSource(
                                    tableRepository, versionId, payloadBinding, importTableName);
                    matchedByTableName = existingOpt.isPresent();
                    // 위 lookup 은 같은 이름의 테이블이 여럿이면 빈 값을 준다 — 없는 것과 가려 알린다.
                    ambiguousTable = existingOpt.isEmpty() && (payloadBinding == null
                            ? tableRepository.findAllByVersionIdAndTableNameIgnoreCase(versionId, importTableName)
                            : tableRepository.findAllByVersionIdAndUniverseSourceIdAndTableNameIgnoreCase(
                                    versionId, payloadBinding, importTableName)).size() > 1;
                }

                if (existingOpt.isEmpty()) {
                    // semantic table 의 존재는 물리 축이다 — payload 로 테이블을 만들지 않는다.
                    stats.tablesSkipped++;
                    if (ambiguousTable) {
                        ambiguousTableNames.add(lowerOrEmpty(importTableName));
                        stats.warnings.add("Semantic Table '" + semanticTableName + "' 의 Physical Table '" + importTableName + "' 은 "
                                + (payloadBinding == null ? "이 version 에" : "그 소스에")
                                + " 같은 이름으로 여럿(schema·database 가 다름)이라 어느 Semantic Table 인지 정할 수 없어 skip."
                                + " 파일의 name 을 붙일 Semantic Table 의 이름과 맞춰 다시 가져올 것");
                    } else {
                        stats.warnings.add(nameInOtherSource
                                ? "Semantic Table '" + semanticTableName + "' 은 이 파일이 말한 소스에 없다 — 같은 이름이"
                                        + " 다른 소스의 Semantic Table 이라 붙이지 않았다"
                                : "Semantic Table '" + semanticTableName + "' 이 대상 version 에 없어 skip."
                                        + " 새 테이블이면 'DB에서 가져오기'를 먼저 실행할 것");
                    }
                    continue;
                }

                SemanticTable existingTable = existingOpt.get();
                touchedTableIds.add(existingTable.getTableId());
                if (givenName == null) semanticTableName = SemanticIdentityHelper.forTable(existingTable);
                // dbName/schemaName/tableName 은 물리 축이라 payload 가 못 쓴다 (I-IMP1) — export JSON 은
                // 다른 환경 DB 의 사본이지 이 환경 스키마의 증거가 아니다. 대상 환경에서 이 값을 고치는
                // 경로는 import-from-db 와 semantic table 편집(Branch) 둘뿐이다. 무시했다는 사실은 알린다 —
                // 조용히 넘기면 "import 했으니 스키마도 맞겠지"가 질의 시점까지 살아남는다.
                warnOnPhysicalAxisClaim(semanticTableName, "schemaName",
                        importedString(im, "schemaName", tableEntry), existingTable.getSchemaName(), stats);
                warnOnPhysicalAxisClaim(semanticTableName, "dbName",
                        importedString(im, "dbName", tableEntry), existingTable.getDbName(), stats);
                String importedDescription = importedString(im, "description", tableEntry);
                // 비웠거나 키를 뺀 description 은 지운다 — export 가 설명 없는 Semantic Table 을 null 로 쓰니, 남기면
                // 한 환경에서 지운 설명이 다른 환경으로 가지 않는다. 범위 밖 소스면 부재는 진술이 아니라 남긴다.
                boolean clearDescription = (importedDescription == null || importedDescription.isEmpty())
                        && coverage.covers(existingTable.getUniverseSourceId());
                if (DescriptionTextLimits.exceeds(importedDescription)) {
                    // 한 칸이 넘쳐 DB 오류가 되면 가져오기 전체가 롤백된다 — 그 칸만 건너뛰고 나머지는 반영한다.
                    importedDescription = null;
                    stats.warnings.add("Semantic Table '" + SemanticIdentityHelper.forTable(existingTable)
                            + "' 의 설명이 UTF-8 " + DescriptionTextLimits.MAX_BYTES
                            + "바이트를 넘어 설명은 반영하지 않았다. 설명 밖의 항목은 반영했다");
                }
                if (matchedByTableName && givenName != null) {
                    // tableName 매칭 시 name도 업데이트 — 편집 경로와 같은 가림 관문을 지난다. 겹친 이름을
                    // 저장하면 그 물리 테이블을 가리켜 쓴 SQL 이 조용히 이 Semantic Table 로 풀린다.
                    String nextName = semanticTableName;
                    Optional<SemanticTable> shadowed = SemanticIdentityHelper.findTableNameShadowConflict(
                            tableRepository.findByVersionIdOrderByNameAsc(versionId),
                            existingTable.getTableId(), semanticTableName, existingTable.getTableName());
                    if (shadowed.isPresent()) {
                        nextName = null;
                        stats.warnings.add("Semantic Table '" + SemanticIdentityHelper.forTable(existingTable)
                                + "' 의 이름을 '" + semanticTableName + "' 로 바꾸지 않았다 — 다른 Semantic Table '"
                                + SemanticIdentityHelper.forTable(shadowed.get()) + "' 의 실제 테이블 '"
                                + shadowed.get().getTableName() + "' 과 이름이 겹친다. 이름 밖의 항목은 반영했다");
                    } else if (!semanticTableName.equalsIgnoreCase(existingTable.getName())) {
                        // 편집 경로와 같은 이름공간 관문 — 지나치면 이 Branch 에서 [[이름]] 이 둘을 가리키고 merge 에서야 멈춘다.
                        try {
                            SemanticNameRules.rejectIfTableNameTaken(expressionRepository, joinRepository,
                                    semanticContexts.citableTitles(versionId), joinsLeaving, versionId, semanticTableName);
                        } catch (BusinessException ex) {
                            nextName = null;
                            stats.warnings.add("Semantic Table '" + SemanticIdentityHelper.forTable(existingTable)
                                    + "' 의 이름을 '" + semanticTableName + "' 로 바꾸지 않았다 — " + ex.getMessage()
                                    + ". 이름 밖의 항목은 반영했다");
                        }
                    }
                    existingTable.update(nextName, importedDescription, null, null, null);
                } else {
                    existingTable.update(null, importedDescription, null, null, null);
                }
                if (clearDescription) existingTable.clearDescription();
                tableRepository.save(existingTable);
                stats.tablesUpdated++;

                // RLS — 편집 semantic table 과 동일한 semantic table 단위 full-replace. 구 export 처럼 "rls" 키가 아예
                // 없으면(null) 손대지 않는다 — 빈 배열(전량 삭제 의도)과 구분해야 기존 규칙이 안 날아간다.
                List<Map<String, Object>> importAccessRules =
                        importedAccessRules(im, semanticTableName, stats);
                if (importAccessRules != null) {
                    List<SemanticAccessRule> rules = new ArrayList<>();
                    int ruleOrdinal = 0;
                    for (Map<String, Object> ir : importAccessRules) {
                        ruleOrdinal++;
                        String expr = importedString(ir, "expression", tableEntry);
                        if (expr == null || expr.isBlank()) continue;
                        String condition = ir.get("condition") instanceof String c && !c.isBlank() ? c.strip() : null;
                        SemanticAccessRuleService.requireRuleTextFits(expr, condition);
                        String ruleDescription = blankToNullDescription(ir.get("description"));
                        // 화면 저장은 넘치는 설명을 거절하지만 여기서 그러면 가져오기 전체가 멈춘다 — 설명만 빼고 규칙은 들인다.
                        if (Utf8Text.exceedsBytes(ruleDescription, SemanticAccessRuleService.DESCRIPTION_MAX_BYTES)) {
                            stats.warnings.add("Semantic Table '" + semanticTableName + "' 의 " + ruleOrdinal
                                    + "번째 Access Rule 의 설명이 UTF-8 " + SemanticAccessRuleService.DESCRIPTION_MAX_BYTES
                                    + "바이트를 넘어 설명은 반영하지 않았다");
                            ruleDescription = null;
                        }
                        rules.add(SemanticAccessRule.builder()
                                .tableId(existingTable.getTableId())
                                .versionId(existingTable.getVersionId())
                                .ruleType(parseAccessRuleType(importedString(ir, "ruleType", tableEntry)))
                                .enforcement(AccessRuleEnforcement.parse(importedString(ir, "enforcement", tableEntry)))
                                .expression(expr)
                                .condition(condition)
                                .description(ruleDescription)
                                .build());
                    }
                    // 등록 거부는 같은 가져오기가 더한 컬럼까지 본 뒤에 건다 — 지금 걸면 새 컬럼을 짚은 규칙이 없는 컬럼으로 거부된다.
                    pendingAccessRules.put(existingTable, rules);
                }

                // Columns
                String columnsKey = legacyKeys ? LEGACY_COLUMNS_KEY : COLUMNS_KEY;
                List<Map<String, Object>> importColumns = importedRows(im.get(columnsKey),
                        tableEntry + " 의 " + columnsKey);
                if (importColumns != null) {
                    // description 은 @Transient(실 저장은 text_store) — 지울 대상이 실제로 있는지
                    // 알아야 no-op delete 를 카운트하지 않는다.
                    List<SemanticColumn> existingSemanticColumns = preloadedColumns.remove(existingTable.getTableId());
                    if (existingSemanticColumns == null) {
                        existingSemanticColumns = columnsByTable(existingTable.getVersionId(),
                                List.of(existingTable.getTableId())).getOrDefault(existingTable.getTableId(), List.of());
                    }

                    Map<String, SemanticColumn> existingByColumn = byColumn(existingSemanticColumns);

                    // DB column introspection for validation
                    Map<String, DbColumnMetadataDto> dbColumnMap = dbColumnsOf(
                            versionId, semanticTableName, existingTable, connectionByBinding, dbColumns, stats);

                    Set<String> processedColumns = new HashSet<>();

                    for (Map<String, Object> ie : importColumns) {
                        String importColumn = importedString(ie, "column", tableEntry);
                        // 매칭 키는 column 이고 name 은 semantic 축이라 키 부재 = 현재 이름 유지다. name 이 없다고
                        // 건너뛰면 아래 강등이 이 Semantic Column 을 payload 부재로 읽어 EXCLUDED 로 내리고
                        // 그 위의 expression·join 까지 지운다.
                        String importedName = importedString(ie, "name", tableEntry);
                        if (importedName == null && (importColumn == null || importColumn.isBlank())) continue;

                        SemanticColumn existingColumn = null;
                        if (importColumn != null && !importColumn.isBlank()) {
                            existingColumn = existingByColumn.get(importColumn.toLowerCase(Locale.ROOT));
                        }
                        String semanticColumnName = importedName != null ? importedName
                                : existingColumn != null ? existingColumn.getName() : importColumn;

                        // 동일 semantic table 내 중복 column 감지 — 첫 번째만 처리, 이후 skip
                        if (importColumn != null && !importColumn.isBlank()) {
                            if (!processedColumns.add(importColumn.toLowerCase(Locale.ROOT))) {
                                stats.columnsSkipped++;
                                addColumnWarning(stats, semanticTableName, semanticColumnName,
                                        "— 같은 컬럼 '" + importColumn + "' 이 앞에 있어 skip");
                                continue;
                            }
                        }

                        if (existingColumn != null) {
                            // 옛 export 는 이 축을 elementType 키로 적었다 — 이미 내보내진 파일은 아무도 못 고치므로 읽기만 받는다.
                            String columnEntry = tableEntry + " 의 Semantic Column '" + semanticColumnName + "'";
                            String visibilityRaw = importedString(ie,
                                    ie.get("visibility") != null ? "visibility" : "elementType", columnEntry);
                            ColumnVisibility importedVisibility = visibilityRaw != null
                                    ? parseVisibility(visibilityRaw, columnEntry) : null;
                            // 레거시 호환: isExcluded=true이면 visibility을 EXCLUDED로 강제
                            if (toBoolean(ie.get("isExcluded")) && importedVisibility != ColumnVisibility.EXCLUDED) {
                                importedVisibility = ColumnVisibility.EXCLUDED;
                            }
                            // 상태 어휘 분리: DEPRECATED 는 물리 부재 = import-from-db 전용 마킹이다
                            // (status cascade). payload 가 그걸 주장하면 status 를 손대지 않고 넘긴다 —
                            // 허용하면 "DB 에 없는 것"과 "우리가 뺀 것"의 구분이 소실된다.
                            if (importedVisibility == ColumnVisibility.DEPRECATED) {
                                addColumnWarning(stats, semanticTableName, semanticColumnName,
                                        "— payload 의 visibility=DEPRECATED 는 무시했다."
                                        + " DEPRECATED 마킹은 'DB에서 가져오기'만 할 수 있다");
                                importedVisibility = null;
                            }
                            // DEPRECATED 에서 나가는 길은 DELETE 뿐이고 DEPRECATED 를 벗기는 건 물리 축 결정이다 —
                            // payload 의 INCLUDED/EXCLUDED 가 덮으면 DB 에 없는 컬럼이 질의 표면에 되살아나거나
                            // "DB 에 없는 것"이 "우리가 뺀 것"으로 바뀐다.
                            if (importedVisibility != null && existingColumn.getVisibility() == ColumnVisibility.DEPRECATED) {
                                addColumnWarning(stats, semanticTableName, semanticColumnName,
                                        "— payload 의 visibility=" + importedVisibility.name() + " 는 무시했다."
                                        + " 이 Semantic Column 은 DB 에 없는 DEPRECATED 라 'DB에서 가져오기'만 상태를 바꿀 수 있다");
                                importedVisibility = null;
                            }
                            String importDesc = importedString(ie, "description", columnEntry);
                            // update() 가 transient description 을 덮어쓰기 전에 기존 값을 붙잡아 둔다.
                            String existingDesc = existingColumn.getDescription();

                            // DB validation: compare semantic column type with actual DB column
                            String typeToApply = null;
                            if (!dbColumnMap.isEmpty() && importColumn != null) {
                                DbColumnMetadataDto dbCol = dbColumnMap.get(importColumn.toLowerCase(Locale.ROOT));
                                if (dbCol == null) {
                                    addColumnWarning(stats, semanticTableName, semanticColumnName,
                                            "(column: " + importColumn + ") — 대상 DB 에 이 컬럼이 없다");
                                } else {
                                    String importType = importedString(ie, "type", columnEntry);
                                    String dbType = dbCol.getMappedType();
                                    if (importType != null && dbType != null && !importType.equalsIgnoreCase(dbType)) {
                                        addColumnWarning(stats, semanticTableName, semanticColumnName,
                                                "— payload 의 type='" + importType + "' 는 DB 의 type='" + dbType
                                                + "' 와 달라 DB 의 type 을 썼다");
                                    }
                                    typeToApply = dbType;
                                }
                            }

                            // importColumn 은 semantic column 매칭과 DB 대조에만 쓰고 저장하지
                            // 않는다 — 컬럼 표기의 정본은 대상 DB 이고, payload 는 다른 배포의 DB 를
                            // 언젠가 떠 온 사본이라 이 환경의 물리 스키마에 대한 증거가 아니다.
                            // 매칭이 대소문자 무관이라 표기만 다른 payload 는 조용히 통과한다 —
                            // 무시했다는 사실을 말해 주지 않으면 "표기가 반영됐다"고 읽힌다.
                            String storedColumn = existingColumn.getColumn();
                            if (importColumn != null && !importColumn.equals(storedColumn)) {
                                addColumnWarning(stats, semanticTableName, semanticColumnName,
                                        "— payload 의 컬럼 표기 '" + importColumn + "' 는 무시했다"
                                        + " (저장된 표기: '" + storedColumn + "')."
                                        + " 컬럼 표기의 정본은 대상 DB 라 'DB에서 가져오기'만 바꿀 수 있다");
                            }
                            boolean wasIncluded = existingColumn.getVisibility() == ColumnVisibility.INCLUDED;
                            // 저장 폭을 넘거나 인용 문법과 부딪히는 칸은 그 칸만 건너뛰고 알린다 — 한 칸 때문에 import 가 DB 오류로 중단되지 않게.
                            String nameToApply = importedName;
                            if (nameToApply != null && !SemanticIdentityHelper.nameEquals(
                                    nameToApply, SemanticIdentityHelper.forColumn(existingColumn))) {
                                try {
                                    nameToApply = SemanticNameRules.validated(nameToApply);
                                } catch (BusinessException ex) {
                                    addColumnWarning(stats, semanticTableName, semanticColumnName,
                                            "— 이름을 바꾸지 않았다: " + ex.getMessage());
                                    nameToApply = null;
                                }
                            }
                            String labelToApply = importedString(ie, "label", columnEntry);
                            if (ColumnFieldLimits.exceeds(labelToApply, ColumnFieldLimits.LABEL_MAX_BYTES)) {
                                addColumnWarning(stats, semanticTableName, semanticColumnName,
                                        "— label 을 바꾸지 않았다: UTF-8 " + ColumnFieldLimits.LABEL_MAX_BYTES
                                                + "바이트를 넘는다");
                                labelToApply = null;
                            }
                            existingColumn.update(nameToApply,
                                    importedVisibility,
                                    typeToApply,
                                    importDesc,
                                    labelToApply);
                            mergeColumnKeyNames(existingTable, existingColumn, ie, semanticTableName, semanticColumnName, stats);
                            mergeColumnPresentation(existingColumn, ie, semanticTableName, semanticColumnName, stats);
                            // 키 부재 = 미변경 (encKey/decKey 와 같은 규약) — 이 축이 없던 payload 가
                            // 대상 version 의 Masking 설정을 조용히 끄지 않게 한다.
                            mergeColumnMasking(existingTable, existingColumn, ie, semanticTableName, semanticColumnName, stats);
                            columnRepository.save(existingColumn);
                            if (wasIncluded && existingColumn.getVisibility() == ColumnVisibility.EXCLUDED) {
                                loweredByTable.computeIfAbsent(existingTable.getTableId(), k -> new LinkedHashSet<>())
                                        .add(existingColumn.getColumnId());
                            }
                            if (importDesc != null && !importDesc.isEmpty()) {
                                pendingColumnDescriptions.put(existingColumn.getColumnId(), importDesc);
                            } else if (existingDesc != null && !existingDesc.isEmpty()
                                    && coverage.covers(existingTable.getUniverseSourceId())) {
                                // payload 가 description 을 비웠거나 키를 뺐으면 text_store 행을 지운다.
                                // 여기서 no-op 하면 대상 version 에 남아 있던 값(Branch 는 main 복사본이라 항상 있다)이
                                // populate() 로 되살아나 "비운 description 이 옛 값으로 부활"하는 증상이 된다.
                                // 범위 밖 소스의 semantic table 이면 부재는 진술이 아니라 남긴다(demoteAbsentColumns 와 같은 판단).
                                pendingColumnDescriptionClears.add(existingColumn.getColumnId());
                            }
                            stats.columnsUpdated++;
                        } else {
                            // 물리 축 불가침: payload 에만 있는 컬럼은 만들지 않는다.
                            // 물리 실체(테이블/컬럼)의 정본은 대상 DB 이고, 그 축의 갱신 도구는 'DB에서 가져오기' 다.
                            stats.columnsSkipped++;
                            addColumnWarning(stats, semanticTableName, semanticColumnName,
                                    "(column: " + importColumn + ") — 대상 version 에 없어 skip."
                                    + " 새 컬럼이면 'DB에서 가져오기'를 먼저 실행할 것");
                        }
                    }

                    demoteAbsentColumns(existingTable, semanticTableName, existingByColumn, processedColumns,
                            coverage, loweredByTable, stats);

                    // 대상 DB 에만 있는 컬럼은 추가도 warning 도 없다 — payload 는 그 컬럼에 대해 아무 주장도
                    // 하지 않고, 물리 축 동기화를 대행하면 (a) label/description 없는 semantic column 이 생겨 같은 파일을
                    // 두 번 import 해야 반영되고, (b) 바로 위 강등과 서로 취소된다(추가 → payload 부재라 강등).
                    // 물리 축은 'DB에서 가져오기' 한 도구만 갱신한다.
                }
            }

            replaceAccessRules(pendingAccessRules, stats);
            disposeLeftoverTables(versionId, touchedTableIds, payloadNames, ambiguousTableNames,
                    coverage, loweredByTable, stats);
        }

        // Flush pending changes and clear persistence context to prevent
        // StaleObjectStateException from TextStore JPQL deletes leaving stale entities
        entityManager.flush();
        entityManager.clear();

        // Semantic Column descriptions — flush/clear 후 일괄 write
        for (var descEntry : pendingColumnDescriptions.entrySet()) {
            columnDescriptionHelper.write(versionId, descEntry.getKey(), descEntry.getValue());
        }
        for (Long columnId : pendingColumnDescriptionClears) {
            columnDescriptionHelper.delete(versionId, columnId);
            stats.descriptionsCleared++;
        }
        return loweredByTable;
    }

    /**
     * payload 의 Masking 축을 semantic column 하나에 반영한다 — 키 부재 = 미변경. 반영하지 못하는 칸(키 없는 배포·Document
     * Query 가 읽는 컬럼·잘못된 샘플·정책명)은 그 칸만 건너뛰고 warning 으로 알린다.
     */
    // 대상 version 의 Document Query 가 읽는 컬럼에는 키 이름을 걸지 않는다 — 풀린 값이 문서 텍스트로 나간다. payload
    // 안의 Document Query 는 뒤에서 등록 검사가 잡는다. 이미 걸린 컬럼은 건드리지 않는다(키 이름을 지우는 payload 의 탈출구).
    private void mergeColumnKeyNames(SemanticTable existingTable, SemanticColumn existingColumn, Map<String, Object> ie,
                                     String semanticTableName, String semanticColumnName, ImportStats stats) {
        String encKey = importedKey(ie, "encKey");
        String decKey = importedKey(ie, "decKey");
        if (ColumnFieldLimits.exceeds(encKey == null ? null : encKey.strip(), ColumnFieldLimits.KEY_NAME_MAX_BYTES)) {
            addColumnWarning(stats, semanticTableName, semanticColumnName,
                    "— Encryption Key Name 을 정하지 않았다: UTF-8 " + ColumnFieldLimits.KEY_NAME_MAX_BYTES
                            + "바이트를 넘는다");
            encKey = null;
        }
        if (ColumnFieldLimits.exceeds(decKey == null ? null : decKey.strip(), ColumnFieldLimits.KEY_NAME_MAX_BYTES)) {
            addColumnWarning(stats, semanticTableName, semanticColumnName,
                    "— Decryption Key Name 을 정하지 않았다: UTF-8 " + ColumnFieldLimits.KEY_NAME_MAX_BYTES
                            + "바이트를 넘는다");
            decKey = null;
        }
        if (existingColumn.wouldGainKeyName(encKey, decKey)) {
            try {
                documentMaskingGuard.rejectKeyNameIfReadByDocumentQuery(
                        existingTable.getVersionId(), existingTable, existingColumn);
            } catch (BusinessException ex) {
                addColumnWarning(stats, semanticTableName, semanticColumnName,
                        "— Encryption Key Name / Decryption Key Name 을 정하지 않았다: " + ex.getMessage());
                return;
            }
        }
        existingColumn.updatePolicyKeys(encKey, decKey);
    }

    // 읽지 못하는 값은 그 칸만 건너뛴다 — 대상 version 의 값은 그대로 둔다.
    private static void mergeColumnPresentation(SemanticColumn existingColumn, Map<String, Object> ie,
                                                String semanticTableName, String semanticColumnName, ImportStats stats) {
        String additivity = importedKey(ie, "additivity");
        try {
            existingColumn.updateAdditivity(additivity);
        } catch (IllegalArgumentException ex) {
            // Enum.valueOf 의 메시지는 내부 클래스 이름을 드러내 값을 직접 적는다.
            addColumnWarning(stats, semanticTableName, semanticColumnName,
                    "— additivity 를 바꾸지 않았다: 이 version 의 quvi 가 모르는 값이다: " + additivity);
        }
        try {
            existingColumn.updateNotation(importedKey(ie, "notation"));
        } catch (IllegalArgumentException ex) {
            addColumnWarning(stats, semanticTableName, semanticColumnName,
                    "— Notation 을 바꾸지 않았다: " + ex.getMessage());
        }
        try {
            existingColumn.updateDisplayType(importedKey(ie, "displayType"));
        } catch (IllegalArgumentException ex) {
            addColumnWarning(stats, semanticTableName, semanticColumnName,
                    "— Display Type 을 바꾸지 않았다: " + ex.getMessage());
        }
    }

    private void mergeColumnMasking(SemanticTable existingTable, SemanticColumn existingColumn, Map<String, Object> ie,
                                    String semanticTableName, String semanticColumnName, ImportStats stats) {
        MaskLevel importedMaskLevel = ie.get("maskLevel") == null
                ? null : MaskLevel.of(String.valueOf(ie.get("maskLevel")));
        // 키 없는 배포로 Masking 을 켠 payload 가 들어오면 그 한 칸만 건너뛰고 알린다 —
        // 편집 화면과 같은 이유다(켜 두면 다음 재기동에서 기동 가드가 앱을 세운다).
        // import 전체를 거부하지 않는 이유: 옮겨 오려던 나머지 정의는 키와 무관하다.
        if (ColumnMaskingRequest.turnsOnRecordMasking(importedMaskLevel, existingColumn)
                && !storedValueCipher.keyPresent()) {
            addColumnWarning(stats, semanticTableName, semanticColumnName,
                    "— Hide from everyone 을 켜지 않았다: 이 배포에는 저장 값 암호화 key"
                    + " (QUVI_AT_REST_KEY) 가 없다. key 를 두고 재기동한 뒤 Semantic Layer 에서 켤 것");
            importedMaskLevel = null;
        }
        // 대상 version 의 Document Query 가 읽는 컬럼도 같다 — 문서 텍스트는 가리지 않아 켜도 값이
        // 그대로 나간다. payload 안의 Document Query 는 뒤에서 등록 검사가 잡지만 이미 있던 것은
        // 여기서만 걸린다. 이미 켜진 컬럼은 건드리지 않는다(Masking 을 끄는 payload 의 탈출구).
        if (ColumnMaskingRequest.turnsOnUserMasking(importedMaskLevel, existingColumn)) {
            try {
                documentMaskingGuard.rejectIfReadByDocumentQuery(
                        existingTable.getVersionId(), existingTable, existingColumn);
            } catch (BusinessException ex) {
                addColumnWarning(stats, semanticTableName, semanticColumnName,
                        "— Masking 을 켜지 않았다: " + ex.getMessage());
                importedMaskLevel = null;
            }
        }
        existingColumn.updateMasking(importedMaskLevel,
                importedMaskLevel == null ? null : importedMaskFormat(ie));
        String importedSamples = importedKey(ie, "maskSamples");
        if (importedSamples != null && !importedSamples.isEmpty()) {
            try {
                importedSamples = MaskSamples.normalize(importedSamples);
            } catch (IllegalArgumentException ex) {
                addColumnWarning(stats, semanticTableName, semanticColumnName,
                        "— Masking 미리보기 샘플을 가져오지 않았다: " + ex.getMessage());
                importedSamples = null;
            }
        }
        existingColumn.updateMaskSamples(importedSamples);
        String importedPolicy;
        try {
            importedPolicy = MaskPolicyName.normalize(importedKey(ie, "maskPolicy"));
        } catch (IllegalArgumentException ex) {
            // 칸 하나 때문에 import 전체를 실패시키지 않는다 — 대상 version 의 정책명은 그대로 둔다.
            addColumnWarning(stats, semanticTableName, semanticColumnName,
                    "— API 응답에 싣는 마스킹 정책명을 가져오지 않았다: " + ex.getMessage());
            importedPolicy = null;
        }
        existingColumn.updateMaskPolicy(importedPolicy);
    }

    /**
     * payload 에 없는 semantic column 을 EXCLUDED 로 강등한다 — 강등된 것은 {@code loweredByTable} 에 모아 뒤에서 dependent 를 걷는다.
     */
    private void demoteAbsentColumns(SemanticTable existingTable, String semanticTableName,
                                     Map<String, SemanticColumn> existingByColumn, Set<String> processedColumns,
                                     Coverage coverage, Map<Long, Set<Long>> loweredByTable, ImportStats stats) {
        // 의미 축 부재 = 비활성 의도: payload 에 없는 semantic column 은 EXCLUDED 로 강등.
        // 삭제가 아니라 강등인 이유 — 삭제는 물리 축 결정이고(delete cascade), payload 가
        // 주장할 수 있는 것은 "이 컬럼을 agent 에게 노출하지 않는다"까지다. 강등도 질의
        // 표면에서 내려가는 전이라 dependent 는 편집 경로와 같이 걷는다(cascadeLoweredColumns).
        // warning 은 semantic table 단위로 묶는다 — 부분 payload 는 컬럼 수만큼 강등을 만들 수 있어
        // semantic column 당 한 줄이면 응답이 통째로 warning 으로 덮인다.
        // 범위 밖 소스의 semantic table 이면 부재는 진술이 아니다 — 옛 파일이 소스를 안 밝혔거나 이 semantic table 의
        // sourceRef 가 덮은 소스로 풀리지 않아 이름으로 붙은 경우다.
        List<String> demoted = new ArrayList<>();
        boolean absenceSpeaks = coverage.covers(existingTable.getUniverseSourceId());
        for (Map.Entry<String, SemanticColumn> leftover : existingByColumn.entrySet()) {
            if (!absenceSpeaks) break;
            if (processedColumns.contains(leftover.getKey())) continue;
            SemanticColumn el = leftover.getValue();
            if (el.getVisibility() != ColumnVisibility.INCLUDED) continue;
            el.setVisibility(ColumnVisibility.EXCLUDED);
            columnRepository.save(el);
            stats.columnsExcluded++;
            demoted.add(leftover.getKey());
            loweredByTable.computeIfAbsent(existingTable.getTableId(), k -> new LinkedHashSet<>())
                    .add(el.getColumnId());
        }
        if (!demoted.isEmpty()) {
            stats.warnings.add("Semantic Table '" + semanticTableName + "': payload 에 없는 Semantic Column "
                    + demoted.size() + "개를 EXCLUDED 로 강등했다 — " + previewNames(demoted));
        }
    }

    private record PhysicalTable(Long binding, String schemaName, String tableName) {
        static PhysicalTable of(SemanticTable table) {
            return new PhysicalTable(table.getUniverseSourceId(), table.getSchemaName(), table.getTableName());
        }
    }

    /** 트랜잭션 전에 읽은 대상 DB 의 테이블 컬럼 — 실패했으면 {@code failure} 만 있다. */
    private record DbColumnsRead(Long connectionId, List<DbColumnMetadataDto> columns, Exception failure) {}

    /**
     * 컬럼 대조에 쓸 대상 DB 컬럼을 가져오기 트랜잭션보다 먼저 읽는다 — 테이블마다 고객 DB 에 묻는 일이라, 트랜잭션 안에서
     * 돌면 그 원격 지연 내내 quvi DB 연결과 앞 section 이 잡은 잠금이 붙들린다. 어느 semantic table 에 붙을지는 트랜잭션
     * 안에서야 정해지므로 payload 의 name·tableName 이 가리킬 수 있는 semantic table 을 넉넉히 읽는다. 여기서 빠진 테이블은
     * 트랜잭션 안에서 그 자리에서 읽는다.
     */
    private Map<PhysicalTable, DbColumnsRead> readDbColumns(Long tablesVersionId, Map<String, Object> payload,
                                                            ExportScope scope) {
        Map<PhysicalTable, DbColumnsRead> reads = new HashMap<>();
        if (!scope.includesSl() || tablesVersionId == null || payload == null) return reads;
        // 키·모양 판정은 mergeTablesAndColumns 와 같다. 모양이 틀린 칸은 건너뛴다 — 그 오류는 트랜잭션 안에서 항목을 밝혀 멈춘다.
        boolean legacyKeys = !payload.containsKey(TABLES_KEY) && payload.containsKey(LEGACY_TABLES_KEY);
        String columnsKey = legacyKeys ? LEGACY_COLUMNS_KEY : COLUMNS_KEY;
        if (!(payload.get(legacyKeys ? LEGACY_TABLES_KEY : TABLES_KEY) instanceof List<?> rows)) return reads;
        Set<String> wanted = new HashSet<>();
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> im) || im.get(columnsKey) == null) continue;
            if (im.get("name") instanceof String name) wanted.add(name.toLowerCase(Locale.ROOT));
            if (im.get("tableName") instanceof String tableName) wanted.add(tableName.toLowerCase(Locale.ROOT));
        }
        if (wanted.isEmpty()) return reads;
        Map<Long, DbSource> connectionByBinding = new HashMap<>();
        for (SemanticTable table : tableRepository.findByVersionIdOrderByNameAsc(tablesVersionId)) {
            if (table.getTableName() == null) continue;
            if (!wanted.contains(lowerOrEmpty(table.getName()))
                    && !wanted.contains(table.getTableName().toLowerCase(Locale.ROOT))) continue;
            PhysicalTable key = PhysicalTable.of(table);
            if (reads.containsKey(key)) continue;
            DbSource connection = connectionOfBinding(table.getUniverseSourceId(), connectionByBinding);
            if (connection == null || !DbSource.catalogCovered(table.getDbName(), connection.readCatalog())) continue;
            try {
                reads.put(key, new DbColumnsRead(connection.getId(), informationSchemaService.getColumns(
                        connection.getId(), table.getTableName(), table.getSchemaName()), null));
            } catch (Exception e) {
                reads.put(key, new DbColumnsRead(connection.getId(), null, e));
            }
        }
        return reads;
    }

    /** 대상 DB 의 이 테이블 컬럼(소문자 이름 → 메타). 소스를 못 풀거나, 연결이 읽지 않는 catalog 거나, 조회가 실패하면 빈 맵이라 DB 대조를 건너뛴다. */
    private Map<String, DbColumnMetadataDto> dbColumnsOf(Long versionId, String semanticTableName,
                                                         SemanticTable existingTable,
                                                         Map<Long, DbSource> connectionByBinding,
                                                         Map<PhysicalTable, DbColumnsRead> dbColumns,
                                                         ImportStats stats) {
        Map<String, DbColumnMetadataDto> dbColumnMap = new LinkedHashMap<>();
        if (existingTable.getTableName() == null) return dbColumnMap;
        DbSource connection = connectionOfBinding(existingTable.getUniverseSourceId(), connectionByBinding);
        if (connection == null) return dbColumnMap;
        if (!DbSource.catalogCovered(existingTable.getDbName(), connection.readCatalog())) {
            // 컬럼 조회는 연결의 catalog 만 본다 — 읽으면 연결 catalog 의 같은 schema·이름 테이블이 이 Semantic Table 의
            // 컬럼 존재·type 의 근거가 된다. 미리 읽은 컬럼도 catalog 없이 묶여 있어 같은 까닭으로 쓰지 않는다.
            stats.warnings.add("Semantic Table '" + semanticTableName + "': catalog '" + existingTable.getDbName().strip()
                    + "' 는 DB Source 가 읽는 catalog 가 아니라 컬럼 존재·type 대조를 건너뛰었다 (table: "
                    + existingTable.getTableName() + ")");
            return dbColumnMap;
        }
        DbColumnsRead read = dbColumns.get(PhysicalTable.of(existingTable));
        if (read == null) {
            try {
                read = new DbColumnsRead(connection.getId(), informationSchemaService.getColumns(
                        connection.getId(), existingTable.getTableName(), existingTable.getSchemaName()), null);
            } catch (Exception e) {
                read = new DbColumnsRead(connection.getId(), null, e);
            }
        }
        if (read.failure() != null) {
            // 빈 맵이 돌아가면 이 Semantic Table 의 컬럼 존재·type 대조가 통째로 빠진다 — 요약에 남기지 않으면
            // 대조를 거친 가져오기와 구분되지 않는다.
            Exception e = read.failure();
            // 사람이 고칠 거절만 그대로 알리고, 드라이버·연결의 원문은 오류 ID 를 실은 ERROR 줄에만 남긴다.
            String errorId = Optional.ofNullable(AgentExceptions.currentReferenceId())
                    .orElseGet(AgentExceptions::newReferenceId);
            if (AgentExceptions.isWrittenForUser(e)) {
                log.warn("DB columns not read: versionId={}, semanticTable='{}', connectionId={}, table='{}'",
                        versionId, semanticTableName, read.connectionId(), existingTable.getTableName(), e);
            } else {
                log.error("Failed to introspect DB columns: versionId={}, semanticTable='{}', connectionId={}, table='{}', errorId={}",
                        versionId, semanticTableName, read.connectionId(), existingTable.getTableName(), errorId, e);
            }
            stats.warnings.add("Semantic Table '" + semanticTableName + "': 대상 DB 의 컬럼을 읽지 못해"
                    + " 컬럼 존재·type 대조를 건너뛰었다 (table: " + existingTable.getTableName() + ") — "
                    + AgentExceptions.userMessage(e, errorId));
            return dbColumnMap;
        }
        for (DbColumnMetadataDto col : read.columns()) {
            dbColumnMap.put(col.getColumnName().toLowerCase(Locale.ROOT), col);
        }
        return dbColumnMap;
    }

    private void replaceAccessRules(Map<SemanticTable, List<SemanticAccessRule>> pendingAccessRules, ImportStats stats) {
        // Access Rule — 화면 저장과 같은 등록 거부(AS-I21)를 지난 목록만 그 semantic table 의 규칙을 통째로 바꾼다. 거부되면
        // 기존 규칙을 그대로 두고 알린다: 길이만 보고 들이면 등록을 통과 못 할 규칙이 실행에서야 깨지거나(MANDATORY),
        // BEST_EFFORT 면 매 질의 조용히 건너뛰어(fail-open) 아무도 모른다.
        for (Map.Entry<SemanticTable, List<SemanticAccessRule>> pending : pendingAccessRules.entrySet()) {
            SemanticTable table = pending.getKey();
            List<SemanticAccessRule> rules = pending.getValue();
            String rejection = rules.isEmpty() ? null
                    : accessRuleRegistration.getObject().importRejection(table, rules);
            if (rejection != null) {
                stats.warnings.add("Semantic Table '" + SemanticIdentityHelper.forTable(table)
                        + "' 의 Access Rule 을 반영하지 않았다 — " + rejection + " 기존 규칙은 그대로 두었다");
                continue;
            }
            accessRuleRepository.deleteByVersionIdAndTableId(table.getVersionId(), table.getTableId());
            accessRuleRepository.saveAll(rules);
        }
    }

    private void disposeLeftoverTables(Long versionId, Set<Long> touchedTableIds, Set<String> payloadNames,
                                       Set<String> ambiguousTableNames, Coverage coverage,
                                       Map<Long, Set<Long>> loweredByTable, ImportStats stats) {
        // semantic table 예외: payload 에 없는 semantic table 자체는 지우지 않고 warning 만 남긴다.
        // semantic table 의 *존재* 는 물리 축이고(대상 DB 에 테이블이 있는지), payload 는 그에 대한 증거가
        // 아니다. SemanticTable 에는 EXCLUDED 같은 비활성 상태도 없다 — 운영자가 Branch 에서
        // 직접 삭제하거나 semantic table 축 drift 검사(미구현)를 통해 처분한다.
        // 그 semantic column 은 의미 축이라 payload 에 실린 semantic table 의 빠진 컬럼과 같이 강등한다 — 여기서 건너뛰면
        // tables: [] 나 semantic table 을 통째로 뺀 export 가 아무것도 비활성하지 않는다.
        for (SemanticTable leftover : tableRepository.findByVersionIdOrderByNameAsc(versionId)) {
            if (touchedTableIds.contains(leftover.getTableId())
                    || payloadNames.contains(lowerOrEmpty(leftover.getName()))
                    || ambiguousTableNames.contains(lowerOrEmpty(leftover.getTableName()))) {
                continue;
            }
            // 덮은 범위 밖의 semantic table 은 payload 가 말하지 않은 것이라 알리지도 않는다 — 소스 하나짜리 export 를
            // 소스가 여럿인 Universe 에 넣을 때 그 파일이 언급하지 않은 소스마다 경고가 쌓인다.
            if (!coverage.covers(leftover.getUniverseSourceId())) continue;
            stats.warnings.add("Semantic Table '" + leftover.getName() + "' (table: " + leftover.getTableName()
                    + ") 이 payload 에 없다 — Semantic Table 은 지우지 않았다. 제거 의도라면 Branch 에서 직접 삭제할 것");
            demoteAbsentColumns(leftover, leftover.getName(), byColumn(columnRepository
                            .findByVersionIdAndTableIdOrderByNameAsc(versionId, leftover.getTableId())),
                    Set.of(), coverage, loweredByTable, stats);
        }
    }

    /** column 이 매칭 키다 — 소문자 column → semantic column. column 이 빈 행은 빠진다. */
    private static Map<String, SemanticColumn> byColumn(List<SemanticColumn> columns) {
        Map<String, SemanticColumn> byColumn = new LinkedHashMap<>();
        for (SemanticColumn el : columns) {
            String col = el.getColumn();
            if (col != null && !col.isBlank()) {
                byColumn.put(col.toLowerCase(Locale.ROOT), el);
            }
        }
        return byColumn;
    }

    /**
     * import 가 EXCLUDED 로 내린 컬럼의 dependent(expression / join / 분석 참조)를 운영자 편집과 같은
     * status cascade 로 걷는다. 확인 단계가 없는 대신 걷은 것을 warning 으로 알린다.
     */
    private void cascadeLoweredColumns(Long versionId, Map<Long, Set<Long>> loweredByTable, ImportStats stats) {
        if (loweredByTable.isEmpty()) return;
        Map<SemanticTable, List<SemanticColumn>> columnsByTable = new LinkedHashMap<>();
        for (Map.Entry<Long, Set<Long>> entry : loweredByTable.entrySet()) {
            tableRepository.findById(new SemanticTable.PK(entry.getKey(), versionId)).ifPresent(table ->
                    columnsByTable.put(table, columnRepository
                            .findByVersionIdAndTableIdOrderByNameAsc(versionId, table.getTableId()).stream()
                            .filter(el -> entry.getValue().contains(el.getColumnId()))
                            .toList()));
        }

        // 한 식이 내린 컬럼 여럿을 가리키면 여러 impact 에 함께 잡힌다 — 이름으로 한 번씩만 센다.
        Set<String> expressions = new LinkedHashSet<>();
        Set<String> joins = new LinkedHashSet<>();
        for (SlCascadeService.InactiveCascadeImpact impact
                : cascadeService.computeImpactsForColumns(versionId, columnsByTable)) {
            impact.dependentExpressions().forEach(e -> expressions.add(e.getName()));
            impact.dependentJoins().forEach(j -> joins.add(j.getName()));
            cascadeService.executeInactiveCascade(impact);
        }
        stats.expressionsDeleted += expressions.size();
        stats.joinsDeleted += joins.size();
        if (!expressions.isEmpty() || !joins.isEmpty()) {
            stats.warnings.add("EXCLUDED 로 내린 컬럼을 가리키던 expression " + expressions.size()
                    + "건 · join " + joins.size() + "건을 지웠다" + cascadeDetail(expressions, joins));
        }
    }

    private static String cascadeDetail(Set<String> expressions, Set<String> joins) {
        List<String> parts = new ArrayList<>();
        if (!expressions.isEmpty()) parts.add("expression: " + previewNames(new ArrayList<>(expressions)));
        if (!joins.isEmpty()) parts.add("join: " + previewNames(new ArrayList<>(joins)));
        return " — " + String.join(" / ", parts);
    }

    /**
     * expr 검증용 분석 클라이언트 — 방언과 manifest 를 물고 있어 한 import 안에서 재사용한다.
     *
     * <p>{@code analysisOverride} 로 넘기지 않으면 {@code JoinExprAnalyzer}/{@code
     * ExpressionExprAnalyzer} 가 expr 마다 자기 것을 만들고, 그때마다 manifest 가 DB 에서 다시
     * 조립된다.
     */
    private SqlAnalysisService buildExprAnalysisClient(Long versionId) {
        String userId = slAnalyzerContext.currentUserIdOrNull();
        String dialect = slAnalyzerContext.resolveDialectForVersion(versionId);
        return sqlServiceFactory.createSqlAnalysis(versionId, userId, dialect, semanticService);
    }

    /**
     * import 의 expr 저장 관문 — 편집 경로와 같은 검증을 태우고, 걸린 항목은 그 항목만 건너뛴다.
     *
     * <p><b>why</b>: import 는 수백 건 배치라 거부를 예외로 올려 보내면 트랜잭션이 통째로 롤백되고
     * 정상 항목까지 함께 잃는다. 거부는 import 의 실패가 아니라 결과 요약의 warning 이다.
     *
     * <p><b>함정</b>: 호출자는 이 관문 <b>전에</b> payload expr 집합에 expr 을 넣어 둔다 — 거부된
     * expr 이 "payload 에 없는 것" 으로 읽히면 뒤의 처분 루프가 같은 expr 의 기존 행을 지운다.
     * 거부의 대가는 저장 안 함이지 삭제가 아니다.
     *
     * @param gate 검증 실패를 {@link BusinessException} 으로 던지는 관문
     */
    private boolean passesExprGate(String expr, ImportStats stats, String label,
                                   Consumer<String> gate) {
        try {
            gate.accept(expr);
            return true;
        } catch (BusinessException e) {
            stats.warnings.add(label + " '" + previewExpr(expr) + "' 은 저장하지 않았다 — "
                    + e.getMessage());
            return false;
        }
    }

    private static String previewExpr(String expr) {
        return expr.length() <= 120 ? expr : expr.substring(0, 120) + "…";
    }

    private void mergeExpressions(Long versionId, Map<String, Object> payload,
                                  Coverage coverage, ImportStats stats,
                                  SqlAnalysisService exprAnalysis, Set<String> joinsLeaving) {
        List<Map<String, Object>> importExpressions = importedRows(payload.get("expressions"), "expressions");
        if (importExpressions == null) {
            importExpressions = importedRows(payload.get("metrics"), "metrics");
        }
        if (importExpressions == null) {
            return;
        }
        // expression 은 raw SQL fragment 라 단일 type 으로 모델링 불가 — 옛 export 의 type 키는 무시.
        mergeExprAxis(versionId, importExpressions,
                expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId), coverage, stats,
                new ExprAxis<SemanticExpression>() {
                    private final Set<Long> pendingDeleteIds = new HashSet<>();
                    private ExpressionCallGraph callGraph;

                    @Override public String label() { return "Expression"; }
                    @Override public String nameOf(SemanticExpression item) { return item.getName(); }
                    @Override public String exprOf(SemanticExpression item) { return item.getExpr(); }

                    @Override
                    public String payloadExpr(Map<String, Object> item, int position, ImportStats stats) {
                        return importedString(item, "expr", "Expression #" + position);
                    }

                    @Override
                    public void validate(String expr) {
                        validationService.validateExpressionExpr(versionId, expr, exprAnalysis);
                    }

                    @Override
                    public boolean nameTakenElsewhere(String name, ImportStats stats) {
                        return SlExportImportService.this.nameTakenElsewhere(stats, versionId,
                                SemanticNamespace.Holder.EXPRESSION, name, joinsLeaving);
                    }

                    @Override
                    public void save(SemanticExpression existing, String name, String expr,
                                     Map<String, Object> item, ImportStats stats) {
                        // 키가 없으면 지금 값을 둔다(새 항목이면 꺼짐) — 이 기능 전의 파일이 켠 것을 끄지 않는다. 부르는 쪽·불리는 쪽이
                        // 어긋나면 version 검사가 잡는다.
                        boolean referenceable = item.containsKey("referenceable")
                                ? Boolean.TRUE.equals(item.get("referenceable"))
                                : existing != null && existing.isReferenceable();
                        if (existing != null) {
                            existing.update(null, expr);
                            existing.setReferenceable(referenceable);
                            expressionRepository.save(existing);
                            stats.expressionsUpdated++;
                        } else {
                            expressionRepository.save(SemanticExpression.builder()
                                    .versionId(versionId)
                                    .name(SemanticNameRules.validated(name))
                                    .expr(expr)
                                    .referenceable(referenceable)
                                    .build());
                            stats.expressionsAdded++;
                        }
                    }

                    @Override
                    public Long sourceOf(SemanticExpression item, List<SemanticTable> sourceProbes) {
                        return exprSourceResolver.sourceOfExpression(versionId, item.getExpr(), sourceProbes);
                    }

                    @Override
                    public void delete(SemanticExpression item, Set<String> payloadNames, ImportStats stats) {
                        // payload 가 선언한 expression 이 이것을 (거슬러) 부르면 남긴다 — 지우면 cascade 가 방금 반영한 그
                        // expression 까지 함께 지워, 반영했다고 센 항목이 아무 알림 없이 사라진다. 그래프는 반영이 끝난 뒤 한 번만
                        // 짓는다: 이미 지운 것을 거치는 호출이 남아 있어도 그것을 지울 때 payload 의 부르는 쪽이 없었으므로 답이 같다.
                        if (callGraph == null) {
                            callGraph = cascadeService.callGraph(versionId,
                                    expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId));
                        }
                        List<String> declaredCallers = callGraph.transitiveCallers(Set.of(item.getName())).stream()
                                .map(SemanticExpression::getName)
                                .filter(payloadNames::contains)
                                .toList();
                        if (!declaredCallers.isEmpty()) {
                            stats.warnings.add("Expression '" + item.getName() + "' 은 payload 에 없지만 payload 의 Expression "
                                    + previewNames(declaredCallers) + " 이 부르고 있어 남겼다 — 지우면 그것도 함께 지워진다."
                                    + " 제거 의도라면 부르는 쪽을 고친 뒤 다시 가져오거나 Branch 에서 직접 삭제할 것");
                            return;
                        }
                        pendingDeleteIds.add(item.getExpressionId());
                        stats.expressionsDeleted++;
                    }

                    @Override
                    public void flushDeletes() {
                        // 건마다 지우면 건마다 version 의 expression 전량을 읽고 호출 그래프를 다시 짓는다. 모아서 한 번에 지운다 —
                        // 지울 것이 부르는 쪽인 다른 지울 것을 cascade 가 먼저 지워도 한 번에 처리해 없는 행을 다시 지우지 않는다.
                        if (!pendingDeleteIds.isEmpty()) {
                            semanticLayerService.deleteExpressions(versionId, pendingDeleteIds);
                        }
                    }
                });
    }

    /**
     * Expression·Join 한 축의 import 에서 축마다 다른 것. 이름 짓기·중복 이름·관문·update/insert·payload 에 없는 항목의
     * 삭제와 부분 payload 의 범위 제한은 {@link #mergeExprAxis} 하나가 쥔다 — 축마다 따로 두면 두 축의 import 규칙이 갈린다.
     */
    private interface ExprAxis<T> {
        // 소문자로 옛 export 의 순번 이름 접두어(expression_1)가 된다 — 바꾸면 같은 옛 파일이 다른 이름으로 들어온다.
        String label();

        String nameOf(T item);

        String exprOf(T item);

        /** 없으면 null 이나 blank — 그 항목은 건너뛴다. 알릴 것이 있으면 여기서 warning 을 남긴다. */
        String payloadExpr(Map<String, Object> item, int position, ImportStats stats);

        /** 거부는 {@link BusinessException}. */
        void validate(String expr);

        /** 새 항목에만 묻는다. 겹치면 warning 을 남기고 true. */
        boolean nameTakenElsewhere(String name, ImportStats stats);

        /** {@code existing} 이 null 이면 insert. stats 는 여기서 센다. */
        void save(T existing, String name, String expr, Map<String, Object> item, ImportStats stats);

        Long sourceOf(T item, List<SemanticTable> sourceProbes);

        /** stats 는 여기서 센다. {@code payloadNames} 는 이 payload 가 선언한 이름 — 거부돼 반영하지 않은 것도 든다. */
        void delete(T item, Set<String> payloadNames, ImportStats stats);

        /** 삭제를 모아 한 번에 지우는 축이 {@link #delete} 를 다 부른 뒤 실제로 지운다. */
        default void flushDeletes() {
        }
    }

    private <T> void mergeExprAxis(Long versionId, List<Map<String, Object>> importItems, List<T> existingItems,
                                   Coverage coverage, ImportStats stats, ExprAxis<T> axis) {
        Map<String, T> existingByName = new LinkedHashMap<>();
        Map<String, String> existingNameBySql = new LinkedHashMap<>();
        for (T item : existingItems) {
            existingByName.put(axis.nameOf(item), item);
            existingNameBySql.putIfAbsent(ExprComments.strip(axis.exprOf(item)), axis.nameOf(item));
        }

        Set<String> payloadNames = new HashSet<>();
        int position = 0;
        for (Map<String, Object> item : importItems) {
            position++;
            String expr = axis.payloadExpr(item, position, stats);
            if (expr == null || expr.isBlank()) continue;
            expr = importedExpr(expr, importedString(item, "description", axis.label() + " #" + position));
            String name = importedName(item.get("name"), axis.label().toLowerCase(Locale.ROOT) + "_", position,
                    payloadNames, existingNameBySql.get(ExprComments.strip(expr)), existingByName.keySet());
            if (!payloadNames.add(name)) {
                warnDuplicateName(stats, axis.label(), name);
                continue;
            }

            // 관문은 update 분기보다 먼저다 — existing 은 managed 라 update() 만 불러도
            // dirty checking 이 커밋에 실어 보낸다(save 를 건너뛰어도 저장된다).
            if (!passesExprGate(expr, stats, axis.label(), axis::validate)) {
                continue;
            }

            T existing = existingByName.get(name);
            if (existing == null && axis.nameTakenElsewhere(name, stats)) {
                continue;
            }
            axis.save(existing, name, expr, item, stats);
        }

        // payload 에 없는 항목은 삭제. expression·join 은 물리 실체가 없어 정본이 payload 하나뿐이므로, semantic column 과
        // 달리 강등이 아니라 삭제다. 부분 선언에서는 이 정본 주장이 덮은 소스까지만 미친다 — 소스를 유도할 수 없는 문장은
        // 덮였다고 증명할 수 없으므로 손대지 않는다.
        List<SemanticTable> sourceProbes = coverage.partialDeclaration()
                ? tableRepository.findByVersionIdOrderByNameAsc(versionId)
                : List.of();
        List<String> keptUnsourced = new ArrayList<>();
        for (Map.Entry<String, T> leftover : existingByName.entrySet()) {
            if (payloadNames.contains(leftover.getKey())) continue;
            if (coverage.partial()) {
                Long source = coverage.declared() ? axis.sourceOf(leftover.getValue(), sourceProbes) : null;
                if (!coverage.covers(source)) {
                    // 덮은 범위 밖이거나 좌표를 안 밝힌 파일이면 그 파일은 이 항목에 대해 말하지 않았다 — 말 없이 남긴다.
                    // 소스를 밝힌 부분 선언에서 소스를 유도할 수 없는 것만 알린다: 덮였는지 가를 수 없어 남긴 것이다.
                    if (source == null && coverage.declared()) keptUnsourced.add(leftover.getKey());
                    continue;
                }
            }
            axis.delete(leftover.getValue(), payloadNames, stats);
        }
        axis.flushDeletes();
        if (!keptUnsourced.isEmpty()) {
            stats.warnings.add(axis.label() + " " + previewNames(keptUnsourced) + " 은 payload 에 없지만 남겼다 — 참조하는"
                    + " Semantic Table 이 없어 소스를 가를 수 없고, 이 파일은 일부 소스만 밝혔다. 제거 의도라면 Branch 에서"
                    + " 직접 삭제할 것");
        }
    }

    /**
     * 새 Expression·Join 이 이 version 의 다른 Expression·Join·Semantic Context Skill·테이블과 이름을 나눠 가지면 건너뛰고 알린다
     * (거절된 expr 과 같다) — 화면의 저장과 같은 규칙이다.
     *
     * @param leaving 이 payload 가 뒤에서 지울 join 의 이름 — 겹침으로 세지 않는다
     */
    private boolean nameTakenElsewhere(ImportStats stats, Long versionId, SemanticNamespace.Holder kind, String name,
                                       Set<String> leaving) {
        Set<SemanticNamespace.Holder> holders = semanticNamespace.holders(versionId, name);
        holders.remove(kind);
        if (leaving.contains(name)) {
            holders.remove(SemanticNamespace.Holder.JOIN);
        }
        if (holders.isEmpty()) {
            return false;
        }
        stats.warnings.add(kind.label() + " '" + name + "' 은 이 version 의 " + SemanticNamespace.labels(holders)
                + " 이름과 같아 건너뛰었다 — [[" + name + "]] 인용이 갈린다.");
        return true;
    }

    // join 삭제는 expression 반영보다 뒤다 — Join x 를 Expression x 로 바꾼 파일에서 아직 남은 join x 와 겹친다고 expression 을
    // 건너뛰면, 이어서 join 도 지워져 둘 다 잃는다. 고르는 기준은 mergeJoins 의 삭제와 같아야 한다. 이름 없는 옛 join 이 있으면
    // 비워 둔다 — 같은 SQL 의 기존 이름을 이어받아 무엇이 남을지 미리 알 수 없다(그때는 겹침으로 보고 건너뛴다).
    private Set<String> joinsLeaving(Long versionId, Map<String, Object> payload, Coverage coverage) {
        if (!(payload.get("joins") instanceof List<?> joins)) {
            return Set.of();
        }
        Set<String> kept = new HashSet<>();
        for (Object item : joins) {
            if (!(item instanceof Map<?, ?> join) || !(join.get("name") instanceof String n) || n.isBlank()) {
                return Set.of();
            }
            kept.add(n.trim());
        }
        List<SemanticTable> sourceProbes = coverage.partial()
                ? tableRepository.findByVersionIdOrderByNameAsc(versionId)
                : List.of();
        Set<String> leaving = new HashSet<>();
        for (SemanticJoin join : joinRepository.findByVersionIdOrderByNameAsc(versionId)) {
            if (kept.contains(join.getName())) continue;
            if (coverage.partial() && !coverage.covers(exprSourceResolver.sourceOfJoin(
                    versionId, join.getExpr(), sourceProbes))) continue;
            leaving.add(join.getName());
        }
        return leaving;
    }

    // 같은 이름의 두 번째 항목을 insert 하면 unique 제약 위반으로 import 전체가 롤백된다 — 거부된 expr 처럼
    // 그 항목만 건너뛴다. 먼저 나온 항목이 이긴다.
    private static void warnDuplicateName(ImportStats stats, String label, String name) {
        stats.warnings.add(label + " '" + name + "' 이 파일에 두 번 이상 있다 — 첫 항목만 반영했다.");
    }

    /**
     * 옛 export 는 name 이 없고 설명이 description 필드였다 — 설명은 expr 맨 앞 주석으로 합치고 이름은 순번으로 붙인다.
     * 새 export 는 이미 둘 다 expr 안에 있어 그대로 쓴다.
     */
    private static String importedExpr(String expr, String legacyDescription) {
        String trimmed = expr.trim();
        if (legacyDescription == null || legacyDescription.isBlank()) return trimmed;
        return ExprComments.withHeader(trimmed, legacyDescription);
    }

    /**
     * 옛 export 는 name 이 없다. 같은 SQL 을 가진 기존 항목이 있으면 그 이름을 이어 받고(이행 뒤 사람이 붙인 이름이 이
     * 파일로 사라지지 않게), 없으면 순번 이름을 쓰되 기존·앞선 항목의 이름과 겹치지 않게 한다.
     */
    private static String importedName(Object rawName, String legacyPrefix, int position, Set<String> taken,
                                       String sameSqlExistingName, Set<String> existingNames) {
        if (rawName instanceof String name && !name.isBlank()) return name.trim();
        if (sameSqlExistingName != null && !taken.contains(sameSqlExistingName)) return sameSqlExistingName;
        String candidate = legacyPrefix + position;
        while (taken.contains(candidate) || existingNames.contains(candidate)) candidate = candidate + "_";
        return candidate;
    }

    /**
     * 옛 export 의 join 은 expr 대신(또는 expr 와 함께) from/to semantic table 과 left/right 컬럼 4-tuple 을 싣는다 — 하나의 expr 로
     * 합성한다. 새 export 는 4-tuple 키가 없어 expr 가 그대로 나온다.
     */
    private static String legacyJoinExpr(Map<String, Object> join) {
        String expr = join.get("expr") instanceof String e ? e : null;
        String synth = JoinExprSynthesizer.synthesize(
                legacyJoinText(join.get("fromModelName")),
                legacyJoinText(join.get("toModelName")),
                legacyJoinText(join.get("leftColumn")),
                legacyJoinText(join.get("rightColumn")));
        return JoinExprSynthesizer.combine(synth, expr);
    }

    /** 컬럼은 문자열이거나 목록이었다 — 목록은 {@link JoinExprSynthesizer#parseColumns} 가 읽는 `["a","b"]` 꼴로 편다. */
    private static String legacyJoinText(Object value) {
        if (value instanceof Collection<?> items) {
            return items.stream()
                    .filter(item -> item != null && !String.valueOf(item).isBlank())
                    .map(item -> "\"" + item + "\"")
                    .collect(Collectors.joining(",", "[", "]"));
        }
        return value instanceof String text ? text : null;
    }

    private void mergeJoins(Long versionId, Map<String, Object> payload,
                            Coverage coverage, ImportStats stats,
                            SqlAnalysisService exprAnalysis) {
        List<Map<String, Object>> importJoins = importedRows(payload.get("joins"), "joins");
        if (importJoins == null) {
            return;
        }
        mergeExprAxis(versionId, importJoins, joinRepository.findByVersionIdOrderByNameAsc(versionId), coverage, stats,
                new ExprAxis<SemanticJoin>() {
                    @Override public String label() { return "Join"; }
                    @Override public String nameOf(SemanticJoin item) { return item.getName(); }
                    @Override public String exprOf(SemanticJoin item) { return item.getExpr(); }

                    @Override
                    public String payloadExpr(Map<String, Object> item, int position, ImportStats stats) {
                        String expr = legacyJoinExpr(item);
                        if (expr == null || expr.isBlank()) {
                            stats.warnings.add("Join " + (item.get("name") instanceof String n && !n.isBlank() ? "'" + n + "'" : "#" + position)
                                    + " 에 expr 도 합성할 수 있는 from/to Semantic Table·Semantic Column 도 없어 건너뛰었다.");
                        }
                        return expr;
                    }

                    @Override
                    public void validate(String expr) {
                        validationService.validateJoinExpr(versionId, expr, exprAnalysis);
                    }

                    @Override
                    public boolean nameTakenElsewhere(String name, ImportStats stats) {
                        return SlExportImportService.this.nameTakenElsewhere(stats, versionId,
                                SemanticNamespace.Holder.JOIN, name, Set.of());
                    }

                    @Override
                    public void save(SemanticJoin existing, String name, String expr,
                                     Map<String, Object> item, ImportStats stats) {
                        if (existing != null) {
                            existing.update(null, expr);
                            joinRepository.save(existing);
                            stats.joinsUpdated++;
                        } else {
                            joinRepository.save(SemanticJoin.builder()
                                    .versionId(versionId)
                                    .name(SemanticNameRules.validated(name))
                                    .expr(expr)
                                    .build());
                            stats.joinsAdded++;
                        }
                    }

                    @Override
                    public Long sourceOf(SemanticJoin item, List<SemanticTable> sourceProbes) {
                        return exprSourceResolver.sourceOfJoin(versionId, item.getExpr(), sourceProbes);
                    }

                    @Override
                    public void delete(SemanticJoin item, Set<String> payloadNames, ImportStats stats) {
                        semanticLayerService.deleteJoin(item.getVersionId(), item.getJoinId());
                        stats.joinsDeleted++;
                    }
                });
    }

    /** 트랜잭션 전에 돌린 Document Query 시험 실행 — 실패했으면 {@code failure} 만 있다. */
    private record DocumentQueryTrial(Long binding, DocumentQueryService.Probe probe, BusinessException failure) {}

    /**
     * Document Query 시험 실행을 가져오기 트랜잭션보다 먼저 돌린다. 시험 실행은 문장마다 고객 DB 에 sample·전체 열거·앞
     * 문서 읽기를 내는데, 트랜잭션 안에서 돌면 그 원격 지연 내내 quvi DB 연결과 앞 section 이 잡은 잠금이 붙들린다.
     * 트랜잭션 안에서는 그 결과로 판정·저장만 한다. 키는 payload 의 순번이다 — 이름이 겹친 줄도 따로 돈다.
     */
    private Map<Integer, DocumentQueryTrial> probeDocumentQueries(Long universeId, Map<String, Object> payload,
                                                                  ExportScope scope) {
        Map<Integer, DocumentQueryTrial> trials = new HashMap<>();
        if (!scope.includesSl() || universeId == null || payload == null) return trials;
        List<Map<String, Object>> imported = importedRows(payload.get("documentQueries"), "documentQueries");
        if (imported == null || imported.isEmpty()) return trials;
        SlPayloadSourceResolver.Resolution sources = sourceResolver.resolve(
                universeId, sourceResolver.read(payload), sourceResolver.readOverrides(payload));
        // 짝을 못 지은 소스가 있으면 트랜잭션 안의 가져오기가 통째로 멈춘다 — 돌려 볼 까닭이 없다.
        if (sources.declared() && !sources.complete()) return trials;
        String importer = slAnalyzerContext.currentUserIdOrNull();
        for (int i = 0; i < imported.size(); i++) {
            Map<String, Object> idq = imported.get(i);
            if (stringOrNull(idq.get("name")) == null) continue;
            Long binding = documentQueryBinding(idq, universeId, sources);
            if (binding == null) continue;
            try {
                trials.put(i, new DocumentQueryTrial(binding, documentQueryService.probeForImport(universeId,
                        documentQueryRequest(idq, binding, importer), importer), null));
            } catch (BusinessException e) {
                trials.put(i, new DocumentQueryTrial(binding, null, e));
            }
        }
        return trials;
    }

    // 소스를 여럿 든 Universe 에서 추측하면 문장이 조용히 다른 DB 로 간다 — 짝이 없으면 null.
    private Long documentQueryBinding(Map<String, Object> idq, Long universeId,
                                      SlPayloadSourceResolver.Resolution sources) {
        return sources.declared()
                ? sources.bindingByRef().get(stringOrNull(idq.get(SlPayloadSourceResolver.SOURCE_REF_KEY)))
                : universeService.findSoleDbBindingIdForUniverse(universeId);
    }

    private static DocumentQueryDtos.SaveRequest documentQueryRequest(Map<String, Object> idq, Long binding,
                                                                     String importer) {
        return new DocumentQueryDtos.SaveRequest(stringOrNull(idq.get("name")), stringOrNull(idq.get("description")),
                stringOrNull(idq.get("sql")), binding, importer, true);
    }

    /**
     * Document Query upsert — 이름이 자연키다. 등록과 같은 시험 실행을 지나고, 실행에 실패했거나 출력 계약을 못
     * 채운 문장은 들이지 않고 경고로 남긴다. 계약은 실행해야만 알 수 있어 글자만 들일 수 없다.
     *
     * <p>담당자는 payload 에서 오지 않는다 — 내보낸 배포의 계정이 여기서도 같은 사람이라는 보장이 없고,
     * 그 사람이 이 고객 DB 에서 무엇을 읽을 수 있는지를 아무도 안 정했다. 들여오는 사람이 선다.
     */
    private void mergeDocumentQueries(Map<String, Object> payload, Long universeId, Long versionId,
                                      SlPayloadSourceResolver.Resolution sources,
                                      Map<Integer, DocumentQueryTrial> trials, ImportStats stats) {
        List<Map<String, Object>> imported = importedRows(payload.get("documentQueries"), "documentQueries");
        if (imported == null) return;
        for (int i = 0; i < imported.size(); i++) {
            Map<String, Object> idq = imported.get(i);
            String name = stringOrNull(idq.get("name"));
            if (name == null) continue;
            if (universeId == null) {
                stats.warnings.add("Document Query '" + name + "': target version 의 Universe 미해결 — skip");
                stats.documentQueriesSkipped++;
                continue;
            }
            Long binding = documentQueryBinding(idq, universeId, sources);
            if (binding == null) {
                stats.warnings.add("Document Query '" + name + "': 나갈 DB Source 를 정할 수 없다 — skip");
                stats.documentQueriesSkipped++;
                continue;
            }
            // 트랜잭션 안에서는 고객 DB 에 가지 않는다 — 앞서 돌린 시험 실행이 없거나 다른 소스로 돌았으면 들이지 않는다.
            DocumentQueryTrial trial = trials.get(i);
            if (trial == null || !binding.equals(trial.binding())) {
                stats.warnings.add("Document Query '" + name + "': 시험 실행을 하지 못했다 — skip");
                stats.documentQueriesSkipped++;
                continue;
            }
            if (trial.failure() != null) {
                stats.warnings.add("Document Query '" + name + "': " + trial.failure().getMessage() + " — skip");
                stats.documentQueriesSkipped++;
                continue;
            }
            boolean existed = documentQueryRepository.findByVersionIdAndName(versionId, name).isPresent();
            String importer = slAnalyzerContext.currentUserIdOrNull();
            try {
                DocumentQueryDtos.SaveResult result = documentQueryService.importQuery(universeId, versionId,
                        documentQueryRequest(idq, binding, importer), importer, trial.probe());
                if (existed) stats.documentQueriesUpdated++;
                else stats.documentQueriesAdded++;
                // 시험 실행이 낸 경고(행 규칙이 걸린 테이블·정할 수 없는 테이블·조회 표면)를 그대로 옮긴다 — 화면 등록과 같이 관리자가
                // 보아야, "이 Universe 누구나 읽어도 된다" 는 선언이 대상 Universe 의 Access Rule 을 보고 내려진다.
                if (result.preview() != null && result.preview().warnings() != null) {
                    result.preview().warnings().forEach(w -> stats.warnings.add("Document Query '" + name + "': " + w));
                }
                Integer retiring = result.preview() == null ? null : result.preview().retiring();
                if (retiring != null && retiring > 0) {
                    stats.warnings.add("Document Query '" + name + "': 기존 원천 " + retiring
                            + "건을 새 문장이 내지 않는다 — main 에 오른 뒤의 정합에서 은퇴한다");
                }
            } catch (BusinessException e) {
                stats.warnings.add("Document Query '" + name + "': " + e.getMessage() + " — skip");
                stats.documentQueriesSkipped++;
            }
        }
    }

    /**
     * 옛 export 의 {@code analysisContexts} — 읽지 않고 경고만 남긴다. 그 자리를 이은 Semantic Context 는 custom
     * context(Skill·Memory)라 {@code semanticContexts} 로 오간다. 거부하지 않는 것은 옛 파일 전체를 못
     * 들이게 되기 때문이다.
     */
    private static void skipRetiredAnalysisContexts(Map<String, Object> payload, ImportStats stats) {
        Object retired = payload.get(RETIRED_ANALYSIS_CONTEXTS_KEY);
        if (!(retired instanceof List<?> list) || list.isEmpty()) return;
        log.debug("[SlImport] 옛 export 의 {} {}건을 건너뛴다", RETIRED_ANALYSIS_CONTEXTS_KEY, list.size());
        stats.warnings.add("Analysis Context " + list.size() + "건은 더 이상 가져오지 않는다 — Semantic Context 는"
                + " custom context(Skill·Memory)로 옮겨 다닌다");
    }

    /**
     * Legacy ColumnVisibility 값 → 현 3-way enum. 옛 export 를 거부하지 않고 읽어서 변환한다
     * (호환은 <b>읽기 한 방향</b>뿐 — 새 export 는 항상 현 schema 로만 나간다).
     *
     * <p>모르는 값은 가져오기를 멈춘다 — silent skip 하면 의미가 조용히 유실된다.
     */
    private static ColumnVisibility parseVisibility(String value, String where) {
        if (value == null) return ColumnVisibility.INCLUDED;
        return switch (value) {
            case "VISIBLE", "INTERNAL", "MEASURE", "DIMENSION" -> ColumnVisibility.INCLUDED;
            // 산문 컬럼 지정은 Document Query 로 옮겨 갔다 — 그 컬럼은 질의 표면에서 가려진 채로 온다.
            case "UNSTRUCTURED" -> ColumnVisibility.EXCLUDED;
            default -> {
                try {
                    yield ColumnVisibility.valueOf(value);
                } catch (IllegalArgumentException e) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                            "이 파일의 " + where + " 에서 visibility 값을 이 version 의 quvi 가 모릅니다: " + value);
                }
            }
        };
    }

    private static void addColumnWarning(ImportStats stats, String semanticTableName, String semanticColumnName,
                                         String detail) {
        stats.warnings.add("Semantic Table '" + semanticTableName + "': Semantic Column '" + semanticColumnName
                + "' " + detail);
    }

    private static String previewNames(List<String> names) {
        if (names.size() <= 10) return String.join(", ", names);
        return String.join(", ", names.subList(0, 10)) + " 외 " + (names.size() - 10) + "개";
    }

    /** identity 비교용 정규화 — null 은 빈 문자열로, 대소문자 무시. */
    private static String lowerOrEmpty(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    /**
     * 키 부재(미변경)와 명시 null(지우기)을 가른다 — {@code updatePolicyKeys} 는 null 을 "안 건드림" 으로
     * 읽으므로 지우려는 뜻을 빈 문자열로 옮겨 넘긴다. 옛 export(키 없음)를 들여도 기존 정책명이 산다.
     */
    private static String importedKey(Map<String, Object> column, String key) {
        if (!column.containsKey(key)) {
            return null;
        }
        Object raw = column.get(key);
        return raw == null ? "" : String.valueOf(raw);
    }

    /**
     * payload 의 Masking Format. 키가 없거나 비었으면 null(미변경) — 읽지 못하는 형태는 {@code FULL} 로 접힌다.
     * 사람이 손으로 고친 payload 는 규칙을 문자열이 아니라 JSON 객체로 적기도 한다 — 둘 다 받는다.
     */
    @SuppressWarnings("unchecked")
    private static MaskFormat importedMaskFormat(Map<String, Object> column) {
        Object raw = column.get("maskFormat");
        if (raw instanceof Map<?, ?> spec) {
            try {
                return MaskFormat.fromSpec((Map<String, ?>) spec);
            } catch (IllegalArgumentException e) {
                return MaskFormat.FULL;
            }
        }
        String name = raw == null ? null : String.valueOf(raw).trim();
        return name == null || name.isEmpty() ? null : MaskFormat.of(name);
    }

    private boolean toBoolean(Object val) {
        if (val == null) return false;
        if (val instanceof Boolean) return (Boolean) val;
        return Boolean.parseBoolean(String.valueOf(val));
    }

    /** version 이 속한 Universe — Document Query 처럼 version 축 밖의 자원이 좌표로 쓴다. */
    private Optional<Long> resolveUniverseId(Long versionId) {
        if (versionId == null) return Optional.empty();
        return versionRepository.findById(versionId).map(LayerVersion::getUniverseId);
    }

    /**
     * 이 payload 가 무엇을 덮는다고 선언했나 — 부재를 처분으로 읽어도 되는 범위.
     *
     * <p><b>계약</b>: 소스를 유도할 수 없는 항목({@code binding == null})은 덮였다고 증명할 수 없어
     * 언제나 범위 밖이다. 전체 선언이면 범위가 없다 — 모든 것이 덮인다. {@code declared} 는 payload 가 소스를
     * 밝혔는지다 — 안 밝힌 부분 payload 는 아무 소스도 덮지 않는다.
     */
    private record Coverage(boolean partial, boolean declared, Set<Long> bindings) {

        boolean covers(Long binding) {
            return !partial || (binding != null && bindings.contains(binding));
        }

        // 남긴 것을 알리는 것은 이때뿐이다 — 좌표를 안 밝힌 파일이 남긴 것은 그 파일이 말하지 않은 것이라 알릴 것이 없다.
        boolean partialDeclaration() {
            return partial && declared;
        }
    }

    private Coverage coverageOf(Long universeId, SlPayloadSourceResolver.Resolution sources) {
        List<Long> universeBindings = dbBindingsOf(universeId);
        if (!sources.declared()) {
            // 소스를 안 밝힌 옛 파일. 대상이 소스 하나뿐이면 부분일 수 없으므로 전체 선언으로 읽는다.
            return new Coverage(universeBindings.size() > 1, false, Set.of());
        }
        Set<Long> covered = sources.coveredBindings();
        return new Coverage(!covered.containsAll(universeBindings), true, covered);
    }

    private List<Long> dbBindingsOf(Long universeId) {
        if (universeId == null) return List.of();
        return universeService.dbSourceIdsOf(universeId).stream()
                .map(connectionId -> universeService.universeSourceIdFor(universeId, connectionId))
                .filter(Objects::nonNull)
                .toList();
    }

    /**
     * export 의 소스 손잡이 — semantic table 이 실제로 쓰는 binding 만, 나온 순서대로.
     *
     * <p>연결이 사라진 binding 은 좌표를 실을 수 없으므로 손잡이도 주지 않는다. 그 semantic table 은
     * {@code sourceRef} 없이 나가고, 읽는 쪽은 그 파일이 그 소스를 덮었다고 보지 않는다.
     */
    private Map<Long, String> refByBinding(List<SemanticTable> tables, List<DocumentQuery> documentQueries,
                                           Set<Long> evalCaseBindings) {
        List<Long> bindings = new ArrayList<>();
        tables.forEach(table -> bindings.add(table.getUniverseSourceId()));
        documentQueries.forEach(query -> bindings.add(query.getUniverseSourceId()));
        bindings.addAll(evalCaseBindings);
        Map<Long, String> refs = new LinkedHashMap<>();
        for (Long binding : bindings) {
            if (binding == null || refs.containsKey(binding)) continue;
            if (universeService.dbConnectionForBinding(binding).isEmpty()) continue;
            refs.put(binding, "s" + (refs.size() + 1));
        }
        return refs;
    }

    private DbSource connectionOfBinding(Long binding, Map<Long, DbSource> cache) {
        if (binding == null) return null;
        if (cache.containsKey(binding)) return cache.get(binding);
        DbSource connection = universeService.dbConnectionForBinding(binding).orElse(null);
        cache.put(binding, connection);
        return connection;
    }

    /**
     * 커넥션의 기본 schema — 소스마다 다르므로 semantic table 의 소스로 푼다.
     *
     * <p>연결이 없어도 export 는 실패하면 안 된다. 그 경우 override 판정 근거가 없으므로 {@code null}
     * 을 돌려 저장값이 그대로 나가게 한다.
     */
    private String defaultSchemaOfBinding(Long binding, Map<Long, String> cache) {
        if (binding == null) return null;
        if (cache.containsKey(binding)) return cache.get(binding);
        DbSource conn = universeService.dbConnectionForBinding(binding).orElse(null);
        String schema = conn == null ? null : informationSchemaService.getDefaultSchema(conn.getId());
        cache.put(binding, schema);
        return schema;
    }

    private static String stringOrNull(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /**
     * 커넥션 기본값과 같은 schemaName 은 override 가 아니므로 {@code null} 로 내보낸다 — 그래야
     * 다른 커넥션에 import 했을 때 그 환경의 기본 schema 로 해석된다. 그대로 실어 내보내면
     * export 를 뜬 환경의 schema 가 대상 환경에 박힌다.
     */
    private String exportedSchemaName(String storedSchema, String defaultSchema) {
        if (storedSchema == null || storedSchema.isBlank()) {
            return null;
        }
        if (storedSchema.equals(defaultSchema)) {
            return null;
        }
        return storedSchema;
    }

    /**
     * 규칙 목록이 없으면 null — 호출자는 기존 규칙을 손대지 않는다. 읽지 못한 값도 null 이되 경고를 남긴다.
     */
    private static List<Map<String, Object>> importedAccessRules(Map<String, Object> table, String semanticTableName,
                                                                 ImportStats stats) {
        List<?> rules = AccessRuleType.rulesOf(table);
        if (rules != null) {
            return importedRows(rules, "Semantic Table '" + semanticTableName + "' 의 Access Rule");
        }
        Object legacy = table.get(AccessRuleType.LEGACY_MANIFEST_KEY);
        if (legacy == null) {
            return null;
        }
        // v3.0 export 는 table 마다 규칙 목록이 아니라 단일 객체 {whereCondition, viewParams} 를 싣는다.
        // 두 값은 WHERE·RELATION 규칙의 expression 과 같은 표기라 파싱 없이 그대로 옮긴다. enforcement 축이
        // 없던 모양이라 MANDATORY 로 둔다 — 못 적용해도 조용히 건너뛰는 쪽으로 열면 권한이 약해진다.
        List<Map<String, Object>> converted = new ArrayList<>();
        if (legacy instanceof Map<?, ?> object) {
            addLegacyAccessRule(converted, AccessRuleType.WHERE, object.get("whereCondition"));
            addLegacyAccessRule(converted, AccessRuleType.RELATION, object.get("viewParams"));
        }
        if (converted.isEmpty()) {
            stats.warnings.add("Semantic Table '" + semanticTableName + "': payload 의 rls 에서 Access Rule 을 읽지 못해 "
                    + "이 Semantic Table 의 Access Rule 을 바꾸지 않았다");
            return null;
        }
        stats.warnings.add("Semantic Table '" + semanticTableName + "': 옛 형식의 rls 를 Access Rule "
                + converted.size() + "건(MANDATORY)으로 옮겼다 — 적용하지 못하는 질의는 건너뛰지 않고 거부된다");
        return converted;
    }

    private static void addLegacyAccessRule(List<Map<String, Object>> into, AccessRuleType type, Object expression) {
        if (!(expression instanceof String text) || text.isBlank()) {
            return;
        }
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("ruleType", type.name());
        rule.put("enforcement", AccessRuleEnforcement.MANDATORY.name());
        rule.put("expression", text);
        into.add(rule);
    }

    /** 모르는 값은 가져오기 자체를 멈춘다 — 이 quvi-data 가 모르는 rule type 을 다른 규칙으로 복원하느니 멈추는 쪽이다. */
    private static AccessRuleType parseAccessRuleType(String raw) {
        return AccessRuleType.parse(raw).orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT,
                "이 파일이 든 Access Rule 타입을 이 version 의 quvi 가 모릅니다: " + raw.trim()));
    }

    private static String blankToNullDescription(Object value) {
        return value instanceof String s && !s.isBlank() ? s.strip() : null;
    }
}
