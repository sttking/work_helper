package com.daquv.quvi.dto.common;

import lombok.Getter;
import lombok.experimental.SuperBuilder;

@Getter
@SuperBuilder
public class SuccessResponse<T> extends BaseResponse<T> {

    public static <T> SuccessResponse<T> success(T data) {
        return SuccessResponse.<T>builder()
                .success(true)
                .data(data)
                .build();
    }

    public static <T> SuccessResponse<T> success() {
        return SuccessResponse.<T>builder()
                .success(true)
                .build();
    }
}