package com.daquv.quvi.service.pipeline;

/** 실행의 부름 상한에 닿아 받기를 멈춘다 — 실패가 아니라 BUDGET_STOPPED 로 끝나는 사유다(DP-I28). */
public class CallBudgetReached extends PipelineRunFailure {

    public CallBudgetReached(long limit) {
        super("실행의 부름 상한(" + limit + "번)에 닿아 받기를 멈췄습니다 — 받은 조각은 남기고 다음 실행이 이어 받습니다.");
    }
}
