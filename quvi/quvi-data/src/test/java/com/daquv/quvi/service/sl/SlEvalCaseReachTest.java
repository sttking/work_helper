package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.analyzed;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.col;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.unreadable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Semantic Layer 편집이 닿는 Eval Case 는 Gold SQL 이 그 편집 대상을 딛는 케이스다. column·table
 * 편집은 그 Element·Model 을 딛는 케이스, join 편집은 join 이 잇는 Model 을 모두 딛는 케이스, expression 편집은 본문이
 * 딛는 Element 를 하나라도 딛는 케이스다. column 여럿의 편집은 그 가운데 하나라도 딛는 케이스다(컬럼마다 따로 가린 것의 합). 편집 대상이 Model·Element 로 풀리지 않으면 "닿는 케이스 없음" 이 아니라
 * "가리지 못함" 이다. Gold SQL 을 분석하지 못한(파싱되지 않는 것 포함) 케이스나 읽지 못한 join·expression 본문이 하나라도 있으면 편집 응답의 목록도 "가리지 못함" 이다 — 빈 목록은
 * 다 가려 보고 닿는 케이스가 없을 때뿐이다. Branch 의 변경이 닿는 Eval Case 는 그 항목마다 같은 판정을 걸어 합친 것이다 — Eval Cases 탐색기의
 * "이 Branch 가 바꾼" 좁히기와 agent 가 편집 뒤에 받는 목록이 같은 변경에 다른 Eval Case 를 내지 않는다.
 *
 * Rule: SL-C18
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SlEvalCaseReachTest {

    private static final String USER = "u1";
    private static final Long MAIN_VERSION_ID = 99L;

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private CustomContextCitations customContextCitations;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;
    @Mock private ExpressionExprAnalyzer expressionExprAnalyzer;
    @Mock private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    @Mock private SqlIdentifierRewriter sqlIdentifierRewriter;

    @Mock private SlAnalyzerContext slAnalyzerContext;

    @InjectMocks
    private SlCascadeService service;

    private final SemanticTable orders = createTable(1L, "orders", "ORDERS");
    private final SemanticTable store = createTable(2L, "store", "STORE");
    private final SemanticColumn netAmount = createColumn(11L, 1L, "net_amount", "NET_AMOUNT");
    private final SemanticColumn amount = createColumn(12L, 1L, "amount", "AMOUNT");
    private final SemanticColumn orderStoreId = createColumn(13L, 1L, "store_id", "STORE_ID");
    private final SemanticColumn storeId = createColumn(21L, 2L, "store_id", "STORE_ID");

    // 1: 순매출 — ORDERS.NET_AMOUNT
    // 2: 총매출 — ORDERS.AMOUNT
    // 3: 매장별 순매출 — ORDERS ⋈ STORE
    // 4: 매장 수 — STORE 만
    private static final Map<Integer, String> GOLD = Map.of(
            1, "SELECT SUM(ORDERS.NET_AMOUNT) FROM ORDERS",
            2, "SELECT SUM(ORDERS.AMOUNT) FROM ORDERS",
            3, "SELECT STORE.STORE_ID, SUM(ORDERS.NET_AMOUNT) FROM ORDERS JOIN STORE ON STORE.STORE_ID = ORDERS.STORE_ID",
            4, "SELECT COUNT(STORE.STORE_ID) FROM STORE");

    private static final String JOIN = "INNER JOIN STORE ON STORE.STORE_ID = ORDERS.STORE_ID";
    private static final String NET_SALES = "SUM(ORDERS.NET_AMOUNT)";

    @BeforeEach
    void version() {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(orders, store));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(eq(VERSION_ID), any()))
                .thenReturn(List.of(netAmount, amount, orderStoreId, storeId));
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenReturn(GOLD.keySet().stream().sorted()
                .map(id -> EvalCase.builder().id(id).displayNo(id).versionId(VERSION_ID).build())
                .toList());
        when(textStoreService.readBatch(eq(TextStoreEntityType.EVAL_CASE), anyList(), eq("goldSql")))
                .thenReturn(Map.of("1", GOLD.get(1), "2", GOLD.get(2), "3", GOLD.get(3), "4", GOLD.get(4)));

        when(evalCaseSqlAnalyzer.analyzeWith(eq(VERSION_ID), eq(GOLD.get(1)), any()))
                .thenReturn(analyzed().tables("ORDERS").columns(col("ORDERS", "NET_AMOUNT")).build());
        when(evalCaseSqlAnalyzer.analyzeWith(eq(VERSION_ID), eq(GOLD.get(2)), any()))
                .thenReturn(analyzed().tables("ORDERS").columns(col("ORDERS", "AMOUNT")).build());
        when(evalCaseSqlAnalyzer.analyzeWith(eq(VERSION_ID), eq(GOLD.get(3)), any()))
                .thenReturn(analyzed().tables("ORDERS", "STORE").columns(col("STORE", "STORE_ID"),
                        col("ORDERS", "NET_AMOUNT"), col("ORDERS", "STORE_ID")).build());
        when(evalCaseSqlAnalyzer.analyzeWith(eq(VERSION_ID), eq(GOLD.get(4)), any()))
                .thenReturn(analyzed().tables("STORE").columns(col("STORE", "STORE_ID")).build());

        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq(JOIN), any()))
                .thenReturn(analyzed().tables("STORE")
                        .columns(col("STORE", "STORE_ID"), col("ORDERS", "STORE_ID")).build());
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(NET_SALES), any()))
                .thenReturn(analyzed().columns(col("ORDERS", "NET_AMOUNT")).build());
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq("1"), any()))
                .thenReturn(analyzed().build());
    }

    @Test
    @DisplayName("column 편집은 Gold SQL 이 그 column 을 딛는 케이스에 닿는다")
    void columnReachesCasesUsingIt() {
        SlCascadeService.EvalCaseReach reach = service.testsReachingColumn(VERSION_ID, 11L, USER);

        assertThat(ids(reach)).containsExactly(1, 3);
        assertThat(reach.matchedOn()).containsExactly("orders.net_amount");
    }

    @Test
    @DisplayName("column 여럿의 편집은 그 가운데 하나라도 딛는 케이스에 닿고, 하나라도 풀리지 않으면 가리지 못한 것이다")
    void columnsReachCasesUsingAnyOfThem() {
        SlCascadeService.EvalCaseReach reach = service.testsReachingColumns(VERSION_ID, List.of(12L, 21L), USER);

        assertThat(ids(reach)).containsExactly(2, 3, 4);
        assertThat(reach.matchedOn()).containsExactly("orders.amount", "store.store_id");
        assertThat(service.testsReachingColumns(VERSION_ID, List.of(12L, 999L), USER))
                .isEqualTo(SlCascadeService.EvalCaseReach.unresolved());
    }

    @Test
    @DisplayName("table 편집은 그 table 을 딛는 케이스에 닿는다")
    void tableReachesCasesUsingIt() {
        assertThat(ids(service.testsReachingTable(VERSION_ID, 2L, USER))).containsExactly(3, 4);
    }

    @Test
    @DisplayName("join 편집은 join 이 잇는 table 을 모두 딛는 케이스에만 닿는다 — 한쪽만 쓰는 케이스는 그 join 을 탈 수 없다")
    void joinReachesOnlyCasesUsingBothSides() {
        SlCascadeService.EvalCaseReach reach = service.testsReachingJoin(VERSION_ID, List.of(JOIN), USER);

        assertThat(ids(reach)).containsExactly(3);
        assertThat(reach.matchedOn()).containsExactlyInAnyOrder("orders", "store");
    }

    @Test
    @DisplayName("expression 편집은 본문이 딛는 column 을 딛는 케이스에 닿는다")
    void expressionReachesCasesUsingItsColumns() {
        assertThat(ids(service.testsReachingExpression(VERSION_ID, List.of(NET_SALES), USER)))
                .containsExactly(1, 3);
    }

    @Test
    @DisplayName("Model·Element 로 풀리지 않는 편집 대상은 빈 목록이 아니라 가리지 못한 것이다")
    void unresolvedTargetIsNotAnEmptyReach() {
        SlCascadeService.EvalCaseReach reach = service.testsReachingExpression(VERSION_ID, List.of("1"), USER);

        assertThat(reach.matchedOn()).isEmpty();
        assertThat(reach).isEqualTo(SlCascadeService.EvalCaseReach.unresolved());
    }

    @Test
    @DisplayName("Gold SQL 을 분석하지 못한 케이스가 있으면 편집 응답의 닿는 케이스는 빈 목록이 아니라 가리지 못한 것이다")
    void unanalyzedGoldSqlIsNotAnEmptyImpact() {
        EvalCaseImpactService impact = new EvalCaseImpactService(service, null, null);
        assertThat(impact.ofColumn(VERSION_ID, 12L, USER)).hasValueSatisfying(i ->
                assertThat(i.evalCaseIds()).containsExactly(2));

        when(evalCaseSqlAnalyzer.analyzeWith(eq(VERSION_ID), eq(GOLD.get(2)), any()))
                .thenThrow(new BusinessException(ExceptionMessage.INTERNAL_ERROR, "manifest load failed"));

        assertThat(impact.ofColumn(VERSION_ID, 12L, USER)).isEmpty();
    }

    @Test
    @DisplayName("파싱되지 않는 Gold SQL 이 있으면 편집 응답의 닿는 케이스는 가리지 못한 것이다")
    void unreadableGoldSqlIsNotAnEmptyImpact() {
        when(evalCaseSqlAnalyzer.analyzeWith(eq(VERSION_ID), eq(GOLD.get(2)), any()))
                .thenReturn(unreadable("parse failed"));
        EvalCaseImpactService impact = new EvalCaseImpactService(service, null, null);

        assertThat(impact.ofColumn(VERSION_ID, 12L, USER)).isEmpty();
        assertThat(impact.ofColumn(VERSION_ID, 11L, USER)).isEmpty();
    }

    @Test
    @DisplayName("편집 전·후 본문 가운데 읽지 못한 것이 있으면 읽은 본문만으로 닿는 케이스를 내지 않는다")
    void unreadableBodyIsNotDropped() {
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq("JOIN ("), any())).thenReturn(unreadable("parse failed"));
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq("SUM("), any())).thenReturn(unreadable("parse failed"));
        EvalCaseImpactService impact = new EvalCaseImpactService(service, null, null);

        assertThat(impact.ofJoin(VERSION_ID, List.of("JOIN (", JOIN), USER)).isEmpty();
        assertThat(impact.ofExpression(VERSION_ID, List.of("SUM(", NET_SALES), USER)).isEmpty();
    }

    @Test
    @DisplayName("이름으로 가리킨 Element 는 그 Element 를 딛는 케이스에 닿는다 — 카탈로그에 없는 이름은 가리지 못한 것이다")
    void columnNamedReachesCasesUsingIt() {
        SlCascadeService.EvalCaseReach reach = service.testsReachingColumnNamed(VERSION_ID, "ORDERS", "net_amount", USER);

        assertThat(ids(reach)).containsExactly(1, 3);
        assertThat(service.testsReachingColumnNamed(VERSION_ID, "ORDERS", "nope", USER))
                .isEqualTo(SlCascadeService.EvalCaseReach.unresolved());
    }

    @Test
    @DisplayName("Branch 가 바꾼 join 은 join 이 잇는 table 을 모두 딛는 케이스에만 닿는다 — 한쪽 table 만 쓰는 케이스는 아니다")
    void branchJoinChangeReachesOnlyCasesUsingBothSides() {
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(SemanticJoin.builder().versionId(VERSION_ID).name("orders_store").expr(JOIN).build()));

        SlCascadeService.EvalCaseReach reach = service.testsReachingBranchChange(VERSION_ID, MAIN_VERSION_ID,
                List.of(entry(DiffCategory.JOIN, "orders_store", DiffStatus.MODIFIED)), USER);

        assertThat(ids(reach)).containsExactly(3);
    }

    @Test
    @DisplayName("Branch 가 바꾼 Element 는 그 column 을 딛는 케이스에 닿는다 — 같은 table 의 다른 column 만 쓰는 케이스는 아니다")
    void branchColumnChangeReachesCasesUsingIt() {
        SlCascadeService.EvalCaseReach reach = service.testsReachingBranchChange(VERSION_ID, MAIN_VERSION_ID,
                List.of(entry(DiffCategory.COLUMN, "ORDERS.NET_AMOUNT", DiffStatus.MODIFIED)), USER);

        assertThat(ids(reach)).containsExactly(1, 3);
        assertThat(reach.matchedOn()).containsExactly("orders.net_amount");
    }

    @Test
    @DisplayName("Branch 가 지운 Model 은 main 의 카탈로그로 풀어 그것을 딛던 케이스에 닿는다")
    void branchDeletedTableReachesCasesThatUsedIt() {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(orders));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(eq(VERSION_ID), any()))
                .thenReturn(List.of(netAmount, amount, orderStoreId));
        when(tableRepository.findByVersionIdOrderByNameAsc(MAIN_VERSION_ID)).thenReturn(List.of(orders, store));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(eq(MAIN_VERSION_ID), any()))
                .thenReturn(List.of(netAmount, amount, orderStoreId, storeId));

        SlCascadeService.EvalCaseReach reach = service.testsReachingBranchChange(VERSION_ID, MAIN_VERSION_ID,
                List.of(entry(DiffCategory.TABLE, "STORE", DiffStatus.DELETED)), USER);

        assertThat(ids(reach)).containsExactly(3, 4);
    }

    @Test
    @DisplayName("Semantic Layer 밖의 변경만 있는 Branch 는 닿는 케이스가 없다")
    void branchWithoutSemanticLayerChangeReachesNothing() {
        SlCascadeService.EvalCaseReach reach = service.testsReachingBranchChange(VERSION_ID, MAIN_VERSION_ID,
                List.of(entry(DiffCategory.PROMPT, "nl2sql", DiffStatus.MODIFIED)), USER);

        assertThat(reach.tests()).isEmpty();
    }

    private static DiffEntry entry(DiffCategory category, String name, DiffStatus status) {
        return DiffEntry.builder().category(category).name(name).status(status).build();
    }

    private static List<Integer> ids(SlCascadeService.EvalCaseReach reach) {
        return reach.tests().stream().map(EvalCase::getId).toList();
    }
}
