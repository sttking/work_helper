package com.daquv.quvi.service.sl.drift;

/** Drift 표시의 상태. */
public enum DriftStatus {
    /** 사라짐을 한 번만 봤다 — 화면·목록에 안 나온다. */
    PENDING,
    OPEN,
    /** 다음 읽기에서 더는 보이지 않았다. 다시 보이면 새 표시로 선다. */
    RESOLVED
}
