package com.daquv.quvi.service.scheduler;

/**
 * 이 process 가 요청 밖에서 돌리는 일 — 배포가 멈춰도 되는지 물을 때 모두 더한다. 겹쳐 세어도 되지만 빠뜨리면 도는 일이 끊긴다:
 * lease 없이 도는 배경 작업을 새로 두면 이것을 구현한다.
 */
public interface WorkHeldHere {

    long heldHere();
}
