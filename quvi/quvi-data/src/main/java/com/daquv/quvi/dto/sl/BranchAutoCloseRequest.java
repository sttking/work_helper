package com.daquv.quvi.dto.sl;

import lombok.Data;

/** 방치 branch 자동 닫기 규칙. {@code idleDays} 가 비면 규칙을 내린다. */
@Data
public class BranchAutoCloseRequest {
    private Long universeId;
    private Integer idleDays;
}
