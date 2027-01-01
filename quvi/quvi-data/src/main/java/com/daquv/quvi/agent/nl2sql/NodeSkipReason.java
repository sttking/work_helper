package com.daquv.quvi.agent.nl2sql;

/**
 * 조립은 됐지만 이번 턴에 돌지 않은 node 의 사유 — turn 의 조립 기록(`nodeSkips`)에 실린다.
 *
 * <p>고정 소집합으로 둔다. 자유 문자열이면 같은 사유가 표현마다 갈려 집계가 깨지고, 읽는 쪽이
 * 문자열 매칭으로 분기하게 된다. 새 skip 경로가 생기면 여기 상수를 먼저 늘린다.
 *
 * <p>wire 값은 저장된 실행 기록에 굳어 남는다 — 상수를 지워도 옛 기록의 값은 trace 화면의 표기 사전이 계속 읽는다.
 *
 * <p>⚠️ 이 기록은 <b>자백 기반</b>이라 새 skip 경로에서 빠뜨릴 수 있다 — 완전성의 정본은
 * plan ∖ 실제 node row 차집합이다.
 */
public enum NodeSkipReason {

    /** ORCHESTRATOR — 재개 턴은 되물음을 낸 조회를 그대로 잇는다. */
    RESUME("resume"),

    /** ORCHESTRATOR — chat 화면의 새 turn 인데 Orchestrator 가 서지 못했다(데이터 표면에 붙지 못함·등록된 사용자가 아님 등). */
    UNAVAILABLE("unavailable"),

    /** LABEL — 결과가 0행이다. */
    NO_DATA("no_data"),

    /** SQL 을 실제로 실행하지 않는 모드라 후속 표시 node 가 의미 없다. */
    NO_EXECUTION("no_execution"),
    /** ReQuestion 대기 중 — 답을 받기 전이라 후속 node 가 성립하지 않는다. */
    RE_QUESTION("re_question"),
    /** 앞 단계에서 에러가 잡혀 후속 node 를 돌리지 않는다. */
    ERROR_ANSWER("error_answer"),
    /** SCHEMA_LINKING / SQL_AGENT / LABEL — orchestrator 가 데이터 표면에 맡겨 답했다. */
    ORCHESTRATED("orchestrated"),
    /** SCHEMA_LINKING / SQL_AGENT / LABEL — orchestrator 가 데이터 조회를 맡기지 않고 답했다. */
    NOT_ASKED("not_asked"),
    /** 앞 단계가 끝나지 못해(실패·중단) 차례가 오지 않았다 — 판정이 없었던 것이지 정상 분기가 아니다. */
    NOT_REACHED("not_reached");

    private final String wire;

    NodeSkipReason(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }
}
