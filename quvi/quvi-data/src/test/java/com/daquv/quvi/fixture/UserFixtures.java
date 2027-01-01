package com.daquv.quvi.fixture;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRole;
import com.daquv.quvi.entity.UserRoleSource;
import com.daquv.quvi.repository.UserRoleRepository;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static com.daquv.quvi.fixture.TestConstants.*;

/**
 * User 테스트 픽스처
 */
public final class UserFixtures {

    /** Universe Admin — Universe 안의 운영과 Semantic Layer 를 고친다. */
    public static final Set<QuviRole> OPERATOR_ROLES = Collections.unmodifiableSet(
            EnumSet.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR, QuviRole.SL_MAINTAINER));

    /** 배포 관리자 — 배포 설정과 사람·역할을 다룬다. */
    public static final Set<QuviRole> DEPLOYMENT_ADMIN_ROLES = Collections.unmodifiableSet(
            EnumSet.of(QuviRole.SYSTEM_ADMIN, QuviRole.ACCESS_ADMIN));

    private static final Map<String, String> ENCODED = new ConcurrentHashMap<>();

    private UserFixtures() {
    }

    /**
     * 시드 계정의 저장 비밀번호 — 같은 평문이면 JVM 에서 한 번만 해싱한 값을 돌려준다. 해싱 한 번이 PBKDF2 수십만 회라
     * 공유 H2 잠금을 쥔 클래스가 테스트마다 부르면 그 시간이 잠금 줄 전체에 쌓인다. 검증({@code matches})은 그대로 돈다.
     */
    public static String encodedPassword(PasswordEncoder encoder, String raw) {
        return ENCODED.computeIfAbsent(raw, encoder::encode);
    }

    public static User createAdminUser() {
        return createUser(USER_ID);
    }

    public static User createCustomerUser() {
        return createUser(USER_ID);
    }

    public static User createUser(String userId) {
        return User.builder()
                .userId(userId)
                .userPwd(USER_PASSWORD)
                .userNm(USER_NAME)
                .build();
    }

    public static User createSeparateAdminUser() {
        return User.builder()
                .userId(ADMIN_USER_ID)
                .userPwd(USER_PASSWORD)
                .userNm("Admin User")
                .build();
    }

    /** 저장된 사람에게 운영자 부여 역할 행을 세운다 — 판정이 저장소의 역할을 읽는 경로를 위한 것이다. */
    public static void grant(UserRoleRepository repository, String userId, Set<QuviRole> roles) {
        for (QuviRole role : roles) {
            repository.save(UserRole.builder()
                    .userId(userId).role(role).source(UserRoleSource.DIRECT).grantedBy("test").build());
        }
    }

    /**
     * SecurityContext에 사용자 인증 정보를 설정한다. 역할 없는 사람이다.
     * 테스트 종료 시 {@code SecurityContextHolder.clearContext()} 호출 필요.
     */
    public static void setAuthentication(User user) {
        setAuthentication(user, Set.of());
    }

    public static void setAuthentication(User user, Set<QuviRole> roles) {
        QuviUserDetails userDetails = new QuviUserDetails(user, roles);
        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);
    }
}
