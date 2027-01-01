package com.daquv.quviagent.relay;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** 한 프로세스 안의 저장소 — 인스턴스를 넘어 보이지 않는다. 단일 인스턴스와 시험용이고, 이중화 배포는 공유 구현을 쓴다. */
public final class InMemoryWorkflowTokenStore implements WorkflowTokenStore {

    private final Map<String, WorkflowRecord> byHash = new ConcurrentHashMap<>();

    @Override
    public void put(WorkflowRecord record) {
        byHash.put(record.tokenHash(), record);
    }

    @Override
    public Optional<WorkflowRecord> find(String tokenHash) {
        return Optional.ofNullable(byHash.get(tokenHash));
    }

    @Override
    public void deleteWorkflow(String workflowId) {
        byHash.values().removeIf(r -> r.workflowId().equals(workflowId));
    }

    @Override
    public void deleteExpired(Instant now) {
        byHash.values().removeIf(r -> !now.isBefore(r.expiresAt()));
    }

    /** 시험이 저장된 키를 본다 — 평문이 없는지 확인하는 데 쓴다. */
    Set<String> storedKeys() {
        return Set.copyOf(byHash.keySet());
    }
}
