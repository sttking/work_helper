package com.daquv.quvi.agent.common;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 모델이 시도했으나 시스템 정책이 막아 실행되지 않은 호출.
 *
 * <p><b>toolHistory 와 별도인 것은 의도다.</b> toolHistory 는 프롬프트(QuestionHistory)와
 * Audit Log의 입력이고, 거기 막힌 시도를 섞으면 "무엇을 실행했나"가 "무엇을 시도했나"로 바뀐다 —
 * 평가층이 필요해서 프로덕션 프롬프트를 바꾸는 셈이 된다. 모델은 이미 대화 히스토리에서 거부 응답을
 * 본다.
 *
 * <p>{@code afterToolHistorySize} 는 거부 시점의 toolHistory 크기다 — 실행된 호출 열의 <b>어디에</b>
 * 이 시도가 끼어 있었는지를 잃지 않기 위한 좌표이며, 동시에 호출 창(어느 턴의 것인가) 판정에도 쓰인다.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RefusedToolCall {

    /** 거부 시점의 toolHistory 크기 = 실행 열에서 이 시도가 놓일 자리. */
    private int afterToolHistorySize;

    /** 시도된 호출 — toolHistory 와 같은 {@code {"tool":…,"arguments":…}} 모양. */
    private String toolCall;

    /** 왜 막혔나 ({@code ToolResponse} 의 error code). */
    private String reasonCode;
}
