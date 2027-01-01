package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.QueryableTables;
import com.daquv.quvi.service.sl.SlAnalyzerContext;
import com.daquv.quvi.service.sl.expr.ExprReferences;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;

/**
 * Purpose: invariant — join 인접은 SQL 분석기가 돌려준 references 로 정해진다. expr 텍스트에
 * 이름이 들어 있는지로 세지 않는다. 이름이 다른 이름의 부분 문자열이거나 description·alias 에
 * 우연히 등장하면 없는 엣지가 생기고, 그 오차가 확장 임계(차수 &gt; 예산/2) 판정을 뒤집는다.
 *
 * <p>함께 잠그는 것: 한 expr 이 셋 이상의 모델을 참조하면 그 전부가 서로 이웃이다 — expr 한 줄이
 * LATERAL·다중 join 을 담을 수 있어 엣지에 2-정점 보장이 없다. 그리고 FROM 없이 {@code TABLE.col} 한정자로만
 * 등장하는 model 도 참조다 — 술어만 있는 조각과 JOIN 절 조각의 바깥 쪽이 그 모양이다. 그리고 INCLUDED semantic
 * column 이 없는 semantic table 은 정점도 이웃도 아니다 — 프롬프트가 버릴 테이블이 확장 예산을 먹지 않는다.
 *
 * Rule: SLR-C4, SL-I73
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class JoinAdjacencyIndexLoaderTest {

    private static final Long VERSION = 7L;

    @Mock private SemanticJoinRepository joinRepository;
    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;

    private JoinAdjacencyIndexLoader loader;

    private final AtomicLong ids = new AtomicLong();

    @BeforeEach
    void setUp() {
        loader = newLoader(joinExprAnalyzer);
    }

    private JoinAdjacencyIndexLoader newLoader(JoinExprAnalyzer analyzer) {
        return new JoinAdjacencyIndexLoader(joinRepository, new QueryableTables(tableRepository, columnRepository),
                layerVersionRepository, analyzer);
    }

    private SemanticTable model(String name, String tableName) {
        SemanticTable t = SemanticTable.builder().versionId(VERSION).name(name).tableName(tableName).build();
        ReflectionTestUtils.setField(t, "tableId", ids.incrementAndGet());
        return t;
    }

    private static SemanticColumn column(SemanticTable t, ColumnVisibility visibility) {
        return SemanticColumn.builder().versionId(VERSION).tableId(t.getTableId()).name("c").visibility(visibility)
                .build();
    }

    private void givenTables(List<SemanticTable> models, Set<String> hidden) {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(models);
        when(columnRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(models.stream()
                .map(m -> column(m, hidden.contains(m.getName()) ? ColumnVisibility.EXCLUDED : ColumnVisibility.INCLUDED))
                .toList());
    }

    private static SemanticJoin join(String expr) {
        return SemanticJoin.builder().versionId(VERSION).expr(expr).build();
    }

    private void given(List<SemanticTable> models, Map<String, Set<String>> refsByExpr) {
        given(models, Set.of(), refsByExpr);
    }

    private void given(List<SemanticTable> models, Set<String> hidden, Map<String, Set<String>> refsByExpr) {
        givenTables(models, hidden);
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION))
                .thenReturn(refsByExpr.keySet().stream().map(JoinAdjacencyIndexLoaderTest::join).toList());
        when(layerVersionRepository.findById(anyLong())).thenReturn(java.util.Optional.empty());
        Map<String, ExprReferences> analyzed = new java.util.LinkedHashMap<>();
        refsByExpr.forEach((expr, tables) ->
                analyzed.put(expr, new ExprReferences(new java.util.HashSet<>(tables), List.of())));
        when(joinExprAnalyzer.analyzeReferences(any(), any(), any())).thenReturn(analyzed);
    }

    @Test
    @DisplayName("인접은 분석기의 references 로 정해진다 — expr 에 이름이 박혀 있어도 references 에 없으면 엣지가 아니다")
    void adjacencyComesFromReferencesNotFromTheExprText() {
        // expr 본문에는 customer 가 문자열로 등장하지만 분석기가 참조로 인정한 것은 sales·bridge 뿐이다
        // (주석·문자열 리터럴 자리). 토큰 포함으로 세면 여기서 없는 엣지가 생긴다.
        String expr = "JOIN bridge ON bridge.sid = sales.id /* customer 기준 */";
        given(List.of(model("sales", "t_sales"), model("bridge", "t_bridge"), model("customer", "t_cust")),
                Map.of(expr, Set.of("sales", "bridge")));

        JoinAdjacencyIndex idx = loader.load(VERSION);

        assertThat(idx.neighbors("sales")).containsExactly("bridge");
        assertThat(idx.neighbors("customer")).isEmpty();
    }

    @Test
    @DisplayName("모델은 논리명과 물리 tableName 양쪽으로 인식된다")
    void bothLogicalAndPhysicalNamesResolve() {
        String expr = "JOIN t_bridge ON t_bridge.sid = t_sales.id";
        given(List.of(model("sales", "t_sales"), model("bridge", "t_bridge")),
                Map.of(expr, Set.of("t_sales", "t_bridge")));

        JoinAdjacencyIndex idx = loader.load(VERSION);

        // 키는 논리명이다 — retriever 가 논리명으로 후보를 내기 때문이다.
        assertThat(idx.neighbors("sales")).containsExactly("bridge");
        assertThat(idx.neighbors("bridge")).containsExactly("sales");
    }

    @Test
    @DisplayName("한 expr 이 셋을 참조하면 셋이 서로 이웃이다 — 엣지에 2-정점 보장이 없다")
    void oneExprCanLinkMoreThanTwoTables() {
        String expr = "JOIN b ON b.a = a.id JOIN c ON c.b = b.id";
        given(List.of(model("a", "t_a"), model("b", "t_b"), model("c", "t_c")),
                Map.of(expr, Set.of("a", "b", "c")));

        JoinAdjacencyIndex idx = loader.load(VERSION);

        assertThat(idx.neighbors("a")).containsExactlyInAnyOrder("b", "c");
        assertThat(idx.degree("c")).isEqualTo(2);
    }

    @Test
    @DisplayName("한정자로만 등장하는 model 도 이웃이다 — 실제 분석기로 술어 조각과 JOIN 절 조각 둘 다")
    void qualifierOnlyTablesAreNeighborsUnderTheRealAnalyzer() {
        for (String expr : List.of("orders.id = pay.order_id", "JOIN pay ON pay.order_id = orders.id")) {
            givenTables(List.of(model("orders", "orders"), model("pay", "pay")), Set.of());
            when(joinRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(join(expr)));
            when(layerVersionRepository.findById(anyLong())).thenReturn(java.util.Optional.empty());
            JoinAdjacencyIndexLoader real = newLoader(new JoinExprAnalyzer(null, null, mock(SlAnalyzerContext.class)));

            JoinAdjacencyIndex idx = real.load(VERSION, new SqlAnalysisService(null, "postgres"));

            assertThat(idx.neighbors("orders")).as(expr).containsExactly("pay");
            assertThat(idx.neighbors("pay")).as(expr).containsExactly("orders");
        }
    }

    @Test
    @DisplayName("INCLUDED semantic column 이 없는 semantic table 은 이웃이 아니다 — 한 자리 남은 예산이 보이는 이웃에 간다")
    void aTableWithNoIncludedColumnTakesNoExpansionSlot() {
        // sales 는 보이는 customer 와, 모든 semantic column 을 가린 legacy 와 join 돼 있다. 예산 2 에서 legacy 가 이웃이면
        // 차수 2 > 2/2 라 sales 가 확장되지 않고, 확장돼도 legacy 가 프롬프트가 버릴 자리를 먹는다.
        given(List.of(model("customer", "t_cust"), model("legacy", "t_legacy"), model("sales", "t_sales")),
                Set.of("legacy"),
                Map.of("JOIN t_cust ON t_cust.id = t_sales.cust_id", Set.of("t_sales", "t_cust"),
                        "JOIN t_legacy ON t_legacy.id = t_sales.legacy_id", Set.of("t_sales", "t_legacy")));

        JoinAdjacencyIndex idx = loader.load(VERSION);

        assertThat(idx.neighbors("sales")).containsExactly("customer");
        assertThat(idx.neighbors("legacy")).isEmpty();
        assertThat(ClusterExpansion.expand(List.of("sales"), idx, 2).tables()).containsExactly("sales", "customer");
    }

    @Test
    @DisplayName("가린 semantic table 과 물리명이 같은 보이는 semantic table 은 그 이름으로 풀리지 않는다 — 어느 쪽인지 모른다")
    void aPhysicalNameSharedWithAHiddenTableStaysAmbiguous() {
        // 다른 schema 의 동명 테이블 — 가린 쪽을 빼고 풀면 가린 쪽을 가리키던 join 이 보이는 쪽에 없는 엣지를 만든다.
        given(List.of(model("hr_dept", "dept"), model("legacy_dept", "dept"), model("sales", "t_sales")),
                Set.of("legacy_dept"),
                Map.of("JOIN dept ON dept.id = t_sales.dept_id", Set.of("t_sales", "dept")));

        assertThat(loader.load(VERSION).neighbors("sales")).isEmpty();
    }

    @Test
    @DisplayName("분석이 실패해 references 가 비면 그 엣지는 없다 — 확장이 덜 되는 쪽으로 기운다")
    void unresolvableExprYieldsNoEdge() {
        String expr = "JOIN ??? ON 1=1";
        given(List.of(model("a", "t_a"), model("b", "t_b")), Map.of(expr, Set.of()));

        assertThat(loader.load(VERSION).size()).isZero();
    }

    @Test
    @DisplayName("build 가 던져도 좁힘은 살아야 한다 — 빈 인접으로 떨어지고, 캐시되지 않아 다음 read 가 다시 build 한다")
    void buildFailureDegradesToEmptyIndexWithoutCachingIt() {
        String expr = "JOIN b ON b.a = a.id";
        given(List.of(model("a", "t_a"), model("b", "t_b")), Map.of(expr, Set.of("a", "b")));
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION))
                .thenThrow(new IllegalStateException("일시적 DB 오류"))
                .thenReturn(List.of(join(expr)));

        assertThat(loader.load(VERSION)).isSameAs(JoinAdjacencyIndex.empty());
        // 일시 실패가 TTL 동안 확장을 끄지 않는다 — 회복된 다음 read 는 인접을 갖는다.
        assertThat(loader.load(VERSION).neighbors("a")).containsExactly("b");
    }
}
