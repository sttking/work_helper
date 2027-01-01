package com.daquv.quvi.dto.report;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Chip(dataset) 삭제 시 frontend(iframe) 영향도 dry-run 응답.
 *
 * <p>iframe template 안에서 {@code dataset_{targetIndex}} 식별자가 한 번이라도 등장하면
 * {@code inUse=true} 다 — 지우면 그 자리가 빈 데이터로 그려지므로 화면이 확인을 받는다.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ChipDeleteImpactDto {
    /** 영향도 산출 대상 dataset idx. */
    private int targetIndex;

    /** 그 idx 가 iframe template 안에서 한 번이라도 식별자로 등장하는가. */
    private boolean inUse;
}
