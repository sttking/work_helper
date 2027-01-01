package com.daquv.quvi.service.signal;

import com.daquv.quvi.entity.SignalEvent;
import com.daquv.quvi.entity.SignalKind;
import com.daquv.quvi.repository.SignalEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@link SignalEvent} 를 적는 단 하나의 자리 — 발행지는 이 메서드만 안다.
 *
 * <p><b>기록이 본래 일을 되돌리지 못하게 한다.</b> 발행지는 저장·검수 같은 자기 일을 하던
 * 중이고, 사건을 못 적었다는 이유로 그 일이 롤백되면 신호를 얻으려다 기능을 잃는다. 그래서
 * 별도 트랜잭션에서 적고 예외를 삼킨다 — 놓친 사건은 로그로만 남는다. 호출자의 트랜잭션 안에서 불리면
 * 그 커밋 뒤에 적는다 — 먼저 적으면 롤백된 저장의 신호가 남는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SignalEventRecorder {

    private final PlatformTransactionManager transactionManager;
    private final SignalEventRepository signalEventRepository;

    /**
     * 계약: <b>아무 상태도 바꾸지 않는다.</b> 행을 하나 더할 뿐이고 어떤 verdict 도 여기서
     * 전이하지 않는다.
     *
     * <p>계약: 예외를 밖으로 던지지 않는다. 호출자의 트랜잭션에도 참여하지 않는다 — 호출자의 트랜잭션이 커밋된
     * 뒤에야 적고, 롤백되면 적지 않는다.
     *
     * @param userId null 이면 사람이 아닌 발행지
     */
    public void record(SignalKind kind, String workflowId, Long universeId, String userId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            insert(kind, workflowId, universeId, userId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                insert(kind, workflowId, universeId, userId);
            }
        });
    }

    // afterCommit 에서도 REQUIRES_NEW 여야 한다 — 끝난 호출자 트랜잭션의 자원이 아직 묶여 있어, 그대로 쓰면 이미
    // 커밋된 트랜잭션에 참여해 행이 커밋되지 않는다.
    private void insert(SignalKind kind, String workflowId, Long universeId, String userId) {
        try {
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            tx.executeWithoutResult(status -> signalEventRepository.save(SignalEvent.builder()
                    .kind(kind)
                    .workflowId(workflowId)
                    .universeId(universeId)
                    .userId(userId)
                    .build()));
        } catch (RuntimeException e) {
            log.warn("신호 사건 기록 실패 — 본래 작업은 그대로 진행한다: kind={}, workflowId={}",
                    kind, workflowId, e);
        }
    }
}
