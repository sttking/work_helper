package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.daquv.quvi.service.sl.expr.ExpressionMatcher.ExpressionCandidate;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchItem;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchOutcome;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchResultItem;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;

/**
 * Purpose: invariant — <b>델타로 만든 라벨은 전량 재계산한 라벨과 같다.</b>
 *
 * <p>매칭은 {@code (expression body, gold SQL)} 의 순수 함수라, body 가 그대로면 그 결과도 그대로다.
 * 그 성질 위에서 바뀐 부분만 분석에 다시 묻는데, 무효화 축을 하나라도 빠뜨리면 <b>낡은 라벨이
 * 조용히 남는다</b> — 예외도 로그도 없고 검색 품질만 떨어진다. 그래서 등가를 여기서 잠근다.
 *
 * <p>두 축을 따로 잠근다: body 가 바뀌는 경우(merge 의 흔한 모양)와 gold SQL 이 바뀌는 경우.
 * 후자가 특히 중요한데, gold 지문을 body 캐시의 <i>키</i> 에 넣는 순진한 설계에서는 gold 하나만
 * 고쳐도 캐시가 통째로 빗나가면서 <b>테스트는 통과한다</b>(느릴 뿐 답은 맞으므로). 그래서 정확성
 * 뿐 아니라 <b>분석 호출 횟수</b>도 함께 본다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LabelDeltaEquivalenceTest {

    private static final Long VERSION_ID = 1L;
    private static final Long UNIVERSE = 909L;

    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private UniverseService universeService;
    @Mock private org.springframework.context.ApplicationEventPublisher eventPublisher;

    @InjectMocks private ExpressionEvalCaseLabelLoader loader;

    /** 지금 "DB 에 있는" 상태. 테스트가 이 두 map 을 바꿔 merge/gold 수정을 흉내낸다. */
    private final Map<Long, String> bodyByExpressionId = new LinkedHashMap<>();
    private final Map<Long, String> goldByEvalCaseId = new LinkedHashMap<>();

    /** 분석이 받은 (items, candidates) 크기 기록 — 델타가 실제로 줄였는지 보는 근거. */
    private final List<int[]> analyzeCalls = new ArrayList<>();

    @BeforeEach
    void setUp() {
        bodyByExpressionId.put(10L, "WHERE a = 1");
        bodyByExpressionId.put(11L, "WHERE b = 2");
        bodyByExpressionId.put(12L, "WHERE c = 3");
        goldByEvalCaseId.put(100L, "SELECT * FROM t WHERE a = 1");
        goldByEvalCaseId.put(101L, "SELECT * FROM t WHERE b = 2");
        goldByEvalCaseId.put(102L, "SELECT * FROM t WHERE a = 1 AND c = 3");

        // 엔티티는 mock 으로 세운다 — LayerVersion 은 setter 가 없는 불변 엔티티다.
        LayerVersion lv = org.mockito.Mockito.mock(LayerVersion.class);
        when(lv.getUniverseId()).thenReturn(UNIVERSE);
        when(lv.getUniverseId()).thenReturn(UNIVERSE);
        when(universeService.findSoleDbConnectionIdForUniverse(UNIVERSE)).thenReturn((long) UNIVERSE);
        when(layerVersionRepository.findById(VERSION_ID)).thenReturn(Optional.of(lv));
        // dbConnectionRepository 는 stub 하지 않는다 — Mockito 기본값이 Optional.empty() 라
        // dialect 가 기본값으로 떨어지고, 이 테스트는 dialect 에 의존하지 않는다.

        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenAnswer(inv -> bodyByExpressionId.entrySet().stream().map(e -> {
                    SemanticExpression x = org.mockito.Mockito.mock(SemanticExpression.class);
                    when(x.getExpressionId()).thenReturn(e.getKey());
                    when(x.getExpr()).thenReturn(e.getValue());
                    return x;
                }).toList());
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID))
                .thenAnswer(inv -> goldByEvalCaseId.keySet().stream().map(id -> {
                    EvalCase t = org.mockito.Mockito.mock(EvalCase.class);
                    when(t.getId()).thenReturn(id.intValue());   // 엔티티 id 는 Integer 다
                    return t;
                }).toList());
        when(textStoreService.readBatchMultiField(eq(TextStoreEntityType.EVAL_CASE), any(), any()))
                .thenAnswer(inv -> {
                    Map<String, Map<String, String>> out = new LinkedHashMap<>();
                    goldByEvalCaseId.forEach((id, sql) -> out.put(String.valueOf(id),
                            Map.of("goldSql", sql, "inputQuestion", "질문 " + id)));
                    return out;
                });

        // 매칭기 흉내 — 매칭 규칙은 "gold SQL 이 body 문자열을 포함한다".
        // dialect 는 DbSource 를 못 찾으면 null 이 온다 — anyString() 은 null 을 안 잡는다.
        when(evalCaseSqlAnalyzer.matchExpressionsBatchAsync(any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    List<MatchExpressionsBatchItem> items = inv.getArgument(1);
                    List<ExpressionCandidate> cands = inv.getArgument(2);
                    analyzeCalls.add(new int[]{items.size(), cands.size()});
                    List<MatchExpressionsBatchResultItem> results = new ArrayList<>();
                    for (MatchExpressionsBatchItem it : items) {
                        if (it.sql().contains("BROKEN")) {
                            results.add(new MatchExpressionsBatchResultItem(
                                    it.id(), List.of(), List.of(), "gold parse failed"));
                            continue;
                        }
                        List<Long> matched = new ArrayList<>();
                        for (ExpressionCandidate c : cands) {
                            if (it.sql().contains(c.expr().replace("WHERE ", ""))) matched.add(c.id());
                        }
                        results.add(new MatchExpressionsBatchResultItem(
                                it.id(), matched, List.of("t"), null));
                    }
                    return CompletableFuture.completedFuture(
                            MatchExpressionsBatchOutcome.of(results));
                });
    }

    private Map<Long, Set<Long>> buildLabels() {
        loader.invalidate(VERSION_ID);
        return new LinkedHashMap<>(loader.loadExpectedByEvalCaseId(VERSION_ID));
    }

    /** 캐시를 통째로 버린 상태에서의 결과 — 이 테스트의 oracle. */
    private Map<Long, Set<Long>> buildFromScratch() {
        loader.invalidateAll();
        return buildLabels();
    }

    @Test
    @DisplayName("expression 이 바뀌면 바뀐 body 만 다시 묻고, 라벨은 전량 재계산과 같다")
    void bodyChangeAsksOnlyForTheChangedBody() {
        buildLabels();                       // 첫 빌드 — 캐시 채움
        bodyByExpressionId.put(13L, "WHERE d = 4");   // merge 로 expression 하나 추가
        goldByEvalCaseId.put(102L, "SELECT * FROM t WHERE a = 1 AND c = 3 AND d = 4");
        // gold 도 하나 바뀐 상황을 같이 준다 — 두 축이 동시에 움직여도 맞아야 한다.

        analyzeCalls.clear();
        Map<Long, Set<Long>> delta = buildLabels();
        List<int[]> deltaCalls = new ArrayList<>(analyzeCalls);

        analyzeCalls.clear();
        Map<Long, Set<Long>> full = buildFromScratch();

        assertThat(delta).as("델타 라벨 == 전량 재계산 라벨").isEqualTo(full);
        // 새 body 1 개 × 전체 test 3 + 캐시된 body 3 개 × 바뀐 test 1 — 전량(3×3)보다 적어야 한다.
        int deltaPairs = deltaCalls.stream().mapToInt(c -> c[0] * c[1]).sum();
        int fullPairs = analyzeCalls.stream().mapToInt(c -> c[0] * c[1]).sum();
        assertThat(deltaPairs).as("델타가 비교한 (test, body) 쌍").isLessThan(fullPairs);
    }

    @Test
    @DisplayName("gold SQL 만 바뀌면 그 test 만 다시 묻는다 — 캐시가 통째로 무효화되지 않는다")
    void goldChangeInvalidatesOnlyThatTest() {
        buildLabels();
        goldByEvalCaseId.put(101L, "SELECT * FROM t WHERE c = 3");   // 101 의 gold 만 교체

        analyzeCalls.clear();
        Map<Long, Set<Long>> delta = buildLabels();
        assertThat(analyzeCalls).as("분석 호출").hasSize(1);
        assertThat(analyzeCalls.get(0)[0]).as("다시 물은 test 수").isEqualTo(1);

        analyzeCalls.clear();
        assertThat(delta).isEqualTo(buildFromScratch());
    }

    @Test
    @DisplayName("아무것도 안 바뀌면 분석을 아예 안 부른다")
    void unchangedInputAsksNothing() {
        buildLabels();
        analyzeCalls.clear();
        Map<Long, Set<Long>> again = buildLabels();

        assertThat(analyzeCalls).as("분석 호출 0 회여야 한다").isEmpty();
        analyzeCalls.clear();
        assertThat(again).isEqualTo(buildFromScratch());
    }

    /**
     * gold SQL 파싱에 실패한 test 는 라벨에서 <b>통째로 빠진다</b> — "매칭 0 건" 이 아니라 "잴 수
     * 없었다" 이고, 그래야 그 질문이 corpus 보강에도 안 들어간다.
     *
     * <p>델타에서 놓치기 쉬운 이유: 아무 body 도 안 걸린 test 는 결과 map 에 아예 안 들어오므로
     * "매칭 0 건" 으로 메워 줘야 하는데, 그 보정이 파싱 실패까지 같이 되살리면 규칙이 뒤집힌다.
     * 그때도 예외는 안 나고 검색 corpus 에 못 재는 질문이 섞여 들 뿐이다.
     */
    @Test
    @DisplayName("gold 파싱 실패 test 는 델타에서도 라벨에 안 들어온다")
    void goldParseFailureStaysOutOfLabelsAfterDelta() {
        goldByEvalCaseId.put(103L, "SELECT BROKEN FROM t");
        buildLabels();
        bodyByExpressionId.put(13L, "WHERE d = 4");   // 델타를 유발

        Map<Long, Set<Long>> delta = buildLabels();
        assertThat(delta).as("파싱 실패한 103 은 라벨에 없어야 한다").doesNotContainKey(103L);
        assertThat(delta).isEqualTo(buildFromScratch());
    }

    /**
     * body 를 <b>수정</b>하면 그 body 의 옛 매칭이 남으면 안 된다. 추가/삭제보다 놓치기 쉬운 축이라
     * 따로 잠근다 — 옛 키가 캐시에 남아 있어도 새 키로 다시 물어야 한다.
     */
    @Test
    @DisplayName("body 를 수정하면 옛 매칭이 남지 않는다")
    void editedBodyDoesNotKeepStaleMatches() {
        buildLabels();
        bodyByExpressionId.put(10L, "WHERE zzz = 9");   // 어떤 gold 와도 안 맞게 교체

        Map<Long, Set<Long>> delta = buildLabels();
        assertThat(delta.values()).as("10 번은 어디에도 매칭되면 안 된다")
                .allSatisfy(ids -> assertThat(ids).doesNotContain(10L));
        assertThat(delta).isEqualTo(buildFromScratch());
    }
}
