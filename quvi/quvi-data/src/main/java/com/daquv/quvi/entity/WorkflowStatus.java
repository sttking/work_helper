package com.daquv.quvi.entity;

// Stored as lowercase strings (pending/active/completed/error/waiting/canceled) to match existing quvi_workflow rows.
// `canceled` 는 session cancel-and-replace 정책으로 신설.
public enum WorkflowStatus {
    /** 제출됐으나 아직 어느 인스턴스도 가져가지 않았다 — 가져간 실행이 {@code active} 로 옮긴다. */
    pending,
    active,
    completed,
    error,
    waiting,
    canceled
}
