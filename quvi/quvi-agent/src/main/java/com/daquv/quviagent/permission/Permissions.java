package com.daquv.quviagent.permission;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.CustomRoles;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * 한 사람이 한 권한을 가졌는가 — 행위마다 그 순간의 계정(쓸 수 있는가·내장 역할·Custom Role)과 Custom Role 에 묶인 권한을 다시
 * 읽는다. 기억해 두는 판정은 없다.
 *
 * <p>불변식: Access Admin 이 Custom Role 에 묶은 만큼만 열린다 — 내장 역할은 어떤 권한도 처음부터 갖지 않는다. 쓸 수 없는 계정은
 * 아무것도 갖지 않는다.
 */
@Service
public class Permissions {

    private final Accounts accounts;
    private final CustomRoles customRoles;
    private final PermissionCatalog catalog;
    private final AuditLog audit;

    Permissions(Accounts accounts, CustomRoles customRoles, PermissionCatalog catalog, AuditLog audit) {
        this.accounts = accounts;
        this.customRoles = customRoles;
        this.catalog = catalog;
        this.audit = audit;
    }

    // 혼자 쓰는 배포(QUVI_AGENT_SINGLE_USER=true) — 쓸 수 있는 계정이면 모든 권한을 가진 것으로 본다. Custom Role 을 자기에게 묶는
    // 절차가 1인 배포에서는 의미가 없어서다. 기본은 원래대로 Custom Role 만 본다.
    private static final boolean SINGLE_USER = "true".equalsIgnoreCase(System.getenv("QUVI_AGENT_SINGLE_USER"));

    /** @throws IllegalArgumentException 선언되지 않은 권한 — 부르는 코드가 틀렸다 */
    public boolean holds(String userId, String permission) {
        catalog.require(permission);
        Optional<Account> account = accounts.usable(userId);
        if (account.isEmpty()) {
            return false;
        }
        if (SINGLE_USER) {
            return true;
        }
        return customRoles.permissionsOf(account.get().customRoleIds()).contains(permission);
    }

    /** 지금 그 권한을 가진 쓸 수 있는 계정의 id, id 순. */
    public List<String> holders(String permission) {
        catalog.require(permission);
        return customRoles.holdersOf(permission).stream().filter(id -> accounts.usable(id).isPresent()).toList();
    }

    /** {@link #holds} 이고, 갖지 않았으면 거절을 감사에 남긴다 — 행위의 문이 부른다. */
    public boolean admit(String userId, String permission) {
        if (holds(userId, permission)) {
            return true;
        }
        refused(userId, permission, "NOT_HELD");
        return false;
    }

    void refused(String userId, String permission, String reason) {
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.PERMISSION_REFUSED, permission,
                null, reason, null, null));
    }
}
