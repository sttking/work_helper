package com.daquv.quviagent.llm.common;

/**
 * 판정 요청이 남긴 상태 — 답 자리의 hidden state 와, decoding processor 가 그 자리에서 본 선택지 이름표의 logit, 요청이 지정한
 * prompt 위치들의 hidden state.
 *
 * @param labelLogits 선택지 순서대로. 이름표 logit 을 남기지 않는 processor 판이면 null — 그때는 적힌 확률의 log 로 대신한다
 * @param positions   위치를 지정한 요청에만 있다. 아니면 null
 */
public record CapturedState(float[] h, double[] labelLogits, PositionRows positions) {

    public CapturedState(float[] h, double[] labelLogits) {
        this(h, labelLogits, null);
    }

    /**
     * 요청한 위치마다 한 행. {@code ends} 는 그 행을 읽은 token 이 끝나는 byte 위치다 — token 이 요청한 위치를 가로지르면 요청보다 크다.
     */
    public record PositionRows(float[][] h, int[] ends) {
    }
}
