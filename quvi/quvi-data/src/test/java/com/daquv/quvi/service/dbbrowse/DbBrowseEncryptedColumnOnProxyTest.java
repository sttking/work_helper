package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — PROXY 소스의 테이블 미리보기·내려받기는 암호화나 복호화 키가 걸린 컬럼으로 거르거나 정렬하거나 그
 * 값 목록을 내지 않는다. 그 조건은 암호화 표시를 지난 본문 바깥에 얹혀, 받으면 평문 값이 gateway 로 새거나 평문과 암호문을
 * 견줘 오류 없이 0행이 된다 — 감쌀 길이 없으니 실행 전에 거절한다.
 *
 * Rule: PX-IENC3
 */
class DbBrowseEncryptedColumnOnProxyTest {

    private static final DbSource PROXY = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY).databaseName("db").build();

    private final SqlExecutor executor = mock(SqlExecutor.class);

    @Test
    void aFilterASortOrAValueListOnAnEncryptedColumnIsRefusedBeforeAnythingRuns() {
        DbBrowseService service = service();

        assertThatThrownBy(() -> service.preview("op", request(
                List.of(new TablePreviewRequest.ColumnFilter("acct", List.of("110-234"), false)), null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("acct");
        assertThatThrownBy(() -> service.preview("op", request(List.of(),
                new TablePreviewRequest.SortSpec("acct", "asc"))))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.columnStats("op", null, null, "accounts", "acct"))
                .isInstanceOf(BusinessException.class);

        verify(executor, never()).streamBounded(any(), any(), any(), anyString(), anyString(), any(), any());
    }

    @Test
    void aPlainColumnOfTheSameTableStillFilters() {
        DbBrowseService service = service();

        service.preview("op", request(List.of(new TablePreviewRequest.ColumnFilter("branch", List.of("송파"), false)),
                new TablePreviewRequest.SortSpec("branch", "desc")));

        verify(executor).streamBounded(any(), any(), any(), anyString(), anyString(), any(), any());
    }

    private static TablePreviewRequest request(List<TablePreviewRequest.ColumnFilter> filters,
                                               TablePreviewRequest.SortSpec sort) {
        return new TablePreviewRequest(null, "accounts", null, 10, 0, sort, filters);
    }

    private DbBrowseService service() {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(PROXY));
        InformationSchemaService catalog = mock(InformationSchemaService.class);
        when(catalog.getDefaultSchema(7L)).thenReturn("public");
        when(catalog.getColumns(eq(7L), eq("accounts"), eq("public"))).thenReturn(List.of(
                DbColumnMetadataDto.builder().columnName("acct").dataType("varchar").build(),
                DbColumnMetadataDto.builder().columnName("branch").dataType("varchar").build()));
        PhysicalSqlGateway physical = mock(PhysicalSqlGateway.class);
        when(physical.shaped(anyString(), any(), anyString(), any(), anyString(), any())).thenReturn(
                new PhysicalSqlGateway.Shaped(ExecutableSqlFixtures.of("SELECT * FROM accounts"),
                        null, false, List.of(), Set.of()));

        // 어느 컬럼에 키가 걸렸는지 읽는 것은 EncWrapperKeyedColumnTest 가 본다 — 여기서는 그 답을 받는 쪽만 본다.
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.keysColumn(eq("accounts"), eq("acct"), any())).thenReturn(true);
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.of(shaper));

        return new DbBrowseService(connections, mock(UniverseSourceViewService.class),
                mock(SettingService.class), catalog, executor,
                mock(SemanticSqlGateway.class), physical, mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }
}
