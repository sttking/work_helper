package com.daquv.quvi.dto.pipeline;

/** 실행을 시작한 것 — 일정, 앞 Pipeline 의 성공, 사람의 지금 실행·replay·backfill·reset. */
public enum PipelineRunTrigger {
    SCHEDULE, DEPENDENCY, RUN_NOW, REPLAY, BACKFILL, RESET;

    /** 사람이 누른 실행인가 — DB 원천을 그 사람으로 실행한다(DP-I22). */
    public boolean pressed() {
        return this != SCHEDULE && this != DEPENDENCY;
    }
}
