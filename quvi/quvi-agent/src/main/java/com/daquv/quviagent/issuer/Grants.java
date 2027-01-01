package com.daquv.quviagent.issuer;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.account.PasswordChanges;
import com.daquv.quviagent.relay.AuditEntry;

import lombok.extern.slf4j.Slf4j;

/**
 * grant(사람 × 클라이언트)와 쓴 code — refresh 회전과 code 한 번만이 여기서 갈린다. 둘 다 DB 의 한 문장이 판정한다: 같은 refresh·code
 * 를 여러 인스턴스가 동시에 받아도 하나만 이긴다.
 *
 * <p>불변식: 이미 돈 refresh 가 다시 오면 둘 중 하나가 도둑맞은 것이라 grant 를 지운다. 비밀번호가 바뀌면 그 사람의 grant 를 모두
 * 지운다.
 */
@Slf4j
public class Grants implements PasswordChanges {

    // 지운 code 를 너무 일찍 잊으면 수명 안의 code 가 다시 쓰인다 — 수명보다 넉넉히 둔다.
    private static final long CODE_GRACE_SECONDS = 600;
    private static final int MAX_CLIENT_NAME = 200;

    private final QuringMcpOAuthGrantRepository grants;
    private final QuringOAuthCodeUseRepository codeUses;
    private final AccountAudit audit;
    private final TransactionTemplate tx;
    private final TransactionTemplate newTx;
    private final Clock clock;

    Grants(QuringMcpOAuthGrantRepository grants, QuringOAuthCodeUseRepository codeUses, AccountAudit audit,
           PlatformTransactionManager txm, Clock clock) {
        this.grants = grants;
        this.codeUses = codeUses;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
        this.newTx = new TransactionTemplate(txm);
        this.newTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    /** code(나 한 번만 받는 다른 것)를 쓴다 — 이미 쓴 것이면 거짓. id 는 용도가 달라도 겹치지 않는 UUID 다. */
    boolean claimCode(String jti, long expEpoch) {
        try {
            newTx.executeWithoutResult(s -> {
                codeUses.deleteExpiredBefore(now().minusSeconds(CODE_GRACE_SECONDS));
                codeUses.saveAndFlush(new QuringOAuthCodeUse(jti,
                        LocalDateTime.ofEpochSecond(expEpoch, 0, ZoneOffset.UTC)));
            });
            return true;
        } catch (DataIntegrityViolationException e) {
            return false;
        }
    }

    /** 새 grant 와 그 첫 refresh id. */
    record Created(String grantId, String refreshJti) {
    }

    /** {@code clientName} 은 클라이언트가 등록할 때 스스로 댄 이름이다 — 사람이 알아보라고 보여 줄 뿐 신원이 아니다. */
    Created create(String userId, String clientName) {
        String grantId = UUID.randomUUID().toString();
        String jti = UUID.randomUUID().toString();
        String name = clientName == null || clientName.isBlank() ? null
                : clientName.length() > MAX_CLIENT_NAME ? clientName.substring(0, MAX_CLIENT_NAME) : clientName;
        tx.executeWithoutResult(s -> grants.save(new QuringMcpOAuthGrant(grantId, userId, jti, name, now())));
        return new Created(grantId, jti);
    }

    /** 그 사람이 동의한 클라이언트 — 새로 동의한 것부터. */
    public List<Connected> connectedOf(String userId) {
        List<QuringMcpOAuthGrant> rows = tx.execute(s -> grants.findByUserId(userId));
        return rows.stream()
                .map(g -> new Connected(g.getGrantId(), g.getClientNm(), g.getCreatedAt(), g.getLastUsedAt()))
                .sorted(Comparator.comparing(Connected::createdAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
    }

    public record Connected(String grantId, String clientName, LocalDateTime createdAt, LocalDateTime lastUsedAt) {
    }

    /** 그 사람 자신의 grant 를 거둔다 — 그 refresh 는 다음 회전에서 거절된다. 남의 것이거나 없으면 거짓. */
    public boolean revokeOwn(String userId, String grantId) {
        Integer n = tx.execute(s -> grants.deleteOwn(grantId, userId));
        if (n == null || n == 0) {
            return false;
        }
        audit.record(userId, AuditEntry.Action.GRANT_REVOKED, "account", "OK");
        return true;
    }

    /** 내민 refresh 를 다음 것으로 돌린다. 지금 것이 아니면 grant 를 지우고 비어 있다. */
    Optional<String> rotate(String userId, String grantId, String presentedJti) {
        String next = UUID.randomUUID().toString();
        Integer changed = tx.execute(s -> grants.rotate(grantId, userId, presentedJti, next, now()));
        if (changed != null && changed == 1) {
            return Optional.of(next);
        }
        Integer deleted = tx.execute(s -> grants.deleteByGrantId(grantId));
        if (deleted != null && deleted > 0) {
            log.warn("a refresh token was presented again; its grant is revoked: userId={}", userId);
            audit.record(userId, AuditEntry.Action.GRANT_REVOKED, "refresh", "REFRESH_REUSED");
        }
        return Optional.empty();
    }

    private void revokeAll(String userId, String actor, String target, String why) {
        Integer n = tx.execute(s -> grants.deleteByUserId(userId));
        if (n != null && n > 0) {
            audit.record(actor, AuditEntry.Action.GRANT_REVOKED, target, why);
        }
    }

    @Override
    public void passwordChanged(String userId) {
        revokeAll(userId, userId, "all", "PASSWORD_CHANGED");
    }

    @Override
    public void accessEnded(String userId, String actor, String why) {
        revokeAll(userId, actor, "user:" + userId, why);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
