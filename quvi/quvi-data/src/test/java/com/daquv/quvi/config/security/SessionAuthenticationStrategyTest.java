package com.daquv.quvi.config.security;

import java.time.LocalDateTime;
import com.daquv.quvi.fixture.AccountRows;
import java.util.Set;
import static org.mockito.ArgumentMatchers.any;
import org.junit.jupiter.api.BeforeEach;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.Authentication;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.config.security.SessionAuthenticationStrategy.SESSION_USER_ATTRIBUTE;
import static com.daquv.quvi.fixture.Present.of;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/**
 * Purpose: invariant — Session-based authentication strategy 의 contract
 *          (고객사 trust boundary = 사람 신원, Session for web UI).
 *          잠그는 invariant:
 *            (1) read-only — `getSession(false)` 만 호출 (true 호출 시 모든 미인증 요청마다
 *                JSESSIONID 발급 → session 폭발 + 쿠키 스팸). 별도 테스트로 명시.
 *            (2) 게이트: session 없음 / `SESSION_USER_ATTRIBUTE` null / 잘못된 타입 → null
 *                (방어적 캐스팅, ClassCastException 으로 chain 망가지지 않음)
 *            (3) attribute 가 SessionUser 면 `QuviUserDetails` 주입 + 역할마다 `ROLE_<역할>` authority
 *                (Spring Security convention) — Universe Admin → `ROLE_UNIVERSE_ADMIN`, 역할 없음 → `ROLE_SIGNED_IN` 하나
 *                이 매핑이 깨지면 `@PreAuthorize("hasRole('UNIVERSE_ADMIN')")` 등 전체 권한 게이트가 무력화.
 *            (4) MCP 정방향 경로에서는 로그인 cookie 가 있어도 신원을 세우지 않는다 — access token 이나 2-layer 만이
 *                MCP 의 신원이라, cookie 가 대신 서면 틀린·회수된 token 과 다른 사람의 session id 가 통과한다.
 *            (5) 남이 정한 비밀번호를 아직 바꾸지 않은 사람의 session 은 자기 비밀번호 변경에만 신원을 세운다 — web 화면만
 *                막으면 quvi-data 를 바로 부르는 호출이 그 비밀번호를 영구 자격으로 쓴다.
 *
 * Rule: AR-I11, AR-I21
 */
@ExtendWith(MockitoExtension.class)
public class SessionAuthenticationStrategyTest {

    @Mock
    private UserRoleService userRoleService;

    @InjectMocks
    private SessionAuthenticationStrategy strategy;

    @Mock
    private HttpServletRequest request;

    @Mock
    private HttpSession session;

    // 저장된 사람의 역할은 저장소에서 읽는다 — 이 테스트들은 이 값이 그 저장소다.
    private Set<QuviRole> storedRoles = Set.of();
    // 저장된 행 — session 이 쥔 비밀번호 변경 시각이 행의 것과 같아야 서서, 같은 id 는 같은 행을 돌려준다.
    private final Map<String, User> storedUsers = new HashMap<>();

    @BeforeEach
    void rolesFromTheStore() {
        lenient().when(userRoleService.authenticationOf(any())).thenAnswer(inv -> {
            User stored = storedUser(inv.getArgument(0));
            QuviUserDetails details = new QuviUserDetails(stored, storedRoles);
            return Optional.of(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        });
    }

    @Test
    public void testAuthenticate_NoSession_ReturnsNull() {
        // Given
        when(request.getSession(false)).thenReturn(null);

        // When
        Authentication result = strategy.authenticate(request);

        // Then
        assertThat(result).isNull();
    }

    @Test
    public void testAuthenticate_NoUserAttribute_ReturnsNull() {
        // Given
        when(request.getSession(false)).thenReturn(session);
        when(session.getAttribute(SESSION_USER_ATTRIBUTE)).thenReturn(null);

        // When
        Authentication result = strategy.authenticate(request);

        // Then
        assertThat(result).isNull();
    }

    @Test
    public void testAuthenticate_WrongAttributeType_ReturnsNull() {
        // Given
        when(request.getSession(false)).thenReturn(session);
        when(session.getAttribute(SESSION_USER_ATTRIBUTE)).thenReturn("not-a-user-object");

        // When
        Authentication result = strategy.authenticate(request);

        // Then
        assertThat(result).isNull();
    }

    @Test
    public void testAuthenticate_ValidSession_ReturnsAuthentication() {
        // Given
        User user = UserFixtures.createAdminUser();
        when(request.getSession(false)).thenReturn(session);
        when(session.getAttribute(SESSION_USER_ATTRIBUTE)).thenReturn(signedInAs(user.getUserId()));

        // When
        Authentication result = of(strategy.authenticate(request), "session 인증 결과");

        // Then
        assertThat(result.isAuthenticated()).isTrue();
        assertThat(result.getPrincipal()).isInstanceOf(QuviUserDetails.class);

        QuviUserDetails details = (QuviUserDetails) result.getPrincipal();
        assertThat(details.getUserId()).isEqualTo(user.getUserId());
    }

    @Test
    public void testAuthenticate_AdminUser_HasUniverseAdminAuthority() {
        // Given
        User user = UserFixtures.createAdminUser();
        storedRoles = UserFixtures.OPERATOR_ROLES;
        when(request.getSession(false)).thenReturn(session);
        when(session.getAttribute(SESSION_USER_ATTRIBUTE)).thenReturn(signedInAs(user.getUserId()));

        // When
        Authentication result = of(strategy.authenticate(request), "session 인증 결과");

        // Then
        assertThat(result.getAuthorities())
                .extracting("authority")
                .contains("ROLE_UNIVERSE_ADMIN");
    }

    @Test
    public void testAuthenticate_CustomerUser_HasRoleCustomerAuthority() {
        // Given
        User user = UserFixtures.createCustomerUser();
        when(request.getSession(false)).thenReturn(session);
        when(session.getAttribute(SESSION_USER_ATTRIBUTE)).thenReturn(signedInAs(user.getUserId()));

        // When
        Authentication result = of(strategy.authenticate(request), "session 인증 결과");

        // Then
        assertThat(result.getAuthorities())
                .extracting("authority")
                .containsExactly("ROLE_SIGNED_IN");
    }

    @Test
    public void testAuthenticate_NeverCreatesSession() {
        // Given
        when(request.getSession(false)).thenReturn(null);

        // When
        strategy.authenticate(request);

        // Then
        verify(request).getSession(false);
        verify(request, never()).getSession(true);
        verify(request, never()).getSession();
    }

    @Test
    public void testAuthenticate_McpPath_IgnoresLoginCookie() {
        MockHttpServletRequest mcp = new MockHttpServletRequest("POST", "/mcp");
        mcp.setServletPath("/mcp");
        MockHttpSession loggedIn = new MockHttpSession();
        loggedIn.setAttribute(SESSION_USER_ATTRIBUTE, new SessionUser(UserFixtures.createAdminUser().getUserId()));
        mcp.setSession(loggedIn);

        assertThat(strategy.authenticate(mcp)).isNull();
        verifyNoInteractions(userRoleService);
    }

    @Test
    public void testAuthenticate_IssuedPassword_OnlyOwnPasswordChange() {
        // 발급받은 비밀번호로 선 session 이다 — 발급 시각을 그대로 쥔다.
        User issued = User.builder().userId("u1").build();
        AccountRows.issuePassword(issued, "issued", LocalDateTime.now());
        when(userRoleService.authenticationOf(any())).thenAnswer(inv -> {
            User stored = issued;
            QuviUserDetails details = new QuviUserDetails(stored, Set.of(QuviRole.SYSTEM_ADMIN));
            return Optional.of(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        });

        assertThat(strategy.authenticate(loggedIn("POST", "/users/me/password", issued))).isNotNull();
        assertThat(strategy.authenticate(loggedIn("GET", "/users/me/password", issued))).isNull();
        assertThat(strategy.authenticate(loggedIn("POST", "/sql/execute", issued))).isNull();
        assertThat(strategy.authenticate(loggedIn("GET", "/users", issued))).isNull();
    }

    @Test
    public void testAuthenticate_OwnPassword_IsNotConfined() {
        assertThat(strategy.authenticate(loggedIn("GET", "/users"))).isNotNull();
    }

    private User storedUser(String userId) {
        return storedUsers.computeIfAbsent(userId, id -> User.builder().userId(id).build());
    }

    private SessionUser signedInAs(String userId) {
        return new SessionUser(userId, storedUser(userId).getPasswordChangedAt());
    }

    private MockHttpServletRequest loggedIn(String method, String path) {
        return loggedIn(method, path, storedUser("u1"));
    }

    private static MockHttpServletRequest loggedIn(String method, String path, User signedIn) {
        MockHttpServletRequest req = new MockHttpServletRequest(method, path);
        req.setServletPath(path);
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SESSION_USER_ATTRIBUTE, new SessionUser(signedIn.getUserId(), signedIn.getPasswordChangedAt()));
        req.setSession(session);
        return req;
    }
}
