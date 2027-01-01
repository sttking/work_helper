package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalCaseToolLimitRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader;
import com.daquv.quvi.service.sql.analyze.ExpressionRejection;
import com.daquv.quvi.service.sql.analyze.SemanticRewrite;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.universe.UniverseService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — source 를 걸치는 Gold 는 저장할 때 조각마다 제 source 의 방언으로 EXPRESSION 호출을 펴고, 나눠 돌 문장이
 * 아니면 문장 전체를 한 방언으로 읽던 예전 경로 그대로다. 문장 전체를 한 방언으로 읽으면 다른 source 의 조각에 쓴 본문이 그
 * 방언의 문법에 맞지 않아 부를 수 없는 모양으로 거절된다. Semantic Layer 가져오기의 Eval Case 도 같다.
 *
 * Rule: SL-I28
 */
class GoldSqlCallsAreExpandedPerSourceTest {

    private static final Long VERSION = 7L;
    private static final String GOLD = "WITH wx AS (SELECT EXPRESSION('city') FROM readings) SELECT COUNT(*) FROM wx";

    private final TextStoreService textStore = mock(TextStoreService.class);
    private final FederationSqlRunner runner = mock(FederationSqlRunner.class);
    private final SqlAnalysisService wholeStatementClient = mock(SqlAnalysisService.class);
    private final SqlAnalysisService clickhouseClient = mock(SqlAnalysisService.class);
    private final EvalCaseRepository importedCases = mock(EvalCaseRepository.class);
    private EvalCrudService service;
    private EvalCasePortabilityService portability;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        EvalCaseSqlAnalyzer analyzer = mock(EvalCaseSqlAnalyzer.class);
        when(analyzer.createShared(VERSION)).thenReturn(wholeStatementClient);
        when(wholeStatementClient.inDialect("clickhouse")).thenReturn(clickhouseClient);
        ObjectProvider<FederationSqlRunner> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(runner);
        EvalCaseVersionService versions = mock(EvalCaseVersionService.class);
        EvalCase row = mock(EvalCase.class);
        when(row.getId()).thenReturn(1);
        when(row.getVersionId()).thenReturn(VERSION);
        when(row.getUniverseId()).thenReturn(3L);
        // 저장된 실행 좌표가 없는 행이다 — mock 은 Long 에 0L 을 돌려주므로 비워 두지 않으면 binding 0 을 지목한 것이 된다.
        when(row.getTurn0GoldSourceId()).thenReturn(null);
        when(versions.requireWritableCase(1)).thenReturn(row);
        service = new EvalCrudService(mock(EvalCaseRepository.class), mock(EvalCaseToolLimitRepository.class), textStore,
                mock(ExpressionEvalCaseLabelLoader.class), mock(UniverseService.class), mock(SettingService.class),
                versions, null, analyzer, provider);
        when(importedCases.saveAll(any())).thenAnswer(call -> call.getArgument(0));
        portability = new EvalCasePortabilityService(importedCases, mock(EvalCaseToolLimitRepository.class), textStore,
                versions, analyzer, provider, new ObjectMapper());
    }

    @Test
    void eachFragmentIsExpandedInItsOwnSourcesDialectAndTheWholeStatementIsNotReadInOne() {
        when(runner.rewriteFragments(eq(GOLD), eq(VERSION), any())).thenAnswer(call -> {
            BiFunction<String, String, String> rewrite = call.getArgument(2);
            return Optional.of(GOLD.replace("SELECT EXPRESSION('city') FROM readings",
                    rewrite.apply("SELECT EXPRESSION('city') FROM readings", "clickhouse")));
        });
        when(clickhouseClient.expandExpressionCalls("SELECT EXPRESSION('city') FROM readings"))
                .thenReturn(new SemanticRewrite.Result("SELECT CASE WHEN a = 1 THEN 'x' END FROM readings", List.of()));

        service.updateEvalCase(1, request(GOLD));

        verify(textStore).write(TextStoreEntityType.EVAL_CASE, "1", EvalCrudService.FIELD_GOLD_SQL,
                "WITH wx AS (SELECT CASE WHEN a = 1 THEN 'x' END FROM readings) SELECT COUNT(*) FROM wx");
        verify(wholeStatementClient, never()).expandExpressionCalls(anyString());
    }

    @Test
    void aFragmentWhoseCallCannotBeExpandedRefusesTheSave() {
        when(runner.rewriteFragments(eq(GOLD), eq(VERSION), any())).thenAnswer(call -> {
            BiFunction<String, String, String> rewrite = call.getArgument(2);
            return Optional.of(rewrite.apply("SELECT EXPRESSION('city') FROM readings", "clickhouse"));
        });
        when(clickhouseClient.expandExpressionCalls(anyString())).thenReturn(new SemanticRewrite.Result(
                "SELECT EXPRESSION('city') FROM readings", List.of(), new ExpressionRejection("X", "펼 수 없다")));

        assertThatThrownBy(() -> service.updateEvalCase(1, request(GOLD)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("펼 수 없다");
    }

    @Test
    void aStatementThatIsNotSplitKeepsTheWholeStatementPath() {
        when(runner.rewriteFragments(anyString(), anyLong(), any())).thenReturn(Optional.empty());
        when(wholeStatementClient.expandExpressionCalls(GOLD))
                .thenReturn(new SemanticRewrite.Result("SELECT 1", List.of()));

        service.updateEvalCase(1, request(GOLD));

        verify(textStore).write(TextStoreEntityType.EVAL_CASE, "1", EvalCrudService.FIELD_GOLD_SQL, "SELECT 1");
        verify(clickhouseClient, never()).expandExpressionCalls(anyString());
    }

    @Test
    void importedGoldIsExpandedFragmentByFragmentInEveryPlaceItIsWritten() {
        when(runner.rewriteFragments(eq(GOLD), eq(VERSION), any())).thenAnswer(call -> {
            BiFunction<String, String, String> rewrite = call.getArgument(2);
            return Optional.of(GOLD.replace("SELECT EXPRESSION('city') FROM readings",
                    rewrite.apply("SELECT EXPRESSION('city') FROM readings", "clickhouse")));
        });
        when(clickhouseClient.expandExpressionCalls("SELECT EXPRESSION('city') FROM readings"))
                .thenReturn(new SemanticRewrite.Result("SELECT town FROM readings", List.of()));
        // 문장 전체를 한 방언으로 읽으면 거절된다.
        when(wholeStatementClient.expandExpressionCalls(anyString())).thenReturn(new SemanticRewrite.Result(
                GOLD, List.of(), new ExpressionRejection("X", "펼 수 없다")));

        EvalCasePortabilityService.ImportResult result = portability.importCases(3L, VERSION, List.of(Map.of(
                "inputQuestion", "도시별 건수",
                "goldSql", GOLD,
                EvalCrudService.FIELD_FOLLOW_UP_TURNS, List.of(Map.of("question", "그중 첫 건", "goldSql", GOLD)),
                EvalCrudService.FIELD_ALT_GOLD_SQLS, List.of(Map.of("sql", GOLD, "reason", "도시 기준")))), Map.of(), true);

        assertThat(result.warnings()).isEmpty();
        assertThat(result.added()).isEqualTo(1);
        ArgumentCaptor<Map<String, String>> texts = ArgumentCaptor.captor();
        verify(textStore).insertBatchFields(eq(TextStoreEntityType.EVAL_CASE), anyString(), texts.capture());
        for (String field : List.of(EvalCrudService.FIELD_GOLD_SQL, EvalCrudService.FIELD_FOLLOW_UP_TURNS,
                EvalCrudService.FIELD_ALT_GOLD_SQLS)) {
            assertThat(texts.getValue().get(field)).as(field)
                    .contains("WITH wx AS (SELECT town FROM readings) SELECT COUNT(*) FROM wx").doesNotContain("EXPRESSION(");
        }
    }

    @Test
    void anImportedItemWhoseFragmentCannotBeExpandedIsSkippedAloneWithTheReason() {
        when(runner.rewriteFragments(eq(GOLD), eq(VERSION), any())).thenAnswer(call -> {
            BiFunction<String, String, String> rewrite = call.getArgument(2);
            return Optional.of(rewrite.apply("SELECT EXPRESSION('city') FROM readings", "clickhouse"));
        });
        when(clickhouseClient.expandExpressionCalls(anyString())).thenReturn(new SemanticRewrite.Result(
                "SELECT EXPRESSION('city') FROM readings", List.of(), new ExpressionRejection("X", "펼 수 없다")));

        EvalCasePortabilityService.ImportResult result = portability.importCases(3L, VERSION, List.of(
                Map.of("inputQuestion", "도시별 건수", "goldSql", GOLD),
                Map.of("inputQuestion", "전체 건수", "goldSql", "SELECT 1")), Map.of(), true);

        assertThat(result.added()).isEqualTo(1);
        assertThat(result.warnings()).singleElement().asString()
                .contains("1번째 항목: Gold SQL 의 펼 수 없다").contains("도시별 건수");
    }

    private static EvalCaseRequest request(String goldSql) {
        EvalCaseRequest r = new EvalCaseRequest();
        r.setInputQuestion("도시별 건수");
        r.setGoldSql(goldSql);
        return r;
    }
}
