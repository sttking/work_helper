package com.daquv.quviagent.settings;

import java.time.Instant;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * System Admin 의 설정을 여는 문 — 화면의 컨트롤러와 대화의 설정 도구가 같은 문을 지난다. 권한을 받는 문은 System Admin 이거나 그 권한을
 * 가진 사람을, 받지 않는 문은 System Admin 만 통과시킨다. 매번 그 순간의 계정을 다시 읽고, 닫히면 거절을 감사에 남긴다.
 */
@Service
public class SystemAdmins {

    private final Accounts accounts;
    private final Permissions permissions;
    private final AuditLog audit;

    SystemAdmins(Accounts accounts, Permissions permissions, AuditLog audit) {
        this.accounts = accounts;
        this.permissions = permissions;
        this.audit = audit;
    }

    /** 감사를 남기지 않고 묻는다 — 도구를 세울지·영역을 보일지 정할 때. */
    public boolean holds(String userId) {
        return accounts.usable(userId).map(a -> a.roles().contains(Role.SYSTEM_ADMIN)).orElse(false);
    }

    /** {@link #holds(String)} 이거나 {@code permission} 을 가졌는가 — 감사를 남기지 않는다. */
    public boolean holds(String userId, String permission) {
        return holds(userId) || permissions.holds(userId, permission);
    }

    /** @throws Refused System Admin 도 아니고 {@code permission} 도 갖지 않았다 — 감사에 그 권한의 거절이 남았다 */
    public void require(String userId, String permission, String message) {
        if (!holds(userId, permission)) {
            refused(userId, permission);
            throw new Refused(message);
        }
    }

    /** @throws Refused System Admin 이 아니다 — 감사에 거절이 남았다 */
    public void require(String userId, String message) {
        if (!holds(userId)) {
            refused(userId, "role:SYSTEM_ADMIN");
            throw new Refused(message);
        }
    }

    private void refused(String userId, String target) {
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.PERMISSION_REFUSED, target,
                null, "NOT_HELD", null, null));
    }

    public static final class Refused extends RuntimeException {

        public Refused(String message) {
            super(message);
        }
    }
}
