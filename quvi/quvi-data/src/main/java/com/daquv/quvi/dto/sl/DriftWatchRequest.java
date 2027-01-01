package com.daquv.quvi.dto.sl;

import lombok.Data;

import java.util.List;

/** Drift 탭의 설정 저장. */
@Data
public class DriftWatchRequest {
    private Long universeId;
    private Boolean enabled;
    private List<Long> disabledSources;
}
