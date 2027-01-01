package com.daquv.quviagent.relay;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.daquv.quviagent.coordination.AgentInstance;

/**
 * 턴 토큰 해시 저장소 — 모든 인스턴스가 같은 것을 봐야 한다(오케스트레이터가 붙은 인스턴스와 릴레이 요청이 닿는 인스턴스가 다를 수 있다).
 *
 * <p>계약: 구현은 인스턴스 사이에서 공유되는 곳(DB — {@link DbWorkflowTokenStore})에 둔다. {@link InMemoryWorkflowTokenStore} 는 시험용이다. 평문 토큰은 이 인터페이스를 지나지 않는다 — 해시와, 해시가 가리키는
 * 사람·대화·턴·만료뿐이다. 사람의 quvi 토큰은 어떤 모양으로도 여기 오지 않는다.
 */
public interface WorkflowTokenStore {

    /** @param tokenHash 토큰의 SHA-256(소문자 hex) */
    record WorkflowRecord(String tokenHash, String owner, String sessionId, String workflowId, Instant expiresAt) {
    }

    void put(WorkflowRecord record);

    Optional<WorkflowRecord> find(String tokenHash);

    /** 그 토큰을 낸 프로세스 — 만료했거나, 모르는 토큰이거나, 낸 프로세스를 적지 않는 저장소면 빈 값. */
    default Optional<AgentInstance> holder(String tokenHash, Instant now) {
        return Optional.empty();
    }

    /**
     * {@code from} 이 쥔 그 대화의 살아 있는 토큰을 모두 이 프로세스의 것으로 바꾼다. 둘이 함께 불러도 토큰 하나는 한쪽만 받는다.
     *
     * @return 바꾼 토큰들
     */
    default List<WorkflowRecord> take(String sessionId, AgentInstance from, Instant now) {
        return List.of();
    }

    void deleteWorkflow(String workflowId);

    void deleteExpired(Instant now);

    /**
     * 만료한 토큰을 Lease 를 쥔 프로세스의 주기 정리가 지우는가 — 그러면 토큰을 낼 때마다 지우지 않는다. 메모리 구현은 정리를 돌리는
     * 곳이 없어 낼 때 지운다.
     */
    default boolean sweptByLeaseHolder() {
        return false;
    }
}
