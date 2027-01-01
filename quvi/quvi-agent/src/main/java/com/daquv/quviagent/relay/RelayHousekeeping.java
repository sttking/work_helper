package com.daquv.quviagent.relay;

import java.time.Clock;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.coordination.Sweeper;
import com.daquv.quviagent.store.ConfirmationTexts;

/**
 * 릴레이의 주기 정리 — 만료한 턴 토큰, 기다리던 프로세스가 사라진 확인(취소)·만료한 확인(만료)·끝나고 만료도 지난 확인(삭제).
 * 모두 만료나 턴 상태의 범위 하나로 바꾸거나 지우는 문장이다.
 */
final class RelayHousekeeping implements Sweeper {

    private static final long ENDED_GRACE_SECONDS = 3600;

    private final WorkflowTokenStore tokens;
    private final QuringConfirmationRepository confirmations;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ConfirmationTexts texts;

    RelayHousekeeping(WorkflowTokenStore tokens, QuringConfirmationRepository confirmations,
                      PlatformTransactionManager transactionManager, Clock clock, ConfirmationTexts texts) {
        this.texts = texts;
        this.tokens = tokens;
        this.confirmations = confirmations;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    public String name() {
        return "relay";
    }

    @Override
    public int order() {
        return 20;
    }

    @Override
    public int sweep() {
        tokens.deleteExpired(clock.instant());
        int changed = 0;
        changed += count(tx.execute(s -> confirmations.cancelOrphaned()));
        changed += count(tx.execute(s -> confirmations.expireOverdue()));
        changed += count(tx.execute(s -> confirmations.deleteEnded(ENDED_GRACE_SECONDS)));
        changed += count(tx.execute(s -> texts.deleteOrphans()));
        return changed;
    }

    private static int count(Integer n) {
        return n == null ? 0 : n;
    }
}
