package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.dbbrowse.TableExportRequest;
import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.AccessRefusalException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.access.AccessShaping;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — DB 브라우저가 표 이름으로 조립한 문장(테이블 미리보기 · 내려받기 · 컬럼 값 목록)도 SQL 편집기와 같은 등급으로
 * 거부한다: table 거부와 열람 컬럼 제한 위반은 {@code access_column_denied}, 규칙을 걸지 못한 것은 {@code access_rejected}.
 * 물리 문장 관문이 그 구분을 떨어뜨리면 같은 {@code deny} 가 편집기와 바로 옆 미리보기에서 다른 등급으로 보인다.
 *
 * Rule: AS-I16
 */
class DbBrowseAssembledStatementAccessGradeTest {

    private static final String USER = "user1";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();

    @Test
    void tableDenialInPreviewAnswersAtTheColumnDeniedGrade() {
        AccessRefusalException refusal = refusalOf(
                AccessShaping.tableDenied("이 요청자에게 닫힌 데이터를 참조해 쿼리를 실행하지 않았습니다."), Surface.PREVIEW);

        assertThat(refusal.getCode()).isEqualTo("access_column_denied");
        assertThat(refusal.getMessage()).doesNotContain("orders");
    }

    @Test
    void tableDenialInExportAnswersAtTheColumnDeniedGrade() {
        AccessRefusalException refusal = refusalOf(
                AccessShaping.tableDenied("이 요청자에게 닫힌 데이터를 참조해 쿼리를 실행하지 않았습니다."), Surface.EXPORT);

        assertThat(refusal.getCode()).isEqualTo("access_column_denied");
    }

    @Test
    void tableDenialInColumnValuesAnswersAtTheColumnDeniedGrade() {
        AccessRefusalException refusal = refusalOf(
                AccessShaping.tableDenied("이 요청자에게 닫힌 데이터를 참조해 쿼리를 실행하지 않았습니다."), Surface.COLUMN_VALUES);

        assertThat(refusal.getCode()).isEqualTo("access_column_denied");
    }

    @Test
    void deniedColumnAnswersAtTheColumnDeniedGrade() {
        AccessRefusalException refusal = refusalOf(
                AccessShaping.columnDenied("열람 권한이 없는 컬럼 'dept' 를 참조했습니다.", List.of("dept")), Surface.PREVIEW);

        assertThat(refusal.getCode()).isEqualTo("access_column_denied");
    }

    @Test
    void ruleThatCouldNotBeAppliedStaysAccessRejected() {
        AccessRefusalException refusal = refusalOf(
                AccessShaping.rejected(AccessShapingService.SHAPING_FAILED_REASON), Surface.PREVIEW);

        assertThat(refusal.getCode()).isEqualTo("access_rejected");
    }

    private enum Surface {
        PREVIEW(b -> b.preview(USER, new TablePreviewRequest(null, "orders", null, 10, 0, null, List.of()))),
        EXPORT(b -> b.export(USER, new TableExportRequest(null, "orders", null, "csv", null, List.of(), null))),
        COLUMN_VALUES(b -> b.columnStats(USER, null, null, "orders", "dept"));

        private final Consumer<DbBrowseService> call;

        Surface(Consumer<DbBrowseService> call) {
            this.call = call;
        }
    }

    private static AccessRefusalException refusalOf(AccessShaping shaping, Surface surface) {
        DbBrowseService browse = browse(shaping);
        AccessRefusalException refusal = catchThrowableOfType(() -> surface.call.accept(browse),
                AccessRefusalException.class);
        assertThat(refusal).as("권한 거부는 등급이 실린 거부로 나간다").isNotNull();
        return refusal;
    }

    // 물리 문장 관문은 진짜다 — 셰이핑 결과의 거부 구분이 관문을 지나며 떨어지는지가 여기서 보는 것이다.
    @SuppressWarnings("unchecked")
    private static DbBrowseService browse(AccessShaping shaping) {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        SqlServiceFactory factory = mock(SqlServiceFactory.class);
        when(factory.createCompileOnly(anyString())).thenReturn(analysis);

        AccessShapingService shapingService = mock(AccessShapingService.class);
        when(shapingService.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        when(shapingService.shapeForConnection(anyString(), any(), anyString(), any(), anyString(), any()))
                .thenReturn(shaping);
        ObjectProvider<AccessShapingService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(shapingService);

        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(CONNECTION));
        InformationSchemaService catalog = mock(InformationSchemaService.class);
        when(catalog.getDefaultSchema(7L)).thenReturn("public");
        when(catalog.getColumns(eq(7L), eq("orders"), eq("public"))).thenReturn(List.of(
                DbColumnMetadataDto.builder().columnName("dept").dataType("varchar").build()));

        return new DbBrowseService(connections, mock(UniverseSourceViewService.class),
                mock(SettingService.class), catalog, mock(SqlExecutor.class),
                mock(SemanticSqlGateway.class), new PhysicalSqlGateway(factory, provider),
                mock(TableRemarkService.class), shapingService, mock(ReverseCodeMappingApplier.class));
    }
}
