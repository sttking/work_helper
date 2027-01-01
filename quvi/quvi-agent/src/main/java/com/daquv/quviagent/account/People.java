package com.daquv.quviagent.account;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.contract.PeopleApi;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.IdpConnectionSettings;

/**
 * 사람을 만들고 고치고 지우는 자리 — 바꾸는 것은 Access Admin 뿐이고, System Admin 은 모두를, Universe Admin 은 자기와 Universe 를
 * 함께 닿는 사람만 읽는다.
 *
 * <p>불변식: 아무도 자기에게 역할을 더하지 못한다. 한 번에 주는 Semantic Layer 단계는 하나다. 마지막 Access Admin 은 그 역할을 잃지도
 * 지워지지도 않는다. 배포 전체 역할(System Admin·Access Admin)은 만료·해지와 한 계정에서 만나지 않는다. 관리자가 정한 비밀번호는
 * 이 응답에서 한 번만 나가고 저장되는 것은 해시뿐이며, 그 계정은 첫 로그인에서 비밀번호를 바꾼다. 바뀐 것은 따로 기억하지 않는다 —
 * 토큰은 찍는 순간의 계정을 읽는다({@link Accounts}).
 */
@Service
public class People {

    static final Set<Role> SL_LEVELS = EnumSet.of(Role.SL_EDITOR, Role.SL_APPROVER, Role.SL_MAINTAINER);
    private static final Set<Role> READERS = EnumSet.of(Role.ACCESS_ADMIN, Role.SYSTEM_ADMIN, Role.UNIVERSE_ADMIN);
    static final int IN_CHUNK = 500;
    private static final int MAX_NAME = 100;
    private static final int MAX_REASON = 1000;
    private static final int ISSUED_PASSWORD_LENGTH = 16;
    // 헷갈리는 글자(0/O, 1/l/I)를 뺐다 — 사람이 읽어 옮겨 치는 값이라서.
    private static final String PASSWORD_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final QuringUserRepository users;
    private final QuringUserRoleRepository roles;
    private final QuringCustomRoleMemberRepository customRoleMembers;
    private final QuringCustomRoleIdpHoldRepository idpHolds;
    private final QuringUserSecondFactorRepository secondFactors;
    private final QuringUserRecoveryCodeRepository recoveryCodes;
    private final QuringUserIdpIdentityRepository identities;
    private final Accounts accounts;
    private final LoginSessions sessions;
    private final PasswordHasher hasher;
    private final List<PasswordChanges> passwordChanges;
    private final List<AccountDeletions> deletions;
    private final Memberships memberships;
    private final AuditLog audit;
    private final TransactionTemplate tx;
    private final IdpConnectionSettings idp;
    private final boolean passwordLogin;

    /** 비밀번호 없이 IdP 로 들어올 수 있는가 — 아니면 그 까닭. 앞선 까닭 하나만 말한다. */
    public enum IdpWay {
        OPEN, NOT_CONNECTED, ID_NOT_EMAIL, NOT_ALLOWED
    }

    People(QuringUserRepository users, QuringUserRoleRepository roles,
           QuringCustomRoleMemberRepository customRoleMembers, QuringCustomRoleIdpHoldRepository idpHolds,
           QuringUserSecondFactorRepository secondFactors,
           QuringUserRecoveryCodeRepository recoveryCodes, QuringUserIdpIdentityRepository identities,
           Accounts accounts, LoginSessions sessions, PasswordHasher hasher,
           ObjectProvider<PasswordChanges> passwordChanges, ObjectProvider<AccountDeletions> deletions,
           Memberships memberships, AuditLog audit, PlatformTransactionManager txm, IdpConnectionSettings idp,
           @Value("${quvi.agent.login.password-enabled:true}") boolean passwordLogin) {
        this.users = users;
        this.roles = roles;
        this.customRoleMembers = customRoleMembers;
        this.idpHolds = idpHolds;
        this.secondFactors = secondFactors;
        this.recoveryCodes = recoveryCodes;
        this.identities = identities;
        this.accounts = accounts;
        this.sessions = sessions;
        this.hasher = hasher;
        this.passwordChanges = passwordChanges.orderedStream().toList();
        this.deletions = deletions.orderedStream().toList();
        this.memberships = memberships;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
        // 락을 기다린 뒤의 읽기가 앞 트랜잭션의 commit 을 보아야 한다 — 기본이 REPEATABLE READ 인 DB 는 첫 읽기 시점을 계속 본다.
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.idp = idp;
        this.passwordLogin = passwordLogin;
    }

    // ===== 읽기 =====

    public PeopleApi.Me me(String actor) {
        Account account = accounts.usable(actor).orElseThrow(AuthRejected::unavailable);
        List<String> off = memberships.featuresOff(account.userId()).stream().map(Enum::name).toList();
        return new PeopleApi.Me(account.userId(), account.name(), names(account.roles()), account.universeIds(),
                account.universeId(), off.isEmpty() ? null : off);
    }

    /** Access Admin·System Admin 은 모두를, Universe Admin 은 자기와 Universe 하나라도 함께 닿는 사람을 읽는다. */
    public PeopleApi.AccountList list(String actor) {
        Account caller = requireReader(actor);
        boolean wide = caller.roles().contains(Role.ACCESS_ADMIN) || caller.roles().contains(Role.SYSTEM_ADMIN);
        List<QuringUser> all = users.findAllLive();
        Map<String, Memberships.Reach> reach = memberships.reachOfMany(all.stream().map(QuringUser::getUserId)
                .toList());
        List<QuringUser> shown = wide ? all : all.stream().filter(u -> reach.get(u.getUserId()).universeIds()
                .stream().anyMatch(caller::reaches)).toList();
        return new PeopleApi.AccountList(views(shown, reach), caller.roles().contains(Role.ACCESS_ADMIN),
                passwordLogin);
    }

    /** 두 계정이 Universe 하나라도 함께 닿는가 — Universe Admin 이 다른 사람을 다루는 범위다(PID-I20 row 4). */
    public boolean sharesAUniverse(Account caller, String other) {
        return memberships.universesOf(other).stream().anyMatch(caller::reaches);
    }

    public PeopleApi.BuiltInRoleList builtInRoles(String actor) {
        if (accounts.usable(actor).map(a -> a.roles().isEmpty()).orElse(true)) {
            throw forbidden("only a person with a role reads the built-in roles");
        }
        return new PeopleApi.BuiltInRoleList(Arrays.stream(Role.values()).filter(Role::known)
                .map(r -> new PeopleApi.BuiltInRole(r.name(), r.deploymentWide(), !r.deploymentWide(),
                        roles.countHolders(r)))
                .toList());
    }

    // ===== Access Admin 의 쓰기 =====

    /**
     * 안에서 부른 쓰기를 한 변경으로 묶는다 — 하나라도 거절되면 바뀐 것도 감사 줄도 남지 않는다. 이름·역할·만료·점검 모드를 바꾸는
     * 쓰기만 묶는다: 세션과 승인한 클라이언트를 끊는 쓰기는 끊은 것이 되돌려지지 않는다.
     */
    public PeopleApi.Account together(Supplier<PeopleApi.Account> writes) {
        return tx.execute(s -> writes.get());
    }

    public PeopleApi.AccountIssued create(String actor, PeopleApi.AccountInput input) {
        requireAccessAdmin(actor);
        String id = input.id() == null ? "" : input.id().strip();
        if (!LoginService.LOGIN_ID.matcher(id).matches()) {
            throw invalid("id is 3 to 100 letters, digits or . _ @ -");
        }
        String name = name(input.name());
        Set<Role> granted = grantable(input.roles() == null ? List.of() : input.roles());
        LocalDateTime expiry = input.expiresAt() == null ? null : ahead(input.expiresAt(), "expiresAt");
        if (expiry != null && holdsDeploymentWide(granted)) {
            throw invalid("System Admin and Access Admin are not given to an account with an expiry");
        }
        String reason = reason(input.issueReason());
        String password = makesPassword(input.withPassword()) ? issuedPassword() : null;
        try {
            tx.executeWithoutResult(s -> {
                // 묘비도 본다 — 지운 id 는 System Admin 이 풀기 전까지 다시 태어나지 않는다.
                if (users.countIgnoreCase(id) > 0) {
                    throw new CustomRoles.Rejected("account.idTaken", 409, "the id is taken");
                }
                LocalDateTime now = now();
                QuringUser user = QuringUser.builder().userId(id).userPwd("").userNm(name).expiresAt(expiry)
                        .issueReason(reason).build();
                if (password != null) {
                    user.issuePassword(hasher.hash(password), now);
                }
                users.save(user);
                for (Role role : granted) {
                    roles.save(QuringUserRole.builder().userId(id).role(role).source(RoleSource.DIRECT)
                            .grantedBy(actor).grantedAt(now).build());
                }
            });
        } catch (DataIntegrityViolationException e) {
            throw new CustomRoles.Rejected("account.idTaken", 409, "the id is taken");
        }
        record(actor, id, "create");
        return new PeopleApi.AccountIssued(view(id), password);
    }

    /**
     * 새 계정에 비밀번호를 만드는가.
     *
     * @param wanted null 이면 배포가 정한다 — IdP 가 연결돼 있으면 만들지 않는다. 비밀번호 로그인은 IdP 의 허용 도메인·이메일을 거치지
     *               않는 문이라, 청하지 않은 계정에 열어 두지 않는다
     */
    public boolean makesPassword(Boolean wanted) {
        if (Boolean.TRUE.equals(wanted) && !passwordLogin) {
            throw passwordLoginOff();
        }
        return wanted == null ? passwordLogin && idp.get().isEmpty() : wanted;
    }

    /** 계정 id 가 이 사람의 IdP email 이라는 전제로 잰다 — IdP 가 실제로 그 email 을 주는지는 로그인해야 안다. */
    public IdpWay idpWay(String id) {
        IdpConnectionSettings.Connection connection = idp.get().orElse(null);
        if (connection == null) {
            return IdpWay.NOT_CONNECTED;
        }
        if (id.indexOf('@') < 1) {
            return IdpWay.ID_NOT_EMAIL;
        }
        return new AllowedDomains(connection.allowedDomains()).allowsEmail(id)
                || new AllowedEmails(connection.allowedEmails()).contains(id) ? IdpWay.OPEN : IdpWay.NOT_ALLOWED;
    }

    /** 이름과 발급 사유만 고친다 — 없는 칸은 그대로 둔다. */
    public PeopleApi.Account update(String actor, String id, PeopleApi.AccountInput input) {
        requireAccessAdmin(actor);
        String name = input.name() == null ? null : name(input.name());
        String reason = input.issueReason() == null ? null : reason(input.issueReason());
        change(id, user -> {
            if (name != null) {
                user.rename(name);
            }
            if (input.issueReason() != null) {
                user.describeIssue(reason);
            }
        });
        record(actor, id, "update");
        return view(id);
    }

    /** Access Admin 이 준 역할을 통째로 바꾼다 — IdP 가 준 역할은 다음 IdP 로그인이 정하므로 그대로다. */
    public PeopleApi.Account replaceRoles(String actor, String id, List<String> wanted) {
        Account admin = requireAccessAdmin(actor);
        if (wanted == null) {
            // 키를 빠뜨린 요청이 준 역할을 다 지우고 200 으로 끝나지 않게 — 다 거두려면 빈 목록을 보낸다.
            throw invalid("roles is required; send [] to withdraw them all");
        }
        Set<Role> next = grantable(wanted);
        boolean[] demoted = new boolean[1];
        tx.executeWithoutResult(s -> {
            QuringUser user = live(id);
            Set<Role> direct = EnumSet.noneOf(Role.class);
            for (QuringUserRole r : roles.findByUserId(id)) {
                if (!r.getRole().known() || r.getSource() == RoleSource.UNREAD) {
                    throw newerVersion();
                }
                if (r.getSource() == RoleSource.DIRECT) {
                    direct.add(r.getRole());
                }
            }
            // 찾은 계정으로 판정한다 — 대소문자를 가리지 않는 collation 에서는 다른 표기의 자기 id 도 이 계정을 찾는다.
            if (user.getUserId().equals(admin.userId()) && !direct.containsAll(next)) {
                throw forbidden("nobody adds a role to themself");
            }
            Set<Role> added = EnumSet.copyOf(next);
            added.removeAll(direct);
            if (holdsDeploymentWide(added) && (user.getExpiresAt() != null || user.getRevokedAt() != null)) {
                throw invalid("System Admin and Access Admin are not given to an account with an expiry or revoked");
            }
            if (direct.contains(Role.ACCESS_ADMIN) && !next.contains(Role.ACCESS_ADMIN)) {
                requireNotLastAccessAdmin();
            }
            roles.deleteBySource(id, RoleSource.DIRECT);
            LocalDateTime now = now();
            for (Role role : next) {
                roles.save(QuringUserRole.builder().userId(id).role(role).source(RoleSource.DIRECT)
                        .grantedBy(actor).grantedAt(now).build());
            }
            // 점검 문의 전체는 관리자 역할과 한 계정에서 만나지 않는다 — 역할을 준 같은 트랜잭션에서 읽기 전용으로 내린다.
            if (user.uiProbe() == UiProbeMode.FULL && holdsDeploymentWide(rolesOf(id))) {
                user.allowUiProbe(UiProbeMode.READ_ONLY);
                users.save(user);
                demoted[0] = true;
            }
        });
        record(actor, id, "roles");
        if (demoted[0]) {
            recordUiProbe(actor, id, "FULL:READ_ONLY:roles");
        }
        return view(id);
    }

    /** null 이면 만료를 걷는다 — 걷는 것은 늘 된다. 새 만료는 앞에 있어야 한다(지금 멈추는 것은 해지다). */
    public PeopleApi.Account changeExpiry(String actor, String id, Long expiresAt) {
        requireAccessAdmin(actor);
        LocalDateTime at = expiresAt == null ? null : ahead(expiresAt, "expiresAt");
        change(id, user -> {
            if (at != null && holdsDeploymentWide(rolesOf(id))) {
                throw invalid("an account holding System Admin or Access Admin has no expiry");
            }
            user.expireAt(at);
        });
        record(actor, id, "expiry");
        return view(id);
    }

    /** 멈출 뿐 지우지 않는다 — 역할·Universe·승인한 클라이언트가 남고, 복원하면 그대로 돌아온다. */
    public PeopleApi.Account revoke(String actor, String id) {
        requireAccessAdmin(actor);
        change(id, user -> {
            if (holdsDeploymentWide(rolesOf(id))) {
                throw invalid("an account holding System Admin or Access Admin is not revoked");
            }
            if (user.getRevokedAt() == null) {
                user.revoke(now());
            }
        });
        record(actor, id, "revoke");
        return view(id);
    }

    /** 해지만 푼다 — 지난 만료는 만료를 옮기거나 걷어야 풀린다. */
    public PeopleApi.Account restore(String actor, String id) {
        requireAccessAdmin(actor);
        change(id, QuringUser::restore);
        record(actor, id, "restore");
        return view(id);
    }

    /**
     * 묘비로 만든다 — id 는 남아 다시 쓰이지 못하고, 역할·Custom Role·2차 인증·IdP 묶음·로그인 세션·승인한 클라이언트는 사라진다.
     * 자기 자신은 지우지 못한다.
     */
    public void delete(String actor, String id) {
        Account admin = requireAccessAdmin(actor);
        // 역할 바꾸기와 같이, 적힌 id 가 아니라 찾은 계정으로 판정한다.
        if (live(id).getUserId().equals(admin.userId())) {
            throw invalid("an Access Admin does not delete their own account");
        }
        tombstone(actor, id);
        record(actor, id, "delete");
    }

    /** 묘비로 만든다 — 부르는 쪽이 문턱을 넘었고 {@code actor} 로 지운 쪽을 댄다. 마지막 Access Admin 은 지우지 않는다. */
    void tombstone(String actor, String id) {
        tx.executeWithoutResult(s -> {
            QuringUser user = live(id);
            if (rolesOf(id).contains(Role.ACCESS_ADMIN)) {
                requireNotLastAccessAdmin();
            }
            user.markDeleted(now());
            users.save(user);
            roles.deleteByUserId(id);
            customRoleMembers.deleteByUserId(id);
            idpHolds.deleteByUserId(id);
            secondFactors.deleteByUserId(id);
            recoveryCodes.deleteByUserId(id);
            identities.deleteByUserId(id);
            deletions.forEach(d -> d.accountDeleted(id));
        });
        sessions.closeAll(id);
        // 비밀번호가 바뀐 계정과 같이 끊는다 — 지운 사람이 승인한 클라이언트가 refresh 로 남지 않게.
        passwordChanges.forEach(p -> p.accessEnded(id, actor, "ACCOUNT_DELETED"));
    }

    /**
     * 새 비밀번호를 만들어 이 응답에서 한 번만 돌려준다 — 값은 어디에도 남지 않는다. 그 계정의 로그인 세션과 승인한 클라이언트는 끊기고,
     * 다음 로그인에서 비밀번호를 바꾼다.
     */
    public PeopleApi.PasswordIssued resetPassword(String actor, String id) {
        requireAccessAdmin(actor);
        if (!passwordLogin) {
            throw passwordLoginOff();
        }
        String password = issuedPassword();
        String hash = hasher.hash(password);
        change(id, user -> user.issuePassword(hash, now()));
        sessions.closeAll(id);
        passwordChanges.forEach(p -> p.accessEnded(id, actor, "PASSWORD_RESET"));
        record(actor, id, "password-reset");
        return new PeopleApi.PasswordIssued(password);
    }

    /**
     * 비밀번호를 없앤다 — 그 뒤로는 IdP 로만 들어온다. 로그인 세션과 승인한 클라이언트는 재설정처럼 끊긴다. 들어올 길이 남는 마지막
     * Access Admin 의 것은 없애지 못한다.
     */
    public PeopleApi.Account removePassword(String actor, String id) {
        requireAccessAdmin(actor);
        tx.executeWithoutResult(s -> {
            // 계정을 읽기 전에 잠근다 — 둘이 서로의 것을 동시에 없애면 둘 다 상대에게 길이 남았다고 읽는다.
            List<QuringUser> admins = users.lockLiveHolders(Role.ACCESS_ADMIN);
            QuringUser user = live(id);
            if (!user.hasPassword()) {
                throw new AuthRejected(AuthRejected.NO_PASSWORD, 409, "this account has no password");
            }
            if (passwordLogin && rolesOf(id).contains(Role.ACCESS_ADMIN) && idpWay(user.getUserId()) != IdpWay.OPEN
                    && admins.stream().noneMatch(a -> !a.getUserId().equals(user.getUserId())
                            && (a.hasPassword() || idpWay(a.getUserId()) == IdpWay.OPEN))) {
                throw new CustomRoles.Rejected("account.lastAccessAdmin", 409,
                        "no other Access Admin could sign in, so nobody could give this password back");
            }
            user.dropPassword(now());
            users.save(user);
        });
        sessions.closeAll(id);
        passwordChanges.forEach(p -> p.accessEnded(id, actor, "PASSWORD_REMOVED"));
        record(actor, id, "password-remove");
        return view(id);
    }

    /**
     * 다른 사람의 2차 인증을 걷는다 — 복구 코드도 함께. 다음 로그인에서 다시 등록한다(역할이 필수로 정했으면 등록해야 들어온다).
     * 자기 것은 걷지 못한다 — 현재 코드 없이 끄는 길이 된다.
     */
    public PeopleApi.Account resetSecondFactor(String actor, String id) {
        Account admin = requireAccessAdmin(actor);
        tx.executeWithoutResult(s -> {
            // 찾은 계정으로 판정한다 — 대소문자를 가리지 않는 collation 에서는 다른 표기의 자기 id 도 이 계정을 찾는다.
            if (live(id).getUserId().equals(admin.userId())) {
                throw forbidden("an Access Admin does not reset their own second factor");
            }
            secondFactors.deleteByUserId(id);
            recoveryCodes.deleteByUserId(id);
        });
        record(actor, id, "second-factor-reset");
        return view(id);
    }

    /**
     * 화면 점검 문이 이 계정을 어디까지 들일지 정한다 — 한 번에 한 계정, 자기 계정은 못 정한다. 전체는 System Admin·Access Admin 을
     * 가진 계정에게 거절한다. 같은 값이면 아무것도 바꾸지 않고 줄도 남기지 않는다.
     */
    public PeopleApi.Account changeUiProbe(String actor, String id, String mode) {
        requireAccessAdmin(actor);
        if (id.equals(actor)) {
            throw forbidden("an Access Admin does not set the UI check mode of their own account");
        }
        UiProbeMode next = UiProbeMode.parse(mode).orElseThrow(() -> invalid("mode is OFF, READ_ONLY or FULL"));
        UiProbeMode[] before = new UiProbeMode[1];
        tx.executeWithoutResult(s -> {
            QuringUser user = live(id);
            if (next == UiProbeMode.FULL && holdsDeploymentWide(rolesOf(id))) {
                throw invalid("FULL is not given to an account holding System Admin or Access Admin");
            }
            before[0] = user.uiProbe();
            user.allowUiProbe(next);
            users.save(user);
        });
        if (before[0] != next) {
            recordUiProbe(actor, id, before[0] + ":" + next);
        }
        return view(id);
    }

    // ===== 문턱 =====

    Account requireAccessAdmin(String actor) {
        return accounts.usable(actor).filter(a -> a.roles().contains(Role.ACCESS_ADMIN))
                .orElseThrow(() -> accessAdminRefused(audit, actor, "only an Access Admin changes accounts and roles"));
    }

    // 모든 Access Admin 문턱의 거절이 지나는 한 곳 — 거절된 Permission 한 줄을 남긴다.
    static CustomRoles.Rejected accessAdminRefused(AuditLog audit, String actor, String message) {
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.PERMISSION_REFUSED,
                "role:ACCESS_ADMIN", null, "NOT_HELD", null, null));
        return forbidden(message);
    }

    private Account requireReader(String actor) {
        return accounts.usable(actor).filter(a -> a.roles().stream().anyMatch(READERS::contains))
                .orElseThrow(() -> forbidden("only an Access Admin, a System Admin or a Universe Admin reads accounts"));
    }

    private void requireNotLastAccessAdmin() {
        // 세기 전에 잠근다 — 둘이 서로를 동시에 거두면 둘 다 두 명을 세고 지나가 아무도 남지 않는다.
        users.lockLiveHolders(Role.ACCESS_ADMIN);
        if (roles.countHolders(Role.ACCESS_ADMIN) <= 1) {
            throw new CustomRoles.Rejected("account.lastAccessAdmin", 409,
                    "the last Access Admin neither loses the role nor is deleted");
        }
    }

    // ===== 역할 =====

    /** 관리자가 한 번에 줄 수 있는 역할 묶음 — 모르는 이름은 거절하고 Semantic Layer 단계는 하나만 받는다. */
    static Set<Role> grantable(Collection<String> names) {
        Set<Role> out = EnumSet.noneOf(Role.class);
        for (String name : names) {
            out.add(Role.parse(name).orElseThrow(() -> invalid("an unknown role: " + safe(name))));
        }
        if (out.stream().filter(SL_LEVELS::contains).count() > 1) {
            throw invalid("one grant carries at most one Semantic Layer level");
        }
        return out;
    }

    /** 이 역할들 가운데 가장 높은 Semantic Layer 단계. 없으면 null. */
    public static Role highestLevel(Collection<String> names) {
        // Role 은 단계를 낮은 것부터 선언한다 — 그 순서가 높낮이다.
        return names.stream().flatMap(name -> Role.parse(name).stream()).filter(SL_LEVELS::contains)
                .max(Comparator.naturalOrder()).orElse(null);
    }

    static boolean holdsDeploymentWide(Collection<Role> held) {
        return held.stream().anyMatch(Role::deploymentWide);
    }

    private Set<Role> rolesOf(String id) {
        Set<Role> out = EnumSet.noneOf(Role.class);
        roles.findByUserId(id).forEach(r -> out.add(r.getRole()));
        return out;
    }

    // ===== 화면 모양 =====

    private PeopleApi.Account view(String id) {
        QuringUser user = users.findLive(id).orElseThrow(People::notFound);
        return views(List.of(user), memberships.reachOfMany(List.of(id))).get(0);
    }

    private List<PeopleApi.Account> views(List<QuringUser> shown, Map<String, Memberships.Reach> reach) {
        if (shown.isEmpty()) {
            return List.of();
        }
        List<String> ids = shown.stream().map(QuringUser::getUserId).toList();
        Map<String, Set<Role>> direct = new HashMap<>();
        Map<String, Set<Role>> idp = new HashMap<>();
        for (QuringUserRole r : inChunks(ids, roles::findByUserIds)) {
            (r.getSource() == RoleSource.IDP ? idp : direct)
                    .computeIfAbsent(r.getUserId(), k -> EnumSet.noneOf(Role.class)).add(r.getRole());
        }
        Map<String, Set<Long>> custom = new HashMap<>();
        for (QuringCustomRoleMember m : inChunks(ids, customRoleMembers::findByUserIds)) {
            custom.computeIfAbsent(m.getUserId(), k -> new TreeSet<>()).add(m.getCustomRoleId());
        }
        Set<String> withSecondFactor = new HashSet<>(
                inChunks(ids, chunk -> secondFactors.userIdsWithStatus(QuringUserSecondFactor.ACTIVE, chunk)));
        LocalDateTime now = now();
        return shown.stream().map(u -> {
            Memberships.Reach r = reach.getOrDefault(u.getUserId(), new Memberships.Reach(List.of(), List.of()));
            return new PeopleApi.Account(u.getUserId(), u.getUserNm(),
                    names(direct.getOrDefault(u.getUserId(), Set.of())),
                    names(idp.getOrDefault(u.getUserId(), Set.of())),
                    custom.getOrDefault(u.getUserId(), Set.of()).stream().map(String::valueOf).toList(),
                    Accounts.defaultUniverse(u.getUniverseId(), r.universeIds()), state(u, now),
                    millis(u.getExpiresAt()), millis(u.getRevokedAt()), u.hasPassword(),
                    Boolean.TRUE.equals(u.getMustChangePassword()), withSecondFactor.contains(u.getUserId()),
                    u.getIssueReason(), u.uiProbe().name(), r.universeIds(),
                    r.groupIds().stream().map(String::valueOf).toList());
        }).toList();
    }

    // Oracle 은 IN 목록이 1000개를 넘으면 ORA-01795 로 실패한다 — 목록은 배포의 모든 사람이라 그 아래로 잘라 읽는다.
    static <T> List<T> inChunks(List<String> ids, Function<List<String>, List<T>> query) {
        List<T> out = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += IN_CHUNK) {
            out.addAll(query.apply(ids.subList(from, Math.min(from + IN_CHUNK, ids.size()))));
        }
        return out;
    }

    private static String state(QuringUser u, LocalDateTime now) {
        if (u.getRevokedAt() != null) {
            return "revoked";
        }
        return u.isUsableAt(now) ? "active" : "expired";
    }

    static List<String> names(Collection<Role> held) {
        return held.stream().filter(Role::known).map(Enum::name).sorted().toList();
    }

    // ===== 쓰기 도우미 =====

    private interface Edit {
        void apply(QuringUser user);
    }

    private void change(String id, Edit edit) {
        tx.executeWithoutResult(s -> {
            QuringUser user = live(id);
            edit.apply(user);
            users.save(user);
        });
    }

    private QuringUser live(String id) {
        return users.findLive(id).orElseThrow(People::notFound);
    }

    private void record(String actor, String id, String kind) {
        changed(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.ACCOUNT_CHANGED, "user:" + id,
                null, kind, null, null));
    }

    // 점검 모드가 바뀐 줄 — code 는 앞 값:뒤 값이고, 역할을 받아 내려간 줄은 끝에 :roles 가 붙는다.
    private void recordUiProbe(String actor, String id, String change) {
        changed(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.UI_PROBE_CHANGED, "user:" + id,
                null, change, null, null));
    }

    private void changed(AuditEntry entry) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            audit.record(entry);
            return;
        }
        // 감사는 자기 트랜잭션으로 쓰여 바깥이 되돌려져도 남는다 — 커밋된 변경만 남긴다.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                audit.record(entry);
            }
        });
    }

    private static AuthRejected passwordLoginOff() {
        return new AuthRejected(AuthRejected.PASSWORD_LOGIN_OFF, 403, "password login is turned off");
    }

    private static String issuedPassword() {
        StringBuilder out = new StringBuilder(ISSUED_PASSWORD_LENGTH);
        for (int i = 0; i < ISSUED_PASSWORD_LENGTH; i++) {
            out.append(PASSWORD_ALPHABET.charAt(RANDOM.nextInt(PASSWORD_ALPHABET.length())));
        }
        return out.toString();
    }

    // ===== 검사 =====

    private static String name(String name) {
        if (name == null || name.isBlank()) {
            throw invalid("name is required");
        }
        String clean = name.strip();
        if (clean.length() > MAX_NAME) {
            throw invalid("name is at most " + MAX_NAME + " characters");
        }
        return clean;
    }

    static String reason(String reason) {
        if (reason != null && reason.length() > MAX_REASON) {
            throw invalid("issueReason is at most " + MAX_REASON + " characters");
        }
        return reason == null || reason.isBlank() ? null : reason.strip();
    }

    static LocalDateTime ahead(long epochMillis, String field) {
        LocalDateTime at = LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneOffset.UTC);
        if (!at.isAfter(now())) {
            throw invalid(field + " must lie ahead");
        }
        return at;
    }

    static Long millis(LocalDateTime at) {
        return at == null ? null : at.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    // 거절 글에 받은 값을 되싣지 않는다 — 이름꼴로 접어 길이를 자른다.
    private static String safe(String value) {
        if (value == null) {
            return "null";
        }
        String folded = value.replaceAll("[^A-Za-z0-9_]", "_");
        return folded.length() <= 30 ? folded : folded.substring(0, 30);
    }

    static CustomRoles.Rejected newerVersion() {
        return new CustomRoles.Rejected("account.newerVersion", 409, "part of this was written by a newer version of this server; try again once its deploy is over");
    }

    static CustomRoles.Rejected invalid(String message) {
        return new CustomRoles.Rejected("request.invalid", 400, message);
    }

    static CustomRoles.Rejected forbidden(String message) {
        return new CustomRoles.Rejected("auth.forbidden", 403, message);
    }

    private static CustomRoles.Rejected notFound() {
        return new CustomRoles.Rejected("account.notFound", 404, "no such account");
    }

    static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
