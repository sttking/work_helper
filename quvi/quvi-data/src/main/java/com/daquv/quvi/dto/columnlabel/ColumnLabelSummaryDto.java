package com.daquv.quvi.dto.columnlabel;

/** 상태마다의 행 수. {@code active} 는 ACTIVE 전부 — 확정자가 빈 옛 행은 {@code autoGate}·{@code manual} 어디에도 없다. */
public record ColumnLabelSummaryDto(long active, long autoGate, long manual, long pending, long rejected,
                                    long deactive, long total) {
}
