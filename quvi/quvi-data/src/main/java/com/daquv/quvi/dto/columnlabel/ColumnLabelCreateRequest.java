package com.daquv.quvi.dto.columnlabel;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class ColumnLabelCreateRequest {
    private String columnName;
    private String label;
    private String displayType;
    /** 라벨이 사는 Universe. null 은 전역. */
    private Long universeId;
}
