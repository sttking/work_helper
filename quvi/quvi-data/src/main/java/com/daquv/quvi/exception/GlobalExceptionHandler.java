package com.daquv.quvi.exception;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.ErrorResponse;
import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.exception.agent.AgentException;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.i18n.PersonUiLanguage;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.service.workflow.WorkflowLogLifecycle;
import com.daquv.quvi.util.UniqueViolation;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Method;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;
import java.util.concurrent.CompletionException;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    public static final String MALFORMED_REQUEST_MESSAGE = "잘못된 요청 형식입니다.";

    private static final ExceptionHandlerMethodResolver HANDLERS =
            new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class);

    private static final String OWN_PACKAGE = "com.daquv.";

    // 생성자 밖에서 — 손으로 만든 처리기(test)에는 없고, 그때 실패 문장은 한국어다.
    private PersonUiLanguage personUiLanguage;

    @Autowired(required = false)
    void setPersonUiLanguage(PersonUiLanguage personUiLanguage) {
        this.personUiLanguage = personUiLanguage;
    }

    /**
     * 응답을 이미 쓰기 시작한 stream 이 실패를 실을 때 — 그 실패가 응답 전에 났으면 이 처리기가 냈을 status·본문이다(로그도 같다).
     * 받는 쪽이 이미 떠난 실패면 null.
     */
    public ResponseEntity<?> responseFor(Throwable error) {
        Throwable cause = unwrapped(error);
        Exception exception = cause instanceof Exception e ? e : new IllegalStateException(cause);
        Method handler = HANDLERS.resolveMethodByThrowable(exception);
        try {
            return handler.invoke(this, exception) instanceof ResponseEntity<?> response ? response : null;
        } catch (ReflectiveOperationException e) {
            return handleException(exception);
        }
    }

    /**
     * 질문 turn 의 실패 — {@link #responseFor} 와 같되, 서버 오류(5xx)면 WebSocket 진입과 같은 문장을 그 사람({@code userId})의
     * 언어로 싣고 오류 ID 는 {@code turnWorkflowId} 다. 그 ID 가 null(turn 이 서기 전)이면 요청 ID 다.
     */
    public ResponseEntity<?> responseForTurn(Throwable error, String turnWorkflowId, String userId) {
        // 처리기의 로그 줄도 그 turn 의 ID 로 찍는다 — 세션 진입의 새 turn 은 요청에 workflowId 가 없어 이 thread 의 MDC 에 없다.
        ResponseEntity<?> response = WorkflowLogLifecycle.within(turnWorkflowId, () -> responseFor(error));
        if (response == null || !response.getStatusCode().is5xxServerError()) {
            return response;
        }
        String errorId = turnWorkflowId != null ? turnWorkflowId : AgentExceptions.currentReferenceId();
        return ResponseEntity.status(response.getStatusCode()).body(ErrorResponse.error(null,
                AgentExceptions.userMessage(unwrapped(error), errorId, languageOf(userId)), errorId));
    }

    private static Throwable unwrapped(Throwable error) {
        return error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse<Void>> handleValidationException(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(error -> error.getDefaultMessage())
                .orElse("잘못된 요청입니다.");
        log.warn("Validation failed: {}", message);
        return ResponseEntity.badRequest()
                .body(body(HttpStatus.BAD_REQUEST, message));
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse<Void>> handleBusinessException(BusinessException e) {
        boolean serverError = e.getHttpStatus().is5xxServerError();
        if (carriesDbRefusalText(e)) {
            logDbRefusal(serverError, "BusinessException", e.getHttpStatus(), e.getMessage(), e);
        } else if (serverError) {
            log.error("BusinessException [오류 ID: {}]: [{}] {}", AgentExceptions.currentReferenceId(),
                    e.getHttpStatus(), e.getMessage(), e);
        } else if (e.getCause() != null) {
            log.warn("BusinessException: [{}] {}", e.getHttpStatus(), e.getMessage(), e);
        } else {
            log.warn("BusinessException: [{}] {}", e.getHttpStatus(), e.getMessage());
        }
        return ResponseEntity.status(e.getHttpStatus())
                .body(body(e.getHttpStatus(), serverError ? serverErrorNotice(e) : e.getMessage()));
    }

    // DB 가 문장을 거부한 원문(드라이버·DB Proxy 가 실어 온 것)은 문장 조각과 조건 값을 되풀이한다 — 메시지도 스택(cause 의
    // 메시지를 함께 찍는다)도 싣지 않고 길이·SQLState·cause 의 type 만 남긴다. 원문은 4xx 면 응답 본문에, agent 실행이면
    // Masking 을 거친 SQL 시도에 남는다.
    private static boolean carriesDbRefusalText(Throwable e) {
        for (Throwable t = e; t != null; t = DbRefusalText.next(t)) {
            if (t instanceof StatementRefusedException
                    || (t instanceof BusinessException be && be.getExceptionMessage() == ExceptionMessage.PROXY_QUERY_FAILED)) {
                return true;
            }
        }
        return false;
    }

    private static void logDbRefusal(boolean error, String label, Object status, String message, Throwable e) {
        SQLException sqlError = null;
        StringJoiner causes = new StringJoiner("<");
        for (Throwable t = e; t != null; t = DbRefusalText.next(t)) {
            causes.add(t.getClass().getSimpleName());
            if (sqlError == null && t instanceof SQLException se) {
                sqlError = se;
            }
        }
        Object[] args = {label, AgentExceptions.currentReferenceId(), status, message == null ? 0 : message.length(),
                sqlError == null ? null : sqlError.getSQLState(), sqlError == null ? null : sqlError.getErrorCode(), causes};
        String format = "{} [오류 ID: {}]: [{}] DB 거부 원문 생략 (chars={}, sqlState={}, vendorCode={}, causes={})";
        if (error) {
            log.error(format, args);
        } else {
            log.warn(format, args);
        }
    }

    // 5xx 의 message 에는 호출부가 이어 붙인 원문(DB driver·SQL·내부 주소)이 섞여 있다 — 본문에는 그 사건의 정해진
    // 문구만 싣고 원문은 위 ERROR 로그에 남긴다(DB 거부 원문은 길이만). HttpStatus 로 만든 예외는 정해진 문구가 없어 일반 문구다.
    private static String serverErrorNotice(BusinessException e) {
        return e.getExceptionMessage() != null
                ? e.getExceptionMessage().getMessage()
                : ExceptionMessage.INTERNAL_ERROR.getMessage();
    }

    // 모든 오류 본문은 errorId 를 싣고, 서버 오류(5xx)는 문장 끝에도 붙인다 — 4xx 는 사용자가 고칠 거절이라 문장을 건드리지 않는다.
    // 처리기 밖에서 본문을 직접 쓰는 자리(security handler·filter)도 이것으로 만든다.
    // ID 는 한국어판으로 붙인다 — 앞의 문장이 ExceptionMessage 의 한국어 문장이라, 사람의 언어로 붙이면 한 문장에 두 언어가 선다.
    public static ErrorResponse<Void> body(HttpStatus status, String message) {
        String errorId = AgentExceptions.currentReferenceId();
        String shown = status.is5xxServerError()
                ? AgentExceptions.withReference(message, errorId, UiLanguage.KO) : message;
        return ErrorResponse.error(null, shown, errorId);
    }

    // 본문에는 사용자용 문구만 — 원문(DB driver·provider 문구)은 로그에 남기고, 둘을 잇는 것은 오류 ID 다.
    // 사용자에게 쓴 문구로 끝나는 실패(사용자 행동 요구·4xx 거절·provider 안내)는 서버 결함이 아니라 WARN 이다 —
    // ERROR 와 스택은 원문을 감춘 실패에만 남겨야 ERROR 로그가 진짜 결함을 가리킨다.
    @ExceptionHandler(AgentException.class)
    public ResponseEntity<ErrorResponse<Void>> handleAgentException(AgentException e) {
        String referenceId = AgentExceptions.currentReferenceId();
        if (carriesDbRefusalText(e)) {
            logDbRefusal(!AgentExceptions.isWrittenForUser(e), "AgentException", HttpStatus.INTERNAL_SERVER_ERROR,
                    AgentExceptions.rootMessage(e), e);
        } else if (AgentExceptions.isWrittenForUser(e)) {
            log.warn("AgentException [오류 ID: {}]: {}", referenceId, AgentExceptions.rootMessage(e));
        } else {
            log.error("AgentException [오류 ID: {}]: {}", referenceId, AgentExceptions.rootMessage(e), e);
        }
        return ResponseEntity.internalServerError()
                .body(ErrorResponse.error(null, AgentExceptions.userMessage(e, referenceId, requestLanguage()),
                        referenceId));
    }

    // 요청 thread 의 사람 — 요청 밖(stream 완료 thread)이면 사람이 없어 배포 언어다.
    private UiLanguage requestLanguage() {
        return languageOf(AuthContext.getCurrentUserIdOrNull());
    }

    private UiLanguage languageOf(String userId) {
        return personUiLanguage != null ? personUiLanguage.of(userId) : null;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse<Void>> handleHttpMessageNotReadableException(HttpMessageNotReadableException e) {
        log.warn("HttpMessageNotReadableException: {}", e.getMessage());
        // 옛 값을 보낸 연동은 형식 오류가 아니라 바꿀 값을 들어야 한다 — 그 문장만 본문으로 낸다.
        String retired = retiredOptionMessage(e);
        return ResponseEntity.badRequest()
                .body(body(HttpStatus.BAD_REQUEST, retired != null ? retired : MALFORMED_REQUEST_MESSAGE));
    }

    /** 요청 본문이 은퇴한 실행 옵션을 실어 왔으면 그 안내 문장, 아니면 null. WebSocket 진입도 같은 판정을 쓴다. */
    public static String retiredOptionMessage(Throwable e) {
        for (Throwable t = e; t != null && t != t.getCause(); t = t.getCause()) {
            if (t instanceof SqlExecutionOption.RetiredOptionException) {
                return t.getMessage();
            }
        }
        return null;
    }

    // @PreAuthorize 거부는 핸들러 호출 안에서 던져져 security chain 의 403 처리보다 여기 Exception 처리기에
    // 먼저 잡힌다 — 없으면 역할 거부가 500 으로 나가고 Audit Log 사유도 서버 오류와 구별되지 않는다.
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse<Void>> handleAccessDeniedException(AccessDeniedException e) {
        log.warn("AccessDeniedException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(body(HttpStatus.FORBIDDEN, "접근 권한이 없습니다."));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse<Void>> handleHttpRequestMethodNotSupportedException(HttpRequestMethodNotSupportedException e) {
        log.warn("HttpRequestMethodNotSupportedException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(body(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 HTTP 메서드입니다."));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse<Void>> handleMissingServletRequestParameterException(MissingServletRequestParameterException e) {
        log.warn("MissingServletRequestParameterException: {}", e.getMessage());
        return ResponseEntity.badRequest()
                .body(body(HttpStatus.BAD_REQUEST, "필수 요청 파라미터가 누락되었습니다: " + e.getParameterName()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse<Void>> handleIllegalArgumentException(IllegalArgumentException e) {
        String refusal = argumentRefusalMessage(e);
        if (refusal != null) {
            log.warn("IllegalArgumentException: {}", refusal);
            return ResponseEntity.badRequest().body(body(HttpStatus.BAD_REQUEST, refusal));
        }
        log.warn("IllegalArgumentException [오류 ID: {}]: {}", AgentExceptions.currentReferenceId(), e.getMessage(), e);
        return ResponseEntity.badRequest()
                .body(body(HttpStatus.BAD_REQUEST, ExceptionMessage.INVALID_INPUT.getMessage()));
    }

    /** com.daquv 코드가 직접 던진 인자 거절이면 그 문장, 아니면 null. MCP tool 결과도 같은 판정을 쓴다. */
    public static String argumentRefusalMessage(Throwable e) {
        if (!(e instanceof IllegalArgumentException) || e.getMessage() == null) {
            return null;
        }
        // IllegalArgumentException 은 JDK·Spring·Jackson·driver 도 던지고, 그 문장에는 내부 값(URL·경로·enum 의 class 이름·
        // SQL 조각)이 실린다 — 호출자가 고칠 수 있게 쓴 거절은 이 코드가 던진 것뿐이라 던진 자리(맨 위 frame)로 가린다.
        StackTraceElement[] frames = e.getStackTrace();
        return frames.length > 0 && frames[0].getClassName().startsWith(OWN_PACKAGE) ? e.getMessage() : null;
    }

    /**
     * UNIQUE 제약이 요청 하나를 거부한 자리. 여기까지 올라왔다는 건 흡수 지점이 없다는 뜻이라
     * (있으면 서비스가 트랜잭션 경계에서 처리한다), 사용자에게 "다시" 를 요구하는 게
     * 맞는 응답이다. 종전엔 아래 catch-all 로 떨어져 500 "알 수 없는 에러" 가 됐다.
     *
     * <p>UNIQUE 로 <b>판별된</b> 경우만 그렇게 답한다. DataIntegrityViolationException 은 NOT NULL·
     * CHECK·FK 위반도 함께 실어 오는데 그건 서버가 잘못 쓴 것이라, 사용자가 새로고침해도 달라지지
     * 않고 원문 스택이 없으면 진단도 못 한다. 판별 실패는 "모름" 으로 두고 catch-all 과 같은 취급을
     * 한다.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse<Void>> handleDataIntegrityViolationException(
            DataIntegrityViolationException e) {
        String constraint = UniqueViolation.constraintOf(e);
        if (constraint == null) {
            log.error("DataIntegrityViolation — UNIQUE 로 판별되지 않음", e);
            return ResponseEntity.internalServerError()
                    .body(body(HttpStatus.INTERNAL_SERVER_ERROR, "알 수 없는 에러가 발생했습니다."));
        }
        log.warn("UNIQUE 위반으로 거부: constraint={}, {}", constraint, e.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(body(HttpStatus.CONFLICT, "이미 같은 값이 등록되어 있어 반영되지 않았습니다. 화면을 새로고침한 뒤 다시 확인해주세요."));
    }

    // 화면이 Branch 를 파고 다시 보낼 좌표다 — 문장은 사람에게, code·data 는 화면의 공용 쓰기 계층에게 간다.
    @ExceptionHandler(MainVersionNotWritableException.class)
    public ResponseEntity<ErrorResponse<Map<String, Long>>> handleMainVersionNotWritable(MainVersionNotWritableException e) {
        log.warn("MainVersionNotWritableException: universeId={} versionId={}", e.getUniverseId(), e.getVersionId());
        Map<String, Long> where = new LinkedHashMap<>();
        where.put("universeId", e.getUniverseId());
        where.put("versionId", e.getVersionId());
        return ResponseEntity.status(e.getHttpStatus())
                .body(ErrorResponse.<Map<String, Long>>builder()
                        .success(false)
                        .code(MainVersionNotWritableException.CODE)
                        .data(where)
                        .message(e.getMessage())
                        .errorId(AgentExceptions.currentReferenceId())
                        .build());
    }

    // 메시지 한 줄만 보내면 "어느 행이 왜" 가 사라진다 — 행별 사유를 data 로 함께 보낸다.
    @ExceptionHandler(RejectedRowsException.class)
    public ResponseEntity<ErrorResponse<Object>> handleRejectedRowsException(RejectedRowsException e) {
        log.warn("RejectedRowsException: [{}] {}", e.getHttpStatus(), e.getMessage());
        return ResponseEntity.status(e.getHttpStatus())
                .body(ErrorResponse.error(e.getData(), e.getMessage(), AgentExceptions.currentReferenceId()));
    }

    @ExceptionHandler(ApprovalRefusalException.class)
    public ResponseEntity<ErrorResponse<Void>> handleApprovalRefusal(ApprovalRefusalException e) {
        log.warn("ApprovalRefusalException: [{}] {}", e.getRefusal(), e.getMessage());
        return ResponseEntity.status(e.getHttpStatus())
                .body(ErrorResponse.<Void>builder()
                        .success(false)
                        .code(e.getRefusal().name())
                        .message(e.getMessage())
                        .errorId(AgentExceptions.currentReferenceId())
                        .build());
    }

    @ExceptionHandler(AccessRefusalException.class)
    public ResponseEntity<ErrorResponse<Void>> handleAccessRefusal(AccessRefusalException e) {
        log.warn("AccessRefusalException: [{}] {}", e.getCode(), e.getMessage());
        return ResponseEntity.status(e.getHttpStatus())
                .body(ErrorResponse.<Void>builder()
                        .success(false)
                        .code(e.getCode())
                        .message(e.getMessage())
                        .errorId(AgentExceptions.currentReferenceId())
                        .build());
    }

    /**
     * client 가 먼저 끊은 뒤 서버가 그 응답에 쓰려 한 경우 — <b>서버 오류가 아니다.</b> SSE 처럼 오래
     * 열려 있는 응답에서는 정상 종료 방식이 이것뿐이라, {@code Exception} 핸들러로 흘려보내면 이탈
     * 한 번마다 ERROR 와 스택이 쌓여 진짜 오류를 덮는다(2026-08-24: MCP 스트림 이탈마다 ERROR).
     *
     * <p>응답이 이미 못 쓰는 상태라 <b>본문을 돌려주지 않는다</b> — 쓰려 하면 같은 예외가 다시 난다.
     */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public void handleClientGone(AsyncRequestNotUsableException e) {
        log.debug("client 가 먼저 끊긴 응답에 쓰기 시도: {}", e.getMessage());
    }

    // Spring 이 4xx 로 정한 거절(없는 경로·지원하지 않는 Content-Type·숫자 자리의 글자·업로드 한도 초과·ResponseStatusException)도
    // 이 처리기에 Spring 의 기본 처리보다 먼저 잡힌다 — 그 상태 그대로 WARN 으로 낸다. 500 으로 바꾸면 호출자는 거절을 서버
    // 오류와 구별하지 못하고, 정상 거절이 ERROR 로그를 채워 진짜 결함을 가린다.
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse<Void>> handleException(Exception e) {
        HttpStatus rejected = SpringRequestRejection.statusOf(e);
        if (rejected != null && rejected.is4xxClientError()) {
            log.warn("Request rejected by Spring: [{}] {}", rejected, e.getMessage());
            return ResponseEntity.status(rejected).body(body(rejected, rejectionNotice(rejected, e)));
        }
        log.error("Unhandled exception", e);
        return ResponseEntity.internalServerError()
                .body(body(HttpStatus.INTERNAL_SERVER_ERROR, "알 수 없는 에러가 발생했습니다."));
    }

    // Spring 예외의 원문은 영어이고 type 이름이 섞인다 — 상태별 정해진 문구를 싣고, 던진 쪽이 쓴 사유만 그대로 싣는다.
    private static String rejectionNotice(HttpStatus status, Exception e) {
        if (e instanceof ResponseStatusException rse && rse.getReason() != null) {
            return rse.getReason();
        }
        return switch (status) {
            case UNAUTHORIZED -> ExceptionMessage.NOT_AUTHENTICATED.getMessage();
            case NOT_FOUND -> "요청한 주소를 찾을 수 없습니다.";
            case PAYLOAD_TOO_LARGE -> "요청 크기가 허용 한도를 넘었습니다.";
            case UNSUPPORTED_MEDIA_TYPE -> "지원하지 않는 Content-Type 입니다.";
            default -> MALFORMED_REQUEST_MESSAGE;
        };
    }
}
