package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.AgentSqlServiceFixtures;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.dbbrowse.TableRemarkService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingExceptionsForTest;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 새 Eval Case Suggestion 의 Gold SQL 실행 확인은 agent 의 ExecuteSql 처럼 Console 묶음 안에서 돌아,
 * 그 묶음의 Masking Exception 으로 가려진다. Console 의 원본 예외면 방금 읽은 행을 화면에서만 가리는 컬럼·모든 사람에게 가리는
 * 컬럼까지 원본으로 내고, 가림 예외면 가리고, 다른 묶음의 예외는 듣지 않는다. 실행 확인이 끝나면 스레드에 묶음을 남기지 않는다.
 *
 * <p>실제 읽기 길(agent SQL → 편집기와 같은 Masking 사전)을 지난다 — 읽기를 mock 으로 바꾸면 원본 예외를 운영자 판정으로
 * 내리는 사전을 놓친다.
 *
 * Rule: DM-O13
 */
@Isolated("Masking Exception 의 정적 연결을 바꾼다")
class GoldSqlRunTakesConsoleMaskingTest {

    private static final Long UNIVERSE = 1L;
    private static final String EDITOR = "editor";
    private static final String SQL = "SELECT cust_id, cust_nm, rrn FROM customer";
    private static final String NAME = "홍길동";
    private static final String RRN = "9001011234567";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(10L).dbType(DbType.POSTGRESQL).databaseName("db").build();

    private GoldSqlRunCheck check;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createUser(EDITOR), QuviRole.expand(Set.of(QuviRole.SL_EDITOR)));
        DbSourceService dbSources = mock(DbSourceService.class);
        when(dbSources.defaultDbSourceForTurn(EDITOR, UNIVERSE)).thenReturn(Optional.of(CONNECTION));
        check = new GoldSqlRunCheck(AgentSqlServiceFixtures.over(browse()), dbSources,
                mock(SlVersionQueryService.class), mock(StatementSourcePlanner.class));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private List<List<Object>> rows() {
        GoldSqlRunCheck.Outcome outcome = check.run(UNIVERSE, EDITOR, null, SQL);
        assertThat(outcome.ran()).as(outcome.error()).isTrue();
        return outcome.rows();
    }

    @Test
    void consolesPassOriginalShowsTheOriginalOfEveryMaskingState() throws Exception {
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) ->
                group == AdminScreenGroup.CONSOLE ? MaskingView.ORIGINAL : MaskingView.CUSTOMER)) {
            assertThat(rows()).containsExactly(List.of("c-1", NAME, RRN));
        }
    }

    @Test
    void consolesMaskMasks() throws Exception {
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) -> MaskingView.CUSTOMER)) {
            List<Object> row = rows().get(0);
            assertThat(row.get(0)).isEqualTo("c-1");
            assertThat(row).doesNotContain(NAME, RRN);
        }
    }

    @Test
    void anotherGroupsPassOriginalDoesNotReachIt() throws Exception {
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) ->
                group == AdminScreenGroup.CONSOLE ? MaskingView.CUSTOMER : MaskingView.ORIGINAL)) {
            assertThat(rows().get(0)).doesNotContain(NAME, RRN);
        }
    }

    @Test
    void theGroupDoesNotOutliveTheRun() {
        rows();

        assertThat(MaskingViewer.currentScope()).isNull();
    }

    private static DbBrowseService browse() {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        // 결과 컬럼마다 자기 물리 컬럼으로 되짚는다 — 되짚지 못하면 Masking 이 없는 컬럼까지 통째로 가려진다.
        Map<String, String> trace = Map.of("cust_id", "cust_id", "cust_nm", "cust_nm", "rrn", "rrn");
        when(semantic.rewrite(any())).thenReturn(new SemanticSqlGateway.Rewritten(SQL, null, List.of(),
                List.of(), trace, trace, Map.of(), Set.of("customer"), null, null, null, null));
        when(semantic.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.executable(SQL));
        when(semantic.resolveVersionId(any())).thenReturn(1L);

        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            SqlExecutor.RowBatchHandler handler = inv.getArgument(5);
            handler.onHeader(List.of(
                    new ColumnHeader("cust_id", ColumnType.VARCHAR),
                    new ColumnHeader("cust_nm", ColumnType.VARCHAR),
                    new ColumnHeader("rrn", ColumnType.VARCHAR)));
            handler.onBatch(new ArrayList<>(List.<Object[]>of(new Object[] {"c-1", NAME, RRN})));
            return false;
        });

        Map<String, Object> manifest = manifest();
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.sensitiveCatalog()).thenReturn(SensitiveMasker.catalog(manifest));
        when(shaper.operatorCatalog()).thenReturn(SensitiveMasker.operatorCatalog(manifest));
        when(shaper.userCatalog()).thenReturn(SensitiveMasker.userCatalog(manifest));
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.of(shaper));

        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }

    private static Map<String, Object> manifest() {
        List<Map<String, Object>> elements = new ArrayList<>();
        for (String[] column : new String[][] {
                {"cust_id", "NONE"}, {"cust_nm", "HIDE_ON_SCREENS"}, {"rrn", "HIDE_FROM_EVERYONE"}}) {
            Map<String, Object> element = new LinkedHashMap<>();
            element.put("column", column[0]);
            element.put("mask_level", column[1]);
            elements.add(element);
        }
        return Map.of("semantic_tables", List.of(Map.of("columns", elements)));
    }
}
