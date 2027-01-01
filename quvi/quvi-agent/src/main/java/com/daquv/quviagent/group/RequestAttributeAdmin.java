package com.daquv.quviagent.group;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.contract.GroupsApi;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * 한 계정이 지닌 Request Attribute 를 Access Admin 이 읽고 바꾸는 일 — Group 화면의 컨트롤러와 대화의 사람 도구가 같은 이 서비스를
 * 부른다. 문(Access Admin)·계정 확인·거절 감사가 여기 한 곳에 있다.
 */
@Service
public class RequestAttributeAdmin {

    private final KeptAttributes attributes;
    private final Accounts accounts;
    private final AuditLog audit;

    RequestAttributeAdmin(KeptAttributes attributes, Accounts accounts, AuditLog audit) {
        this.attributes = attributes;
        this.accounts = accounts;
        this.audit = audit;
    }

    public GroupsApi.AttributeList list(String actor, String userId) {
        requireAccessAdmin(actor);
        return new GroupsApi.AttributeList(attributes.of(live(userId)).stream().map(RequestAttributeAdmin::view)
                .toList());
    }

    /** @param value 글이거나 글의 목록 */
    public GroupsApi.Attribute keep(String actor, String userId, String name, Object value) {
        requireAccessAdmin(actor);
        return view(attributes.set(actor, live(userId), name, value));
    }

    public void remove(String actor, String userId, String name) {
        requireAccessAdmin(actor);
        attributes.remove(actor, live(userId), name);
    }

    private void requireAccessAdmin(String actor) {
        Optional<Account> caller = accounts.usable(actor);
        if (caller.isEmpty() || !caller.get().roles().contains(Role.ACCESS_ADMIN)) {
            audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.PERMISSION_REFUSED,
                    "role:ACCESS_ADMIN", null, "NOT_HELD", null, null));
            throw GroupRejected.forbidden("only an Access Admin reads and changes an account's Request Attributes");
        }
    }

    private String live(String userId) {
        if (!accounts.isLive(userId)) {
            throw new GroupRejected("account.notFound", 404, "no such account");
        }
        return userId;
    }

    private static GroupsApi.Attribute view(KeptAttributes.Kept k) {
        return new GroupsApi.Attribute(k.name(), k.values(), k.list(), k.source().name());
    }
}
