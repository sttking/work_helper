package com.daquv.quviagent.issuer;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.identity.RegisteredServerTokens;
import com.daquv.quviagent.identity.SessionUniverse;
import com.daquv.quviagent.relay.AuditEntry;

/**
 * 일이 시작할 때 그 사람의 지금 계정을 본다 — 쓸 수 없는 계정이거나 대화의 Universe 에 더는 닿지 않으면 거절하고 남긴다. 등록된 밖의
 * 서버를 부를 때는 그 사람의 지금 계정으로 그 서버만 받는 토큰을 호출마다 찍는다(quvi 의 claim 은 싣지 않는다).
 */
public class PersonRunChecks implements PersonRuns, RegisteredServerTokens {

    // Audit Log 의 target·code — 이미 쌓인 줄과 같은 값이다.
    private static final String RUN_DOOR = "run";
    private static final String APP_TOOL_DOOR = "app-tool";
    private static final String NOT_REACHED = "UNIVERSE_NOT_REACHED";

    private final Accounts accounts;
    private final AccountAudit audit;
    private final AccessTokens tokens;
    private final IssuerSettings settings;

    PersonRunChecks(Accounts accounts, AccountAudit audit, AccessTokens tokens, IssuerSettings settings) {
        this.accounts = accounts;
        this.audit = audit;
        this.tokens = tokens;
        this.settings = settings;
    }

    @Override
    public boolean startRun(String userId) {
        return usable(userId, null).isPresent();
    }

    @Override
    public boolean startRun(String userId, SessionUniverse universe) {
        return usable(userId, universe == null ? SessionUniverse.NONE : universe).isPresent();
    }

    @Override
    public boolean isUsable(String userId) {
        return accounts.usable(userId).isPresent();
    }

    @Override
    public Optional<String> mintFor(String userId, String audience, Set<String> scopes) {
        return mintFor(userId, audience, scopes, settings.personToken());
    }

    @Override
    public Optional<String> mintFor(String userId, String audience, Set<String> scopes, Duration lifetime) {
        if (audience == null || audience.isBlank()) {
            return Optional.empty();
        }
        Optional<Account> account = accounts.usable(userId);
        if (account.isEmpty()) {
            audit.record(userId, AuditEntry.Action.TOKEN_REFUSED, APP_TOOL_DOOR, AuthRejected.ACCOUNT_UNAVAILABLE);
            return Optional.empty();
        }
        return Optional.of(tokens.mintScoped(account.get(), audience, AccessTokens.QURING_CLIENT, lifetime, scopes)
                .token());
    }

    private Optional<Account> usable(String userId, SessionUniverse universe) {
        Optional<Account> account = accounts.usable(userId);
        if (account.isEmpty()) {
            audit.record(userId, AuditEntry.Action.TOKEN_REFUSED, RUN_DOOR, AuthRejected.ACCOUNT_UNAVAILABLE);
            return account;
        }
        Long id = universe == null ? null : universe.id();
        if (id != null && !account.get().reaches(id)) {
            audit.record(userId, AuditEntry.Action.TOKEN_REFUSED, RUN_DOOR, NOT_REACHED);
            return Optional.empty();
        }
        return account;
    }
}
