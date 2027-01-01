package com.daquv.quviagent.account;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.group.SignupCodeGroups;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 비밀번호로 들어오는 길 — 비밀번호, 2차 인증, 강제 비밀번호 변경을 차례로 지나 로그인 세션이 열린다. 가입(Signup Code)도 여기다.
 *
 * <p>불변식: 비밀번호 로그인이 꺼진 배포는 비밀번호를 보기 전에 모든 시도를 제 이름으로 거절한다. 멈춘 id 는 비밀번호를 보기 전에
 * 거절한다. 계정 상태(만료·회수)는 비밀번호가 맞은 뒤에 본다 — 틀린 비밀번호로 계정 상태를 캐지 못하게. 단계 사이는 짧게 서명된
 * ticket 으로만 넘어가고, 그 ticket 은 다음 단계 하나에만, 그것을 얻은 비밀번호가 그대로인 동안만 받아들여진다.
 */
@Service
public class LoginService {

    static final String SECOND_FACTOR_TICKET = "qsf";
    static final String PASSWORD_CHANGE_TICKET = "qpc";
    private static final int MIN_PASSWORD = 8;
    private static final int MAX_PASSWORD = 72;
    static final Pattern LOGIN_ID = Pattern.compile("[A-Za-z0-9._@-]{3,100}");

    private final QuringUserRepository users;
    private final QuringUserRoleRepository roles;
    private final QuringSignupCodeRepository signupCodes;
    private final SignupCodeGroups codeGroups;
    private final QuviUniverseRepository universes;
    private final Accounts accounts;
    private final PasswordHasher hasher;
    private final LoginAttemptGuard guard;
    private final SecondFactors secondFactors;
    private final LoginSessions sessions;
    private final SignedPayloads signed;
    private final AccountAudit audit;
    private final List<PasswordChanges> passwordChanges;
    private final TransactionTemplate tx;
    private final boolean passwordLogin;
    private final boolean signupEnabled;
    private final long ticketSeconds;

    LoginService(QuringUserRepository users, QuringUserRoleRepository roles,
                 QuringSignupCodeRepository signupCodes, SignupCodeGroups codeGroups,
                 QuviUniverseRepository universes, Accounts accounts, PasswordHasher hasher,
                 LoginAttemptGuard guard, SecondFactors secondFactors, LoginSessions sessions, SignedPayloads signed,
                 AccountAudit audit, ObjectProvider<PasswordChanges> passwordChanges,
                 PlatformTransactionManager transactionManager,
                 @Value("${quvi.agent.login.password-enabled:true}") boolean passwordLogin,
                 @Value("${quvi.agent.login.signup-enabled:false}") boolean signupEnabled,
                 @Value("${quvi.agent.login.second-factor.ticket-minutes:5}") long ticketMinutes) {
        this.users = users;
        this.roles = roles;
        this.signupCodes = signupCodes;
        this.codeGroups = codeGroups;
        this.universes = universes;
        this.accounts = accounts;
        this.hasher = hasher;
        this.guard = guard;
        this.secondFactors = secondFactors;
        this.sessions = sessions;
        this.signed = signed;
        this.audit = audit;
        this.passwordChanges = passwordChanges.orderedStream().toList();
        this.tx = new TransactionTemplate(transactionManager);
        this.passwordLogin = passwordLogin;
        this.signupEnabled = signupEnabled;
        if (ticketMinutes < 1) {
            throw new IllegalStateException("quvi.agent.login.second-factor.ticket-minutes must be 1 or more");
        }
        this.ticketSeconds = ticketMinutes * 60;
    }

    public boolean passwordLoginEnabled() {
        return passwordLogin;
    }

    public boolean signupEnabled() {
        return signupEnabled && passwordLogin;
    }

    /** @param replaced 이 브라우저가 들고 온 앞 로그인 쿠키. 없으면 null — 로그인을 끝낼 수 있는 단계가 모두 받는다 */
    public LoginStep password(String userId, String password, String replaced) {
        String id = userId == null ? "" : userId.strip();
        if (!passwordLogin) {
            throw refusedWhileOff(LoginAttemptGuard.loggable(id), "password");
        }
        try {
            guard.requireNotPaused(id);
        } catch (LoginAttemptGuard.Paused e) {
            refused(LoginAttemptGuard.loggable(id), "password", e);
            throw e;
        }
        QuringUser user = tx.execute(s -> {
            QuringUser found = users.findLive(id).orElse(null);
            if (found == null) {
                hasher.matchesNothing(password);
                return null;
            }
            if (!hasher.matches(password == null ? "" : password, found.getUserPwd())) {
                return null;
            }
            if (hasher.needsRehash(found.getUserPwd())) {
                found.rehashPassword(hasher.hash(password));
                users.save(found);
            }
            return found;
        });
        if (user == null) {
            guard.recordFailure(id);
            audit.record(LoginAttemptGuard.loggable(id), AuditEntry.Action.LOGIN_REFUSED, "password",
                    AuthRejected.INVALID_CREDENTIALS);
            throw new AuthRejected(AuthRejected.INVALID_CREDENTIALS, 401, "the id or password is wrong");
        }
        guard.recordSuccess(id);
        Account account = requireUsable(user, "password");
        return switch (secondFactors.requirementFor(account)) {
            case VERIFY -> LoginStep.next(LoginStep.Kind.SECOND_FACTOR,
                    ticket(SECOND_FACTOR_TICKET, user.getUserId(), user.passwordMark()));
            case ENROLL -> LoginStep.next(LoginStep.Kind.ENROLL_SECOND_FACTOR,
                    ticket(SECOND_FACTOR_TICKET, user.getUserId(), user.passwordMark()));
            case NONE -> afterSecondStep(user.getUserId(), user.passwordMark(), "password", replaced);
        };
    }

    public LoginStep secondFactor(String ticket, String code, String replaced) {
        Step step = step(SECOND_FACTOR_TICKET, ticket, "second-factor");
        String userId = step.userId();
        SecondFactors.Passed passed;
        try {
            passed = secondFactors.verify(userId, code);
        } catch (AuthRejected e) {
            refused(userId, "second-factor", e);
            throw e;
        }
        return afterSecondStep(userId, step.passwordMark(),
                passed == SecondFactors.Passed.TOTP ? "password+totp" : "password+recovery-code", replaced);
    }

    public TotpEnrollment beginEnrollment(String ticket) {
        return secondFactors.beginEnrollment(step(SECOND_FACTOR_TICKET, ticket, "second-factor").userId());
    }

    /** 로그인한 사람이 스스로 2차 인증을 켤 때 — 등록을 확인할 ticket. 비밀번호로 들어오는 계정만 2차 인증을 쓴다. */
    public String enrollmentTicket(String userId) {
        requirePasswordLogin();
        return ticket(SECOND_FACTOR_TICKET, userId, accounts.passwordMark(userId));
    }

    /** 등록을 끝내고 복구 코드를 돌려준다 — 원문을 보는 것은 이때 한 번뿐이다. */
    public Enrolled confirmEnrollment(String ticket, String code, String replaced) {
        Step step = step(SECOND_FACTOR_TICKET, ticket, "second-factor");
        String userId = step.userId();
        List<String> recovery;
        try {
            recovery = secondFactors.confirmEnrollment(userId, code);
        } catch (AuthRejected e) {
            refused(userId, "second-factor", e);
            throw e;
        }
        audit.record(userId, AuditEntry.Action.SECOND_FACTOR_ENROLLED, "second-factor", "OK");
        return new Enrolled(afterSecondStep(userId, step.passwordMark(), "password+totp", replaced), recovery);
    }

    public record Enrolled(LoginStep step, List<String> recoveryCodes) {
    }

    /** 강제 변경 — 이 ticket 은 비밀번호·2차 인증을 지난 사람만 받는다. */
    public LoginStep changeRequiredPassword(String ticket, String newPassword, String replaced) {
        Step step = step(PASSWORD_CHANGE_TICKET, ticket, "password");
        String userId = step.userId();
        requirePolicy(newPassword);
        String changed = tx.execute(s -> {
            // 잠그고 다시 본다 — 그 사이의 재설정을 새 비밀번호로 덮지 않게.
            QuringUser user = lockedWithSamePassword(userId, step.passwordMark());
            if (hasher.matches(newPassword, user.getUserPwd())) {
                throw new AuthRejected(AuthRejected.WEAK_PASSWORD, 400, "choose a password other than the current one");
            }
            user.changePassword(hasher.hash(newPassword), now());
            users.save(user);
            return user.passwordMark();
        });
        sessions.closeAll(userId);
        passwordChanges.forEach(p -> p.passwordChanged(userId));
        audit.record(userId, AuditEntry.Action.PASSWORD_CHANGED, "password", "OK");
        return openWithSamePassword(userId, changed, "password", replaced);
    }

    /**
     * 로그인한 사람이 스스로 바꾼다 — 지금 비밀번호를 맞혀야 하고, 틀리면 로그인의 비밀번호처럼 센다. 바뀌면 모든 세션과 grant 를
     * 끊고 이 브라우저에 새 세션을 연다.
     */
    public LoginStep changeOwnPassword(String userId, String currentPassword, String newPassword) {
        requirePasswordLogin();
        guard.requireNotPaused(userId);
        Boolean matched = tx.execute(s -> {
            QuringUser user = users.findLive(userId).orElseThrow(AuthRejected::unavailable);
            if (!user.hasPassword()) {
                throw new AuthRejected(AuthRejected.NO_PASSWORD, 409, "this account signs in without a password");
            }
            return hasher.matches(currentPassword == null ? "" : currentPassword, user.getUserPwd());
        });
        if (!Boolean.TRUE.equals(matched)) {
            guard.recordFailure(userId);
            audit.record(userId, AuditEntry.Action.ACCOUNT_CHANGE_REFUSED, "password", AuthRejected.INVALID_CREDENTIALS);
            throw new AuthRejected(AuthRejected.INVALID_CREDENTIALS, 401, "the current password is wrong");
        }
        guard.recordSuccess(userId);
        requirePolicy(newPassword);
        tx.executeWithoutResult(s -> {
            QuringUser user = users.findLive(userId).orElseThrow(AuthRejected::unavailable);
            if (hasher.matches(newPassword, user.getUserPwd())) {
                throw new AuthRejected(AuthRejected.WEAK_PASSWORD, 400, "choose a password other than the current one");
            }
            user.changePassword(hasher.hash(newPassword), now());
            users.save(user);
        });
        sessions.closeAll(userId);
        passwordChanges.forEach(p -> p.passwordChanged(userId));
        audit.record(userId, AuditEntry.Action.PASSWORD_CHANGED, "account", "OK");
        return open(userId, "password", null);
    }

    /** IdP 로 들어온 사람의 세션 — 비밀번호·2차 인증은 IdP 의 일이다. */
    public LoginStep openForIdp(String userId, String replaced) {
        requireUsable(users.findLive(userId).orElseThrow(AuthRejected::unavailable), "idp");
        return open(userId, "idp", replaced);
    }

    /**
     * Signup Code 로 계정을 만든다. 역할과 Universe 는 코드의 것이고 가입하는 사람이 고르지 않는다. 사용 횟수는 마지막에 조건부로
     * 올린다 — 마지막 한 번을 둘이 다퉈도 한 사람만 계정을 얻는다.
     */
    public void signup(String code, String userId, String name, String password) {
        if (!passwordLogin) {
            throw passwordLoginOff();
        }
        if (!signupEnabled) {
            throw new AuthRejected(AuthRejected.SIGNUP_UNAVAILABLE, 403, "signup is not open on this deployment");
        }
        String id = userId == null ? "" : userId.strip();
        String displayName = name == null ? "" : name.strip();
        if (!LOGIN_ID.matcher(id).matches() || displayName.isEmpty() || displayName.length() > 100) {
            throw new AuthRejected("auth.invalidRequest", 400, "id or name is not acceptable");
        }
        requirePolicy(password);
        String hash = codeHash(code);
        try {
            tx.executeWithoutResult(s -> {
                LocalDateTime now = now();
                QuringSignupCode signup = signupCodes.findByCodeHash(hash).filter(c -> c.usableAt(now))
                        .orElseThrow(() -> new AuthRejected(AuthRejected.SIGNUP_UNAVAILABLE, 400,
                                "the signup code is not usable"));
                if (users.countIgnoreCase(id) > 0) {
                    throw new AuthRejected(AuthRejected.SIGNUP_ID_TAKEN, 409, "the id is taken");
                }
                if (!universes.lockAssignable(signup.getUniverseId())) {
                    throw new AuthRejected(AuthRejected.SIGNUP_UNAVAILABLE, 400, "the signup code is not usable");
                }
                users.save(QuringUser.builder()
                        .userId(id)
                        .userPwd(hasher.hash(password))
                        .userNm(displayName)
                        .universeId(signup.getUniverseId())
                        .expiresAt(signup.getAccountExpiresAt())
                        .issueReason(signup.getIssueReason())
                        .signupCodeId(signup.getSignupCodeId())
                        .build());
                for (Role role : signup.roleSet()) {
                    roles.save(QuringUserRole.builder().userId(id).role(role).source(RoleSource.DIRECT)
                            .grantedBy(signup.getCreatedBy()).grantedAt(now).build());
                }
                codeGroups.admit(signup.getSignupCodeId(), id, signup.getCreatedBy());
                if (signupCodes.claimOneUse(signup.getSignupCodeId(), now) != 1) {
                    throw new AuthRejected(AuthRejected.SIGNUP_UNAVAILABLE, 400, "the signup code is not usable");
                }
            });
        } catch (DataIntegrityViolationException e) {
            throw new AuthRejected(AuthRejected.SIGNUP_ID_TAKEN, 409, "the id is taken");
        }
        audit.record(id, AuditEntry.Action.SIGNUP, "signup-code", "OK");
    }

    private LoginStep afterSecondStep(String userId, String passwordMark, String means, String replaced) {
        QuringUser user = users.findLive(userId).orElseThrow(AuthRejected::unavailable);
        requireUsable(user, means);
        if (Boolean.TRUE.equals(user.getMustChangePassword())) {
            return LoginStep.next(LoginStep.Kind.CHANGE_PASSWORD, ticket(PASSWORD_CHANGE_TICKET, userId, passwordMark));
        }
        return openWithSamePassword(userId, passwordMark, means, replaced);
    }

    // 계정 줄을 잠근 채 연다 — 재설정이 먼저면 여기서 거절되고, 나중이면 재설정이 이 세션을 끝낸다.
    private LoginStep openWithSamePassword(String userId, String passwordMark, String means, String replaced) {
        String cookie = tx.execute(s -> {
            lockedWithSamePassword(userId, passwordMark);
            return sessions.open(userId, null, replaced);
        });
        audit.record(userId, AuditEntry.Action.LOGIN, means, "OK");
        return LoginStep.signedIn(cookie);
    }

    private QuringUser lockedWithSamePassword(String userId, String passwordMark) {
        QuringUser user = users.lockLive(userId).orElseThrow(AuthRejected::unavailable);
        if (!user.passwordMark().equals(passwordMark)) {
            throw stepExpired();
        }
        return user;
    }

    private LoginStep open(String userId, String means, String replaced) {
        String cookie = sessions.open(userId, null, replaced);
        audit.record(userId, AuditEntry.Action.LOGIN, means, "OK");
        return LoginStep.signedIn(cookie);
    }

    private Account requireUsable(QuringUser user, String door) {
        return accounts.usable(user.getUserId()).orElseThrow(() -> {
            audit.record(user.getUserId(), AuditEntry.Action.LOGIN_REFUSED, door, AuthRejected.ACCOUNT_UNAVAILABLE);
            return AuthRejected.unavailable();
        });
    }

    // 틀린 코드는 매번, 멈춘 id 는 멈춘 동안 처음 한 번만 남긴다. 코드 값은 싣지 않는다.
    private void refused(String userId, String door, AuthRejected e) {
        boolean record = e instanceof LoginAttemptGuard.Paused paused ? paused.first()
                : AuthRejected.INVALID_SECOND_FACTOR.equals(e.code()) && e.status() == 401;
        if (record) {
            audit.record(userId, AuditEntry.Action.LOGIN_REFUSED, door, e.code());
        }
    }

    private record Step(String userId, String passwordMark) {
    }

    /** @param passwordMark 앞 단계를 지난 그 비밀번호의 표시 — 지금 것을 다시 읽어 넣으면 재설정 전의 단계가 살아남는다 */
    private String ticket(String purpose, String userId, String passwordMark) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("uid", userId).put("pw", passwordMark);
        return signed.sign(purpose, body, ticketSeconds);
    }

    // 끄기 전에 받은 ticket 도 거절한다. ticket 이 서지 않으면 누구인지 모르니 행위자를 비운다.
    private Step step(String purpose, String ticket, String door) {
        Optional<Step> step = signed.verify(purpose, ticket).filter(b -> b.path("uid").isTextual())
                .map(b -> new Step(b.path("uid").asText(), b.path("pw").asText()));
        if (!passwordLogin) {
            throw refusedWhileOff(step.map(Step::userId).orElse(null), door);
        }
        return step.filter(t -> accounts.passwordMark(t.userId()).equals(t.passwordMark()))
                .orElseThrow(LoginService::stepExpired);
    }

    private static AuthRejected stepExpired() {
        return new AuthRejected(AuthRejected.TICKET_EXPIRED, 401, "this step has expired; sign in again");
    }

    // 닫힌 문은 비밀번호도 멈춤도 보지 않고 세지도 않지만, 두드린 줄은 남긴다.
    private AuthRejected refusedWhileOff(String userId, String door) {
        audit.record(userId, AuditEntry.Action.LOGIN_REFUSED, door, AuthRejected.PASSWORD_LOGIN_OFF);
        return passwordLoginOff();
    }

    private void requirePasswordLogin() {
        if (!passwordLogin) {
            throw passwordLoginOff();
        }
    }

    private static AuthRejected passwordLoginOff() {
        return new AuthRejected(AuthRejected.PASSWORD_LOGIN_OFF, 403, "password login is turned off");
    }

    static void requirePolicy(String password) {
        if (password == null || password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD) {
            throw new AuthRejected(AuthRejected.WEAK_PASSWORD, 400,
                    "a password is " + MIN_PASSWORD + " to " + MAX_PASSWORD + " characters");
        }
    }

    // quvi-data 와 같다 — 대문자로 접고 하이픈·공백을 걷은 코드의 SHA-256 hex. 결정적이라 조회 키가 된다.
    static String codeHash(String code) {
        String normalized = code == null ? "" : code.replace("-", "").replace(" ", "").toUpperCase(Locale.ROOT);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
