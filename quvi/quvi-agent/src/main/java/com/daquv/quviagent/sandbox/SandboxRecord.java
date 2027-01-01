package com.daquv.quviagent.sandbox;

import java.time.Instant;

import com.daquv.quviagent.storedvalue.StoredEnum;

/**
 * 한 대화의 컨테이너가 어디 있고 어떤 상태인지 — DB 가 말하는 것. 컨테이너가 있는지는 docker 가 말하고, 이 행은 누구의 것인지와 쓰임의
 * 시각을 말한다.
 *
 * @param instanceId  컨테이너를 만든 인스턴스. 공유가 아닌 배포에서는 그 인스턴스의 docker 에만 있다
 * @param lastUsedAt  마지막으로 쓰인 때 — 유휴 정지의 기준
 * @param stoppedAt   멈춘 때. 돌고 있으면 null
 */
public record SandboxRecord(String sessionId, String instanceId, String containerName, String image, State state,
                            Instant lastUsedAt, Instant stoppedAt) {

    /** {@code DISCARDING}: 대화가 지워졌는데 docker 가 답하지 않아 거두지 못했다 — 정리가 다시 한다. */
    @StoredEnum
    public enum State {
        RUNNING, STOPPED, DISCARDING,
        /** 더 새 버전이 적은, 이 버전이 모르는 상태 — 이 버전의 정리는 건드리지 않는다. */
        UNREAD
    }

    public SandboxRecord withState(State next, Instant lastUsed, Instant stopped) {
        return new SandboxRecord(sessionId, instanceId, containerName, image, next, lastUsed, stopped);
    }
}
