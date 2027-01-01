package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.daquv.quvi.service.tool.ChangeEntry;
import com.fasterxml.jackson.annotation.JsonInclude;

/** {@code target} 이 반영 시점을 정한다 — Semantic Layer 는 working Branch, 저장소는 Universe 전체에 즉시. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EditColumnLabelData(
        String message,
        String column,
        String target,
        List<ChangeEntry> changes,
        List<ColumnLabelRow> rows) {}
