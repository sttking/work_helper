package com.daquv.quvi.dto.context;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ToolResponseDto {

    private Long id;
    private String toolName;
    private String description;
    private String parameters;
    private String status;
    /** 이 이름을 처리할 코드가 없다 — 정의는 살아 있으나 호출되면 실행될 것이 없다. */
    private boolean handlerMissing;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
