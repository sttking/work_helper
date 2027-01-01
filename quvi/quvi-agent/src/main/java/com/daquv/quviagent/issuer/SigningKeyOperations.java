package com.daquv.quviagent.issuer;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.contract.AccountApi;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.settings.SystemAdmins;

/**
 * 서명 키를 System Admin 이 당장 가는 일 — 설정 화면의 컨트롤러와 대화의 설정 도구가 같은 이 서비스를 부른다. 옛 키는 그 키로 찍은 토큰이
 * 만료될 때까지 JWKS 에 남는다.
 */
@Service
public class SigningKeyOperations {

    static final String ONLY_SYSTEM_ADMIN = "only a System Admin rotates the signing key";

    private final SystemAdmins admins;
    private final SigningKeys keys;
    private final AccountAudit audit;

    SigningKeyOperations(SystemAdmins admins, SigningKeys keys, AccountAudit audit) {
        this.admins = admins;
        this.keys = keys;
        this.audit = audit;
    }

    public boolean mayRotate(String userId) {
        return admins.holds(userId);
    }

    /** @return 새 키의 id */
    public AccountApi.SigningKeyRotated rotate(String userId) {
        admins.require(userId, ONLY_SYSTEM_ADMIN);
        String keyId = keys.rotate();
        audit.record(userId, AuditEntry.Action.SIGNING_KEY_ROTATED, "signing-key", keyId);
        return new AccountApi.SigningKeyRotated(keyId);
    }
}
