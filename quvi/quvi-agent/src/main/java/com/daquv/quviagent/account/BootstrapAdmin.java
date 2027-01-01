package com.daquv.quviagent.account;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.extern.slf4j.Slf4j;

/**
 * 첫 System Admin(Access Admin 을 겸한다)을 배포 설정에서 만든다 — Access Admin 이 한 명도 없을 때만, 그리고 그때는 설정이
 * 반드시 있어야 한다. 역할을 줄 사람이 생기면 나머지(계정·역할·Custom Role)는 그 사람이 세운다.
 *
 * <p>계약: 멱등이다 — Access Admin 이 있으면 설정이 비어도 아무것도 하지 않는다(기동마다 덮으면 배포 설정이 그 계정 비밀번호의
 * 상시 권위가 된다). Access Admin 이 없는데 설정이 비었거나 이미 쓰인 id 를 적었으면 기동을 멈춘다 — 아무도 로그인하지 못하고
 * 역할을 줄 사람이 없는 배포가 서 있게 두지 않는다. 이미 쓰이는 id 를 승격시키지 않는다. 비밀번호는 compose·CI 로그에 남을 수
 * 있는 값이라 첫 로그인에서 바꾸게 태어난다. 비밀번호 로그인이 꺼진 배포는 비밀번호 없이 태어나고 IdP 의 email 로 들어온다.
 */
@Slf4j
@Component
class BootstrapAdmin implements ApplicationRunner {

    private final QuringUserRepository users;
    private final QuringUserRoleRepository roles;
    private final PasswordHasher hasher;
    private final TransactionTemplate tx;
    private final String userId;
    private final String password;
    private final boolean passwordLogin;

    BootstrapAdmin(QuringUserRepository users, QuringUserRoleRepository roles, PasswordHasher hasher,
                   PlatformTransactionManager txm,
                   @Value("${quvi.agent.login.bootstrap-admin.user-id:}") String userId,
                   @Value("${quvi.agent.login.bootstrap-admin.password:}") String password,
                   @Value("${quvi.agent.login.password-enabled:true}") boolean passwordLogin) {
        this.users = users;
        this.roles = roles;
        this.hasher = hasher;
        this.tx = new TransactionTemplate(txm);
        this.userId = userId == null ? "" : userId.strip();
        this.password = password;
        this.passwordLogin = passwordLogin;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            tx.executeWithoutResult(s -> create());
        } catch (DataIntegrityViolationException e) {
            log.info("bootstrap System Admin skipped: another instance created it first");
        }
    }

    private void create() {
        if (roles.countHolders(Role.ACCESS_ADMIN) > 0) {
            return;
        }
        if (userId.isEmpty()) {
            throw new IllegalStateException("no Access Admin exists and quvi.agent.login.bootstrap-admin.user-id"
                    + " (QUVI_AGENT_BOOTSTRAP_ADMIN_USER_ID) is empty — nobody could sign in or give a role");
        }
        if (passwordLogin && (password == null || password.isBlank())) {
            throw new IllegalStateException("no Access Admin exists and quvi.agent.login.bootstrap-admin.password"
                    + " (QUVI_AGENT_BOOTSTRAP_ADMIN_PASSWORD) is empty");
        }
        if (users.countIgnoreCase(userId) > 0) {
            // 함께 뜬 다른 인스턴스가 위의 세기와 이 조회 사이에 첫 계정을 만들었을 수 있다 — 그때는 멈출 일이 아니다.
            if (roles.countHolders(Role.ACCESS_ADMIN) > 0) {
                return;
            }
            throw new IllegalStateException("no Access Admin exists and the id in"
                    + " quvi.agent.login.bootstrap-admin.user-id (QUVI_AGENT_BOOTSTRAP_ADMIN_USER_ID) is already"
                    + " used by an existing or deleted account — name an id no account has used");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        users.save(QuringUser.builder()
                .userId(userId)
                .userPwd(passwordLogin ? hasher.hash(password) : "")
                .userNm(userId)
                .mustChangePassword(passwordLogin)
                .build());
        for (Role role : new Role[] {Role.SYSTEM_ADMIN, Role.ACCESS_ADMIN}) {
            roles.save(QuringUserRole.builder().userId(userId).role(role).source(RoleSource.DIRECT)
                    .grantedBy("bootstrap").grantedAt(now).build());
        }
        log.info("bootstrap System Admin created: userId={}{}", userId,
                passwordLogin ? " (must change the password at first sign-in)" : " (signs in through the identity provider)");
    }
}
