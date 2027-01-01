package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.EvalComparisonOptions;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.federation.FederationQueryExecutor.FederationException;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSplitter;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.StatementTargetResolver;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — the reason a submitted SQL or a Gold did not run never carries the original value of a column
 * masked for users: when the statement names such a column, the DB's conversion error is recorded with its codes only,
 * a statement split across DB Sources included. A statement naming no such column, and an error that only repeats the
 * statement, keep the DB's text, which is what the author fixes the SQL by.
 *
 * Rule: DM-O1, DM-O8, MF-I8
 */
class EvalFailureReasonCarriesNoMaskedValueTest {

    private static final String ORIGINAL = "ORIGINAL-VALUE";
    private static final String GOLD = "SELECT region FROM customer";
    private static final String CAST_MASKED = "SELECT CAST(ssn AS INTEGER) FROM customer";
    private static final String CAST_PLAIN = "SELECT CAST(region AS INTEGER) FROM customer";
    private static final SQLException CONVERSION = new SQLException(
            "ERROR: invalid input syntax for type integer: \"" + ORIGINAL + "\"", "22P02");
    private static final SQLException SYNTAX = new SQLException("ERROR: syntax error at or near \"FORM\"", "42601");
    private static final DbSource CONNECTION = ConnectionFixtures.createPostgresConnection();

    private final SqlExecutor sqlExecutor = mock(SqlExecutor.class);
    private final TextStoreService textStoreService = mock(TextStoreService.class);
    private final FederationSqlRunner federation = mock(FederationSqlRunner.class);
    private EvalComparisonService service;
    private EvalCase test;

    @BeforeEach
    void setUp() {
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.userCatalog()).thenReturn(new SensitiveMasker.Catalog(Map.of("ssn", MaskFormat.FULL),
                Set.of("ssn", "region")));
        SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
        when(gateway.rewrite(any())).thenAnswer(inv -> {
            SemanticSqlRequest request = inv.getArgument(0);
            return new SemanticSqlGateway.Rewritten(request.sql(), null, List.of(), List.of(), Map.of(), Map.of(),
                    Set.of(), null, new SqlSourceRouter.Route(null, List.of(), null),
                    new StatementTargetResolver.Target(CONNECTION, shaper, null, null));
        });
        when(gateway.toExecutable(any(), any())).thenAnswer(inv ->
                ExecutableSqlFixtures.executable(((SemanticSqlGateway.Rewritten) inv.getArgument(0)).sql()));
        when(federation.prepare(any(), any())).thenReturn(Optional.empty());
        UniverseService universes = mock(UniverseService.class);
        when(universes.defaultDbConnectionForUniverse(any())).thenReturn(Optional.of(CONNECTION));
        service = EvalComparisonServiceFixtures.over(sqlExecutor, textStoreService,
                        mock(ReverseCodeMappingApplier.class), gateway, mock(SlVersionService.class), universes)
                .goldFederation(federation)
                .build();
        test = EvalCase.builder().build();
        test.setId(100);
        goldIs(GOLD);
        when(sqlExecutor.execute(eq(ExecutableSqlFixtures.of(GOLD)), any(), any(), any(), any()))
                .thenReturn(new SqlResult(List.of(new ColumnHeader("region", ColumnType.VARCHAR)),
                        List.<Object[]>of(new Object[]{"A"})));
    }

    @Test
    void aSubmittedSqlNamingAMaskedColumnFailsWithTheCodesOnly() {
        dbRefuses(CAST_MASKED, CONVERSION);

        assertWithheld(submit(CAST_MASKED));
    }

    @Test
    void aGoldNamingAMaskedColumnFailsWithTheCodesOnly() {
        goldIs(CAST_MASKED);
        dbRefuses(CAST_MASKED, CONVERSION);

        EvalComparisonResult r = submit(GOLD);

        assertWithheld(r);
        assertThat(r.getResultFailReason()).startsWith(EvalComparisonJudge.GOLD_FAILED_PREFIX);
    }

    @Test
    void aPieceOfASplitSqlNamingAMaskedColumnFailsWithTheCodesOnly() {
        splitIsRefusedAtThePiece(CAST_MASKED);

        assertWithheld(submit(CAST_MASKED));
    }

    @Test
    void aSplitSqlNamingNoMaskedColumnKeepsTheDbText() {
        splitIsRefusedAtThePiece(CAST_PLAIN);

        assertThat(submit(CAST_PLAIN).getResultFailReason()).contains(CONVERSION.getMessage());
    }

    @Test
    void aStatementNamingNoMaskedColumnKeepsTheDbText() {
        dbRefuses(CAST_PLAIN, CONVERSION);

        assertThat(submit(CAST_PLAIN).getResultFailReason()).contains(CONVERSION.getMessage());
    }

    @Test
    void aSyntaxErrorKeepsTheDbText() {
        String typo = "SELECT ssn FORM customer";
        dbRefuses(typo, SYNTAX);

        assertThat(submit(typo).getResultFailReason()).contains(SYNTAX.getMessage());
    }

    private static void assertWithheld(EvalComparisonResult r) {
        assertThat(r.getResultVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(r.getResultFailReason()).doesNotContain(ORIGINAL).contains("22P02", "Masking");
        assertThat(r.getErrorMessage()).doesNotContain(ORIGINAL);
    }

    private EvalComparisonResult submit(String sql) {
        return service.compareSubmittedSql(test, "user1",
                EvalComparisonOptions.builder().versionId(7L).build(), sql, null);
    }

    private void goldIs(String sql) {
        when(textStoreService.read(TextStoreEntityType.EVAL_CASE, "100", "goldSql")).thenReturn(sql);
    }

    private void dbRefuses(String sql, SQLException error) {
        when(sqlExecutor.execute(eq(ExecutableSqlFixtures.of(sql)), any(), any(), any(), any()))
                .thenThrow(refused(error));
    }

    private void splitIsRefusedAtThePiece(String sql) {
        when(federation.prepare(eq(sql), any())).thenReturn(Optional.of(new FederationSqlRunner.Prepared(
                new StatementSplitter.Plan(List.of(), "SELECT * FROM piece_1"), Map.of())));
        when(federation.run(any(), any(), any(), any(), any(), any(), anyBoolean())).thenAnswer(inv -> {
            inv.<FederationSqlRunner.FragmentGate>getArgument(5).gate(sql, CONNECTION);
            StatementRefusedException refused = refused(CONVERSION);
            throw new FederationSqlRunner.ExtractionRefused(refused.getMessage(), new FederationException(
                    FederationException.Kind.EXTRACTION_FAILED, refused.getMessage(), refused));
        });
    }

    private static StatementRefusedException refused(SQLException error) {
        return new StatementRefusedException("Query Execution Failed: " + error.getMessage(), error);
    }
}
