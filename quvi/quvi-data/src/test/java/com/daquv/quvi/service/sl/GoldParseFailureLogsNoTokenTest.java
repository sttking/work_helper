package com.daquv.quvi.service.sl;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import org.springframework.context.ApplicationEventPublisher;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.ExpressionCandidate;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchOutcome;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchResultItem;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader;
import com.daquv.quvi.service.universe.UniverseService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Eval Case 의 Gold SQL 을 읽지 못해도 그 SQL 의 어느 토큰도 텍스트 로그에 남지 않는다. 파서는
 * 멈춘 자리의 토큰을 메시지에 되풀이하고 그 토큰은 조건 값일 수 있으므로, 실패 줄에는 예외 종류와 길이만 남는다.
 * 그 사유는 결과의 error 로 호출자에게 돌아가므로, 그것을 받아 적는 라벨 loader 의 줄에도 같다.
 *
 * Rule: DM-I6
 */
@Isolated
class GoldParseFailureLogsNoTokenTest {

    /** 조건 값 뒤에 붙어 문장을 깨는 낱말 — 파서는 "'ZxqGold' 부터 읽지 못했다" 처럼 이 조각을 되풀이한다. */
    private static final String FRAGMENT = "ZxqGold";
    private static final String MALFORMED = "SELECT * FROM customers WHERE name = 'Kim' " + FRAGMENT + " " + FRAGMENT;

    private static final Long VERSION_ID = 42L;
    private static final Long UNIVERSE_ID = 907L;

    private final List<Logger> loggers = new ArrayList<>();
    private final List<Level> levelsBefore = new ArrayList<>();
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        appender = new ListAppender<>();
        appender.start();
        for (Class<?> type : List.of(ExpressionMatcher.class, ExpressionEvalCaseLabelLoader.class)) {
            Logger logger = (Logger) LoggerFactory.getLogger(type);
            loggers.add(logger);
            levelsBefore.add(logger.getLevel());
            logger.setLevel(Level.DEBUG);
            logger.addAppender(appender);
        }
    }

    @AfterEach
    void tearDown() {
        for (int i = 0; i < loggers.size(); i++) {
            loggers.get(i).detachAppender(appender);
            loggers.get(i).setLevel(levelsBefore.get(i));
        }
    }

    @Test
    void unreadableGoldSqlLogsNoToken() {
        ExpressionMatcher.MatchExpressionsResult outcome = ExpressionMatcher.match(
                MALFORMED, "postgres", List.of(new ExpressionCandidate(1, "SUM(amount)")));

        assertThat(outcome.error()).as("호출자에게 돌아가는 결과는 실패 사유를 싣는다").isNotBlank();
        List<String> lines = lines();
        assertThat(lines).as("읽지 못한 Gold SQL 의 실패 줄").anyMatch(line -> line.contains("sqlLength="));
        assertThat(lines).noneMatch(line -> line.contains(FRAGMENT));
    }

    @Test
    void labelLoaderLogsNoReasonOfUnreadableGoldSql() {
        // matcher 가 돌려준 사유가 gold SQL 의 조각을 싣는 상태 — loader 는 그 사유를 받아 적으면 안 된다.
        String reason = "gold sql parse failed: " + FRAGMENT;
        SemanticExpressionRepository expressionRepository = mock(SemanticExpressionRepository.class);
        EvalCaseRepository evalCaseRepository = mock(EvalCaseRepository.class);
        TextStoreService textStoreService = mock(TextStoreService.class);
        EvalCaseSqlAnalyzer analyzer = mock(EvalCaseSqlAnalyzer.class);
        LayerVersionRepository layerVersionRepository = mock(LayerVersionRepository.class);
        UniverseService universeService = mock(UniverseService.class);
        ExpressionEvalCaseLabelLoader loader = new ExpressionEvalCaseLabelLoader(expressionRepository,
                evalCaseRepository, textStoreService, analyzer, layerVersionRepository, universeService,
                mock(ApplicationEventPublisher.class));

        LayerVersion layerVersion = mock(LayerVersion.class);
        when(layerVersion.getVersionId()).thenReturn(VERSION_ID);
        when(layerVersion.getUniverseId()).thenReturn(UNIVERSE_ID);
        when(layerVersionRepository.findById(VERSION_ID)).thenReturn(Optional.of(layerVersion));
        when(universeService.defaultDbConnectionForUniverse(UNIVERSE_ID)).thenReturn(Optional.of(mock(DbSource.class)));
        when(universeService.dialectHintForUniverse(any())).thenReturn("postgres");
        SemanticExpression expression = SemanticExpression.builder().versionId(VERSION_ID).expr("SUM(amount)").build();
        expression.setExpressionId(101L);
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of(expression));
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID))
                .thenReturn(List.of(EvalCase.builder().id(1).build()));
        Map<String, String> fields = new HashMap<>();
        fields.put("goldSql", MALFORMED);
        fields.put("inputQuestion", "q1");
        when(textStoreService.readBatchMultiField(eq(TextStoreEntityType.EVAL_CASE), anyList(),
                eq(List.of("goldSql", "inputQuestion")))).thenReturn(Map.of("1", fields));
        when(analyzer.matchExpressionsBatchAsync(eq(VERSION_ID), anyList(), anyList(), eq("postgres")))
                .thenReturn(CompletableFuture.completedFuture(MatchExpressionsBatchOutcome.of(
                        List.of(new MatchExpressionsBatchResultItem(1L, List.of(), reason)))));

        // 전체 build 경로 — 실패한 evalCaseId 줄, 그리고 한 건 재계산 경로 — 실패 줄.
        Map<Long, ExpressionEvalCaseLabelLoader.GoldSqlFacts> facts = loader.loadGoldSqlFactsByEvalCaseId(VERSION_ID);
        loader.recomputeEvalCaseId(VERSION_ID, 1L, "q1", MALFORMED);

        assertThat(facts.get(1L).parseError()).as("사유는 facts 로 호출자에게 돌아간다").isEqualTo(reason);
        List<String> lines = lines();
        assertThat(lines).as("loader 의 실패 줄").anyMatch(line -> line.contains("errorLength="));
        assertThat(lines).noneMatch(line -> line.contains(FRAGMENT));
    }

    // 실패 줄의 본문과, 붙은 예외가 있으면 그 메시지 사슬까지 — 스택 트레이스도 로그 파일에 그대로 찍힌다.
    private List<String> lines() {
        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            lines.add(event.getFormattedMessage());
            for (IThrowableProxy t = event.getThrowableProxy(); t != null; t = t.getCause()) {
                lines.add(String.valueOf(t.getMessage()));
            }
        }
        return lines;
    }
}
