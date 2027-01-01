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
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 값 목록 문장의 바깥 SELECT 는 값과 건수만 내므로 안쪽 {@code SELECT *} 의 복호화 목록을 gateway 로 싣지
 * 않는다. 결과에 없는 컬럼을 가리키는 목록은 복호화할 셀이 없는 요청이다. 같은 테이블의 미리보기는 안쪽 컬럼이 셀로 나가므로
 * 목록을 그대로 싣는다.
 *
 * Rule: PX-IENC4
 */
class DbBrowseColumnStatsDecryptListTest {

    private static final DbSource PROXY = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY).databaseName("db").build();
    private static final Map<String, Object> DECRYPT = Map.of("decrypt", Map.of("columns", List.of(
            Map.of("index", 0, "resultColumn", "acct", "sourceColumn", "acct", "decryptKeyName", "k"))));

    private final SqlExecutor executor = mock(SqlExecutor.class);

    @Test
    void aValueListOfAPlainColumnCarriesNoDecryptListForTheKeyedColumnsOfItsTable() {
        service().columnStats("op", null, null, "accounts", "branch");

        assertThat(sentStatement().proxyParams()).isNull();
    }

    @Test
    void aPreviewStillCarriesTheDecryptListBecauseTheInnerColumnsReachTheResult() {
        service().preview("op", new TablePreviewRequest(null, "accounts", null, 10, 0, null, List.of()));

        assertThat(sentStatement().proxyParams()).isEqualTo(DECRYPT);
    }

    private ExecutableSql sentStatement() {
        ArgumentCaptor<ExecutableSql> sent = ArgumentCaptor.forClass(ExecutableSql.class);
        verify(executor).streamBounded(sent.capture(), any(), any(), anyString(), anyString(), any(), any());
        return sent.getValue();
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
                new PhysicalSqlGateway.Shaped(ExecutableSqlFixtures.of("SELECT * FROM accounts", DECRYPT),
                        null, false, List.of(), Set.of()));
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        return new DbBrowseService(connections, mock(UniverseSourceViewService.class),
                mock(SettingService.class), catalog, executor,
                mock(SemanticSqlGateway.class), physical, mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }
}
