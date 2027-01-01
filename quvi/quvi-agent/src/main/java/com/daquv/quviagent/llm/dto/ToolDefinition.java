package com.daquv.quviagent.llm.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Native API tool 정의 DTO (모델 독립적)
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolDefinition {

    /** tool 이름 */
    private String name;

    /** tool 설명 */
    private String description;

    /** JSON Schema (parameters 부분) */
    private Map<String, Object> parameters;
}
