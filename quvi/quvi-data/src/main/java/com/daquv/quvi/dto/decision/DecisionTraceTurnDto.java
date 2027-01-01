package com.daquv.quvi.dto.decision;

import java.time.LocalDateTime;
import java.util.List;

/** 판정 입력을 남긴 turn 하나 — Training Set 으로 가져올 후보. */
public record DecisionTraceTurnDto(String workflowId, LocalDateTime at, String question, List<Item> columns,
                                   boolean imported) {

    /** @param generated 그 turn 의 판정(선택지의 뜻). 판정하지 못했으면 null */
    public record Item(String column, String label, String generated) {
    }
}
