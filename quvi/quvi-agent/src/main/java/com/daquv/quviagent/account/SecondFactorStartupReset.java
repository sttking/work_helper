package com.daquv.quviagent.account;

import java.time.Instant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

import lombok.extern.slf4j.Slf4j;

/**
 * 기기를 잃은 마지막 관리자를 위한 길 — 배포 설정의 사람은 기동할 때마다 2차 인증 등록과 복구 코드가 풀린다. 푼 뒤에는 설정을 비운다.
 *
 * <p>계약: 없는 id 는 건너뛰고 나머지를 푼다. 비어 있으면 아무것도 하지 않는다.
 */
@Slf4j
@Component
class SecondFactorStartupReset implements ApplicationRunner {

    private static final String ACTOR = "bootstrap";

    private final QuringUserRepository users;
    private final QuringUserSecondFactorRepository factors;
    private final QuringUserRecoveryCodeRepository recoveryCodes;
    private final AuditLog audit;
    private final TransactionTemplate tx;
    private final String userIds;

    SecondFactorStartupReset(QuringUserRepository users, QuringUserSecondFactorRepository factors,
                             QuringUserRecoveryCodeRepository recoveryCodes, AuditLog audit,
                             PlatformTransactionManager txm,
                             @Value("${quvi.agent.login.second-factor.reset-user-ids:}") String userIds) {
        this.users = users;
        this.factors = factors;
        this.recoveryCodes = recoveryCodes;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
        this.userIds = userIds == null ? "" : userIds;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (String raw : userIds.split(",")) {
            String id = raw.strip();
            if (id.isEmpty()) {
                continue;
            }
            Boolean reset = tx.execute(s -> {
                if (users.findLive(id).isEmpty()) {
                    return false;
                }
                factors.deleteByUserId(id);
                recoveryCodes.deleteByUserId(id);
                return true;
            });
            if (!Boolean.TRUE.equals(reset)) {
                log.warn("second factor reset skipped: no such user id: {}", id);
                continue;
            }
            audit.record(new AuditEntry(Instant.now(), null, null, ACTOR, AuditEntry.Action.ACCOUNT_CHANGED,
                    "user:" + id, null, "second-factor-reset", null, null));
            log.warn("second factor reset by the deployment setting: userId={} — empty the setting once this is done", id);
        }
    }
}
