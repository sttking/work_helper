package com.daquv.quviagent.account;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.relay.AuditEntry;

/**
 * 사람이 자기 계정을 보고 고치는 자리 — 이름과 2차 인증. 비밀번호는 {@link LoginService#changeOwnPassword} 다.
 *
 * <p>계약: 부르는 쪽은 로그인 세션으로 확인한 사람의 id 만 넘긴다 — 여기는 남의 계정을 받지 않는다.
 */
@Service
public class MyAccount {

    private static final int MAX_NAME = 100;

    private final QuringUserRepository users;
    private final QuviUniverseRepository universes;
    private final Accounts accounts;
    private final SecondFactors secondFactors;
    private final LoginService login;
    private final AccountAudit audit;
    private final TransactionTemplate tx;

    MyAccount(QuringUserRepository users, QuviUniverseRepository universes, Accounts accounts,
              SecondFactors secondFactors, LoginService login, AccountAudit audit,
              PlatformTransactionManager transactionManager) {
        this.users = users;
        this.universes = universes;
        this.accounts = accounts;
        this.secondFactors = secondFactors;
        this.login = login;
        this.audit = audit;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** {@code passwordSignIn} 은 이 사람이 비밀번호로 들어오는지다 — 거짓이면 비밀번호·2차 인증은 IdP 의 일이다. */
    public record Profile(Account account, boolean passwordSignIn, SecondFactors.Status secondFactor) {
    }

    public Profile view(String userId) {
        Account account = accounts.require(userId);
        boolean hasPassword = users.findLive(userId).map(QuringUser::hasPassword).orElse(false);
        return new Profile(account, login.passwordLoginEnabled() && hasPassword, secondFactors.statusOf(account));
    }

    public void rename(String userId, String name) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME) {
            throw new AuthRejected(AuthRejected.INVALID_NAME, 400, "a name is 1 to " + MAX_NAME + " characters");
        }
        tx.executeWithoutResult(s -> {
            QuringUser user = users.findLive(userId).orElseThrow(AuthRejected::unavailable);
            user.rename(trimmed);
            users.save(user);
        });
        audit.record(userId, AuditEntry.Action.NAME_CHANGED, "account", "OK");
    }

    /** 기본 Universe 를 고른다 — 그 사람의 Universe 가운데 하나여야 하고, 해체 중이거나 없어진 Universe 는 거절한다(PID-I30). */
    public void chooseDefaultUniverse(String userId, Long universeId) {
        Account account = accounts.require(userId);
        boolean chosen = account.reaches(universeId) && Boolean.TRUE.equals(tx.execute(s -> {
            if (!universes.lockAssignable(universeId)) {
                return false;
            }
            QuringUser user = users.findLive(userId).orElseThrow(AuthRejected::unavailable);
            user.chooseUniverse(universeId);
            users.save(user);
            return true;
        }));
        if (!chosen) {
            audit.record(userId, AuditEntry.Action.ACCOUNT_CHANGE_REFUSED, "default-universe", "universe.notYours");
            throw new AuthRejected("universe.notYours", 400, "the default Universe is one of your Universes");
        }
        audit.record(userId, AuditEntry.Action.ACCOUNT_CHANGED, "default-universe", "OK");
    }

    public void disableSecondFactor(String userId, String code) {
        try {
            secondFactors.disable(accounts.require(userId), code);
        } catch (AuthRejected e) {
            audit.record(userId, AuditEntry.Action.ACCOUNT_CHANGE_REFUSED, "second-factor", e.code());
            throw e;
        }
        audit.record(userId, AuditEntry.Action.SECOND_FACTOR_DISABLED, "second-factor", "OK");
    }

    /** 새 복구 코드 — 원문을 보는 것은 이때 한 번뿐이다. */
    public List<String> replaceRecoveryCodes(String userId, String code) {
        accounts.require(userId);
        List<String> codes;
        try {
            codes = secondFactors.regenerateRecoveryCodes(userId, code);
        } catch (AuthRejected e) {
            audit.record(userId, AuditEntry.Action.ACCOUNT_CHANGE_REFUSED, "recovery-codes", e.code());
            throw e;
        }
        audit.record(userId, AuditEntry.Action.RECOVERY_CODES_REPLACED, "second-factor", "OK");
        return codes;
    }
}
