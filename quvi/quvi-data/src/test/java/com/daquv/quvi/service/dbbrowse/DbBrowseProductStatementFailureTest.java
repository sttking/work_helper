package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.common.ErrorResponse;
import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.fixture.UserFixtures;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 제품이 짠 문장(표 미리보기·값 목록)을 DB 가 거부하면(DB Proxy 경유 포함) 드라이버 원문을 내지 않는다.
 * 그 사건의 정해진 문구와 오류 ID 만 본문에 싣고 원문은 오류 로그에 남긴다 — 그 사람이 쓰지도 보지도 않은 문장이고, 원문에는
 * 보지 못할 조건(Access Rule)이 실릴 수 있다. 문장을 보내기 전의 거절(실행 주체 전환 등)은 그 사람이 할 일을 적은 문장이라
 * 그대로 4xx 로 낸다.
 *
 * Rule: SS-I9
 */
class DbBrowseProductStatementFailureTest {

    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();
    private static final String RAW = "Query Execution Failed: ERROR: column \"branch_secret\" does not exist";

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aRefusedPreviewOrValueListAnswersTheFixedWordingNotTheDriverText() {
        assertServerIncident(new StatementRefusedException(RAW, new SQLException("column does not exist")));
    }

    @Test
    void aProxyRefusalIsTheSameIncident() {
        assertServerIncident(new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED,
                "DB Proxy가 질의를 처리하지 못했습니다. (DB Proxy 응답: " + RAW + ")"));
    }

    @Test
    void aRefusalBeforeTheStatementIsSentKeepsItsSentence() {
        String refusal = "실행 주체 'cu' 가 더 이상 유효하지 않아 실행하지 않았습니다 — 다른 신원으로 대신하지 않습니다.";
        UserFixtures.setAuthentication(UserFixtures.createUser("cu"));
        DbBrowseService service = service(new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED, refusal));

        for (Executable call : calls(service)) {
            BusinessException e = assertThrows(BusinessException.class, call);

            assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.SQL_EXECUTION_FAILED);
            ResponseEntity<ErrorResponse<Void>> response = new GlobalExceptionHandler().handleBusinessException(e);
            assertThat(response.getStatusCode().is4xxClientError()).isTrue();
            assertThat(response.getBody().getMessage()).isEqualTo(refusal);
        }
    }

    private static void assertServerIncident(BusinessException failure) {
        UserFixtures.setAuthentication(UserFixtures.createUser("cu"));
        DbBrowseService service = service(failure);

        for (Executable call : calls(service)) {
            BusinessException e = assertThrows(BusinessException.class, call);

            assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.BROWSE_QUERY_FAILED);
            ResponseEntity<ErrorResponse<Void>> response = new GlobalExceptionHandler().handleBusinessException(e);
            assertThat(response.getStatusCode().is5xxServerError()).isTrue();
            assertThat(response.getBody().getMessage()).doesNotContain("branch_secret");
        }
    }

    private static List<Executable> calls(DbBrowseService service) {
        return List.of(
                () -> service.preview("cu", new TablePreviewRequest(null, "orders", null, 10, 0, null, List.of())),
                () -> service.columnStats("cu", null, null, "orders", "region"));
    }

    private static DbBrowseService service(BusinessException failure) {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(CONNECTION));
        InformationSchemaService catalog = mock(InformationSchemaService.class);
        when(catalog.getDefaultSchema(7L)).thenReturn("public");
        when(catalog.getColumns(eq(7L), eq("orders"), eq("public"))).thenReturn(List.of(
                DbColumnMetadataDto.builder().columnName("region").dataType("varchar").build()));
        PhysicalSqlGateway physical = mock(PhysicalSqlGateway.class);
        when(physical.shaped(anyString(), any(), anyString(), any(), anyString(), any())).thenReturn(
                new PhysicalSqlGateway.Shaped(ExecutableSqlFixtures.of("SELECT * FROM orders"),
                        null, false, List.of(), Set.of()));
        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any()))
                .thenThrow(failure);
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        return new DbBrowseService(connections, mock(UniverseSourceViewService.class),
                mock(SettingService.class), catalog, executor,
                mock(SemanticSqlGateway.class), physical, mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }
}
