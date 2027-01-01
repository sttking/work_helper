package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.service.sl.expr.ExpressionCallGraph;
import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sql.analyze.ExpressionCalls;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlReferences;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.dto.sl.SlValidationResult;
import com.daquv.quvi.dto.sl.ValidationIssue;
import com.daquv.quvi.dto.sl.ValidationIssue.IssueType;
import com.daquv.quvi.dto.sl.ValidationIssue.Severity;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.repository.TableScopedQueries;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.federation.LoadName;
import com.daquv.quvi.service.sl.SemanticIdentityHelper.TableIndex;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.regex.Pattern;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.util.Strings;

/**
 * Semantic Layer 카탈로그 정합성 검증.
 *
 * <p>Join은 단일 `expr` 로 정의되며, 검증과 cascade는 SQL 분석 결과를 통해
 * semantic table/column 참조를 추출해서 카탈로그와 cross-check 한다.
 *
 * <p>⚠️ {@code analysisOverride} 는 non-null 이면 ThreadLocal(userId) 해석을 건너뛴다 — async worker
 * 에서는 반드시 넘겨야 다른 manifest·dialect 로 조용히 분석되지 않는다. null 은 admin 경로 전용.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlValidationService {

    private static final Pattern SIMPLE_COLUMN_PATTERN = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_]*");

    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final SemanticJoinRepository joinRepository;
    private final SemanticExpressionRepository expressionRepository;
    private final EvalCaseRepository evalCaseRepository;
    private final TextStoreService textStoreService;
    private final JoinExprAnalyzer joinExprAnalyzer;
    private final CustomContextCitations customContextCitations;
    private final ExpressionExprAnalyzer expressionExprAnalyzer;
    private final EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    private final UniverseService universeService;
    private final SlAnalyzerContext slAnalyzerContext;
    private final ColumnDescriptionHelper columnDescriptionHelper;
    private final SemanticContexts semanticContexts;

    public SlValidationResult validateVersion(Long versionId) {
        log.debug("[validateVersion] start — versionId={}", versionId);

        VersionCatalog catalog = loadVersionCatalog(versionId);

        List<ValidationIssue> issues = new ArrayList<>();
        collectTableNameShadowIssues(catalog.tables(), issues);
        // 분석 client 는 검증 한 번에 하나다 — 조각마다 만들면 manifest 를 조각 수만큼 다시 읽는다.
        SqlAnalysisService analysis = evalCaseSqlAnalyzer.createShared(versionId);
        ExprDialect dialects = ExprDialect.of(slAnalyzerContext, versionId, catalog.tableIndex());
        for (SemanticJoin join : catalog.joins()) {
            collectJoinIssues(join, catalog.tableIndex(), catalog.columnsByTableId(), dialects, analysis, issues);
        }
        for (SemanticExpression expression : catalog.expressions()) {
            collectExpressionIssues(expression, catalog.tableIndex(), catalog.columnsByTableId(), dialects,
                    analysis, issues);
        }
        collectExpressionCallIssues(catalog.expressions(),
                tableHasColumn(catalog.tableIndex(), catalog.columnsByTableId()), dialects, analysis, issues);
        collectDescriptionCitationIssues(versionId, catalog, issues);

        long errors = issues.stream().filter(i -> i.getSeverity() == Severity.ERROR).count();
        long warnings = issues.stream().filter(i -> i.getSeverity() == Severity.WARN).count();
        log.info("[validateVersion] done — versionId={}, errors={}, warnings={}", versionId, errors, warnings);

        return SlValidationResult.of(issues);
    }

    public SlValidationResult validateTests(Long versionId) {
        log.debug("[validateTests] start — versionId={}", versionId);

        TestValidationData data = loadTestValidationData(versionId);

        List<ValidationIssue> issues = new ArrayList<>();
        SqlAnalysisService analysis = data.tests().isEmpty() ? null : evalCaseSqlAnalyzer.createShared(versionId);
        for (EvalCase test : data.tests()) {
            Map<String, String> f = data.testTextById().getOrDefault(
                    String.valueOf(test.getId()), Map.of());
            collectTestIssues(versionId, test, f.get("goldSql"), f.get("inputQuestion"),
                    data.tableIndex(), data.columnsByTableId(), analysis, issues);
        }

        long errors = issues.stream().filter(i -> i.getSeverity() == Severity.ERROR).count();
        long warnings = issues.stream().filter(i -> i.getSeverity() == Severity.WARN).count();
        log.info("[validateTests] done — versionId={}, errors={}, warnings={}", versionId, errors, warnings);

        return SlValidationResult.of(issues);
    }

    /** import·merge 가 알리는 목록의 길이 — 수는 전부를 센다. */
    public static final int INTRODUCED_LIMIT = 100;

    /** {@link #introducedSince} 가 견주는 바꾸기 전의 모습. */
    public record Baseline(Set<IssueKey> keys) {}

    // id 로 견주지 않는다 — Eval Case 는 version 마다 행 id 가 다르다. 분석 실패의 message 는 오류 ID 를 달고 와 부를 때마다
    // 다르므로 그 종류는 message 없이 견준다.
    record IssueKey(IssueType type, String entityKind, String entityName, String message) {
        static IssueKey of(ValidationIssue issue) {
            return new IssueKey(issue.getType(), issue.getEntityKind(), issue.getEntityName(),
                    issue.getType() == IssueType.ANALYSIS_FAILED ? null : issue.getMessage());
        }
    }

    // 보고는 import·merge 를 막지 않는다 — 검증이 실패하면 예외를 올리지 않고 보고 없이(null) 간다. 올리면 이미 쓰인 import 가
    // 실패로 응답해 화면·agent 가 다시 들이거나 Branch 경유 import 를 버린다.

    /** 검증이 실패하면 null. */
    public Baseline baseline(Long versionId) {
        try {
            return new Baseline(reportable(versionId).stream().map(IssueKey::of).collect(Collectors.toSet()));
        } catch (RuntimeException e) {
            log.warn("[introduced] 바꾸기 전 검증 실패 — 보고 없이 간다. versionId={}", versionId, e);
            return null;
        }
    }

    /**
     * {@code versionId} 에서 지금 나오는 issue 가운데 {@code before} 에 없던 것 — import 결과와 merge 미리보기가 싣는다.
     * {@link #baseline} 과 함께 카탈로그와 Eval Case Gold SQL 을 version 전체로 두 번 검증하는 값이다.
     * {@code before} 가 null 이거나 검증이 실패하면 null.
     */
    public SlValidationResult introducedSince(Baseline before, Long versionId) {
        if (before == null) {
            return null;
        }
        try {
            List<ValidationIssue> introduced = reportable(versionId).stream()
                    .filter(issue -> !before.keys().contains(IssueKey.of(issue)))
                    .toList();
            return SlValidationResult.bounded(introduced, INTRODUCED_LIMIT);
        } catch (RuntimeException e) {
            log.warn("[introduced] 바꾼 뒤 검증 실패 — 보고 없이 간다. versionId={}", versionId, e);
            return null;
        }
    }

    // 인용 없이 쓴 이름은 깨진 것이 아니고, DB 주석에서 온 설명이 대개 그렇다 — 실으면 들일 때마다 목록이 그것으로 덮인다.
    private List<ValidationIssue> reportable(Long versionId) {
        List<ValidationIssue> issues = new ArrayList<>(validateVersion(versionId).getIssues());
        issues.addAll(validateTests(versionId).getIssues());
        issues.removeIf(issue -> issue.getType() == IssueType.DESCRIPTION_UNCITED_NAME);
        return issues;
    }

    private CatalogMaps loadCatalogMaps(Long versionId) {
        List<SemanticTable> tables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        List<Long> tableIds = tables.stream().map(SemanticTable::getTableId).toList();
        List<SemanticColumn> columns = tableIds.isEmpty()
                ? List.of()
                : TableScopedQueries.columns(columnRepository, versionId, tableIds);
        return new CatalogMaps(tables, columns, SemanticIdentityHelper.tableIndex(tables),
                groupColumnsByTableId(columns));
    }

    private VersionCatalog loadVersionCatalog(Long versionId) {
        CatalogMaps maps = loadCatalogMaps(versionId);
        List<SemanticJoin> joins = joinRepository.findByVersionIdOrderByNameAsc(versionId);
        List<SemanticExpression> expressions = expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);

        log.debug("[validateVersion] loaded — tables={}, columns={}, joins={}, expressions={}",
                maps.tables().size(), maps.columns().size(), joins.size(), expressions.size());

        Map<Long, SemanticColumn> columnById = new HashMap<>();
        for (SemanticColumn el : maps.columns()) columnById.put(el.getColumnId(), el);

        return new VersionCatalog(maps.tables(), joins, expressions, maps.tableIndex(), maps.columnsByTableId(),
                columnById);
    }

    private TestValidationData loadTestValidationData(Long versionId) {
        CatalogMaps maps = loadCatalogMaps(versionId);
        // 검증하는 그 version 의 Eval Case 다 — Branch 는 자기 gold 수정을 들고 있을 수 있다.
        List<EvalCase> tests = evalCaseRepository.findByVersionIdOrderByIdAsc(versionId);
        List<String> evalCaseIds = tests.stream().map(t -> String.valueOf(t.getId())).toList();
        Map<String, Map<String, String>> testTextById = evalCaseIds.isEmpty()
                ? Map.of()
                : textStoreService.readBatchMultiField(
                        TextStoreEntityType.EVAL_CASE, evalCaseIds, List.of("goldSql", "inputQuestion"));
        return new TestValidationData(tests, testTextById, maps.tableIndex(), maps.columnsByTableId());
    }

    private record CatalogMaps(
            List<SemanticTable> tables,
            List<SemanticColumn> columns,
            TableIndex tableIndex,
            Map<Long, List<SemanticColumn>> columnsByTableId) {}

    private record VersionCatalog(
            List<SemanticTable> tables,
            List<SemanticJoin> joins,
            List<SemanticExpression> expressions,
            TableIndex tableIndex,
            Map<Long, List<SemanticColumn>> columnsByTableId,
            Map<Long, SemanticColumn> columnById) {}

    private record TestValidationData(
            List<EvalCase> tests,
            Map<String, Map<String, String>> testTextById,
            TableIndex tableIndex,
            Map<Long, List<SemanticColumn>> columnsByTableId) {}

    /**
     * 설명 속 인용 점검 — 전부 WARN 이다. 인용 이전에 쓴 설명이 대부분이라 ERROR 로 두면 보고가 그 설명들로
     * 덮이고, 판정 자체도 이름 맞추기라 틀릴 수 있다.
     */
    private void collectDescriptionCitationIssues(Long versionId, VersionCatalog catalog,
                                                  List<ValidationIssue> issues) {
        List<SemanticColumn> columns = new ArrayList<>(catalog.columnById().values());
        if (!columns.isEmpty()) columnDescriptionHelper.populate(columns);
        List<SemanticExpression> expressions = catalog.expressions();
        List<String> expressionNames = new ArrayList<>();
        for (SemanticExpression x : expressions) expressionNames.add(x.getName());
        List<String> joinNames = new ArrayList<>();
        for (SemanticJoin j : catalog.joins()) joinNames.add(j.getName());
        List<String> skillTitles = new ArrayList<>();
        Set<String> memoryTitles = new HashSet<>();
        for (AgentCustomContext item : semanticContexts.list(versionId)) {
            if (SemanticContexts.isCitableKind(item.getKind())) skillTitles.add(item.getTitle());
            else memoryTitles.add(item.getTitle());
        }
        DescriptionCitationChecker.Catalog names = DescriptionCitationChecker.Catalog.of(catalog.tables(), columns,
                expressionNames, joinNames, skillTitles);

        Map<Long, SemanticTable> tableById = new HashMap<>();
        for (SemanticTable m : catalog.tables()) {
            tableById.put(m.getTableId(), m);
            addDescriptionIssues(names, memoryTitles, m.getDescription(), null, "TABLE", m.getTableId(),
                    SemanticIdentityHelper.forTable(m), issues);
        }
        for (SemanticColumn e : columns) {
            SemanticTable owner = tableById.get(e.getTableId());
            String label = (owner == null ? "" : SemanticIdentityHelper.forTable(owner) + ".")
                    + SemanticIdentityHelper.forColumn(e);
            addDescriptionIssues(names, memoryTitles, e.getDescription(), e.getColumnId(), "COLUMN",
                    e.getColumnId(), label, issues);
        }
        for (SemanticExpression x : expressions) {
            addDescriptionIssues(names, memoryTitles, ExprComments.text(x.getExpr()), null, "EXPRESSION",
                    x.getExpressionId(), x.getName(), issues);
        }
        for (SemanticJoin j : catalog.joins()) {
            addDescriptionIssues(names, memoryTitles, ExprComments.text(j.getExpr()), null, "JOIN",
                    j.getJoinId(), j.getName(), issues);
        }
        // 켜져 있는 Universe 소유 Skill·memory — agent 가 SL 이름을 믿고 쓰는 본문이다. 꺼진 것은 켤 때 대상이 된다.
        for (CustomContextCitations.Item item : customContextCitations.universeItems(versionId)) {
            if (!item.active()) continue;
            addDescriptionIssues(names, memoryTitles, item.body(), null, item.kind().name(), item.id(), item.title(),
                    issues);
        }
    }

    private static void addDescriptionIssues(DescriptionCitationChecker.Catalog names, Set<String> memoryTitles,
                                             String description, Long ownerColumnId, String kind, Long entityId,
                                             String entityName, List<ValidationIssue> issues) {
        List<DescriptionCitationChecker.Finding> findings = names.check(description, ownerColumnId);
        List<String> uncited = new ArrayList<>();
        for (DescriptionCitationChecker.Finding f : findings) {
            switch (f.kind()) {
                case UNCITED -> uncited.add(f.text());
                case BROKEN -> issues.add(descriptionIssue(IssueType.DESCRIPTION_CITATION_BROKEN,
                        memoryTitles.contains(f.text())
                                ? "설명의 인용 [[" + f.text() + "]] 은 Memory 의 이름입니다 — 인용이 가리킬 수 있는 "
                                        + "Semantic Context 는 Skill 뿐입니다"
                                : "설명의 인용 [[" + f.text() + "]] 이 가리키는 대상(테이블·컬럼·Expression·Join·Semantic Context Skill)이 없습니다",
                        kind, entityId, entityName));
                case INACTIVE -> issues.add(descriptionIssue(IssueType.DESCRIPTION_CITATION_INACTIVE,
                        "설명의 인용 [[" + f.text() + "]] 이 질의 표면에 없는(EXCLUDED·DEPRECATED) 컬럼을 가리킵니다",
                        kind, entityId, entityName));
            }
        }
        // 이름 하나마다 한 줄이면 옛 설명 하나가 보고를 수십 줄 차지한다 — 설명 하나에 한 줄로 모은다.
        if (!uncited.isEmpty()) {
            issues.add(descriptionIssue(IssueType.DESCRIPTION_UNCITED_NAME,
                    "설명이 인용 없이 쓴 이름: " + String.join(", ", uncited)
                            + " — [[테이블]]·[[테이블.컬럼]] 으로 쓰면 이름이 바뀔 때 함께 고쳐집니다",
                    kind, entityId, entityName));
        }
    }

    private static ValidationIssue descriptionIssue(IssueType type, String message, String kind,
                                                    Long entityId, String entityName) {
        return ValidationIssue.builder()
                .severity(Severity.WARN)
                .type(type)
                .message(message)
                .entityId(entityId)
                .entityName(entityName)
                .entityKind(kind)
                .build();
    }

    /**
     * expr 은 다른 SQL 에 이어 붙는 조각이라 {@code --} 가 줄바꿈 없이 이어지면 뒤쪽 SQL 까지 주석이 된다.
     * 설명 자리도 아니라서({@link ExprComments}) 파서가 통과시켜도 설명이 말없이 사라진다.
     */
    private static void rejectLineComment(String expr, String label) {
        if (ExprComments.hasLineComment(expr)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    label + " 에 한 줄 주석(--)을 쓸 수 없습니다. 설명은 SQL 옆 /* */ 주석에 쓰세요.");
        }
    }

    /**
     * createJoin / updateJoin 의 저장 전 관문 — ERROR 면 {@link BusinessException} 을 던져 저장을 막는다.
     */
    public void validateJoinExpr(Long versionId, String expr) {
        validateJoinExpr(versionId, expr, null);
    }

    public void validateJoinExpr(Long versionId, String expr, SqlAnalysisService analysisOverride) {
        validateExpr(versionId, expr, ExprKind.JOIN,
                dialects -> dialects.join(joinExprAnalyzer, expr, analysisOverride));
    }

    /**
     * createExpression / updateExpression 의 저장 전 관문 — ERROR 면 {@link BusinessException} 을
     * 던져 저장을 막는다. 다른 expression 을 부르는 {@code EXPRESSION('name')} 의 규칙은
     * {@link #validateExpressionCalls} 가 본다.
     */
    public void validateExpressionExpr(Long versionId, String expr) {
        validateExpressionExpr(versionId, expr, null);
    }

    public void validateExpressionExpr(Long versionId, String expr, SqlAnalysisService analysisOverride) {
        validateExpr(versionId, expr, ExprKind.EXPRESSION,
                dialects -> dialects.expression(expressionExprAnalyzer, expr, analysisOverride));
    }

    /**
     * Join·Expression 저장 관문이 함께 쓰는 판정 — 단계를 한쪽에만 더하지 않도록 여기 한 곳에 둔다.
     * {@code analysis} 는 조각을 그것이 읽는 소스의 방언으로 읽고, 앞 단계를 다 통과한 뒤에만 부른다.
     */
    private void validateExpr(Long versionId, String expr, ExprKind kind,
                              Function<ExprDialect, ExprDialect.Read> analysis) {
        String label = kind.label;
        if (expr == null || expr.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, label + " 는 필수입니다.");
        }
        rejectLineComment(expr, label);
        if (!kind.expressionCallAllowed) rejectExpressionCall(expr);
        String problem = fragmentProblem(expr, kind);
        if (problem != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, label + " 검증 실패: " + problem);
        }
        CatalogMaps maps = loadCatalogMaps(versionId);
        ExprDialect.Read analyzed = analysis.apply(ExprDialect.of(slAnalyzerContext, versionId, maps.tableIndex()));
        AnalyzeSqlResult result = analyzed.result();
        if (!result.isValid()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    label + " 파싱 실패: " + summarizeParseError(result));
        }

        List<ValidationIssue> refIssues = new ArrayList<>();
        collectReferenceIssues(result.getReferences(), maps.tableIndex(), maps.columnsByTableId(),
                kind.tableMissingType, kind.columnMissingType, kind.columnInactiveType,
                kind.referenceLabel, null, null, refIssues);
        throwIfAny(refIssues, label + " 카탈로그 검증 실패");
        String crossSource = crossSourceProblem(result.getReferences(), maps.tableIndex(), label);
        if (crossSource != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, crossSource);
        }
        String limit = ExprDialectLimits.problem(expr, analyzed, kind == ExprKind.JOIN);
        if (limit != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, label + " 저장 불가: " + limit);
        }
    }

    private enum ExprKind {
        JOIN("Join expr", "Join", false,
                IssueType.JOIN_TABLE_NOT_FOUND, IssueType.JOIN_COLUMN_NOT_FOUND, IssueType.JOIN_COLUMN_INACTIVE),
        EXPRESSION("Expression expr", "Expression", true,
                IssueType.EXPRESSION_TABLE_NOT_FOUND, IssueType.EXPRESSION_COLUMN_NOT_FOUND,
                IssueType.EXPRESSION_COLUMN_INACTIVE);

        private final String label;
        private final String referenceLabel;
        private final boolean expressionCallAllowed;
        private final IssueType tableMissingType;
        private final IssueType columnMissingType;
        private final IssueType columnInactiveType;

        ExprKind(String label, String referenceLabel, boolean expressionCallAllowed,
                 IssueType tableMissingType, IssueType columnMissingType, IssueType columnInactiveType) {
            this.label = label;
            this.referenceLabel = referenceLabel;
            this.expressionCallAllowed = expressionCallAllowed;
            this.tableMissingType = tableMissingType;
            this.columnMissingType = columnMissingType;
            this.columnInactiveType = columnInactiveType;
        }
    }

    /**
     * {@code EXPRESSION('name')} 의 저장 전 관문 — 이 저장이 끝난 뒤의 모습으로 판정한다.
     *
     * <ul>
     *   <li>켜진(부를 수 있는) 본문은 값·조건·목록 중 하나이고 모든 컬럼에 테이블 이름이 붙어 있어야 한다.</li>
     *   <li>본문이 부르는 것은 이 version 에 하나만 있고(대소문자만 다른 둘 이상이면 안 된다) 켜져 있어야 하며, 서로
     *       부르는 고리가 없고 {@value ExpressionCalls#MAX_DEPTH} 겹을 넘지 않아야 한다.</li>
     *   <li>누가 부르고 있으면 끌 수 없고 모양(값·조건·목록)을 바꿀 수 없다 — 부르는 SQL 이 더는 돌지 않는다.</li>
     *   <li>새로 들어오는 이름이 이미 불리는 이름과 대소문자만 다를 수 없다 — 그 호출이 어느 쪽인지 정할 수 없게 된다.</li>
     * </ul>
     *
     * @param before 고치기 전 expression. 새로 만들면 null
     */
    void validateExpressionCalls(Long versionId, SemanticExpression before, String name, String expr,
                                 boolean referenceable) {
        // 본문마다 그것이 읽는 소스의 방언으로 읽는다. 방언이 하나면 분석 없이 기본 방언이다.
        ExprDialect dialects = ExprDialect.of(slAnalyzerContext, versionId);
        SqlAnalysisService analysis = dialects.mixed() ? evalCaseSqlAnalyzer.createShared(versionId) : null;
        Function<String, Dialect> dialectOf = body -> dialects.ofExpression(expressionExprAnalyzer, body, analysis);
        Dialect dialect = dialectOf.apply(expr);
        ExpressionCalls.Classified shape = ExpressionCalls.classify(expr, dialect);
        if (referenceable) {
            if (!shape.valid()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "EXPRESSION() 으로 부를 수 있게 켤 수 없습니다: " + shape.problem());
            }
            CatalogMaps maps = loadCatalogMaps(versionId);
            String binding = ExpressionCalls.bindingProblem(expr, dialect,
                    tableHasColumn(maps.tableIndex(), maps.columnsByTableId()));
            if (binding != null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "EXPRESSION() 으로 부를 수 있게 켤 수 없습니다: " + binding);
            }
        }

        List<SemanticExpression> current = expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);
        if (before != null) {
            List<SemanticExpression> callers =
                    ExpressionCallGraph.of(current, dialectOf).directCallers(before.getName());
            if (!callers.isEmpty()) {
                String names = callers.stream().map(SemanticExpression::getName).collect(Collectors.joining(", "));
                if (before.isReferenceable() && !referenceable) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                            "'" + before.getName() + "' 를 EXPRESSION() 으로 부르는 Expression 이 있어 끌 수 없습니다: " + names
                                    + " — 그 본문의 EXPRESSION('" + before.getName() + "') 을 먼저 고칩니다.");
                }
                ExpressionCalls.Classified was =
                        ExpressionCalls.classify(before.getExpr(), dialectOf.apply(before.getExpr()));
                if (was.valid() && shape.shape() != was.shape()) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                            "'" + before.getName() + "' 를 부르는 Expression 이 있어 모양을 " + label(was.shape()) + " 에서 "
                                    + (shape.valid() ? label(shape.shape()) : "부를 수 없는 모양") + " 으로 바꿀 수 없습니다: "
                                    + names + " — 그 본문의 EXPRESSION('" + before.getName() + "') 을 먼저 고칩니다.");
                }
            }
        }

        List<SemanticExpression> after = new ArrayList<>();
        for (SemanticExpression e : current) {
            if (before != null && Objects.equals(e.getExpressionId(), before.getExpressionId())) continue;
            after.add(e);
        }
        after.add(SemanticExpression.builder().versionId(versionId).name(name).expr(expr)
                .referenceable(referenceable).build());
        ExpressionCallGraph graph = ExpressionCallGraph.of(after, dialectOf);
        if (before != null && !name.equals(before.getName())) {
            // 부르는 쪽의 EXPRESSION('옛 이름') 은 이 저장 뒤 cascade 가 새 이름으로 고쳐 쓴다 — 고쳐 쓴 모습으로 판정해야
            // 옛 이름을 부르던 쪽을 거치는 고리·깊이·대소문자만 다른 이름이 빠지지 않는다.
            List<ExpressionCallGraph.RenamedCall> renamed =
                    graph.callersAfterRename(before.getName(), name, dialectOf);
            if (!renamed.isEmpty()) {
                Map<SemanticExpression, String> rewritten = new IdentityHashMap<>();
                for (ExpressionCallGraph.RenamedCall call : renamed) rewritten.put(call.caller(), call.expr());
                List<SemanticExpression> renamedAfter = new ArrayList<>();
                for (SemanticExpression e : after) {
                    String body = rewritten.get(e);
                    renamedAfter.add(body == null ? e : SemanticExpression.builder().versionId(versionId)
                            .name(e.getName()).expr(body).referenceable(e.isReferenceable()).build());
                }
                graph = ExpressionCallGraph.of(renamedAfter, dialectOf);
            }
        }
        for (String callee : graph.callees(name)) {
            List<SemanticExpression> targets = graph.namesakes(callee);
            if (targets.isEmpty()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "EXPRESSION('" + callee + "') 가 가리키는 Expression 이 없습니다.");
            }
            if (targets.size() > 1) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, ambiguousCall(callee, targets));
            }
            SemanticExpression target = targets.get(0);
            if (!target.isReferenceable()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "'" + target.getName() + "' 는 EXPRESSION() 으로 부를 수 있게 켜져 있지 않습니다.");
            }
        }
        // 새로 들어오는 이름이 이미 불리는 이름과 대소문자만 다르면, 그 호출이 이 저장으로 어느 쪽인지 정할 수 없게 된다.
        List<SemanticExpression> namesakes = graph.namesakes(name);
        if (namesakes.size() > 1 && (before == null || !name.equals(before.getName()))) {
            List<SemanticExpression> callers = graph.directCallers(name);
            if (!callers.isEmpty()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, ambiguousCall(name, namesakes)
                        + " 이 이름을 부르는 Expression: "
                        + callers.stream().map(SemanticExpression::getName).collect(Collectors.joining(", ")));
            }
        }
        rejectDeepOrCyclic(graph, name, referenceable);
        // 이 expression 을 부르는 쪽의 사슬도 이 저장으로 길어질 수 있다.
        for (SemanticExpression caller : graph.transitiveCallers(Set.of(name))) {
            rejectDeepOrCyclic(graph, caller.getName(), caller.isReferenceable());
        }
    }

    /** 본문 서브쿼리의 테이블이 그 컬럼을 가졌는가 — 어느 semantic table 인지 정할 수 없으면 false. */
    private static BiPredicate<Table, Identifier> tableHasColumn(TableIndex tableIndex,
                                                                Map<Long, List<SemanticColumn>> columnsByTableId) {
        return (table, written) -> tableIndex.resolve(table.name())
                .map(m -> columnsByTableId.getOrDefault(m.getTableId(), List.of())).orElse(List.of()).stream()
                .anyMatch(c -> ExpressionCalls.namesColumn(written,
                        c.getVisibility() != null && c.getVisibility().isInactive() ? null : c.getName(),
                        c.getColumn()));
    }

    private static void rejectDeepOrCyclic(ExpressionCallGraph graph, String name, boolean referenceable) {
        List<String> chain = graph.longestChainOrCycle(name);
        if (chain.size() > 1 && chain.get(0).equalsIgnoreCase(chain.get(chain.size() - 1))) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Expression 이 서로를 부릅니다: " + String.join(" → ", chain));
        }
        // 켜지지 않은 것은 agent 가 본문을 옮겨 쓰는 자리라 자기 자신은 겹으로 세지 않는다.
        int depth = referenceable ? chain.size() : chain.size() - 1;
        if (depth > ExpressionCalls.MAX_DEPTH) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "EXPRESSION() 은 " + ExpressionCalls.MAX_DEPTH + " 겹까지만 펼칩니다: " + String.join(" → ", chain));
        }
    }

    private static String ambiguousCall(String called, List<SemanticExpression> namesakes) {
        return "EXPRESSION('" + called + "') 가 대소문자만 다른 Expression "
                + namesakes.stream().map(SemanticExpression::getName).collect(Collectors.joining(", "))
                + " 에 모두 맞아 어느 것인지 정할 수 없습니다 — 한쪽 이름을 바꿉니다.";
    }

    private static String label(ExpressionCalls.Shape shape) {
        return switch (shape) {
            case VALUE -> "값";
            case CONDITION -> "조건";
            case LIST -> "목록";
        };
    }

    // join 은 FROM 뒤에 그대로 붙는 절이라 부를 자리의 모양을 따질 수 없다 — 부르는 것은 expression 과 agent SQL 만이다.
    private static final Pattern EXPRESSION_CALL = Pattern.compile("(?i)(?<![\\w.])EXPRESSION\\s*\\(");

    private static void rejectExpressionCall(String expr) {
        // 문자열 리터럴 안의 'EXPRESSION(' 은 호출이 아니다 — 리터럴·인용 식별자·주석을 걷어낸 뼈대에서 찾는다.
        String skeleton = ExprComments.skeleton(expr);
        if (skeleton != null && EXPRESSION_CALL.matcher(skeleton).find()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Join expr 안에서는 EXPRESSION() 을 쓰지 않습니다 — 조건을 직접 씁니다.");
        }
    }

    /**
     * 한 expr 이 소스 둘 이상의 semantic table 을 참조하면 저장을 막는다.
     *
     * <p>{@code expr} 은 SQL fragment 라 어느 엔진 하나에 그대로 붙는다 — 참조가 소스를 가로지르면
     * 붙을 자리가 어느 엔진에도 없다. 저장을 허용하면 그 fragment 는 프롬프트에는 실리고 실행에서만
     * 터지므로, 운영자가 아니라 질의한 사용자가 비용을 문다.
     *
     * <p>소스가 하나뿐인 배포에서는 이 검사가 아무것도 걸지 않는다. 저장 관문과 version 검증이 함께 쓴다 —
     * 걸리지 않으면 null.
     */
    private String crossSourceProblem(SqlReferences.References references,
                                      TableIndex tableIndex,
                                      String contextLabel) {
        if (references == null) return null;

        // 소스를 읽는 방언 판정(ExprDialect)과 같은 집합이다 — 컬럼 한정자뿐 아니라 서브쿼리의 FROM/JOIN 이 읽는 테이블도 센다.
        List<String> named = new ArrayList<>(references.tables());
        references.columns().forEach(col -> named.add(col.table()));

        Map<Long, String> sourceToTable = new LinkedHashMap<>();
        for (String raw : named) {
            String table = Strings.blankToNull(raw);
            if (table == null || JoinExprAnalyzer.WRAPPER_DUMMY_TABLE.equalsIgnoreCase(table)) continue;
            SemanticTable m = tableIndex.resolve(table).orElse(null);
            if (m == null || m.getUniverseSourceId() == null) continue;
            sourceToTable.putIfAbsent(m.getUniverseSourceId(), SemanticIdentityHelper.forTable(m));
        }
        if (sourceToTable.size() > 1) {
            return contextLabel + " 이 서로 다른 소스의 테이블을 함께 참조합니다 ("
                    + String.join(", ", sourceToTable.values())
                    + ") — 한 문장은 한 소스 안에서만 성립합니다.";
        }
        return null;
    }

    /**
     * 논리 name 이 다른 semantic table 의 물리 tableName 을 가리는 semantic table 을 모은다
     * ({@link SemanticIdentityHelper#findTableNameShadowConflict} 가 판정과 근거를 갖는다).
     *
     * <p>편집 경로는 저장 전에 이미 막지만({@code SemanticLayerService}), import / diff apply /
     * version 복사는 그 관문을 지나지 않는다. 그래서 version 전체에 한 번 더 건다.
     */
    private void collectTableNameShadowIssues(List<SemanticTable> tables, List<ValidationIssue> issues) {
        for (SemanticTable table : tables) {
            SemanticIdentityHelper.findTableNameShadowConflict(
                            tables, table.getTableId(), table.getName(), table.getTableName())
                    .ifPresent(conflict -> issues.add(ValidationIssue.builder()
                            .severity(Severity.ERROR)
                            .type(IssueType.TABLE_NAME_SHADOWS_PHYSICAL_TABLE)
                            .message("Semantic Table 이름 '" + SemanticIdentityHelper.forTable(table)
                                    + "' 이 다른 Semantic Table 의 Physical Table 이름과 같습니다: '"
                                    + SemanticIdentityHelper.forTable(conflict) + "' 의 Physical Table '"
                                    + conflict.getTableName() + "'")
                            .entityId(table.getTableId())
                            .entityName(SemanticIdentityHelper.forTable(table))
                            .build()));
        }
    }

    private void collectJoinIssues(SemanticJoin join,
                                   TableIndex tableIndex,
                                   Map<Long, List<SemanticColumn>> columnsByTableId,
                                   ExprDialect dialects,
                                   SqlAnalysisService analysis,
                                   List<ValidationIssue> issues) {
        String problem = fragmentProblem(join.getExpr(), ExprKind.JOIN);
        if (problem != null) {
            issues.add(issue(IssueType.JOIN_PARSE_ERROR, join.getJoinId(), join.getName(),
                    "Join expr 검증 실패: " + problem));
            return;
        }
        ExprDialect.Read analyzed;
        try {
            analyzed = dialects.join(joinExprAnalyzer, join.getExpr(), analysis);
        } catch (BusinessException e) {
            issues.add(issue(IssueType.ANALYSIS_FAILED, join.getJoinId(), join.getName(),
                    analysisFailure("Join expr", e, join.getJoinId(), join.getExpr())));
            return;
        }
        AnalyzeSqlResult result = analyzed.result();
        if (!result.isValid()) {
            issues.add(issue(IssueType.JOIN_PARSE_ERROR, join.getJoinId(), join.getName(),
                    "Join expr 파싱 실패: " + summarizeParseError(result)));
            return;
        }
        collectReferenceIssues(result.getReferences(), tableIndex, columnsByTableId,
                IssueType.JOIN_TABLE_NOT_FOUND, IssueType.JOIN_COLUMN_NOT_FOUND,
                IssueType.JOIN_COLUMN_INACTIVE, "Join", join.getJoinId(), join.getName(), issues);
        // 저장 관문과 같은 차례다 — 소스를 가로지르면 방언을 따질 것 없이 그것이 먼저 걸린다.
        String crossSource = crossSourceProblem(result.getReferences(), tableIndex, "Join expr");
        if (crossSource != null) {
            issues.add(issue(IssueType.JOIN_PARSE_ERROR, join.getJoinId(), join.getName(), crossSource));
            return;
        }
        String limit = ExprDialectLimits.problem(join.getExpr(), analyzed, true);
        if (limit != null) {
            issues.add(issue(IssueType.JOIN_PARSE_ERROR, join.getJoinId(), join.getName(), "Join expr: " + limit));
        }
    }

    private void collectExpressionIssues(SemanticExpression expression,
                                         TableIndex tableIndex,
                                         Map<Long, List<SemanticColumn>> columnsByTableId,
                                         ExprDialect dialects,
                                         SqlAnalysisService analysis,
                                         List<ValidationIssue> issues) {
        String expr = expression.getExpr();
        if (expr == null || expr.isBlank()) return;

        String problem = fragmentProblem(expr, ExprKind.EXPRESSION);
        if (problem != null) {
            issues.add(issue(IssueType.EXPRESSION_PARSE_ERROR, expression.getExpressionId(), expression.getName(),
                    "Expression expr 검증 실패: " + problem));
            return;
        }
        ExprDialect.Read analyzed;
        try {
            analyzed = dialects.expression(expressionExprAnalyzer, expr, analysis);
        } catch (BusinessException e) {
            issues.add(issue(IssueType.ANALYSIS_FAILED, expression.getExpressionId(), expression.getName(),
                    analysisFailure("Expression expr", e, expression.getExpressionId(), expr)));
            return;
        }
        AnalyzeSqlResult result = analyzed.result();
        if (!result.isValid()) {
            issues.add(issue(IssueType.EXPRESSION_PARSE_ERROR, expression.getExpressionId(), expression.getName(),
                    "Expression expr 파싱 실패: " + summarizeParseError(result)));
            return;
        }
        collectReferenceIssues(result.getReferences(), tableIndex, columnsByTableId,
                IssueType.EXPRESSION_TABLE_NOT_FOUND, IssueType.EXPRESSION_COLUMN_NOT_FOUND,
                IssueType.EXPRESSION_COLUMN_INACTIVE, "Expression",
                expression.getExpressionId(), expression.getName(), issues);
        String crossSource = crossSourceProblem(result.getReferences(), tableIndex, "Expression expr");
        if (crossSource != null) {
            issues.add(issue(IssueType.EXPRESSION_PARSE_ERROR, expression.getExpressionId(), expression.getName(),
                    crossSource));
            return;
        }
        String limit = ExprDialectLimits.problem(expr, analyzed, false);
        if (limit != null) {
            issues.add(issue(IssueType.EXPRESSION_PARSE_ERROR, expression.getExpressionId(), expression.getName(),
                    "Expression expr: " + limit));
        }
    }

    /**
     * 저장 관문({@link #validateExpressionCalls})을 지나지 않고 들어온 호출 — merge·JSON import·cascade 우회 — 을
     * version 전체에서 다시 본다. 남은 것은 실행마다 거부되는 조각이라 ERROR 다.
     */
    private void collectExpressionCallIssues(List<SemanticExpression> expressions,
                                             BiPredicate<Table, Identifier> tableHasColumn, ExprDialect dialects,
                                             SqlAnalysisService analysis, List<ValidationIssue> issues) {
        boolean anyCall = expressions.stream().anyMatch(e -> ExpressionCallGraph.mayCall(e.getExpr()));
        boolean anyReferenceable = expressions.stream().anyMatch(SemanticExpression::isReferenceable);
        if (!anyCall && !anyReferenceable) return;
        Function<String, Dialect> dialectOf = body -> dialects.ofExpression(expressionExprAnalyzer, body, analysis);
        ExpressionCallGraph graph = ExpressionCallGraph.of(expressions, dialectOf);
        for (SemanticExpression e : expressions) {
            if (e.isReferenceable()) {
                Dialect dialect = dialectOf.apply(e.getExpr());
                ExpressionCalls.Classified shape = ExpressionCalls.classify(e.getExpr(), dialect);
                String problem = shape.valid()
                        ? ExpressionCalls.bindingProblem(e.getExpr(), dialect, tableHasColumn) : shape.problem();
                if (problem != null) {
                    issues.add(callIssue(IssueType.EXPRESSION_REFERENCEABLE_INVALID, e,
                            "EXPRESSION() 으로 부를 수 있게 켜져 있지만 부를 수 없는 본문입니다: " + problem));
                }
            }
            for (String callee : graph.callees(e.getName())) {
                List<SemanticExpression> targets = graph.namesakes(callee);
                if (targets.isEmpty()) {
                    issues.add(callIssue(IssueType.EXPRESSION_CALL_BROKEN, e,
                            "EXPRESSION('" + callee + "') 가 가리키는 Expression 이 없습니다."));
                } else if (targets.size() > 1) {
                    issues.add(callIssue(IssueType.EXPRESSION_CALL_AMBIGUOUS, e, ambiguousCall(callee, targets)));
                } else if (!targets.get(0).isReferenceable()) {
                    issues.add(callIssue(IssueType.EXPRESSION_CALL_NOT_REFERENCEABLE, e,
                            "EXPRESSION('" + targets.get(0).getName() + "') — 부를 수 있게 켜져 있지 않습니다."));
                }
            }
            try {
                rejectDeepOrCyclic(graph, e.getName(), e.isReferenceable());
            } catch (BusinessException ex) {
                issues.add(callIssue(IssueType.EXPRESSION_CALL_CYCLE, e, ex.getMessage()));
            }
        }
    }

    private static ValidationIssue callIssue(IssueType type, SemanticExpression e, String message) {
        return issue(type, e.getExpressionId(), e.getName(), message);
    }

    private static ValidationIssue issue(IssueType type, Long entityId, String entityName, String message) {
        return ValidationIssue.builder()
                .severity(Severity.ERROR)
                .type(type)
                .message(message)
                .entityId(entityId)
                .entityName(entityName)
                .build();
    }

    private void collectTestIssues(Long versionId, EvalCase test, String goldSql, String inputQuestion,
                                   TableIndex tableIndex,
                                   Map<Long, List<SemanticColumn>> columnsByTableId,
                                   SqlAnalysisService analysis,
                                   List<ValidationIssue> issues) {
        if (goldSql == null || goldSql.isBlank()) return;

        AnalyzeSqlResult result;
        try {
            result = evalCaseSqlAnalyzer.analyzeWith(versionId, goldSql, analysis);
        } catch (BusinessException e) {
            issues.add(issue(IssueType.ANALYSIS_FAILED, Long.valueOf(test.getId()), inputQuestion,
                    analysisFailure("Test goldSql", e, test.getId(), goldSql)));
            return;
        }
        if (!result.isValid()) {
            issues.add(issue(IssueType.TEST_PARSE_ERROR, Long.valueOf(test.getId()), inputQuestion,
                    "Test goldSql 파싱 실패: " + summarizeParseError(result)));
            return;
        }
        collectReferenceIssues(result.getReferences(), tableIndex, columnsByTableId,
                IssueType.TEST_TABLE_NOT_FOUND, IssueType.TEST_COLUMN_NOT_FOUND,
                IssueType.TEST_COLUMN_INACTIVE, "Test goldSql",
                Long.valueOf(test.getId()), inputQuestion, issues);
    }

    // 분석 거절(4xx — 빈 조각 등)은 분석기의 문장 그대로 둔다. 그 밖은 서버 사건이라 message 에 분석기가 이어 붙인
    // 원문(파서·manifest 로드·내부 문구)이 섞여 있다 — issue 에는 정해진 문구와 오류 ID 만 싣고, 원문은 그 ID 를 단
    // 오류 로그 줄에만 남긴다.
    private static String analysisFailure(String subject, BusinessException e, Object entityId, String sql) {
        if (e.getHttpStatus().is4xxClientError()) {
            log.warn("{} 분석 거절 — entityId={}: {}", subject, entityId, e.getMessage());
            return subject + " 분석 실패: " + e.getMessage();
        }
        String errorId = Optional.ofNullable(AgentExceptions.currentReferenceId())
                .orElseGet(AgentExceptions::newReferenceId);
        log.error("{} 분석 실패 [오류 ID: {}] — entityId={}, sqlLength={}", subject, errorId, entityId,
                sql == null ? 0 : sql.length(), e);
        return subject + " 분석 실패 (오류 ID: " + errorId + ")";
    }

    // ========== CRUD validation helpers ==========

    void validateColumnColumn(Long versionId, Long tableId, String column) {
        if (column == null || column.isBlank()) return;
        if (!SIMPLE_COLUMN_PATTERN.matcher(column.trim()).matches()) return;

        List<SemanticColumn> columns =
                columnRepository.findByVersionIdAndTableIdOrderByNameAsc(versionId, tableId);
        if (columns.isEmpty()) return;
        boolean found = columns.stream()
                .anyMatch(e -> e.getColumn() != null && e.getColumn().equalsIgnoreCase(column.trim()));
        if (!found) {
            List<String> available = columns.stream()
                    .filter(e -> e.getColumn() != null)
                    .map(SemanticColumn::getColumn).toList();
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Column '" + column + "' not found in Semantic Table. Available columns: " + String.join(", ", available));
        }
    }

    // ========== helpers ==========

    /**
     * semantic table 단위로 가른다 — 한 통에 담으면 다른 semantic table 의 동명 컬럼이 서로를 가려 qualified 참조
     * 검증이 무의미해진다. 이름 키 map 으로 바꾸지 말 것: 한 column 의 name 과 물리 column 이 모두 다른 column 에
     * 선점되면 그 column 이 map 에서 사라져 물리 column 우선 조회가 깨진다.
     */
    private static Map<Long, List<SemanticColumn>> groupColumnsByTableId(List<SemanticColumn> columns) {
        Map<Long, List<SemanticColumn>> grouped = new HashMap<>();
        for (SemanticColumn el : columns) {
            grouped.computeIfAbsent(el.getTableId(), k -> new ArrayList<>()).add(el);
        }
        return grouped;
    }

    /**
     * references.columns 와 references.tables 를 카탈로그와 cross-check해서 ValidationIssue 발행. collect*Issues 와 저장 관문
     * (validateExpr) 이 모두 이 메서드를 호출해 같은 규칙으로 검증한다.
     *
     * <p><b>한정한 만큼만 검증받는다</b> — 판정 근거가 있는 참조만 ERROR 로 막는다:
     * <ul>
     *   <li>{@code table != null}: semantic table/semantic column 존재 검사 (qualified reference). semantic table 이 없거나
     *       <b>알려진 semantic table 에 그 column 이 없으면 ERROR</b> — 저장 관문이 막는다. expr 은 agent 가
     *       읽는 schema 블록에 한 줄 그대로 실리므로, 틀린 참조를 통과시키면 agent 가 그것을 유효한
     *       예시로 받는다. semantic table 은 cascade 와 같은 {@link SemanticIdentityHelper#tableIndex} 로 대소문자
     *       무시로 푼다 — SQL 이 {@code FROM orders} 로 부른 semantic table {@code ORDERS} 를 철자로 갈라 막지 않도록.
     *       그 이름을 든 semantic table 이 둘 이상이면 어느 semantic table 인지 정할 수 없어 역시 ERROR 다.</li>
     *   <li>{@code table != null} 이지만 그 semantic table 에 semantic column 이 한 건도 없음: 카탈로그가 비어
     *       판정 근거가 없다 — skip. {@link #validateColumnColumn} 의 빈 목록 처리와 같은 결정이다.</li>
     *   <li>{@code free_qualifier != null} (table 은 null): 분석기가 scope chain 전체에서
     *       resolve 하지 못했고 semantic table 이름도 아닌 qualifier — fragment 를 소비하는 바깥 쿼리의
     *       correlated alias 로 간주해 등록은 막지 않되, column 이 카탈로그 어디에도 없으면
     *       WARN 으로 surface 한다.</li>
     *   <li>{@code table == null} 이고 {@code free_qualifier} 도 없음: bare identifier — 어느 semantic table
     *       소속인지 판정할 근거가 없어 skip 한다.</li>
     * </ul>
     *
     * <p>같은 (table, column) 쌍은 한 번만 발행한다 — 같은 컬럼이 expr 안에 여러 번 등장해도 노이즈 방지.
     *
     * <p>매칭된 semantic column 이 비활성(EXCLUDED/DEPRECATED)이면 {@code columnInactiveType} 으로 WARN 을
     * 발행한다. EXCLUDED 전환은 dependent 를 삭제하지 않고 유지하므로
     * (status cascade 비대칭), 숨긴 column 을 참조하는 join/expression 이 stale snippet 으로 prompt
     * 에 샐 수 있다 — 이 WARN 이 운영자에게 수동 정리 대상을 surface 하는 안전망이다.
     */
    private void collectReferenceIssues(SqlReferences.References references,
                                        TableIndex tableIndex,
                                        Map<Long, List<SemanticColumn>> columnsByTableId,
                                        IssueType tableMissingType,
                                        IssueType columnMissingType,
                                        IssueType columnInactiveType,
                                        String contextLabel,
                                        Long entityId, String entityName,
                                        List<ValidationIssue> issues) {
        if (references == null) return;

        Set<String> reported = new HashSet<>();

        for (SqlReferences.ColumnRef col : references.columns()) {
            String table = Strings.blankToNull(col.table());
            String column = Strings.blankToNull(col.column());
            if (column == null) continue;
            if (table != null && JoinExprAnalyzer.WRAPPER_DUMMY_TABLE.equalsIgnoreCase(table)) continue;

            if (table != null) {
                SemanticTable m = tableIndex.resolve(table).orElse(null);
                if (m == null) {
                    addIssueOnce(reported, "M:" + table.toLowerCase(Locale.ROOT),
                            issues, Severity.ERROR, tableMissingType,
                            unknownTableMessage(tableIndex, contextLabel, table), entityId, entityName);
                    continue;
                }
                List<SemanticColumn> columns =
                        columnsByTableId.getOrDefault(m.getTableId(), List.of());
                // semantic column 이 한 건도 없으면 "없는 column" 과 "아직 안 실린 column" 을 구분할 수 없다.
                if (columns.isEmpty()) continue;
                SemanticColumn matched = findMatchingColumn(columns, column);
                if (matched == null) {
                    addIssueOnce(reported, "C:" + table.toLowerCase(Locale.ROOT) + "." + column.toLowerCase(Locale.ROOT),
                            issues, Severity.ERROR, columnMissingType,
                            contextLabel + " column '" + table + "." + column + "' not found in catalog",
                            entityId, entityName);
                } else if (matched.getVisibility() != null && matched.getVisibility().isInactive()) {
                    addIssueOnce(reported, "I:" + table.toLowerCase(Locale.ROOT) + "." + column.toLowerCase(Locale.ROOT),
                            issues, Severity.WARN, columnInactiveType,
                            contextLabel + " column '" + table + "." + column + "' references inactive("
                                    + matched.getVisibility().name() + ") Semantic Column — 숨긴 컬럼 참조",
                            entityId, entityName);
                }
                continue;
            }

            String freeQualifier = Strings.blankToNull(col.freeQualifier());
            if (freeQualifier != null && !isColumnInAnyTable(columnsByTableId, column)) {
                addIssueOnce(reported, "F:" + freeQualifier.toLowerCase(Locale.ROOT) + "." + column.toLowerCase(Locale.ROOT),
                        issues, Severity.WARN, columnMissingType,
                        contextLabel + " column '" + freeQualifier + "." + column
                                + "' — correlated outer alias 참조로 보이나 column 이 카탈로그 어느 Semantic Table 에도 없습니다",
                        entityId, entityName);
            }
        }

        // 컬럼 없이 테이블만 읽는 참조(한정자 없는 컬럼뿐인 서브쿼리 등)는 위 루프에 걸리지 않는다.
        // references.tables 는 실테이블만 담아 CTE·파생 별칭은 이미 빠져 있다. DUAL 과 적재 이름은 Semantic Layer 밖의
        // 정당한 소스라 SemanticSchemaGuard 처럼 판정하지 않는다.
        for (String table : references.tables()) {
            if (Strings.blankToNull(table) == null || JoinExprAnalyzer.WRAPPER_DUMMY_TABLE.equalsIgnoreCase(table)) continue;
            if ("dual".equalsIgnoreCase(table) || LoadName.looksLoaded(table)) continue;
            if (tableIndex.resolve(table).isPresent()) continue;
            addIssueOnce(reported, "M:" + table.toLowerCase(Locale.ROOT),
                    issues, Severity.ERROR, tableMissingType,
                    unknownTableMessage(tableIndex, contextLabel, table), entityId, entityName);
        }
    }

    private static String unknownTableMessage(TableIndex tableIndex, String contextLabel, String table) {
        return tableIndex.isAmbiguous(table)
                ? contextLabel + " reference '" + table
                        + "' matches more than one semantic table — 어느 semantic table 인지 정할 수 없습니다"
                : contextLabel + " references unknown Semantic Table '" + table + "'";
    }

    private static boolean isColumnInAnyTable(Map<Long, List<SemanticColumn>> columnsByTableId,
                                              String column) {
        for (List<SemanticColumn> columns : columnsByTableId.values()) {
            if (findMatchingColumn(columns, column) != null) return true;
        }
        return false;
    }

    private static SemanticColumn findMatchingColumn(Collection<SemanticColumn> columns, String identifier) {
        // 물리 column 이 먼저다 — 비활성 column 의 물리명도 그 column 이라, 다른 column 의 같은 semantic name 에 밀리지 않는다.
        for (SemanticColumn el : columns) {
            if (el.getColumn() != null && el.getColumn().equalsIgnoreCase(identifier)) return el;
        }
        for (SemanticColumn el : columns) {
            if (el.getName() != null && el.getName().equalsIgnoreCase(identifier)) return el;
        }
        return null;
    }

    private static void addIssueOnce(Set<String> reportedKeys, String dedupKey,
                                     List<ValidationIssue> issues,
                                     Severity severity, IssueType type,
                                     String message, Long entityId, String entityName) {
        if (!reportedKeys.add(dedupKey)) return;
        issues.add(ValidationIssue.builder()
                .severity(severity)
                .type(type)
                .message(message)
                .entityId(entityId)
                .entityName(entityName)
                .build());
    }

    /**
     * save-time 검증 helper — ERROR severity 만 throw. WARN 은 save 를 막지 않는다 (점진적 migration 위해).
     */
    private void throwIfAny(List<ValidationIssue> issues, String prefix) {
        if (issues.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (ValidationIssue v : issues) {
            if (v.getSeverity() != Severity.ERROR) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(v.getMessage());
        }
        if (sb.length() == 0) return;
        throw new BusinessException(ExceptionMessage.INVALID_INPUT, prefix + ": " + sb.toString());
    }

    /**
     * 파싱 전에 거르는 조각의 결함 — 방언마다 다르게 드러나거나(인용) 파싱을 통과해 버리는 것(닫히지 않은 주석)이라
     * 파서 메시지에 맡기면 어느 방언에서도 이유가 안 보인다. 없으면 null.
     */
    private static String fragmentProblem(String expr, ExprKind kind) {
        String citation = ExprComments.citationOutsideComments(expr);
        if (citation != null) {
            return citation + " 이 주석 밖 SQL 에 있습니다 — [[..]] 인용은 /* */ 주석 안에서만 씁니다."
                    + " SQL 에는 테이블·컬럼 이름을 괄호 없이 그대로 쓰고, "
                    + (kind.expressionCallAllowed
                        ? "다른 Expression 은 EXPRESSION() 으로 부를 수 있게 켜져 있으면 EXPRESSION('이름') 으로 부르고,"
                            + " 아니면 그 식을 풀어 씁니다"
                        : "다른 Expression 은 Join expr 에서 부를 수 없으니 그 식을 풀어 씁니다");
        }
        if (ExprComments.hasUnclosedComment(expr)) {
            return "닫히지 않은 /* 주석이 있습니다 — 이 조각이 다른 SQL 에 이어 붙으면 그 뒤가 모두 주석이 됩니다."
                    + " 주석 글 안에 /* 를 쓰지 말고 */ 로 닫습니다";
        }
        return null;
    }

    private String summarizeParseError(AnalyzeSqlResult result) {
        if (result == null) return "(no result)";
        List<String> errors = result.getErrors();
        return errors.isEmpty() ? "(unknown error)" : String.join("; ", errors);
    }
}
