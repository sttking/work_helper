package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — PROXY 소스로 위임하는 테이블 미리보기는 실행마다 다른 workflowId 를 싣는다. 같은 테이블을
 * 두 번 읽은 두 실행이 gateway 의 audit·rate limit 에서 한 실행으로 합쳐지면 안 된다.
 *
 * Rule: PX-C10
 */
class DbBrowseWorkflowIdPerExecutionTest {

    private static final DbSource PROXY = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY).databaseName("db").build();

    private final SqlExecutor executor = mock(SqlExecutor.class);

    @Test
    void twoPreviewsOfOneTableCarryDifferentWorkflowIds() {
        DbBrowseService service = service();
        TablePreviewRequest request = new TablePreviewRequest(null, "accounts", null, 10, 0, null, List.of());

        service.preview("op", request);
        service.preview("op", request);

        ArgumentCaptor<String> workflowIds = ArgumentCaptor.forClass(String.class);
        verify(executor, atLeast(2)).streamBounded(any(), any(), any(), workflowIds.capture(), anyString(), any(), any());
        assertThat(workflowIds.getAllValues()).doesNotHaveDuplicates();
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

        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        return new DbBrowseService(connections, mock(UniverseSourceViewService.class),
                mock(SettingService.class), catalog, executor,
                mock(SemanticSqlGateway.class), physical, mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }
}
