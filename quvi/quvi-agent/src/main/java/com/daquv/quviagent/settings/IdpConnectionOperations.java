package com.daquv.quviagent.settings;

import java.time.Instant;
import java.util.List;
import java.util.function.Predicate;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.AllowedDomains;
import com.daquv.quviagent.account.AllowedEmails;
import com.daquv.quviagent.account.IdpDiscoveryProbe;
import com.daquv.quviagent.account.IdpIdentities;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.account.PasswordChanges;
import com.daquv.quviagent.contract.IdpApi;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * 고객 IdP 연결을 System Admin 이 읽고 바꾸는 일 — 설정 화면의 컨트롤러와 대화의 설정 도구가 같은 이 서비스를 부른다. 문·검증·감사가 여기
 * 한 곳에 있다.
 *
 * <p>계약: client secret 은 읽기·응답·감사 어디에도 없다 — 감사에는 secret 을 바꿨는지만 남는다. {@link SystemAdmins.Refused},
 * {@link SettingRejectedException} 을 던질 수 있다.
 */
@Service
public class IdpConnectionOperations {

    static final String ONLY_SYSTEM_ADMIN = "only a System Admin changes the sign-in provider connection";
    static final String CALLBACK = "/api/auth/idp/callback";

    private final SystemAdmins admins;
    private final IdpConnectionSettings connection;
    private final IdpDiscoveryProbe probe;
    private final CallbackAddress callback;
    private final AuditLog audit;
    private final IdpIdentities identities;
    private final LoginSessions sessions;
    private final List<PasswordChanges> passwordChanges;
    private final TransactionTemplate tx;

    /** 이 quring 이 IdP 에 등록할 돌아올 주소를 알려 주는 쪽. */
    public interface CallbackAddress {
        String of(String path);
    }

    IdpConnectionOperations(SystemAdmins admins, IdpConnectionSettings connection, IdpDiscoveryProbe probe,
                            CallbackAddress callback, AuditLog audit, IdpIdentities identities,
                            LoginSessions sessions, ObjectProvider<PasswordChanges> passwordChanges,
                            PlatformTransactionManager txm) {
        this.admins = admins;
        this.connection = connection;
        this.probe = probe;
        this.callback = callback;
        this.audit = audit;
        this.identities = identities;
        this.sessions = sessions;
        this.passwordChanges = passwordChanges.orderedStream().toList();
        this.tx = new TransactionTemplate(txm);
    }

    public boolean mayChange(String userId) {
        return admins.holds(userId);
    }

    public IdpApi.Connection view(String userId) {
        admins.require(userId, ONLY_SYSTEM_ADMIN);
        return view();
    }

    public IdpApi.Connection save(String userId, IdpApi.ConnectionSave body) {
        admins.require(userId, ONLY_SYSTEM_ADMIN);
        if (body == null) {
            throw new SettingRejectedException("nothing to save");
        }
        IdpConnectionSettings.Connection now = connection.get().orElse(null);
        boolean verified = body.requireVerifiedEmail() != null ? body.requireVerifiedEmail()
                : now == null || now.requireVerifiedEmail();
        List<String> domains = body.allowedDomains() != null ? body.allowedDomains()
                : now == null ? List.of() : now.allowedDomains();
        List<String> emails = body.allowedEmails() != null ? body.allowedEmails()
                : now == null ? List.of() : now.allowedEmails();
        accountsOutside(userId, domains, emails);
        List<String> ending = accountsRemoved(userId, emails);
        IdpConnectionSettings.SecretChange secret = body.clientSecret() == null ? IdpConnectionSettings.SecretChange.KEEP
                : new IdpConnectionSettings.SecretChange.Replace(body.clientSecret());
        // 목록만 줄고 로그인이 남으면 다시 저장해도 빠진 사람을 찾지 못한다 — 함께 되거나 함께 안 된다.
        tx.executeWithoutResult(s -> {
            connection.save(userId, new IdpConnectionSettings.Connection(body.issuerUri(), body.clientId(), body.scopes(),
                    body.name(), verified, domains, emails), secret);
            for (String account : ending) {
                sessions.endAll(account, LoginSessions.ALLOWED_EMAIL_REMOVED);
                // 승인한 클라이언트도 끊는다 — refresh 로 남지 않게.
                passwordChanges.forEach(p -> p.accessEnded(account, userId, "ALLOWED_EMAIL_REMOVED"));
            }
        });
        // 어느 발급자로 바꿨는지와 secret 을 바꿨는지만 남는다 — secret 은 싣지 않는다.
        record(userId, "saved" + (body.clientSecret() == null ? "" : ":secret-replaced"));
        return view();
    }

    /**
     * 이 도메인들과 하나씩 허용한 이 이메일들로 저장하면 IdP 로 더 들어오지 못할, IdP 신원이 묶인 계정들.
     *
     * @throws SettingRejectedException 도메인이 아닌 것이 있거나, 저장하는 사람 자신이 그 가운데 있을 때
     */
    public List<String> accountsOutside(String userId, List<String> domains, List<String> emails) {
        admins.require(userId, ONLY_SYSTEM_ADMIN);
        AllowedEmails oneByOne = IdpConnectionSettings.emails(emails);
        AllowedDomains allowed = IdpConnectionSettings.domains(domains);
        IdpConnectionSettings.requireDomainBeside(oneByOne.emails(), allowed.domains());
        List<String> outside = identities.boundOutside(allowed).stream()
                .filter(Predicate.not(oneByOne::contains)).toList();
        if (outside.contains(userId)) {
            throw new SettingRejectedException("your own account signs in through the IdP and is outside these allowed "
                    + "domains: saving them would lock you out. Add your account's domain");
        }
        return outside;
    }

    /**
     * 허용 이메일을 이 목록으로 바꾸면 거기서 빠져 열린 로그인이 끊길 계정들.
     *
     * @throws SettingRejectedException email 이 아닌 것이 있거나, 저장하는 사람 자신이 그 가운데 있을 때
     */
    public List<String> accountsRemoved(String userId, List<String> emails) {
        admins.require(userId, ONLY_SYSTEM_ADMIN);
        AllowedEmails before = connection.get().map(c -> new AllowedEmails(c.allowedEmails())).orElse(AllowedEmails.NONE);
        List<String> removed = identities.boundTo(before.without(IdpConnectionSettings.emails(emails)));
        if (removed.contains(userId)) {
            throw new SettingRejectedException("your own account signs in by one of the allowed emails this removes: another "
                    + "System Admin removes it");
        }
        return removed;
    }

    public IdpApi.Connection clear(String userId) {
        admins.require(userId, ONLY_SYSTEM_ADMIN);
        connection.clear(userId);
        record(userId, "cleared");
        return view();
    }

    /** 저장하지 않는다 — 고칠 발급자(없으면 저장된 것)의 discovery 문서에 닿아 본다. */
    public IdpApi.ConnectionTest test(String userId, String issuerUri) {
        admins.require(userId, ONLY_SYSTEM_ADMIN);
        String issuer = issuerUri != null && !issuerUri.isBlank() ? issuerUri
                : connection.get().map(IdpConnectionSettings.Connection::issuerUri).orElse(null);
        if (issuer == null) {
            throw new SettingRejectedException("no issuer to try");
        }
        IdpDiscoveryProbe.Result result = probe.check(issuer);
        return new IdpApi.ConnectionTest(result.ok(), result.message());
    }

    private IdpApi.Connection view() {
        String redirect = callback.of(CALLBACK);
        return connection.get().map(c -> new IdpApi.Connection(true, c.issuerUri(), c.clientId(),
                connection.secretStored(), c.scopes(), c.name(), c.requireVerifiedEmail(), c.allowedDomains(),
                c.allowedEmails(), redirect))
                .orElseGet(() -> new IdpApi.Connection(false, null, null, connection.secretStored(), null, null, null,
                        List.of(), List.of(), redirect));
    }

    private void record(String userId, String code) {
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED,
                "setting:idp-connection", null, code, null, null));
    }
}
