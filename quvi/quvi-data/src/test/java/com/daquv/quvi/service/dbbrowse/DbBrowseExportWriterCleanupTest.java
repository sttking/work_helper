package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.dbbrowse.SqlExportRequest;
import com.daquv.quvi.dto.dbbrowse.TableExportRequest;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.apache.poi.util.DefaultTempFileCreationStrategy;
import org.apache.poi.util.TempFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-29 리뷰(#2551): xlsx 내려받기에서 Masking 사전을 못 읽어 거절될 때 이미 만들어진 xlsx writer 의
 * 임시 파일이 지워지지 않고 디스크에 쌓였다. 거절된 내려받기는 임시 파일을 남기지 않는다.
 *
 * <p>POI 의 임시 파일 위치는 JVM 에 하나라 {@code @Isolated} 다.
 */
@Isolated
class DbBrowseExportWriterCleanupTest {

    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();
    private static final String SQL = "SELECT * FROM orders";

    @TempDir
    File poiTemp;

    @BeforeEach
    void redirectPoiTempFiles() {
        TempFile.setTempFileCreationStrategy(new DefaultTempFileCreationStrategy(poiTemp));
    }

    @AfterEach
    void restorePoiTempFiles() {
        TempFile.setTempFileCreationStrategy(new DefaultTempFileCreationStrategy());
    }

    @Test
    void tableExportRefusedForMaskingLeavesNoTempFile() {
        TableExportRequest request = new TableExportRequest(null, "orders", null, "xlsx", null, null, null);

        assertThatThrownBy(() -> service().export("user", request)).isInstanceOf(BusinessException.class);

        assertThat(poiTemp.listFiles()).isEmpty();
    }

    @Test
    void editorExportRefusedForMaskingLeavesNoTempFile() {
        SqlExportRequest request = new SqlExportRequest(null, SQL, "xlsx");

        assertThatThrownBy(() -> service().exportQuery("user", request)).isInstanceOf(BusinessException.class);

        assertThat(poiTemp.listFiles()).isEmpty();
    }

    private static DbBrowseService service() {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(CONNECTION));

        InformationSchemaService catalog = mock(InformationSchemaService.class);
        when(catalog.getDefaultSchema(7L)).thenReturn("public");
        when(catalog.getColumns(eq(7L), eq("orders"), eq("public"))).thenReturn(List.of(
                DbColumnMetadataDto.builder().columnName("order_id").dataType("varchar").build()));

        PhysicalSqlGateway physical = mock(PhysicalSqlGateway.class);
        when(physical.shaped(anyString(), any(), anyString(), any(), anyString(), any())).thenReturn(
                new PhysicalSqlGateway.Shaped(ExecutableSqlFixtures.of(SQL), null, false, List.of(), Set.of()));

        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(new SemanticSqlGateway.Rewritten(SQL, null, List.of(),
                List.of(), Map.of(), Map.of(), Set.of(), null, null, null));
        when(semantic.toExecutable(any(), any())).thenReturn(new SemanticSqlGateway.Executable(
                ExecutableSqlFixtures.of(SQL), null, false, null, List.of(), false, false, List.of(), List.of(),
                List.of(), Set.of(), SQL, List.of()));

        // Masking 사전을 못 읽는다 — 내려받기는 fail-closed 로 거절된다.
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenThrow(new IllegalStateException("manifest"));

        return new DbBrowseService(connections, mock(UniverseSourceViewService.class),
                mock(SettingService.class), catalog, mock(SqlExecutor.class), semantic, physical,
                mock(TableRemarkService.class), shaping, mock(ReverseCodeMappingApplier.class));
    }
}
