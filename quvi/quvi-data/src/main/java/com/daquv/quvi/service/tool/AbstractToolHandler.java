package com.daquv.quvi.service.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Tool handler base class. LLM이 보낸 raw {@code Map<String, Object>} arguments를
 * 핸들러별 typed args record로 변환해 {@link #handle(ToolCallState, String, Object)}에 전달한다.
 *
 * <p>핸들러는 args 타입을 명시한 record/POJO만 정의하면 되고,
 * Jackson이 LLM JSON → DTO 바인딩을 처리한다.
 *
 * @param <S> 이 핸들러가 다루는 domain state 타입
 * @param <A> 이 핸들러가 받는 args 타입 (보통 record)
 */
public abstract class AbstractToolHandler<S extends ToolCallState, A>
        implements ToolHandler<S> {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private static final Set<ExceptionMessage> VERSION_STATE_REFUSALS = EnumSet.of(
            ExceptionMessage.MAIN_VERSION_NOT_WRITABLE,
            ExceptionMessage.PR_OPEN_VERSION_NOT_WRITABLE,
            ExceptionMessage.CLOSED_VERSION_NOT_WRITABLE);

    private final Class<A> argsClass;

    protected AbstractToolHandler(Class<A> argsClass) {
        this.argsClass = argsClass;
    }

    @Override
    public final String execute(S state, String toolName, Map<String, Object> arguments) throws Exception {
        A args;
        try {
            args = MAPPER.convertValue(arguments == null ? Map.of() : arguments, argsClass);
        } catch (IllegalArgumentException e) {
            return onArgsParseFailure(state, arguments, ToolResponse.error(ToolResponse.ARGS_PARSE_ERROR,
                    "args parse failed: " + e.getMessage()));
        }
        // 업무 예외(없는 id·범위 밖 값·역할·Version 상태)는 응답으로 돌려준다 — 핸들러마다 두면 catch-all 하나가
        // 그것까지 INTERNAL_ERROR 로 삼킨다. 핸들러는 다른 code 로 돌려줄 거절만 직접 잡는다. 5xx 로 만든 BusinessException 과
        // 그 밖의 예외는 인자로 풀리지 않으니 dispatcher(ToolDispatcher)가 INTERNAL_ERROR 로 돌려준다.
        try {
            return handle(state, toolName, args);
        } catch (BusinessException e) {
            String response = clientErrorResponse(e);
            if (response == null) {
                throw e;
            }
            return response;
        }
    }

    /**
     * {@link #execute} 가 이 예외를 agent 에게 돌려줄 응답 — 4xx 업무 예외면 그 응답, 던져질 예외면 null.
     * 예외를 다시 던지기 전에 실패를 기록하는 핸들러가 agent 가 받는 것과 같은 code 를 남기려고 쓴다.
     */
    protected static String clientErrorResponse(Exception e) {
        if (!(e instanceof BusinessException business)
                || business.getHttpStatus() == null || business.getHttpStatus().is5xxServerError()) {
            return null;
        }
        return ToolResponse.error(clientErrorCode(business), business.getMessage());
    }

    /**
     * 항목을 나눠 쓰는 핸들러가 항목 하나의 실패로 알리지 않고 호출 전체의 거절로 돌려줄 예외 — 역할 거절과 Version 상태 거절은
     * 항목을 바꿔도 풀리지 않는다.
     */
    protected static boolean refusesWholeCall(RuntimeException e) {
        return e instanceof BusinessException business
                && (business.getHttpStatus() == HttpStatus.FORBIDDEN || business.getHttpStatus() == HttpStatus.UNAUTHORIZED
                || VERSION_STATE_REFUSALS.contains(business.getExceptionMessage()));
    }

    // 4xx 라도 역할 거절과 Version 상태 거절은 인자를 바꿔서는 풀리지 않는다 — INVALID_ARGUMENT 로 보내면 모델이 멀쩡한 인자를
    // 고쳐 같은 거절을 되풀이한다. 상태로 가르지 않고 ExceptionMessage 로 가르는 것은 409 를 이름 중복(인자로 풀린다)과 나눠 쓰기 때문이다.
    private static String clientErrorCode(BusinessException e) {
        HttpStatus status = e.getHttpStatus();
        if (status == HttpStatus.FORBIDDEN || status == HttpStatus.UNAUTHORIZED) {
            return ToolResponse.NOT_AUTHORIZED;
        }
        if (VERSION_STATE_REFUSALS.contains(e.getExceptionMessage())) {
            return ToolResponse.PRECONDITION_NOT_MET;
        }
        return ToolResponse.INVALID_ARGUMENT;
    }

    /**
     * 인자를 읽지 못한 호출도 기록해야 하는 핸들러가 덮는다 — JSON 이 깨진 호출({@link #unreadable})과 모양이 맞지 않는
     * 호출 둘 다 여기 온다. 돌려준 문자열이 도구 응답이다.
     */
    protected String onArgsParseFailure(S state, Map<String, Object> arguments, String errorResponse) {
        return errorResponse;
    }

    @Override
    public final void unreadable(S state, String toolName, Map<String, Object> arguments, String errorResponse) {
        onArgsParseFailure(state, arguments, errorResponse);
    }

    protected abstract String handle(S state, String toolName, A args) throws Exception;
}
