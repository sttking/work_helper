package com.daquv.quviagent.apps;

import java.time.Instant;

/**
 * 받은 앱 호출의 확인 표와, 대화의 화면이 부른 쓰기에 quring 이 먼저 물은 물음 — 같은 것은 한 번만 받는다.
 *
 * <p>계약: 이중화 배포에서는 모든 인스턴스가 한 곳({@link DbAppConfirmationUses})을 본다. 한 인스턴스의 메모리면 같은 표가
 * 인스턴스마다 한 번씩 돈다. {@link InMemoryAppConfirmationUses} 는 시험과 DB 없는 실행용이다.
 */
public interface AppConfirmationUses {

    /** 표를 쓴다 — 이미 쓴 것이면 거짓. */
    boolean claim(String confirmationId, Instant expiresAt);
}
