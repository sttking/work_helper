package com.daquv.quvi.dto.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.experimental.SuperBuilder;

@Getter
@SuperBuilder
public abstract class BaseResponse<T> {
    private boolean success;
    // data 필드가 null일 때만 JSON에서 제외
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private T data;
}