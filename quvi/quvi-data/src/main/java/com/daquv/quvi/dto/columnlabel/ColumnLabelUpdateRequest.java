package com.daquv.quvi.dto.columnlabel;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class ColumnLabelUpdateRequest {
    private String label;
    private String displayType;
    /** 읽지 않는다 — 라벨의 소속 Universe 는 고치지 않는다. */
    private Long universeId;
    private String status;
}
