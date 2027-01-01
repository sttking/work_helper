package com.daquv.quviagent.relay;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DataAccessException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.coordination.AgentInstance;
import lombok.extern.slf4j.Slf4j;

/**
 * 인스턴스들이 한 DB 로 나누는 턴 토큰 저장소. 쓰기·읽기 실패는 던진다 — 토큰을 못 내면 턴은 열리지 않는 것이 맞다.
 */
@Slf4j
final class DbWorkflowTokenStore implements WorkflowTokenStore {

    private final QuringWorkflowTokenRepository repository;
    private final TransactionTemplate tx;

    private final AgentInstance self;

    /** @param self 이 프로세스 — 낸 토큰마다 적힌다 */
    DbWorkflowTokenStore(QuringWorkflowTokenRepository repository, PlatformTransactionManager transactionManager,
                         AgentInstance self) {
        this.self = self;
        this.repository = repository;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public boolean sweptByLeaseHolder() {
        return true;
    }

    @Override
    public void put(WorkflowRecord record) {
        tx.executeWithoutResult(status -> repository.save(QuringWorkflowToken.of(record, self)));
    }

    @Override
    public Optional<WorkflowRecord> find(String tokenHash) {
        return tx.execute(status -> repository.findById(tokenHash).map(QuringWorkflowToken::toRecord));
    }

    @Override
    public Optional<AgentInstance> holder(String tokenHash, Instant now) {
        return tx.execute(status -> repository.findById(tokenHash)
                .filter(t -> t.getOwnerInstance() != null && t.getOwnerBootId() != null)
                .filter(t -> now.isBefore(t.getExpiresAt().toInstant(ZoneOffset.UTC)))
                .map(t -> new AgentInstance(t.getOwnerInstance(), t.getOwnerBootId())));
    }

    @Override
    public List<WorkflowRecord> take(String sessionId, AgentInstance from, Instant now) {
        return tx.execute(status -> repository.heldBy(sessionId, from.instanceId(), from.bootId(),
                        LocalDateTime.ofInstant(now, ZoneOffset.UTC)).stream().map(QuringWorkflowToken::toRecord)
                .filter(t -> repository.moveTo(t.tokenHash(), self.instanceId(), self.bootId(), from.instanceId(),
                        from.bootId()) == 1)
                .toList());
    }

    @Override
    public void deleteWorkflow(String workflowId) {
        tx.executeWithoutResult(status -> repository.deleteByWorkflowId(workflowId));
    }

    /**
     * 조건 하나로 지우는 문장이라 여러 인스턴스가 동시에 돌려도 같은 결과다(멱등). 지우지 못해도 던지지 않는다 — 만료한 토큰은
     * {@code WorkflowTokens#resolve} 가 시각으로 이미 거절하므로 이 정리는 청소일 뿐이고, 같은 문장을 동시에 돌린 인스턴스끼리의
     * 교착이 토큰을 내는 턴을 막으면 안 된다. 다음 호출이 다시 지운다.
     */
    @Override
    public void deleteExpired(Instant now) {
        LocalDateTime cutoff = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        try {
            tx.executeWithoutResult(status -> repository.deleteExpiredAt(cutoff));
        } catch (DataAccessException | TransactionException e) {
            log.warn("workflow_token_cleanup_failed cause={}", e.getClass().getSimpleName());
        }
    }
}
