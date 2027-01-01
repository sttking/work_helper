package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.common.ErrorResponse;
import com.daquv.quvi.dto.pipeline.PipelineObjectKind;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.PipelineObject;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.PipelineObjectRepository;
import com.daquv.quvi.service.sql.PipelineTargetConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.UncategorizedSQLException;

import java.sql.SQLException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — dropping a Pipeline Object that fails on the target database (a driver failure on the product's
 * own DROP, a pool failure, a code defect) answers the incident's fixed wording and the error ID, and the raw text
 * rides only on the exception the ERROR log line prints; the product's own refusal (a schema that still holds tables)
 * keeps its sentence as a request refusal.
 *
 * Rule: SS-I9
 */
class PipelineObjectDropFailureWordingTest {

    private static final long OBJECT = 9L;
    private static final long TARGET = 5L;
    private static final String RAW = "ERROR: permission denied for schema demo_secret at 10.0.0.12";

    private final PipelineObjectRepository objects = mock(PipelineObjectRepository.class);
    private final DbSourceRepository dbSources = mock(DbSourceRepository.class);
    private final PipelineTargetConnection targets = mock(PipelineTargetConnection.class);
    private final PipelineService service = new PipelineService(null, null, null, null, objects, dbSources, null,
            null, null, null, targets, null, null, null, null, null, null, null, null);

    @BeforeEach
    void setUp() {
        when(objects.findById(OBJECT)).thenReturn(Optional.of(PipelineObject.builder().pipelineObjectId(OBJECT)
                .dbSourceId(TARGET).kind(PipelineObjectKind.SCHEMA).schemaName("demo").build()));
        when(dbSources.findById(TARGET)).thenReturn(Optional.of(
                DbSource.builder().id(TARGET).dbType(DbType.POSTGRESQL).build()));
        MDC.put("requestId", "req-drop-1");
    }

    @AfterEach
    void tearDown() {
        MDC.remove("requestId");
    }

    @Test
    void theTargetDatabasesFailureAnswersTheFixedWordingAndTheErrorId() {
        when(targets.inTarget(any(), any(), any()))
                .thenThrow(new UncategorizedSQLException("drop", "DROP SCHEMA \"demo\"", new SQLException(RAW)));

        BusinessException e = assertThrows(BusinessException.class, () -> service.dropObject(OBJECT));

        assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.PIPELINE_OBJECT_DROP_FAILED);
        ResponseEntity<ErrorResponse<Void>> response = new GlobalExceptionHandler().handleBusinessException(e);
        assertThat(response.getStatusCode().is5xxServerError()).isTrue();
        assertThat(response.getBody().getMessage())
                .startsWith(ExceptionMessage.PIPELINE_OBJECT_DROP_FAILED.getMessage())
                .contains("req-drop-1")
                .doesNotContain("demo_secret");
        assertThat(e.getCause().getCause().getMessage()).as("원문은 ERROR 줄이 찍는 예외에 남는다").isEqualTo(RAW);
    }

    @Test
    void aCodeDefectIsTheSameIncident() {
        when(targets.inTarget(any(), any(), any())).thenThrow(new IllegalStateException("pool closed: HikariPool-7"));

        BusinessException e = assertThrows(BusinessException.class, () -> service.dropObject(OBJECT));

        ResponseEntity<ErrorResponse<Void>> response = new GlobalExceptionHandler().handleBusinessException(e);
        assertThat(response.getStatusCode().is5xxServerError()).isTrue();
        assertThat(response.getBody().getMessage()).doesNotContain("HikariPool");
    }

    @Test
    void theProductsOwnRefusalKeepsItsSentence() {
        String refusal = "스키마 \"demo\" 이(가) 비어 있지 않아 지우지 않습니다.";
        when(targets.inTarget(any(), any(), any())).thenThrow(new PipelineRunFailure(refusal));

        BusinessException e = assertThrows(BusinessException.class, () -> service.dropObject(OBJECT));

        ResponseEntity<ErrorResponse<Void>> response = new GlobalExceptionHandler().handleBusinessException(e);
        assertThat(response.getStatusCode().is4xxClientError()).isTrue();
        assertThat(response.getBody().getMessage()).isEqualTo(refusal);
    }
}
