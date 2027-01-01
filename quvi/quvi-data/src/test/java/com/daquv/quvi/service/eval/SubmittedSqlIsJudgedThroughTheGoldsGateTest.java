package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalComparisonOptions;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.ExecutionUniverseResolver;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.StatementTargetResolver;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — an SQL an outside agent submits for a case runs through the same gate as the case's Gold: the
 * case's Eval Profile shapes both sides, a statement that is not read-only is refused before it reaches the database,
 * and the two results are compared like any result. The verdict is the Result axis alone: Time and Trajectory stay
 * unmeasured. No SQL at all is a failure with its own reason, and a submitted SQL is recorded as the agent wrote it
 * whether or not it ran.
 *
 * Rule: TI-I101, TI-A31, SE-I46
 */
class SubmittedSqlIsJudgedThroughTheGoldsGateTest {

    private static final String USER = "u-1";
    private static final String GOLD = "SELECT amt FROM sales";
    private static final String ANSWER = "SELECT amt FROM sales ORDER BY amt";
    private static final String WRONG_ANSWER = "SELECT amt + 1 AS amt FROM sales";
    private static final RequestAttributes RUNNER = RequestAttributes.of(Map.of("dept", "RUNNER"));
    private static final RequestAttributes PROFILE = RequestAttributes.of(Map.of("dept", List.of("A", "B")));

    private final SqlExecutor sqlExecutor = mock(SqlExecutor.class);
    private final TextStoreService textStoreService = mock(TextStoreService.class);
    private final AccessShaper accessShaper = mock(AccessShaper.class);
    private final Map<String, RequestAttributes> shapedWith = new HashMap<>();
    private EvalComparisonService service;
    private EvalCase test;

    @BeforeEach
    void setUp() {
        SqlServiceFactory sqlServiceFactory = mock(SqlServiceFactory.class);
        SlVersionService slVersionService = mock(SlVersionService.class);
        SemanticService semanticService = mock(SemanticService.class);
        DbSourceRepository dbSources = mock(DbSourceRepository.class);
        UniverseService universeService = mock(UniverseService.class);
        DbSource db = mock(DbSource.class);
        lenient().when(db.getId()).thenReturn(1L);
        lenient().when(db.resolveDialect()).thenReturn("postgres");
        lenient().when(dbSources.findById(1L)).thenReturn(Optional.of(db));
        lenient().when(universeService.defaultDbConnectionForUniverse(any())).thenReturn(Optional.of(db));
        LayerVersion main = mock(LayerVersion.class);
        lenient().when(main.getVersionId()).thenReturn(7L);
        lenient().when(slVersionService.findMainVersionForUniverse(any())).thenReturn(Optional.of(main));
        lenient().when(sqlServiceFactory.createAccessShaper(eq("postgres"), any(SemanticLayerLoader.class)))
                .thenReturn(accessShaper);
        lenient().when(sqlServiceFactory.createSqlAnalysis(eq("postgres"), any()))
                .thenReturn(new SqlAnalysisService(null, "postgres"));
        SqlSourceRouter sourceRouter = mock(SqlSourceRouter.class);
        lenient().when(sourceRouter.route(any(), any(), any())).thenReturn(new SqlSourceRouter.Route(null, List.of(), null));
        SemanticSqlGateway gateway = new SemanticSqlGateway(sqlServiceFactory, slVersionService, semanticService,
                mock(ExecutionUniverseResolver.class), sourceRouter,
                new StatementTargetResolver(mock(UniverseService.class), null, null),
                AccessShapingFixtures.sameSource(sqlServiceFactory, slVersionService, semanticService,
                        mock(ExecutionUniverseResolver.class)), null);
        service = EvalComparisonServiceFixtures.over(sqlExecutor, textStoreService,
                mock(ReverseCodeMappingApplier.class), gateway,
                slVersionService, universeService).build();
        test = EvalCase.builder().build();
        test.setId(100);

        lenient().when(textStoreService.read(TextStoreEntityType.EVAL_CASE, "100", "goldSql")).thenReturn(GOLD);
        lenient().when(accessShaper.applyAccessRules(anyString(), any(), any())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            shapedWith.put(sql, inv.getArgument(1));
            return ShapeResult.shaped(sql + " WHERE dept IN ('A','B')", List.of(), List.of());
        });
        lenient().when(sqlExecutor.execute(eq(ExecutableSqlFixtures.of(GOLD + " WHERE dept IN ('A','B')")), any(), any(),
                any(), any())).thenReturn(rows(10, 20));
        lenient().when(sqlExecutor.execute(eq(ExecutableSqlFixtures.of(ANSWER + " WHERE dept IN ('A','B')")), any(),
                any(), any(), any())).thenReturn(rows(10, 20));
        lenient().when(sqlExecutor.execute(eq(ExecutableSqlFixtures.of(WRONG_ANSWER + " WHERE dept IN ('A','B')")),
                any(), any(), any(), any())).thenReturn(rows(11, 21));
        RequestAttributeContext.set(RUNNER);
    }

    @AfterEach
    void clearThread() {
        RequestAttributeContext.clear();
    }

    @Test
    void anAnswerWithTheGoldsRowsPasses_andTheProfileShapesBothSides() {
        EvalComparisonResult r = service.compareSubmittedSql(test, USER, profiled(), ANSWER, 1_200L);

        assertThat(r.getResultVerdict()).isEqualTo(Verdict.PASS);
        assertThat(r.getOverallPassed()).isTrue();
        assertThat(shapedWith.get(GOLD).values("dept")).containsExactly("A", "B");
        assertThat(shapedWith.get(ANSWER).values("dept")).containsExactly("A", "B");
        assertThat(r.getPredSql()).isEqualTo(ANSWER);
        assertThat(r.getNl2sqlTimeMs()).isEqualTo(1_200L);
    }

    @Test
    void withoutAProfileBothSidesAreShapedWithTheCallersAttributes() {
        service.compareSubmittedSql(test, USER, EvalComparisonOptions.builder().versionId(7L).build(), ANSWER, null);

        assertThat(shapedWith.get(GOLD).values("dept")).containsExactly("RUNNER");
        assertThat(shapedWith.get(ANSWER).values("dept")).containsExactly("RUNNER");
    }

    @Test
    void anAnswerWithOtherRowsFails_onTheResultAxisAlone() {
        EvalComparisonResult r = service.compareSubmittedSql(test, USER, profiled(), WRONG_ANSWER, null);

        assertThat(r.getResultVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(r.getOverallPassed()).isFalse();
        assertThat(r.getTimePassed()).isNull();
        assertThat(r.getTrajectoryPassed()).isNull();
        assertThat(r.getTimeFailReason()).isNull();
        assertThat(r.getTrajectoryFailReason()).isNull();
    }

    @Test
    void timeAndTrajectoryStayUnmeasuredEvenWhenTheCaseSetsLimits() {
        test.setMaxNl2sqlTimeMs(1L);
        test.setMaxTotalToolCalls(0);

        EvalComparisonResult r = service.compareSubmittedSql(test, USER, profiled(), ANSWER, 60_000L);

        assertThat(r.getOverallPassed()).isTrue();
        assertThat(r.getTimePassed()).isNull();
        assertThat(r.getTrajectoryPassed()).isNull();
    }

    @Test
    void aStatementThatWritesIsRefusedBeforeTheDatabase_andFails() {
        String delete = "DELETE FROM sales";

        EvalComparisonResult r = service.compareSubmittedSql(test, USER, profiled(), delete, null);

        assertThat(r.getResultVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(r.getResultFailReason()).startsWith("The submitted SQL did not run");
        verify(sqlExecutor, never()).execute(eq(ExecutableSqlFixtures.of(delete)), any(), any(), any(), any());
        assertThat(r.getPredSql()).isEqualTo(delete);
        assertThat(r.getPredUnshapedSql()).isNull();
    }

    @Test
    void anAnswerTheDatabaseRefusesKeepsItsSql_withoutAnExecutedStatement() {
        when(sqlExecutor.execute(eq(ExecutableSqlFixtures.of(ANSWER + " WHERE dept IN ('A','B')")), any(), any(), any(),
                any())).thenThrow(new IllegalStateException("refused"));

        EvalComparisonResult r = service.compareSubmittedSql(test, USER, profiled(), ANSWER, null);

        assertThat(r.getResultVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(r.getPredSql()).isEqualTo(ANSWER);
        assertThat(r.getPredUnshapedSql()).isNull();
    }

    @Test
    void anAnswerIsKeptWhenTheGoldDoesNotRun() {
        when(textStoreService.read(TextStoreEntityType.EVAL_CASE, "100", "goldSql")).thenReturn(null);

        EvalComparisonResult r = service.compareSubmittedSql(test, USER, profiled(), ANSWER, null);

        assertThat(r.getResultFailReason()).startsWith(EvalComparisonJudge.GOLD_FAILED_PREFIX);
        assertThat(r.getPredSql()).isEqualTo(ANSWER);
    }

    @Test
    void noSqlIsAFailureWithItsOwnReason() {
        EvalComparisonResult r = service.compareSubmittedSql(test, USER, profiled(), "  ", null);

        assertThat(r.getResultVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(r.getOverallPassed()).isFalse();
        assertThat(r.getResultFailReason()).isEqualTo(EvalComparisonService.NO_SUBMITTED_SQL);
        assertThat(r.getPredSql()).isNull();
    }

    private static EvalComparisonOptions profiled() {
        return EvalComparisonOptions.builder().versionId(7L).requestAttributes(PROFILE).build();
    }

    private static SqlResult rows(int... values) {
        List<Object[]> rows = new ArrayList<>();
        for (int v : values) rows.add(new Object[]{v});
        return new SqlResult(List.of(new ColumnHeader("amt", ColumnType.INTEGER)), rows);
    }
}
