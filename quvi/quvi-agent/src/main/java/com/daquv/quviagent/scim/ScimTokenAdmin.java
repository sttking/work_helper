package com.daquv.quviagent.scim;

import java.time.Instant;
import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.contract.IdpApi;
import com.daquv.quviagent.group.IdpMappings;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * Access Admin 이 고객사 IdP 를 위해 두는 것 — SCIM 토큰(내기·갈기·걷기)과 IdP 값의 매핑. 화면의 컨트롤러와 대화의 사람 도구가 같은 이
 * 서비스를 부른다. 문(Access Admin)과 거절 감사가 여기 한 곳에 있다.
 *
 * <p>계약: 토큰은 {@link #issue} 의 답에만 있다. {@link Refused} 를 던질 수 있다.
 */
@Service
public class ScimTokenAdmin {

    /** Access Admin 이 아니다 — 거절 감사가 남았다. */
    public static final class Refused extends RuntimeException {
        Refused() {
            super("only an Access Admin sets what this deployment takes from the IdP", null, false, false);
        }
    }

    private final Accounts accounts;
    private final ScimTokens tokens;
    private final IdpMappings mappings;
    private final ObjectProvider<IssuerSettings> issuer;
    private final AuditLog audit;

    ScimTokenAdmin(Accounts accounts, ScimTokens tokens, IdpMappings mappings, ObjectProvider<IssuerSettings> issuer,
                   AuditLog audit) {
        this.accounts = accounts;
        this.tokens = tokens;
        this.mappings = mappings;
        this.issuer = issuer;
        this.audit = audit;
    }

    public boolean holds(String actor) {
        return accounts.usable(actor).map(a -> a.roles().contains(Role.ACCESS_ADMIN)).orElse(false);
    }

    public IdpApi.ScimToken status(String actor) {
        require(actor);
        ScimTokens.Status s = tokens.status();
        return new IdpApi.ScimToken(s.issued(), s.issuedAt() == null ? null : s.issuedAt().toEpochMilli(), scimUrl());
    }

    /** 내거나 갈아 끼운다 — 토큰은 이 답에만 있다. */
    public IdpApi.ScimTokenIssued issue(String actor) {
        require(actor);
        ScimTokens.Issued issued = tokens.issue(actor);
        return new IdpApi.ScimTokenIssued(issued.token(), issued.issuedAt().toEpochMilli(), scimUrl());
    }

    public void revoke(String actor) {
        require(actor);
        tokens.revoke(actor);
    }

    public IdpApi.Mappings mappings(String actor) {
        return mappings.read(actor);
    }

    public IdpApi.Mappings replaceMappings(String actor, IdpApi.Mappings wanted) {
        return mappings.replace(actor, wanted, ScimPath::valid);
    }

    private void require(String actor) {
        if (!holds(actor)) {
            audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.PERMISSION_REFUSED,
                    "role:ACCESS_ADMIN", null, "NOT_HELD", null, null));
            throw new Refused();
        }
    }

    private String scimUrl() {
        IssuerSettings settings = issuer.getIfAvailable();
        return settings == null ? ScimController.BASE : settings.endpoint(ScimController.BASE);
    }
}
