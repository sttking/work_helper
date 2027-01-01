package com.daquv.quviagent.llm.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ResponseFormatDto {

    /** 스키마 이름 (OpenAI 필수) */
    private String name;

    /** JSON Schema */
    private Map<String, Object> schema;
}
