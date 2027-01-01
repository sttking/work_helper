package com.daquv.quvi.exception;

import com.daquv.quvi.dto.common.ErrorResponse;
import com.daquv.quvi.exception.agent.FatalAgentException;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.net.URI;
import java.sql.SQLException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — `GlobalExceptionHandler` 의 exception → HTTP response 매핑 contract.
 *          quvi-data 의 본문은 web_quvi 만이 아니라 nl2sql 직접 호출자·MCP 클라이언트에게도 그대로 간다.
 *          - 4xx: 호출부가 쓴 거절 사유를 그대로 싣는다 (사용자가 고칠 수 있는 정보),
 *          - 5xx: 그 사건의 정해진 문구와 오류 ID 만 싣는다 — 호출부가 이어 붙인 원문(DB driver·SQL 조각·
 *                 내부 주소)은 오류 ID 가 찍힌 ERROR 로그에 남긴다. web_quvi 는 quvi-data 의 5xx 본문을 통째로
 *                 버리고 자기 일반 문구로 바꾼다.
 *
 *          내부 매핑 정책:
 *          (1) **MethodArgumentNotValidException** → 400 + 첫 FieldError 메시지 (필드 에러
 *              없으면 generic "잘못된 요청입니다"),
 *          (2) **BusinessException** → enum 의 status code + 한국어 message (NOT_FOUND/404,
 *              INTERNAL_ERROR/500, EXTERNAL_SERVICE_ERROR/502 — bad gateway 로 upstream 장애
 *              구분),
 *          (3) **IllegalArgumentException** → 400. 이 코드가 던진 거절이면 그 문장, JDK·library 가 던진 것
 *              (URI.create·Enum.valueOf — 문장에 URL·enum 의 class 이름이 실린다)이면 정해진 문구만 싣는다.
 *              MCP tool 결과도 같은 판정({@code argumentRefusalMessage})을 쓴다,
 *          (4) **generic Exception** → 500 + "알 수 없는 에러" — **내부 클래스명 미노출** 잠금
 *              ("com.daquv.quvi.internal.SomeClass: sensitive info" 가 응답 body 에 들어가지
 *              않아야 함, NOT contain assertion),
 *          (5) **HttpMessageNotReadableException** → 400 + "잘못된 요청 형식" — **JSON parse
 *              에러 메시지의 DTO 클래스명 미노출** ("com.daquv.quvi.dto.SomeDto" 차단),
 *          (6) **HttpRequestMethodNotSupportedException** → 405,
 *          (7) **MissingServletRequestParameterException** → 400 + 누락 파라미터명 (사용자에게
 *              어느 param 이 부족한지 알려줘야 운영자 디버깅),
 *          (7b) **AgentException** → 500 + 일반 문구와 오류 ID — agent 실패의 원문(DB driver·provider
 *              문구)은 본문에 싣지 않는다. 이 본문은 nl2sql 직접 호출자에게 그대로 가는 자리다,
 *          (8) **DataIntegrityViolationException** → **UNIQUE 로 판별된 경우만** 409 + "다시" 안내.
 *              이 예외는 NOT NULL·CHECK·FK 위반도 함께 실어 오는데 그건 서버가 잘못 쓴 것이라
 *              사용자가 새로고침해도 달라지지 않는다 — 판별 실패는 (4) 와 같은 500 으로 떨어뜨려
 *              원문 스택이 로그에 남게 한다. 전부 409 로 뭉뚱그리면 그 부류의 버그가 사용자에게도
 *              잘못 보고되고 로그로도 추적이 끊긴다.
 *          (9) **Spring 이 4xx 로 정한 거절**(없는 경로·지원하지 않는 Content-Type·숫자 자리의 글자·업로드 한도
 *              초과·ResponseStatusException) → 그 상태 그대로 + 정해진 문구. (4) 로 떨어지면 401·404 가 500 이
 *              되어 호출자가 서버 오류와 구별하지 못한다.
 *
 *          정책 변경 (예: 5xx 에 원문을 다시 싣는 회귀) 은 nl2sql 직접 호출자·MCP 클라이언트에게 내부 구조를
 *          드러내는 정보노출이다. 운영자는 원문을 오류 ID 로 로그에서 찾는다.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: SS-I8, SS-I9
 */
class GlobalExceptionHandlerTest {

    private GlobalExceptionHandler handler;

    @BeforeEach
    void setUp() {
        MDC.clear();
        handler = new GlobalExceptionHandler();
    }

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    // --- MethodArgumentNotValidException ---

    @Test
    @DisplayName("MethodArgumentNotValidException + 필드 에러 → 400, 필드 에러 메시지")
    void handleValidationException_withFieldError() throws Exception {
        // Given
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "target");
        bindingResult.addError(new FieldError("target", "name", "이름은 필수입니다."));
        MethodParameter methodParameter = new MethodParameter(
                this.getClass().getDeclaredMethod("setUp"), -1);
        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(methodParameter, bindingResult);

        // When
        ResponseEntity<ErrorResponse<Void>> response = handler.handleValidationException(ex);

        // Then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("이름은 필수입니다.");
    }

    @Test
    @DisplayName("MethodArgumentNotValidException + 에러 없음 → 400, 기본 메시지")
    void handleValidationException_withoutFieldError() throws Exception {
        // Given
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "target");
        MethodParameter methodParameter = new MethodParameter(
                this.getClass().getDeclaredMethod("setUp"), -1);
        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(methodParameter, bindingResult);

        // When
        ResponseEntity<ErrorResponse<Void>> response = handler.handleValidationException(ex);

        // Then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("잘못된 요청입니다.");
    }

    // --- BusinessException ---

    @Test
    @DisplayName("BusinessException(NOT_FOUND) → 404")
    void handleBusinessException_notFound() {
        // Given
        BusinessException ex = new BusinessException(ExceptionMessage.NOT_FOUND);

        // When
        ResponseEntity<ErrorResponse<Void>> response = handler.handleBusinessException(ex);

        // Then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo(ExceptionMessage.NOT_FOUND.getMessage());
    }

    @Test
    @DisplayName("BusinessException(INTERNAL_ERROR) → 500")
    void handleBusinessException_internalError() {
        // Given
        BusinessException ex = new BusinessException(ExceptionMessage.INTERNAL_ERROR);

        // When
        ResponseEntity<ErrorResponse<Void>> response = handler.handleBusinessException(ex);

        // Then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    @DisplayName("BusinessException(EXTERNAL_SERVICE_ERROR) → 502")
    void handleBusinessException_externalServiceError() {
        // Given
        BusinessException ex = new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR);

        // When
        ResponseEntity<ErrorResponse<Void>> response = handler.handleBusinessException(ex);

        // Then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
    }

    @Test
    @DisplayName("BusinessException 5xx → 정해진 문구만 본문에, 호출부가 이어 붙인 원문은 싣지 않는다")
    void handleBusinessException_serverErrorHidesAppendedDetail() {
        BusinessException withDetail = new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                "Query Execution Failed: ORA-00942: table or view \"HR\".\"SALARY_SECRET\" does not exist");
        BusinessException bare = new BusinessException(HttpStatus.BAD_GATEWAY, "프록시 호출 실패 (http://10.0.0.5:9000/x)");

        assertThat(handler.handleBusinessException(withDetail).getBody().getMessage())
                .isEqualTo(ExceptionMessage.INTERNAL_ERROR.getMessage());
        assertThat(handler.handleBusinessException(bare).getBody().getMessage())
                .isEqualTo(ExceptionMessage.INTERNAL_ERROR.getMessage())
                .doesNotContain("10.0.0.5");
    }

    @Test
    @DisplayName("BusinessException 4xx → 호출부가 쓴 거절 사유는 그대로")
    void handleBusinessException_clientErrorKeepsDetail() {
        BusinessException ex = new BusinessException(ExceptionMessage.INVALID_INPUT, "name 이 비었습니다.");

        assertThat(handler.handleBusinessException(ex).getBody().getMessage()).isEqualTo("name 이 비었습니다.");
    }

    // --- IllegalArgumentException ---

    @Test
    @DisplayName("IllegalArgumentException → 400")
    void handleIllegalArgumentException() {
        // Given
        IllegalArgumentException ex = new IllegalArgumentException("잘못된 인자");

        // When
        ResponseEntity<ErrorResponse<Void>> response = handler.handleIllegalArgumentException(ex);

        // Then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("잘못된 인자");
    }

    @Test
    @DisplayName("JDK 가 던진 IllegalArgumentException → 400 + 정해진 문구, 원문(URL) 미노출")
    void handleIllegalArgumentException_thrownByJdk_hidesRawText() {
        IllegalArgumentException ex = catchIllegalArgument(() -> URI.create("http://internal-host/a b"));

        ResponseEntity<ErrorResponse<Void>> response = handler.handleIllegalArgumentException(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT.getMessage());
        assertThat(response.getBody().getMessage()).doesNotContain("internal-host");
    }

    @Test
    @DisplayName("Enum.valueOf 의 IllegalArgumentException → enum 의 class 이름 미노출")
    void handleIllegalArgumentException_fromEnumValueOf_hidesClassName() {
        IllegalArgumentException ex = catchIllegalArgument(() -> HttpStatus.valueOf("NOT_A_STATUS"));

        assertThat(GlobalExceptionHandler.argumentRefusalMessage(ex)).isNull();
        assertThat(handler.handleIllegalArgumentException(ex).getBody().getMessage())
                .isEqualTo(ExceptionMessage.INVALID_INPUT.getMessage())
                .doesNotContain("org.springframework");
    }

    private static IllegalArgumentException catchIllegalArgument(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException e) {
            return e;
        }
        throw new AssertionError("IllegalArgumentException 이 나지 않았다");
    }

    // --- generic Exception ---

    @Test
    @DisplayName("generic Exception → 500, 내부 정보 미노출")
    void handleException_genericException() {
        // Given
        Exception ex = new Exception("com.daquv.quvi.internal.SomeClass: sensitive info");

        // When
        ResponseEntity<ErrorResponse<Void>> response = handler.handleException(ex);

        // Then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("알 수 없는 에러가 발생했습니다.");
        assertThat(response.getBody().getMessage()).doesNotContain("sensitive", "internal", "SomeClass");
    }

    // --- AgentException ---

    @Test
    @DisplayName("AgentException → 500, 본문은 일반 문구 + 오류 ID. 원문(driver 문구)은 로그로만")
    void handleAgentException_hidesRawMessageAndCarriesReferenceId() {
        FatalAgentException ex = new FatalAgentException(
                "ORA-00942: table or view \"HR\".\"SALARY_SECRET\" does not exist");
        MDC.put("workflowId", "wf-500");
        try {
            ResponseEntity<ErrorResponse<Void>> response = handler.handleAgentException(ex);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().getMessage())
                    .doesNotContain("SALARY_SECRET", "ORA-00942")
                    .contains("wf-500");
        } finally {
            MDC.remove("workflowId");
        }
    }

    // --- HttpMessageNotReadableException ---

    @Test
    @DisplayName("HttpMessageNotReadableException → 400, 내부 클래스명 미노출")
    void handleHttpMessageNotReadableException() {
        // Given
        HttpMessageNotReadableException ex = new HttpMessageNotReadableException(
                "JSON parse error: Unrecognized field \"foo\" (class com.daquv.quvi.dto.SomeDto)",
                mock(HttpInputMessage.class));

        // When
        ResponseEntity<ErrorResponse<Void>> response = handler.handleHttpMessageNotReadableException(ex);

        // Then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("잘못된 요청 형식입니다.");
        assertThat(response.getBody().getMessage()).doesNotContain("SomeDto", "com.daquv");
    }

    // --- HttpRequestMethodNotSupportedException ---

    @Test
    @DisplayName("HttpRequestMethodNotSupportedException → 405")
    void handleHttpRequestMethodNotSupportedException() {
        // Given
        HttpRequestMethodNotSupportedException ex = new HttpRequestMethodNotSupportedException("GET");

        // When
        ResponseEntity<ErrorResponse<Void>> response = handler.handleHttpRequestMethodNotSupportedException(ex);

        // Then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("지원하지 않는 HTTP 메서드입니다.");
    }

    // --- MissingServletRequestParameterException ---

    @Test
    @DisplayName("MissingServletRequestParameterException → 400, 파라미터명 포함")
    void handleMissingServletRequestParameterException() {
        // Given
        MissingServletRequestParameterException ex =
                new MissingServletRequestParameterException("userId", "String");

        // When
        ResponseEntity<ErrorResponse<Void>> response = handler.handleMissingServletRequestParameterException(ex);

        // Then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).contains("userId");
    }

    // --- DataIntegrityViolationException ---

    private static DataIntegrityViolationException integrityViolation(String constraintName) {
        ConstraintViolationException hibernate = new ConstraintViolationException(
                "could not execute statement", new SQLException("integrity constraint violated"), constraintName);
        return new DataIntegrityViolationException("could not execute statement", hibernate);
    }

    @Test
    @DisplayName("UNIQUE 위반 → 409")
    void handleDataIntegrityViolation_uniqueConstraint() {
        DataIntegrityViolationException ex =
                integrityViolation("uq_quvi_origin_db_connection_id_name");

        ResponseEntity<ErrorResponse<Void>> response = handler.handleDataIntegrityViolationException(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).contains("이미 같은 값이");
    }

    @Test
    @DisplayName("CHECK 위반 → 409 아님, 500 — 새로고침으로 달라지지 않는 서버 결함이다")
    void handleDataIntegrityViolation_checkConstraintIsNotConflict() {
        DataIntegrityViolationException ex = integrityViolation("ck_quvi_layer_version_status");

        ResponseEntity<ErrorResponse<Void>> response = handler.handleDataIntegrityViolationException(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("알 수 없는 에러가 발생했습니다.");
    }

    @Test
    @DisplayName("FK 위반 → 500")
    void handleDataIntegrityViolation_foreignKeyIsNotConflict() {
        DataIntegrityViolationException ex = integrityViolation("fk_quvi_layer_version_db_connection_id");

        ResponseEntity<ErrorResponse<Void>> response = handler.handleDataIntegrityViolationException(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    @DisplayName("제약 이름을 못 얻으면 → 500. 판별 실패는 UNIQUE 로 넘겨짚지 않는다")
    void handleDataIntegrityViolation_unknownConstraintFallsBackTo500() {
        assertThat(handler.handleDataIntegrityViolationException(integrityViolation(null)).getStatusCode())
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(handler.handleDataIntegrityViolationException(
                        new DataIntegrityViolationException("NOT NULL check constraint violated"))
                        .getStatusCode())
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    @DisplayName("제약 이름이 스키마로 한정돼 와도 UNIQUE 로 판별한다")
    void handleDataIntegrityViolation_schemaQualifiedUniqueName() {
        DataIntegrityViolationException ex =
                integrityViolation("PUBLIC.UQ_QUVI_LAYER_VERSION_DB_CONNECTION_ID_BRANCH_NAME_VERSION");

        ResponseEntity<ErrorResponse<Void>> response = handler.handleDataIntegrityViolationException(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    /** main 쓰기 거절은 화면이 Branch 를 파고 다시 보낼 좌표를 싣는다 — code 가 사건을, data 가 어느 Universe 의 어느 main 인지를 말한다. */
    @Test
    void handleMainVersionNotWritable_carriesCodeAndTheMainItRefused() {
        ResponseEntity<ErrorResponse<Map<String, Long>>> response =
                handler.handleMainVersionNotWritable(new MainVersionNotWritableException(7L, 42L));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().getCode()).isEqualTo(MainVersionNotWritableException.CODE);
        assertThat(response.getBody().getData()).isEqualTo(Map.of("universeId", 7L, "versionId", 42L));
        assertThat(response.getBody().getMessage()).isEqualTo(ExceptionMessage.MAIN_VERSION_NOT_WRITABLE.getMessage());
    }

    @Test
    void handleBusinessException_carriesNoCode() {
        ResponseEntity<ErrorResponse<Void>> response =
                handler.handleBusinessException(new BusinessException(ExceptionMessage.PR_OPEN_VERSION_NOT_WRITABLE));

        assertThat(response.getBody().getCode()).isNull();
    }

    // --- 오류 ID ---

    @Test
    @DisplayName("서버 오류(5xx)는 문장 끝과 errorId 에 요청 ID 를 싣고, 4xx 는 errorId 만 싣고 문장은 그대로다")
    void serverErrorCarriesRequestIdInSentenceAndClientErrorOnlyInField() {
        MDC.put("requestId", "req-1234");

        ErrorResponse<Void> server = handler.handleException(new Exception("boom")).getBody();
        ErrorResponse<Void> client = handler.handleBusinessException(
                new BusinessException(ExceptionMessage.NOT_FOUND)).getBody();

        assertThat(server.getMessage()).isEqualTo("알 수 없는 에러가 발생했습니다. (오류 ID: req-1234)");
        assertThat(server.getErrorId()).isEqualTo("req-1234");
        assertThat(client.getMessage()).isEqualTo(ExceptionMessage.NOT_FOUND.getMessage());
        assertThat(client.getErrorId()).isEqualTo("req-1234");
    }

    @Test
    @DisplayName("agent 실행 안의 오류는 workflowId 가 오류 ID 다 — trace 와 모든 로그 줄의 키")
    void workflowIdWinsOverRequestId() {
        MDC.put("requestId", "req-1234");
        MDC.put("workflowId", "wf-9");

        assertThat(handler.handleException(new Exception("boom")).getBody().getErrorId()).isEqualTo("wf-9");
    }

    // --- Spring 이 4xx 로 정한 거절 ---

    @Test
    @DisplayName("Spring 이 4xx 로 정한 거절 → 그 상태 그대로, 원문 대신 정해진 문구")
    void springRejectionKeepsItsStatus() {
        assertRejected(new NoResourceFoundException(HttpMethod.GET, "/api/nowhere"),
                HttpStatus.NOT_FOUND, "요청한 주소를 찾을 수 없습니다.");
        assertRejected(new HttpMediaTypeNotSupportedException("Content-Type 'text/plain' is not supported"),
                HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않는 Content-Type 입니다.");
        assertRejected(new MethodArgumentTypeMismatchException("abc", long.class, "size", null,
                        new NumberFormatException("For input string: \"abc\"")),
                HttpStatus.BAD_REQUEST, "잘못된 요청 형식입니다.");
        assertRejected(new MaxUploadSizeExceededException(12L * 1024 * 1024),
                HttpStatus.PAYLOAD_TOO_LARGE, "요청 크기가 허용 한도를 넘었습니다.");
        assertRejected(new ResponseStatusException(HttpStatus.UNAUTHORIZED),
                HttpStatus.UNAUTHORIZED, "인증이 필요합니다.");
    }

    @Test
    @DisplayName("ResponseStatusException 의 사유는 던진 쪽이 쓴 문장이라 그대로 싣는다")
    void responseStatusReasonIsShownAsIs() {
        assertRejected(new ResponseStatusException(HttpStatus.NOT_FOUND, "파일이 없습니다."),
                HttpStatus.NOT_FOUND, "파일이 없습니다.");
    }

    @Test
    @DisplayName("Spring 이 5xx 로 정한 예외는 지금처럼 500 과 일반 문구다")
    void springServerErrorStaysUnknownError() {
        ResponseEntity<ErrorResponse<Void>> response =
                handler.handleException(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "pool exhausted"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody().getMessage()).isEqualTo("알 수 없는 에러가 발생했습니다.");
    }

    private void assertRejected(Exception e, HttpStatus status, String message) {
        ResponseEntity<ErrorResponse<Void>> response = handler.handleException(e);

        assertThat(response.getStatusCode()).as(e.getClass().getSimpleName()).isEqualTo(status);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).as(e.getClass().getSimpleName()).isEqualTo(message);
    }
}
