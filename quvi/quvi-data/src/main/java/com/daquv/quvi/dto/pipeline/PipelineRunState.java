package com.daquv.quvi.dto.pipeline;

public enum PipelineRunState {
    WAITING, RUNNING, SUCCEEDED, FAILED, SKIPPED, UNKNOWN, BUDGET_STOPPED;

    /** 같은 Pipeline 의 다른 실행을 막는 상태(DP-I5). */
    public boolean occupies() {
        return this == WAITING || this == RUNNING;
    }
}
