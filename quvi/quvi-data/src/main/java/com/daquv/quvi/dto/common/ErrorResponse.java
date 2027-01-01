package com.daquv.quvi.dto.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.experimental.SuperBuilder;

@Getter
@SuperBuilder
public class ErrorResponse<T> extends BaseResponse<T> {
    private String message;
    // 화면이 문장이 아니라 사건으로 가를 거절에만 실린다 — main 쓰기 거절(Branch 를 파고 다시 보낸다)과 권한 셰이핑 거부의 등급.
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String code;
    // 서버 로그에서 이 실패를 찾는 키. 요청 밖에서 만든 응답에는 없다.
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String errorId;

    public static <T> ErrorResponse<T> error(String message) {
        return ErrorResponse.<T>builder()
                .success(false)
                .message(message)
                .build();
    }

    public static <T> ErrorResponse<T> error(T data, String message) {
        return ErrorResponse.<T>builder()
                .success(false)
                .data(data)
                .message(message)
                .build();
    }

    public static <T> ErrorResponse<T> error(T data, String message, String errorId) {
        return ErrorResponse.<T>builder()
                .success(false)
                .data(data)
                .message(message)
                .errorId(errorId)
                .build();
    }
}
