package com.daquv.quvi.service.federation.federationsql;

import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService.ItemIndexEntry;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService.ItemMeta;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Purpose: incident — 2026-11-05: 보고서 Orchestrator 가 두 DB Source(A·B)를 합친 AskData 답으로
 * CreateDataEndpoint 를 부르자, 답의 조립 SQL 이 그 turn 에만 있는 적재 표를 읽어 매번 실패했고 에이전트는 같은 호출을 되풀이했다.
 * 그 답은 추출을 적재 이름의 CTE 로 앞에 둔 한 문장이 되고, 그 문장은 분할기에서 원래의 추출과 조립으로 다시 갈린다 — 조립 SQL
 * 은 한 글자도 바뀌지 않는다. 한 문장으로 쓸 수 없는 답은 까닭과 함께 거부된다.
 */
class SequenceComposerTest {

    private static final String WF = "wf-answer";
    private static final String USER = "data002";

    private static final String SALES = "SELECT 지점코드, SUM(매출액) AS 매출 FROM SALES_MONTHLY WHERE 기준월 = '202610'"
            + " GROUP BY 지점코드";
    private static final String ORDERS_BY_BRANCH = "SELECT 지점코드, COUNT(*) AS 주문수 FROM ORDERS"
            + " WHERE 주문월 = '202610' GROUP BY 지점코드";
    private static final String ASSEMBLY = "SELECT s.지점코드, s.매출, r.주문수 FROM federation_sales_monthly s"
            + " JOIN federation_orders r ON s.지점코드 = r.지점코드";

    private final Nl2sqlResultStorageService storage = mock(Nl2sqlResultStorageService.class);
    private final FederationQueryExecutor federation = mock(FederationQueryExecutor.class);
    private final SequenceComposer composer = new SequenceComposer(storage, federation);

    private final List<ItemIndexEntry> items = new ArrayList<>();
    private final Map<Integer, String> sql = new LinkedHashMap<>();
    private final Set<String> assemblyReads = new LinkedHashSet<>();

    @BeforeEach
    void setUp() {
        lenient().when(storage.readItemIndex(WF)).thenReturn(items);
        lenient().when(storage.readCanonicalSql(eq(WF), anyInt())).thenAnswer(inv -> sql.get(inv.<Integer>getArgument(1)));
        lenient().when(federation.analyzeAssembly(anyString(), any()))
                .thenAnswer(inv -> new FederationQueryExecutor.AssemblyPlan(assemblyReads, Map.of()));
    }

    private void extraction(int i, String loadName, String body) {
        items.add(new ItemIndexEntry(i, true, false, loadName, false, 10, 1L));
        sql.put(i, body);
    }

    private void assembly(int i, String body, String... reads) {
        items.add(new ItemIndexEntry(i, true, false, null, true, 3, 1L));
        sql.put(i, body);
        assemblyReads.addAll(List.of(reads));
    }

    private static final Set<String> MODELS = Set.of("sales_monthly", "orders");

    @Test
    @DisplayName("두 DB Source 를 합친 답은 추출을 CTE 로 앞에 둔 한 문장이 되고, 분할기에서 원래 문장들로 다시 갈린다")
    void federatedAnswerBecomesOneStatementThatSplitsBack() {
        extraction(0, "federation_sales_monthly", SALES + ";");
        extraction(1, "federation_orders", ORDERS_BY_BRANCH);
        assembly(2, ASSEMBLY, "federation_sales_monthly", "federation_orders");

        String one = composer.compose(WF, 2, USER).orElseThrow();

        StatementSplitter.Plan plan = StatementSplitter.split(one, MODELS).orElseThrow();
        assertThat(plan.fragments()).extracting(StatementSplitter.Fragment::name, StatementSplitter.Fragment::sql)
                .containsExactly(
                        tuple("federation_sales_monthly", SALES),
                        tuple("federation_orders", ORDERS_BY_BRANCH));
        assertThat(plan.assemblySql()).isEqualTo(ASSEMBLY);
    }

    @Test
    @DisplayName("조립이 WITH 로 시작하면 추출 CTE 뒤에 조립의 CTE 가 이어진다")
    void assemblyWithItsOwnCtesKeepsThem() {
        extraction(0, "federation_sales_monthly", SALES);
        extraction(1, "federation_orders", ORDERS_BY_BRANCH);
        String withCte = "WITH t AS (SELECT * FROM federation_sales_monthly) SELECT t.매출, r.주문수 FROM t"
                + " JOIN federation_orders r ON t.지점코드 = r.지점코드";
        assembly(2, withCte, "federation_sales_monthly", "federation_orders");

        StatementSplitter.Plan plan = StatementSplitter.split(composer.compose(WF, 2, USER).orElseThrow(), MODELS)
                .orElseThrow();

        assertThat(plan.fragments()).hasSize(2);
        assertThat(plan.assemblySql()).isEqualTo(withCte);
    }

    @Test
    @DisplayName("같은 이름으로 다시 적재했으면 조립보다 앞선 마지막 추출을 쓴다")
    void reloadedNameTakesTheLatestExtractionBeforeTheAssembly() {
        extraction(0, "federation_sales_monthly", "SELECT 1 AS 지점코드 FROM SALES_MONTHLY");
        extraction(1, "federation_sales_monthly", SALES);
        extraction(2, "federation_orders", ORDERS_BY_BRANCH);
        assembly(3, ASSEMBLY, "federation_sales_monthly", "federation_orders");

        String one = composer.compose(WF, 3, USER).orElseThrow();

        assertThat(StatementSplitter.split(one, MODELS).orElseThrow().fragments().get(0).sql()).isEqualTo(SALES);
    }

    @Test
    @DisplayName("적재 표를 읽지 않는 항목은 이미 혼자 도는 문장이라 그대로 둔다")
    void selfStandingItemIsLeftAsItIs() {
        extraction(0, "federation_sales_monthly", SALES);
        items.add(new ItemIndexEntry(1, true, false, null, false, 3, 1L));
        sql.put(1, SALES);

        assertThat(composer.compose(WF, 1, USER)).isEmpty();
    }

    @Test
    @DisplayName("조립이 읽는 표를 적재한 추출이 없으면 까닭과 함께 거부한다")
    void missingExtractionIsRefused() {
        extraction(0, "federation_sales_monthly", SALES);
        assembly(1, ASSEMBLY, "federation_sales_monthly", "federation_orders");

        assertThatThrownBy(() -> composer.compose(WF, 1, USER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("federation_orders");
    }

    @Test
    @DisplayName("첨부 표시가 남은 옛 turn 의 적재는 다시 읽어 올 곳이 없어 거부하고, 사라진 첨부 출처를 이름하지 않는다")
    void legacyAttachmentLoadIsRefused() {
        extraction(0, "federation_sales_monthly", SALES);
        extraction(1, "federation_orders", ORDERS_BY_BRANCH);
        assembly(2, ASSEMBLY, "federation_sales_monthly", "federation_orders");
        lenient().when(storage.readItemMeta(WF, 1)).thenReturn(new ItemMeta("federation_orders", 1L,
                false, null, 10, false, null, null, null, null, null, true));

        assertThatThrownBy(() -> composer.compose(WF, 2, USER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("다시 읽어 올 곳이 없습니다")
                .hasMessageNotContaining("첨부");
    }

    @Test
    @DisplayName("Document Index 에서 온 적재는 '추출 없음'이 아니라 다시 읽어 올 곳이 없다는 까닭으로 거부한다")
    void documentIndexLoadIsRefusedWithItsReason() {
        extraction(0, "federation_sales_monthly", SALES);
        items.add(new ItemIndexEntry(1, true, true, "federation_orders", false, 10, 1L));
        sql.put(1, ORDERS_BY_BRANCH);
        assembly(2, ASSEMBLY, "federation_sales_monthly", "federation_orders");

        assertThatThrownBy(() -> composer.compose(WF, 2, USER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Document Index");
    }

    // 2026-11-05 테스트다큐브 #2859: 앞 항목이 LINEAR_FIT 으로 실은 표를 다음 조립이 이름으로 읽자 "추출 없음"으로 거부됐다.
    @Test
    @DisplayName("앞 항목의 fit 함수가 계산한 표를 이름으로 읽는 조립은 fit 까닭으로 거부한다")
    void readingAnEarlierFitTableIsRefusedAsFit() {
        extraction(0, "federation_sales_monthly", SALES);
        assembly(1, "SELECT term, estimate FROM LINEAR_FIT(federation_sales_monthly, y => 매출, x => 지점코드)");
        assembly(2, "SELECT term, estimate FROM linear_fit_2 WHERE term <> '(intercept)'", "linear_fit_2");

        assertThatThrownBy(() -> composer.compose(WF, 2, USER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fit 함수");
    }
}
