package com.daquv.quviagent.sandbox;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 대화마다 한 줄. 인스턴스가 여럿이어도 같은 줄을 본다. */
public interface SandboxRecords {

    Optional<SandboxRecord> find(String sessionId);

    /** 있으면 바꾸고 없으면 만든다. */
    void save(SandboxRecord record);

    void delete(String sessionId);

    /** 도는 중이고 {@code lastUsedBefore} 전에 마지막으로 쓰인 것. {@code instanceId} 가 null 이면 모든 인스턴스의 것 */
    List<SandboxRecord> idle(Instant lastUsedBefore, String instanceId);

    /** 멈췄고 {@code stoppedBefore} 전에 멈춘 것. */
    List<SandboxRecord> stoppedBefore(Instant stoppedBefore, String instanceId);

    List<SandboxRecord> discarding(String instanceId);

    /**
     * 도는 컨테이너를 지금 쓴다고 적는다. 판정과 쓰기가 한 문장이라 {@link #stopIdle} 과 겹쳐도 하나만 이긴다.
     *
     * @param instanceId null 이면 어느 인스턴스의 것이든
     * @return false 면 도는 것으로 적힌 줄이 없다 — 멈췄거나 멈추는 중이다
     */
    boolean use(String sessionId, String instanceId, Instant now);

    /** {@code lastUsedBefore} 뒤로 쓰이지 않은 도는 컨테이너를 멈춘 것으로 바꾼다. 그새 쓰였으면 false */
    boolean stopIdle(String sessionId, Instant lastUsedBefore, Instant now);

    /**
     * 있는 줄에 컨테이너가 돌고 지금 쓰인다고 적는다. {@code DISCARDING} 은 그대로 둔다 — 판정과 쓰기가 한 문장이라 그새 적힌 것도 남는다.
     *
     * @return false 면 줄이 없다
     */
    boolean running(String sessionId, String containerName, String image, Instant now);

    /**
     * 다른 이름의 살아 있는 인스턴스가 이 대화의 턴을 돌리고 있는가.
     *
     * @param instanceId 이 이름의 인스턴스는 빼고 본다. null 이면 어느 인스턴스의 턴이든
     */
    boolean turnElsewhere(String sessionId, String instanceId);
}
