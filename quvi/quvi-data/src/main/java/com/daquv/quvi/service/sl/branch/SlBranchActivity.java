package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.LayerVersionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * branch 에 마지막으로 쓴 시각을 찍는다 — 방치 판정({@link SlBranchIdleService})이 읽는 값이다.
 *
 * <p>계약: 쓰기가 <b>커밋된 뒤</b>에 자기 트랜잭션으로 찍는다. 실패해 되돌려진 쓰기는 찍히지 않고(방치 판정을 미루지
 * 않는다), 같은 트랜잭션이 아직 커밋하지 않은 행(방금 판 branch)과 부딪히지도 않는다. 트랜잭션 밖이면 바로 찍는다.
 * 찍지 못해도 쓰기는 이미 끝난 일이라 실패를 삼키고 기록만 남긴다 — 다음 쓰기가 다시 찍는다.
 */
@Slf4j
@Component
public class SlBranchActivity {

    /** 이보다 최근에 찍혔으면 다시 찍지 않는다 — 방치 판정은 일 단위라 분 단위 오차가 판정을 바꾸지 못한다. */
    static final Duration THROTTLE = Duration.ofMinutes(10);

    private final LayerVersionRepository versionRepository;
    private final TransactionTemplate ownTransaction;

    SlBranchActivity(LayerVersionRepository versionRepository, PlatformTransactionManager transactionManager) {
        this.versionRepository = versionRepository;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 이 branch 에 쓴다. 이미 최근에 찍혔으면 트랜잭션도 열지 않는다. */
    public void touch(LayerVersion version) {
        LocalDateTime last = version.getLastModifiedAt();
        if (last != null && last.isAfter(LocalDateTime.now().minus(THROTTLE))) {
            return;
        }
        Long versionId = version.getVersionId();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    stamp(versionId);
                }
            });
            return;
        }
        stamp(versionId);
    }

    private void stamp(Long versionId) {
        LocalDateTime now = LocalDateTime.now();
        try {
            ownTransaction.executeWithoutResult(status ->
                    versionRepository.touchLastModified(versionId, now, now.minus(THROTTLE)));
        } catch (RuntimeException e) {
            log.warn("branch 마지막 변경 시각을 찍지 못했습니다(versionId={}): {}", versionId, e.getMessage());
        }
    }
}
