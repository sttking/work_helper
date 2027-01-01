package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.common.ErrorResponse;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.DbSourceRead;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.UncategorizedSQLException;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a Pipeline preview whose DB source read fails on a driver, pool or code failure answers the
 * incident's fixed wording and the error ID, and the raw text rides only on the exception the ERROR log line prints;
 * a refusal (the database refusing the statement the System Admin wrote, the product's own refusal) keeps its
 * sentence as a request refusal.
 *
 * Rule: SS-I9
 */
class PipelinePreviewFailureWordingTest {

    private static final long SOURCE = 2L;
    private static final String RAW = "Connection refused: db-internal.example:5432 (HikariPool-3)";

    private final DbSourceFetcher fetcher = mock(DbSourceFetcher.class);
    private final DbSourceRepository dbSources = mock(DbSourceRepository.class);
    private final PhysicalSqlGateway gateway = mock(PhysicalSqlGateway.class);
    private final PipelinePreview preview = new PipelinePreview(null, fetcher, dbSources, gateway, new ObjectMapper());

    private final PipelineSaveRequest request = new PipelineSaveRequest("p1", PipelineSourceKind.DB, 5L, "demo", null,
            null, new PipelineDefinition(null, new DbSourceRead(SOURCE, "SELECT * FROM src"),
            List.of(PipelineRunHarness.stream("events", SyncMode.FULL_REFRESH_OVERWRITE, List.of(), null, null))),
            null, null, null, null, null);

    @BeforeEach
    void setUp() {
        when(dbSources.findById(SOURCE)).thenReturn(Optional.of(
                DbSource.builder().id(SOURCE).dbType(DbType.POSTGRESQL).build()));
        when(gateway.verdictFor(anyString(), any())).thenReturn(new SqlReadOnlyGuard.Verdict(null, true, List.of()));
        MDC.put("requestId", "req-preview-1");
    }

    @AfterEach
    void tearDown() {
        MDC.remove("requestId");
    }

    @Test
    void aDriverFailureAnswersTheFixedWordingAndTheErrorId() {
        fetchFails(new UncategorizedSQLException("read", "SELECT * FROM src", new SQLException(RAW)));

        BusinessException e = assertThrows(BusinessException.class, this::run);

        assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.PIPELINE_PREVIEW_FAILED);
        ResponseEntity<ErrorResponse<Void>> response = new GlobalExceptionHandler().handleBusinessException(e);
        assertThat(response.getStatusCode().is5xxServerError()).isTrue();
        assertThat(response.getBody().getMessage())
                .startsWith(ExceptionMessage.PIPELINE_PREVIEW_FAILED.getMessage())
                .contains("req-preview-1")
                .doesNotContain("db-internal");
        assertThat(e.getCause().getCause().getMessage()).as("원문은 ERROR 줄이 찍는 예외에 남는다").isEqualTo(RAW);
    }

    @Test
    void aCodeDefectWithoutAMessageIsTheSameIncident() {
        fetchFails(new NullPointerException());

        BusinessException e = assertThrows(BusinessException.class, this::run);

        ResponseEntity<ErrorResponse<Void>> response = new GlobalExceptionHandler().handleBusinessException(e);
        assertThat(response.getStatusCode().is5xxServerError()).isTrue();
        assertThat(response.getBody().getMessage()).doesNotContain("NullPointerException");
    }

    @Test
    void theDatabasesRefusalOfTheStatementKeepsItsSentence() {
        String refusal = "ERROR: column \"amount\" does not exist";
        fetchFails(new StatementRefusedException(refusal, new SQLException(refusal)));

        BusinessException e = assertThrows(BusinessException.class, this::run);

        ResponseEntity<ErrorResponse<Void>> response = new GlobalExceptionHandler().handleBusinessException(e);
        assertThat(response.getStatusCode().is4xxClientError()).isTrue();
        assertThat(response.getBody().getMessage()).contains(refusal);
    }

    @Test
    void theProductsOwnRefusalKeepsItsSentence() {
        String refusal = "DB 원천의 결과가 5000000행을 넘어 싣지 않습니다.";
        fetchFails(new PipelineRunFailure(refusal));

        BusinessException e = assertThrows(BusinessException.class, this::run);

        ResponseEntity<ErrorResponse<Void>> response = new GlobalExceptionHandler().handleBusinessException(e);
        assertThat(response.getStatusCode().is4xxClientError()).isTrue();
        assertThat(response.getBody().getMessage()).contains(refusal);
    }

    private void fetchFails(RuntimeException failure) {
        when(fetcher.fetch(any(), anyString(), any(), any(), anyLong(), any())).thenThrow(failure);
    }

    private void run() {
        preview.preview(request, null, null, "admin1");
    }
}
