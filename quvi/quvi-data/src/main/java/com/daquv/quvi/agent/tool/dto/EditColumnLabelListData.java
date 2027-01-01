package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** {@code labels} 호출의 결과 — 항목마다 한 줄이고 순서는 받은 순서다. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EditColumnLabelListData(
        String message,
        String target,
        int changed,
        int unchanged,
        int notWritten,
        List<Item> items) {

    public static final String CHANGED = "CHANGED";
    public static final String ALREADY_SET = "ALREADY_SET";
    public static final String NOT_FOUND = "NOT_FOUND";
    public static final String AMBIGUOUS = "AMBIGUOUS";
    public static final String REFUSED = "REFUSED";

    /** {@code reason} 은 CHANGED 가 아닌 항목만 싣는다. {@code before} 는 CHANGED·ALREADY_SET 이 싣는 지금(바뀌기 전) label. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Item(String column, String outcome, String before, String after, String reason) {}
}
