package com.daquv.quviagent.coordination;

/**
 * Lease 를 쥔 하나가 주기로 돌리는 정리 한 가지. 정리는 소유자 쌍이나 만료의 범위 하나로 지우거나 바꾸는 문장이라 두 번 돌아도
 * 같은 결과다(멱등).
 */
public interface Sweeper {

    String name();

    /**
     * 한 번의 정리 안에서 도는 순서(작은 것이 먼저). 다른 정리가 바꾼 상태를 읽는 정리가 뒤에 선다 — 확인의 취소는 끊긴 턴 기록이
     * 먼저 돈 뒤에야 그 턴을 본다.
     */
    default int order() {
        return 0;
    }

    /** @return 정리한 줄 수 */
    int sweep();

    /**
     * 이 프로세스가 막 떴다 — 운영자가 이름을 정해 준 배포({@link AgentInstance#explicit()})에서만 불린다. 같은 이름의 이전 boot 가
     * 돌리던 일을 시간을 기다리지 않고 끝낸다. Lease 없이 돌려도 그 이름의 이전 boot 만 건드린다.
     */
    default int startup(AgentInstance self) {
        return 0;
    }
}
