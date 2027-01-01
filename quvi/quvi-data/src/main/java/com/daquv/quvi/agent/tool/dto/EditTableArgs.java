package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * @param accessRules 그 table 의 Access Rule 목록 전체 — 주면 지금 목록을 갈아 끼운다. 빈 목록은 모두 지운다
 * @param schemaName  null 은 그대로, 빈 글은 덮어쓰기를 지운다(DB Source 의 기본 schema). {@code dbName} 도 같다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EditTableArgs(
        String tableName,
        String description,
        String newName,
        List<AccessRule> accessRules,
        String schemaName,
        String dbName,
        Boolean confirm) {

    public EditTableArgs(String tableName, String description, String newName, Boolean confirm) {
        this(tableName, description, newName, null, null, null, confirm);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AccessRule(String type, String enforcement, String expression, String condition,
                             String description) {}
}
