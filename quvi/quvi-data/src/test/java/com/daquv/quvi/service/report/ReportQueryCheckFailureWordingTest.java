package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.common.ErrorResponse;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.dto.report.SqlEditPreviewRequest;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.savedsql.FormatFieldResolver;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.sql.access.AccessDenialGrade;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.sql.SQLException;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 보고서 질의 수정 검사가 실패하면, DB 가 그 사람이 쓴 문장을 거부한 사유만 원문 그대로 화면에 낸다.
 * pool 고갈·적재·결과 처리처럼 DB 의 거부가 아닌 실패는 서버 사건이라 정해진 문구만 내고 원문(내부 주소·파일 경로)은 오류
 * 로그에 남긴다. 문장을 보내기 전의 거절은 그 사람이 할 일을 적은 문장이라 그대로 낸다. 가린 컬럼 때문에 실행기가 원문을 뺀
 * 거부는 뺀 채로 낸다.
 *
 * Rule: SS-A4, DM-O1
 */
class ReportQueryCheckFailureWordingTest {

    private static final String ACTOR = "actor";
    private static final String OWNER = "owner";
    private static final String RAW_INCIDENT =
            "Connection is not available, request timed out after 30000ms (jdbc:postgresql://10.0.0.5:5432/db)";

    private final ReportCrudService crudService = mock(ReportCrudService.class);
    private final ReportService reportService = mock(ReportService.class);
    private final ReportWorkflowTracker workflowTracker = mock(ReportWorkflowTracker.class);
    private final ReportDatasetSource datasetSource = mock(ReportDatasetSource.class);
    private final ReportDatasetRunner datasetRunner = mock(ReportDatasetRunner.class);

    @Test
    void theDatabasesRefusalKeepsItsRawText() {
        String refusal = "ERROR: column \"amout\" does not exist";
        ResponseEntity<ErrorResponse<Void>> response = answerTo(
                new StatementRefusedException("Query Execution Failed: " + refusal, new SQLException(refusal)));

        assertThat(response.getStatusCode().is4xxClientError()).isTrue();
        assertThat(response.getBody().getMessage()).contains(refusal);
    }

    @Test
    void aRefusalWhoseRawTextWasWithheldStaysWithoutIt() {
        SQLException raw = new SQLException("invalid input syntax for type integer: \"ORIGINAL-VALUE\"", "22P02");
        RuntimeException withheld = AccessDenialGrade.withoutMaskedValues(
                new StatementRefusedException("Query Execution Failed: " + raw.getMessage(), raw));

        ResponseEntity<ErrorResponse<Void>> response = answerTo(withheld);

        assertThat(response.getStatusCode().is4xxClientError()).isTrue();
        assertThat(response.getBody().getMessage()).contains("22P02", "Masking").doesNotContain("ORIGINAL-VALUE");
    }

    @Test
    void anUnexpectedFailureAnswersAsAServerIncident() {
        assertServerIncident(answerTo(new IllegalStateException(RAW_INCIDENT)));
    }

    @Test
    void aServerIncidentFromTheRunnerStaysAServerIncident() {
        assertServerIncident(answerTo(new BusinessException(ExceptionMessage.DB_CONNECTION_FAILED, RAW_INCIDENT)));
    }

    private static void assertServerIncident(ResponseEntity<ErrorResponse<Void>> response) {
        assertThat(response.getStatusCode().is5xxServerError()).isTrue();
        assertThat(response.getBody().getMessage()).doesNotContain("10.0.0.5");
    }

    @Test
    void aRefusalBeforeTheStatementIsSentKeepsItsSentence() {
        String refusal = "Access Rule 때문에 이 데이터를 조회할 수 없습니다.";
        ResponseEntity<ErrorResponse<Void>> response = answerTo(
                new RefusedBeforeExecutionException(ExceptionMessage.NOT_AUTHORIZED, refusal,
                        new IllegalStateException("internal detail")));

        assertThat(response.getStatusCode().is4xxClientError()).isTrue();
        assertThat(response.getBody().getMessage()).contains(refusal).doesNotContain("internal detail");
    }

    private ResponseEntity<ErrorResponse<Void>> answerTo(RuntimeException failure) {
        DatasetInfo current = new DatasetInfo();
        current.setSqlQuery("select 1");
        Report report = mock(Report.class);
        when(report.getUserId()).thenReturn(OWNER);
        when(report.getUniverseId()).thenReturn(7L);
        when(crudService.requireWritable(any(), eq(ReportActor.owner(ACTOR)))).thenReturn(report);
        ReportDetailResponse detail = mock(ReportDetailResponse.class);
        when(crudService.getDetail(any(), eq(new ReportActor(OWNER, false, 7L)))).thenReturn(detail);
        when(reportService.resolveDatasetInfo(detail, 0)).thenReturn(current);
        when(workflowTracker.runSync(anyString(), anyString(), anyString(), anyString(), any()))
                .thenAnswer(inv -> inv.<Function<String, Object>>getArgument(4).apply("node"));
        when(datasetSource.forRun(any(), eq(ACTOR))).thenReturn(Optional.of(mock(DbSource.class)));
        when(datasetRunner.run(anyString(), any(), anyString(), eq(ACTOR))).thenThrow(failure);

        SqlEditPreviewRequest request = new SqlEditPreviewRequest();
        request.setReportId(1L);
        request.setDatasetIndex(0);
        request.setSql("select amout from orders");
        ReportSqlEditService service = new ReportSqlEditService(crudService, reportService,
                mock(ReportDataStorageService.class), workflowTracker, mock(ReportDocumentRecorder.class),
                mock(SavedSqlBindingService.class), datasetSource, datasetRunner, new ObjectMapper(),
                mock(FormatFieldResolver.class));

        BusinessException e = assertThrows(BusinessException.class, () -> service.preview(request, ACTOR, false));
        return new GlobalExceptionHandler().handleBusinessException(e);
    }
}
