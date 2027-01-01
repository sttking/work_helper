package com.daquv.quviagent.session;

import java.util.Optional;

/** 도는 턴이 없는 대화의 샌드박스에 남은 프로세스가 누구의 것인가. */
@FunctionalInterface
interface SandboxLeftBy {

    /** @return 마지막 턴의 사람. 그 뒤에 샌드박스를 비웠거나, 그 사람이 대화를 나갔거나 계정이 막혔으면 비어 있다 */
    Optional<String> personLeftBehind(String sessionId);
}
