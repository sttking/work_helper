package com.daquv.quviagent.llm.common;

/**
 * 프롬프트·응답 본문을 로그에 <b>길이로만</b> 접는 자리.
 *
 * <p>텍스트 로그는 Masking 도 at-rest 암호화도 걸리지 않는 유일한 기록 표면이다 — 결과 값을 가려 저장해도 같은
 * 값이 프롬프트 전문으로 로그 파일에 찍히면 아무것도 닫히지 않는다. 그 파일은 순환·수집까지 가고
 * 운영자 agent 의 로그 도구({@code GetLog}·{@code GetAgentLog})가 그대로 읽는다.
 *
 * <p>공급자마다 본문을 쥔 변수 이름이 달라서, 막는 규칙을 "본문 변수는 이 함수를 통해서만 로그 인자가
 * 된다" 한 줄로 둔다 — {@code PromptAndToolBodyNeverLoggedTest} 가 그 한 줄을 강제한다.
 */
public final class LlmBodyLog {

    private LlmBodyLog() {
    }

    /** null 은 0. 길이만으로 흐름(요청이 갔는가·응답이 왔는가·대략 얼마나)은 그대로 읽힌다. */
    public static int bodyLength(String body) {
        return body == null ? 0 : body.length();
    }
}
