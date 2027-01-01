package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — PROXY 소스의 테이블 미리보기 뒤 page 는 그 구간을 방언의 page 절로 문장에 실어 보낸다. gateway 는 받은
 * 문장에 제 상한을 거므로, 앞 행부터 읽게 보내면 그 상한이 요청한 구간 앞에서 끊어 뒤 page 가 늘 빈 채 "더 있음" 으로 온다.
 * 0행 page 에는 "더 있음" 을 붙이지 않는다 — page 를 받은 행 수로 넘기는 쪽이 다음 page 로 나아가지 못한다.
 *
 * Rule: PX-C14
 */
class DbBrowsePreviewPageOnProxyTest {

    /** 문장 안에서 건너뛸 수 없는 방언 — ASE 는 TOP 뿐이다. */
    private static final Set<DbType> DRIVER_SKIP = Set.of(DbType.SYBASE);

    private final SqlExecutor executor = mock(SqlExecutor.class);
    private final ArgumentCaptor<ExecutableSql> sent = ArgumentCaptor.forClass(ExecutableSql.class);
    private final ArgumentCaptor<SqlExecutor.BoundedRead> read = ArgumentCaptor.forClass(SqlExecutor.BoundedRead.class);

    @ParameterizedTest
    @EnumSource(DbType.class)
    void aLaterPageCarriesItsRangeInTheStatement(DbType dbType) {
        preview(dbType, 300, 100, null);

        if (DRIVER_SKIP.contains(dbType)) {
            assertThat(sent.getValue().sql()).contains("401");
            assertThat(read.getValue().offset()).isEqualTo(300);
            return;
        }
        assertThat(sent.getValue().sql())
                .as("%s 뒤 page 문장에 구간이 없다 — gateway 의 상한이 앞 행에 걸린다", dbType)
                .contains("101")
                .contains(dbType == DbType.SAP_IQ ? "301" : "300")
                .doesNotContain("401");
        assertThat(read.getValue().offset()).isZero();
        assertThat(read.getValue().maxRows()).isEqualTo(100);
    }

    @Test
    void theRangeFollowsTheSortItIsCutBy() {
        assertThat(preview(DbType.POSTGRESQL, 300, 100, new TablePreviewRequest.SortSpec("branch", "desc")))
                .endsWith(") quvi_src ORDER BY quvi_src.\"branch\" DESC LIMIT 101 OFFSET 300");
        assertThat(preview(DbType.MSSQL, 300, 100, new TablePreviewRequest.SortSpec("branch", "asc")))
                .endsWith(" ASC OFFSET 300 ROWS FETCH NEXT 101 ROWS ONLY");
        assertThat(preview(DbType.MSSQL, 300, 100, null))
                .startsWith("SELECT * FROM (")
                .endsWith(") quvi_src ORDER BY (SELECT NULL) OFFSET 300 ROWS FETCH NEXT 101 ROWS ONLY");
    }

    @Test
    void theFirstPageKeepsItsCap() {
        assertThat(preview(DbType.POSTGRESQL, 0, 100, null)).endsWith(") quvi_src LIMIT 101");
        assertThat(read.getValue().offset()).isZero();
    }

    @Test
    void aMarkOnAnEmptyPageIsNotPassedOn() {
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            inv.<SqlExecutor.RowBatchHandler>getArgument(5)
                    .onHeader(List.of(new ColumnHeader("branch", ColumnType.OTHER)));
            return true;
        });

        TablePreviewDto page = service(DbType.SYBASE).preview("op", request(300, 100, null));

        assertThat(page.rows()).isEmpty();
        assertThat(page.truncated()).isFalse();
    }

    private String preview(DbType dbType, int offset, int limit, TablePreviewRequest.SortSpec sort) {
        when(executor.streamBounded(sent.capture(), any(), read.capture(), anyString(), anyString(), any(), any()))
                .thenReturn(false);
        service(dbType).preview("op", request(offset, limit, sort));
        return sent.getValue().sql();
    }

    private static TablePreviewRequest request(int offset, int limit, TablePreviewRequest.SortSpec sort) {
        return new TablePreviewRequest(null, "accounts", null, limit, offset, sort, List.of());
    }

    private DbBrowseService service(DbType dbType) {
        DbSource proxy = DbSource.builder()
                .id(7L).dbType(dbType).connectionType(ConnectionType.PROXY).databaseName("db").build();
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(proxy));
        InformationSchemaService catalog = mock(InformationSchemaService.class);
        when(catalog.getDefaultSchema(7L)).thenReturn("public");
        when(catalog.getColumns(eq(7L), eq("accounts"), eq("public"))).thenReturn(List.of(
                DbColumnMetadataDto.builder().columnName("branch").dataType("varchar").build()));
        PhysicalSqlGateway physical = mock(PhysicalSqlGateway.class);
        // 관문은 받은 문장을 그대로 낸다 — 감쌀 수 없는 방언은 구간을 관문에 태우기 전에 싣는다.
        when(physical.shaped(anyString(), any(), anyString(), any(), anyString(), any())).thenAnswer(inv ->
                new PhysicalSqlGateway.Shaped(ExecutableSqlFixtures.of(inv.getArgument(0)), null, false, List.of(),
                        Set.of()));
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        return new DbBrowseService(connections, mock(UniverseSourceViewService.class),
                mock(SettingService.class), catalog, executor,
                mock(SemanticSqlGateway.class), physical, mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }
}
