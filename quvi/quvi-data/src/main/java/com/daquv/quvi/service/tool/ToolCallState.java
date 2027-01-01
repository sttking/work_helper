package com.daquv.quvi.service.tool;

/**
 * 도구 핸들러가 호출마다 받는 state 의 바닥 타입. 핸들러 계약({@link ToolHandler}·{@link AbstractToolHandler})은 이것만
 * 알고, 핸들러가 state 에서 읽는 면은 하위 인터페이스나 구체 state 타입으로 좁힌다 — 루프 쪽 타입을 이 패키지로 끌어오지 않는다.
 */
public interface ToolCallState {
}
