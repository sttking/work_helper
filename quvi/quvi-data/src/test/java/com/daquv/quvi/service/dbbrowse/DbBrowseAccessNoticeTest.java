package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.daquv.quvi.dto.dbbrowse.ColumnStatsDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.sql.access.AccessNotices;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 테이블 미리보기와 컬럼 값 목록도 사람에게 행을 돌려주는 표면이라, 셰이핑이 걸리면 고지 문장을 정본
 * 그대로, 걸린 규칙의 이름표와 함께 싣는다. "걸렸다" 는 표시 하나로 줄이면 왜곡 경고가 바로 그 표면에서 빠진다. 저장된 답의
 * 문장을 다시 읽는 자리도 같다 — 읽는 사람에게 새로 건 셰이핑의 고지와 이름표를 내어, 그 행을 돌려주는 응답이 싣게 한다.
 *
 * Rule: AS-C2
 */
class DbBrowseAccessNoticeTest {

    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();
    private static final Set<String> DISTORTION = Set.of("aggregate");
    private static final AccessShaper.AppliedRule RULE =
            new AccessShaper.AppliedRule("orders", "where", "dept = 'A'", "Orders", "내 부서 주문만");

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void previewCarriesTheCanonicalNoticeAndRuleTags() {
        UserFixtures.setAuthentication(UserFixtures.createUser("cu"));

        TablePreviewDto page = service().preview("cu",
                new TablePreviewRequest(null, "orders", null, 10, 0, null, List.of()));

        assertThat(page.accessNotices()).isEqualTo(AccessNotices.build(true, DISTORTION));
        assertThat(page.accessRules()).singleElement()
                .satisfies(r -> assertThat(r).containsEntry("table", "Orders")
                        .containsEntry("description", "내 부서 주문만").doesNotContainKey("expression"));
    }

    @Test
    void columnValuesCarryTheCanonicalNoticeAndRuleTags() {
        UserFixtures.setAuthentication(UserFixtures.createUser("cu"));

        ColumnStatsDto stats = service().columnStats("cu", null, null, "orders", "dept");

        assertThat(stats.accessNotices()).isEqualTo(AccessNotices.build(true, DISTORTION));
        assertThat(stats.accessRules()).singleElement()
                .satisfies(r -> assertThat(r).containsEntry("table", "Orders"));
    }

    @Test
    void storedStatementReadAgainCarriesTheCanonicalNoticeAndRuleTagsOfTheReader() {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten("SELECT dept FROM orders"));
        when(semantic.toExecutable(any(), any())).thenReturn(new SemanticSqlGateway.Executable(
                ExecutableSqlFixtures.of("SELECT dept FROM (SELECT * FROM orders WHERE dept = 'A') orders"), null,
                false, null, List.of(), false, true, List.of(), List.of(RULE), List.of(), DISTORTION,
                "SELECT dept FROM orders", List.of()));

        DbBrowseService.StoredStatement statement = service(semantic)
                .prepareStoredStatement(CONNECTION, "cu", "SELECT dept FROM orders", null, true);

        assertThat(statement.accessNotices()).isEqualTo(AccessNotices.build(true, DISTORTION));
        assertThat(statement.accessRules()).singleElement()
                .satisfies(r -> assertThat(r).containsEntry("table", "Orders")
                        .containsEntry("description", "내 부서 주문만").doesNotContainKey("expression"));
    }

    private static DbBrowseService service() {
        return service(mock(SemanticSqlGateway.class));
    }

    private static DbBrowseService service(SemanticSqlGateway semantic) {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(CONNECTION));

        InformationSchemaService catalog = mock(InformationSchemaService.class);
        when(catalog.getDefaultSchema(7L)).thenReturn("public");
        when(catalog.getColumns(eq(7L), eq("orders"), eq("public"))).thenReturn(List.of(
                DbColumnMetadataDto.builder().columnName("dept").dataType("varchar").build()));

        PhysicalSqlGateway physical = mock(PhysicalSqlGateway.class);
        when(physical.shaped(anyString(), any(), anyString(), any(), anyString(), any())).thenReturn(
                new PhysicalSqlGateway.Shaped(ExecutableSqlFixtures.of("SELECT * FROM orders WHERE dept = 'A'"),
                        null, true, List.of(), DISTORTION, List.of(RULE)));

        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any()))
                .thenAnswer(inv -> {
                    SqlExecutor.RowBatchHandler handler = inv.getArgument(5);
                    handler.onHeader(List.of(
                            new ColumnHeader("quvi_value", ColumnType.VARCHAR),
                            new ColumnHeader("quvi_count", ColumnType.BIGINT)));
                    handler.onBatch(new ArrayList<>(List.<Object[]>of(new Object[]{"A", 3L})));
                    return false;
                });

        // Masking 규칙이 없는 배포 — 셰이퍼가 없으면 가릴 컬럼도 없다.
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        return new DbBrowseService(connections, mock(UniverseSourceViewService.class),
                mock(SettingService.class), catalog, executor,
                semantic, physical, mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }
}
