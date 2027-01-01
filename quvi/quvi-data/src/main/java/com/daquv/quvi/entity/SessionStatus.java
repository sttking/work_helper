package com.daquv.quvi.entity;

public enum SessionStatus {
    active, closed,
    /** 사용자가 목록에서 지운 상태 — 행은 남고 본인 사이드바·진입에서만 사라진다. */
    deleted
}
