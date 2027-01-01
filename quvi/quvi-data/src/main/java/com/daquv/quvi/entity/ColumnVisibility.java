package com.daquv.quvi.entity;

public enum ColumnVisibility {
    INCLUDED,
    EXCLUDED,
    DEPRECATED;

    /** 질의 표면에 오르지 않는 종류. INCLUDED 만 프롬프트·스키마 조회에 실린다. */
    public boolean isInactive() {
        return this == EXCLUDED || this == DEPRECATED;
    }
}
