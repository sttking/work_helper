package com.daquv.quvi.config.security;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import static com.daquv.quvi.fixture.Present.of;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: refactor-safety — `AuthContext` static helper 의 SecurityContext lookup contract.
 *          서비스 코드 다수가 `AuthContext.getCurrentUserId()` / `isAuthenticated()` /
 *          `getCurrentUser()` / `getCurrentUserDetails()` 로
 *          현재 사용자를 가져오므로 이 helper 의 동작이 바뀌면 권한 분기 전체가 흔들린다.
 *
 *          Purpose: invariant — `isAuthenticated_AnonymousUser_ReturnsFalse` 한 메서드는
 *          Spring Security 의 anonymous principal (`"anonymousUser"` 문자열) 을 *인증 안 됨*
 *          으로 취급해야 한다는 의도된 비대칭을 잠근다. naive `auth != null` 체크로 회귀하면
 *          미로그인 호출이 통과되어 권한 누수.
 */
public class AuthContextTest {

    @BeforeEach
    public void setUp() {
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    public void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    public void testGetCurrentUserId_AuthenticatedUser_ReturnsUserId() {
        // Given
        User user = User.builder()
                .userId("user-001")
                .userNm("Test User")
                .build();
        setAuthentication(user);

        // When
        String userId = AuthContext.getCurrentUserId();

        // Then
        assertThat(userId).isEqualTo("user-001");
    }

    @Test
    public void testGetCurrentUserId_NotAuthenticated_ThrowsBusinessException() {
        // Given - SecurityContext is empty

        // When / Then
        assertThatThrownBy(AuthContext::getCurrentUserId)
                .isInstanceOf(BusinessException.class);
    }

    @Test
    public void testIsAuthenticated_WithValidAuth_ReturnsTrue() {
        // Given
        User user = User.builder()
                .userId("user-002")
                .userNm("Admin")
                .build();
        setAuthentication(user);

        // When
        boolean result = AuthContext.isAuthenticated();

        // Then
        assertThat(result).isTrue();
    }

    @Test
    public void testIsAuthenticated_NoAuth_ReturnsFalse() {
        // Given - SecurityContext is empty

        // When
        boolean result = AuthContext.isAuthenticated();

        // Then
        assertThat(result).isFalse();
    }

    @Test
    public void testIsAuthenticated_AnonymousUser_ReturnsFalse() {
        // Given
        SecurityContext ctx = new SecurityContextImpl();
        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken("anonymousUser", null);
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);

        // When
        boolean result = AuthContext.isAuthenticated();

        // Then
        assertThat(result).isFalse();
    }

    @Test
    public void testGetCurrentUserDetails_Authenticated_ReturnsDetails() {
        // Given
        User user = User.builder()
                .userId("user-005")
                .userNm("Detail User")
                .build();
        setAuthentication(user);

        // When
        QuviUserDetails details = of(AuthContext.getCurrentUserDetails(), "인증된 사용자 상세");

        // Then
        assertThat(details.getUserId()).isEqualTo("user-005");
    }

    @Test
    public void testGetCurrentUserDetails_NotAuthenticated_ReturnsNull() {
        // Given - SecurityContext is empty

        // When
        QuviUserDetails details = AuthContext.getCurrentUserDetails();

        // Then
        assertThat(details).isNull();
    }

    @Test
    public void testGetCurrentUser_AuthenticatedUser_ReturnsUser() {
        // Given
        User user = User.builder()
                .userId("user-004")
                .userNm("Tester")
                .build();
        setAuthentication(user);

        // When
        User currentUser = of(AuthContext.getCurrentUser(), "인증된 사용자");

        // Then
        assertThat(currentUser.getUserId()).isEqualTo("user-004");
    }

    // ── 헬퍼 ──

    private void setAuthentication(User user) {
        UserFixtures.setAuthentication(user);
    }
}
