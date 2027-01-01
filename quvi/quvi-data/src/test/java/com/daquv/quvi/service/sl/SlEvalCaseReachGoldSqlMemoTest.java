package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 편집 뒤 Eval Case 도달 계산을 거듭 불러도 Gold SQL 한 문장은 문장·방언·Semantic Table 이름이 같은
 * 동안 한 번만 분석된다. 셋 중 하나가 바뀐 문장만 다시 분석되고, 닿는 Eval Case 는 다시 분석한 것과 같다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SlEvalCaseReachGoldSqlMemoTest {

    private static final String USER = "u1";

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    @Mock private SemanticLayerLoader loader;

    @InjectMocks
    private SlCascadeService service;

    private final SemanticTable orders = createTable(1L, "orders", "ORDERS");
    private final SemanticTable store = createTable(2L, "store", "STORE");
    private final SemanticColumn netAmount = createColumn(11L, 1L, "net_amount", "NET_AMOUNT");
    private final SemanticColumn amount = createColumn(12L, 1L, "amount", "AMOUNT");
    private final SemanticColumn storeId = createColumn(21L, 2L, "store_id", "STORE_ID");

    private final Map<String, String> gold = new HashMap<>(Map.of(
            "1", "SELECT SUM(o.NET_AMOUNT) FROM ORDERS o",
            "2", "SELECT SUM(o.AMOUNT) FROM ORDERS o",
            "3", "SELECT COUNT(s.STORE_ID) FROM STORE s"));

    private final AtomicInteger analyses = new AtomicInteger();

    @BeforeEach
    void version() {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(orders, store));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(eq(VERSION_ID), any()))
                .thenReturn(List.of(netAmount, amount, storeId));
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenReturn(List.of(1, 2, 3).stream()
                .map(id -> EvalCase.builder().id(id).displayNo(id).versionId(VERSION_ID).build())
                .toList());
        when(textStoreService.readBatch(eq(TextStoreEntityType.EVAL_CASE), anyList(), eq("goldSql")))
                .thenAnswer(inv -> Map.copyOf(gold));
        when(loader.loadSemanticLayer()).thenReturn(manifest("orders", "store"));

        // 호출마다 새 분석기 — 운영처럼 분석기 안의 것은 호출 사이에 남지 않는다.
        when(evalCaseSqlAnalyzer.createShared(eq(VERSION_ID), isNull(), eq(USER)))
                .thenAnswer(inv -> new CountingAnalysis(loader));
        when(evalCaseSqlAnalyzer.analyzeWith(eq(VERSION_ID), anyString(), any()))
                .thenAnswer(inv -> inv.<SqlAnalysisService>getArgument(2).analyze(inv.getArgument(1), false));
    }

    @Test
    @DisplayName("같은 Gold SQL 은 도달 계산을 거듭해도 한 번만 분석된다")
    void repeatedReachAnalyzesEachGoldSqlOnce() {
        assertThat(ids(service.testsReachingColumn(VERSION_ID, 11L, USER))).containsExactly(1);
        assertThat(analyses).hasValue(3);

        assertThat(ids(service.testsReachingTable(VERSION_ID, 1L, USER))).containsExactly(1, 2);
        assertThat(ids(service.testsReachingColumn(VERSION_ID, 21L, USER))).containsExactly(3);
        assertThat(analyses).hasValue(3);
    }

    @Test
    @DisplayName("Gold SQL 이 바뀐 Eval Case 만 다시 분석된다")
    void changedGoldSqlIsAnalyzedAgain() {
        service.testsReachingColumn(VERSION_ID, 11L, USER);
        gold.put("2", "SELECT SUM(o.NET_AMOUNT) FROM ORDERS o WHERE o.AMOUNT > 0");

        assertThat(ids(service.testsReachingColumn(VERSION_ID, 11L, USER))).containsExactly(1, 2);
        assertThat(analyses).hasValue(4);
    }

    @Test
    @DisplayName("Semantic Table 이름이 바뀌면 모든 Gold SQL 을 다시 분석한다 — 한정자 해소가 그 이름을 읽는다")
    void semanticTableNamesChangeAnalyzesAgain() {
        service.testsReachingColumn(VERSION_ID, 11L, USER);
        when(loader.loadSemanticLayer()).thenReturn(manifest("orders", "store", "region"));

        assertThat(ids(service.testsReachingColumn(VERSION_ID, 11L, USER))).containsExactly(1);
        assertThat(analyses).hasValue(6);
    }

    private static Map<String, Object> manifest(String... names) {
        return Map.of("semantic_tables", List.of(names).stream()
                .map(n -> Map.<String, Object>of("name", n, "node_relation", Map.of("alias", n.toUpperCase())))
                .toList());
    }

    private static List<Integer> ids(SlCascadeService.EvalCaseReach reach) {
        return reach.tests().stream().map(EvalCase::getId).toList();
    }

    private final class CountingAnalysis extends SqlAnalysisService {
        CountingAnalysis(SemanticLayerLoader loader) {
            super(loader, "postgres");
        }

        @Override
        public AnalyzeSqlResult analyze(String sql, boolean rewrite) {
            analyses.incrementAndGet();
            return super.analyze(sql, rewrite);
        }
    }
}
