package com.daquv.quvi.dto.eval;

import lombok.Data;

import java.util.Set;

@Data
public class ResetEvalSettingsRequest {
    private Long universeId;
    /** 쓸 Branch. null 은 그 Universe 의 active main 으로 풀려 거부된다. */
    private Long versionId;
    /** null/빈 값이면 그 Universe 의 전 케이스. */
    private Set<Integer> evalCaseIds;
}
