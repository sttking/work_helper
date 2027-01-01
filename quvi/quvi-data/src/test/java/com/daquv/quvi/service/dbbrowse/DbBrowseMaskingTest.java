package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 물리 테이블을 직접 보는 화면도 사람에게 나가는 출구다: Semantic Layer 에 Masking 이 걸린
 * 컬럼은 열람자의 역할에 맞게 가려져 나가고(운영자에게는 모든 사람에게 가리는 컬럼만, 일반 사용자에게는
 * 일반 사용자에게만 가리는 컬럼까지), 가려진 컬럼의 값 목록은 내지 않는다.
 *
 * <p>Spring 컨텍스트를 띄우지 않는다 — 행이 handler 로 흘러 DTO 에 담기는 구간만 보면 된다.
 *
 * Rule: DM-O9
 */
class DbBrowseMaskingTest {

    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();
    private static final String NAME = "홍길동";
    private static final String SSN = "9001011234567";

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void previewMasksByTheViewersRole_evenWhenSortedByTheMaskedColumn() {
        DbBrowseService service = service();

        UserFixtures.setAuthentication(UserFixtures.createUser("op"), UserFixtures.OPERATOR_ROLES);
        TablePreviewDto forOperator = service.preview("op", request());
        UserFixtures.setAuthentication(UserFixtures.createUser("cu"));
        TablePreviewDto forUser = service.preview("cu", request());

        assertThat(forOperator.rows().get(0)).containsExactly("c-1", NAME, "***");
        assertThat(forUser.rows().get(0)).containsExactly("c-1", "***", "***");
    }

    @Test
    void valueListOfAMaskedColumnIsRefused() {
        DbBrowseService service = service();
        UserFixtures.setAuthentication(UserFixtures.createUser("cu"));

        assertThatThrownBy(() -> service.columnStats("cu", null, null, "customers", "name"))
                .isInstanceOf(BusinessException.class);
    }

    private static TablePreviewRequest request() {
        return new TablePreviewRequest(null, "customers", null, 10, 0, null, List.of());
    }

    private static DbBrowseService service() {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(CONNECTION));

        InformationSchemaService catalog = mock(InformationSchemaService.class);
        when(catalog.getDefaultSchema(7L)).thenReturn("public");
        when(catalog.getColumns(eq(7L), eq("customers"), eq("public"))).thenReturn(List.of(
                column("customer_id"), column("name"), column("resident_no")));

        PhysicalSqlGateway physical = mock(PhysicalSqlGateway.class);
        when(physical.shaped(anyString(), any(), anyString(), any(), anyString(), any())).thenReturn(
                new PhysicalSqlGateway.Shaped(ExecutableSqlFixtures.of("SELECT * FROM customers"),
                        null, false, List.of(), Set.of()));

        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any()))
                .thenAnswer(inv -> {
                    SqlExecutor.RowBatchHandler handler = inv.getArgument(5);
                    handler.onHeader(List.of(
                            new ColumnHeader("customer_id", ColumnType.VARCHAR),
                            new ColumnHeader("name", ColumnType.VARCHAR),
                            new ColumnHeader("resident_no", ColumnType.VARCHAR)));
                    handler.onBatch(new ArrayList<>(List.<Object[]>of(new Object[]{"c-1", NAME, SSN})));
                    return false;
                });

        Map<String, Object> manifest = manifest();
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.sensitiveCatalog()).thenReturn(SensitiveMasker.catalog(manifest));
        when(shaper.operatorCatalog()).thenReturn(SensitiveMasker.operatorCatalog(manifest));
        when(shaper.userCatalog()).thenReturn(SensitiveMasker.userCatalog(manifest));
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.of(shaper));

        return new DbBrowseService(connections, mock(UniverseSourceViewService.class),
                mock(SettingService.class), catalog, executor,
                mock(SemanticSqlGateway.class), physical, mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }

    private static DbColumnMetadataDto column(String name) {
        return DbColumnMetadataDto.builder().columnName(name).dataType("varchar").build();
    }

    private static Map<String, Object> manifest() {
        List<Map<String, Object>> elements = new ArrayList<>();
        for (String[] column : new String[][]{
                {"customer_id", "NONE"}, {"name", "HIDE_FROM_USERS"}, {"resident_no", "HIDE_FROM_EVERYONE"}}) {
            Map<String, Object> element = new LinkedHashMap<>();
            element.put("column", column[0]);
            element.put("mask_level", column[1]);
            elements.add(element);
        }
        return Map.of("semantic_tables", List.of(Map.of("columns", elements)));
    }
}
