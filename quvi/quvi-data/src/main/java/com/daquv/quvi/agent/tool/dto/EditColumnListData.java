package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {@code columns} 호출의 결과 — 항목마다 한 줄이고 순서는 받은 순서다. 항목은 바뀐 칸의 이름만 싣는다: 설명의 before·after 를
 * 컬럼마다 실으면 "전부" 요청의 응답이 설명 수백 개의 두 배가 된다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EditColumnListData(
        String message,
        int changed,
        int unchanged,
        int notWritten,
        List<Item> items,
        @JsonInclude(JsonInclude.Include.NON_NULL) AffectedTests affectedTests) {

    public static final String CHANGED = "CHANGED";
    public static final String ALREADY_SET = "ALREADY_SET";
    public static final String NOT_FOUND = "NOT_FOUND";
    public static final String AMBIGUOUS = "AMBIGUOUS";
    public static final String REFUSED = "REFUSED";

    /** {@code fields} 는 CHANGED 만, {@code reason} 은 CHANGED 가 아닌 항목만 싣는다. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Item(String column, String outcome, List<String> fields, String reason,
                       List<String> descriptionWarnings) {}
}
