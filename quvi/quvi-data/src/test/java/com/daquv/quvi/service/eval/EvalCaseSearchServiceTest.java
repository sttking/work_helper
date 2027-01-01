package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.ClassifyAxis;
import com.daquv.quvi.dto.eval.EvalCaseClassifyResponse;
import com.daquv.quvi.dto.eval.EvalCaseListResponse;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.dto.eval.EvalCaseSearch;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 어느 Eval Case 가 검색·좁히기에 드는지는 quvi-data 가 한 곳에서 푼다. 화면 목록과 거른 파일 내보내기는 같은 답을 받고,
 * 좁히기(분류 묶음·이 Branch 가 바꾼 묶음·Semantic Column·고른 run)는 낱값으로만 와서 데이터 크기만큼 늘어나는 id 목록을 주소에 싣지 않는다.
 * 검색어는 공백으로 쪼갠 토큰의 AND, 번호(evalCaseIds·검색어의 #번호)는 화면에 보이는 번호로만 맞춘다.
 *
 * Rule: TI-A17, TI-C11, UX-I23
 */
class EvalCaseSearchServiceTest {

    private static final Long UNIVERSE = 7L;
    private static final Long VERSION = 70L;

    private final EvalCaseClassificationService classification = mock(EvalCaseClassificationService.class);
    private final EvalCaseImpactService impact = mock(EvalCaseImpactService.class);
    private final EvalRunComparisonService comparison = mock(EvalRunComparisonService.class);
    private final EvalCaseSearchService service = new EvalCaseSearchService(classification, impact, comparison);

    private static EvalCaseItem item(int id, Integer displayNo, String question, String goldSql) {
        return EvalCaseItem.builder().id(id).displayNo(displayNo).inputQuestion(question).goldSql(goldSql).build();
    }

    private static EvalCaseSearch search(String... pairs) {
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        for (int i = 0; i < pairs.length; i += 2) params.add(pairs[i], pairs[i + 1]);
        return EvalCaseSearch.of(params);
    }

    private List<Integer> ids(List<EvalCaseItem> items, String... pairs) {
        EvalCaseListResponse list = new EvalCaseListResponse(UNIVERSE, items, null, VERSION, true);
        return service.search(list, search(pairs)).getTests().stream().map(EvalCaseItem::getId).toList();
    }

    // ── 검색어 ──

    @Test
    void 검색_대상을_고르지_않으면_질문만_본다() {
        List<EvalCaseItem> items = List.of(
                item(1, 1, "x", "SELECT user"), item(2, 2, "user", "SELECT 1"));

        assertThat(ids(items, "q", "user")).containsExactly(2);
    }

    @Test
    void 검색_대상은_질문_Gold_SQL_둘_중_하나다() {
        List<EvalCaseItem> items = List.of(
                item(1, 1, "Show USERS", "SELECT name FROM customers"),
                item(2, 2, "List orders", "SELECT user FROM orders"),
                item(3, 3, "Active sessions", "SELECT 1"));

        assertThat(ids(items, "q", "user", "searchIn", "question")).containsExactly(1);
        assertThat(ids(items, "q", "user", "searchIn", "sql")).containsExactly(2);
        assertThat(ids(items, "q", "USER", "searchIn", "both")).containsExactlyInAnyOrder(1, 2);
    }

    @Test
    void 토큰은_순서와_공백_개수에_기대지_않는_AND_다() {
        List<EvalCaseItem> items = List.of(
                item(1, 1, "합계 매출", "SELECT 1"), item(2, 2, "매출  합계", "SELECT 1"), item(3, 3, "매출만", "SELECT 1"));

        assertThat(ids(items, "q", "  매출   합계 ", "searchIn", "question")).containsExactlyInAnyOrder(1, 2);
    }

    @Test
    void 양쪽_검색에서도_토큰은_한_칸에_모두_들어야_한다() {
        List<EvalCaseItem> items = List.of(
                item(1, 1, "매출 조회", "SELECT 1"), item(2, 2, "매출", "SELECT 합계"), item(3, 3, "x", "SELECT 매출 합계"));

        assertThat(ids(items, "q", "매출 합계", "searchIn", "both")).containsExactly(3);
    }

    @Test
    void SQL_의_줄바꿈과_들여쓰기는_한_칸으로_본다() {
        List<EvalCaseItem> items = List.of(item(1, 1, "q", "SELECT a\n    FROM b"), item(2, 2, "q", "SELECT c FROM d"));

        assertThat(ids(items, "q", "select a from b", "searchIn", "sql")).containsExactly(1);
    }

    @Test
    void 자모_분리형_검색어도_완성형_질문을_찾는다() {
        List<EvalCaseItem> items = List.of(item(1, 1, "월별 매출", "SELECT 1"));

        assertThat(ids(items, "q", Normalizer.normalize("매출", Normalizer.Form.NFD))).containsExactly(1);
    }

    @Test
    void 조건이_없거나_빈칸뿐이면_전부다() {
        List<EvalCaseItem> items = List.of(item(1, 1, "a", "b"), item(2, 2, "c", "d"));

        assertThat(ids(items)).containsExactly(1, 2);
        assertThat(ids(items, "q", " \t ")).containsExactly(1, 2);
    }

    // ── 번호 ──

    @Test
    void 검색어의_번호와_글자는_AND_이고_순서는_상관없다() {
        List<EvalCaseItem> items = List.of(
                item(1001, 1, "월별 매출", "x"), item(1002, 2, "주문 수", "x"),
                item(1003, 3, "분기 매출", "x"), item(1004, 4, "연 매출", "x"));

        assertThat(ids(items, "q", "#1-3 매출")).containsExactly(1001, 1003);
        assertThat(ids(items, "q", "매출 #1-3")).containsExactly(1001, 1003);
    }

    @Test
    void 번호의_목록_구간_공백은_한_조건이다() {
        List<EvalCaseItem> items = List.of(
                item(1, 1, "a", "x"), item(2, 2, "b", "x"), item(3, 3, "c", "x"), item(4, 4, "d", "x"), item(5, 5, "e", "x"));

        assertThat(ids(items, "q", "#1, 3-4")).containsExactly(1, 3, 4);
    }

    @Test
    void 낱말_가운데의_샵은_번호가_아니라_글자다() {
        List<EvalCaseItem> items = List.of(item(1, 1, "C#3 문법", "x"), item(2, 2, "다른 질문", "x"));

        assertThat(ids(items, "q", "c#3", "searchIn", "question")).containsExactly(1);
    }

    @Test
    void 번호_필터와_검색어의_번호는_교집합이다() {
        List<EvalCaseItem> items = List.of(item(1, 1, "a", "x"), item(2, 2, "b", "x"), item(3, 3, "c", "x"));

        assertThat(ids(items, "q", "#2-3", "evalCaseIds", "1-2")).containsExactly(2);
        assertThat(ids(items, "q", "b", "evalCaseIds", "1-3")).containsExactly(2);
    }

    @Test
    void 번호는_화면의_번호로만_맞추고_DB_id_로_맞추지_않는다() {
        List<EvalCaseItem> items = List.of(item(15, 2, "a", "s"), item(2, 15, "b", "s"));

        assertThat(ids(items, "evalCaseIds", "15")).containsExactly(2);
        assertThat(ids(items, "q", "#15")).containsExactly(2);
    }

    @Test
    void 검색어의_번호_전체가_한_상한을_나눠_쓴다() {
        List<EvalCaseItem> items = List.of(item(1, 5, "a", "x"), item(2, 150_000, "b", "x"));

        assertThat(ids(items, "q", "#1-100000 #100001-200000")).containsExactly(1);
    }

    @Test
    void 번호_표기는_틀린_토큰을_건너뛰고_구간을_바로잡는다() {
        assertThat(EvalCaseSearchService.parseNumbers(null)).isEmpty();
        assertThat(EvalCaseSearchService.parseNumbers("   ")).isEmpty();
        assertThat(EvalCaseSearchService.parseNumbers("7-3")).containsExactlyInAnyOrder(3, 4, 5, 6, 7);
        assertThat(EvalCaseSearchService.parseNumbers("abc, 5, x-y, 12-14, 30"))
                .containsExactlyInAnyOrder(5, 12, 13, 14, 30);
        // 상한(100_000)보다 넓은 구간 하나는 통째로 건너뛰고 다른 토큰은 산다
        assertThat(EvalCaseSearchService.parseNumbers("1-100001, 5")).containsExactly(5);
    }

    @Test
    void 번호_상한은_토큰마다가_아니라_합계에_건다() {
        StringJoiner raw = new StringJoiner(",");
        for (int i = 0; i < 600; i++) raw.add((i * 100_000 + 1) + "-" + ((i + 1) * 100_000));

        Set<Integer> numbers = EvalCaseSearchService.parseNumbers(raw.toString());

        assertThat(numbers).hasSize(100_000).contains(1, 100_000).doesNotContain(100_001);
    }

    @Test
    @Timeout(10)
    void int_최댓값에서_끝나는_구간도_끝난다() {
        assertThat(EvalCaseSearchService.parseNumbers("2147483646-2147483647"))
                .containsExactlyInAnyOrder(Integer.MAX_VALUE - 1, Integer.MAX_VALUE);
    }

    // ── 좁히기 ──

    private final List<EvalCaseItem> four = List.of(
            item(101, 1, "a", "x"), item(102, 2, "b", "x"), item(103, 3, "c", "x"), item(104, 4, "d", "x"));

    private void classifies(ClassifyAxis axis, Map<Integer, String> keyOf) {
        when(classification.classify(UNIVERSE, VERSION, axis))
                .thenReturn(EvalCaseClassifyResponse.builder().axis(axis).versionId(VERSION).evalCaseIdToGroupKey(keyOf).build());
    }

    private static EvalRunCaseComparisonDto.Row row(Integer viewEvalCaseId, boolean ranInThisRun) {
        return EvalRunCaseComparisonDto.Row.builder().viewEvalCaseId(viewEvalCaseId)
                .now(ranInThisRun ? EvalRunCaseComparisonDto.Side.builder().runId(9L).build() : null)
                .before(EvalRunCaseComparisonDto.Side.builder().runId(8L).build())
                .build();
    }

    @Test
    void 묶음_키의_쉼표는_쪼개지지_않고_고른_묶음의_합집합이_든다() {
        classifies(ClassifyAxis.HETEROGENEOUS,
                Map.of(101, "orders,stores", 102, "orders", 103, "stores", 104, "unclassified"));

        EvalCaseSearch picked = search("group", "orders,stores", "group", "unclassified");

        assertThat(picked.groups()).containsExactly("orders,stores", "unclassified");
        assertThat(ids(four, "group", "orders,stores", "group", "unclassified")).containsExactlyInAnyOrder(101, 104);
    }

    @Test
    void 축은_화면의_이름으로_고른다() {
        classifies(ClassifyAxis.FEATURE_COVERAGE, Map.of(101, "k1", 102, "k2"));

        assertThat(ids(four, "by", "coverage", "group", "k2")).containsExactly(102);
    }

    @Test
    void 바뀐_묶음과_Semantic_Column_은_영향_Eval_Case_로_좁힌다() {
        classifies(ClassifyAxis.HETEROGENEOUS, Map.of(101, "orders", 102, "orders", 103, "stores", 104, "unclassified"));
        when(impact.reachOfBranchChange(VERSION))
                .thenReturn(new EvalCaseImpactService.Reach(List.of("stores"), List.of(101, 103, 999)));
        when(impact.reachOfColumn(VERSION, "orders", "amount"))
                .thenReturn(new EvalCaseImpactService.Reach(List.of("orders.amount"), List.of(101, 102)));

        assertThat(ids(four, "changed", "1")).containsExactlyInAnyOrder(101, 103);
        assertThat(ids(four, "table", "orders", "column", "amount")).containsExactlyInAnyOrder(101, 102);
        assertThat(ids(four, "group", "orders", "changed", "1", "table", "orders", "column", "amount"))
                .containsExactly(101);
    }

    @Test
    void 바뀐_것이_없으면_아무것도_들지_않는다() {
        when(impact.reachOfBranchChange(VERSION)).thenReturn(new EvalCaseImpactService.Reach(List.of(), List.of()));

        assertThat(ids(four, "changed", "1")).isEmpty();
    }

    @Test
    void 고른_run_은_낱값_하나로_오고_그_run_이_낸_Eval_Case_만_든다() {
        EvalRunCaseComparisonDto runCases = EvalRunCaseComparisonDto.builder()
                .rows(Arrays.asList(row(102, true), row(104, true), row(999, true), row(103, false), row(null, true)))
                .build();
        when(comparison.compareCases(eq(9L), isNull(), isNull(), eq(VERSION))).thenReturn(runCases);

        assertThat(search("run", "9").run()).isEqualTo(9L);
        // 기준 run 에만 결과가 있는 Eval Case(103)는 고른 run 이 낸 것이 아니다
        assertThat(ids(four, "run", "9")).containsExactlyInAnyOrder(102, 104);
    }

    @Test
    void 좁히지_않는_조건은_다른_판정을_부르지_않고_거르지_않는다() {
        when(classification.classify(any(), any(), any())).thenThrow(new AssertionError("classified"));

        assertThat(ids(four, "run", "abc")).containsExactly(101, 102, 103, 104);
        assertThat(ids(four, "by", "none", "group", "a", "changed", "1")).containsExactly(101, 102, 103, 104);
        assertThat(ids(four, "table", "orders")).containsExactly(101, 102, 103, 104);
    }

    @Test
    void 좁히기와_검색어는_AND_다() {
        classifies(ClassifyAxis.HETEROGENEOUS, Map.of(101, "orders", 102, "orders", 103, "stores"));
        List<EvalCaseItem> items = List.of(
                item(101, 1, "매출", "x"), item(102, 2, "인원", "x"), item(103, 3, "매출", "x"));

        assertThat(ids(items, "group", "orders", "q", "매출")).containsExactly(101);
    }
}
