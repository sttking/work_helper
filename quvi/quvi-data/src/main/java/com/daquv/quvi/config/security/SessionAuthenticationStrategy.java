package com.daquv.quvi.config.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.entity.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.Authentication;
import org.springframework.core.annotation.Order;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@Order(2)
public class SessionAuthenticationStrategy implements AuthenticationStrategy {

    public static final String SESSION_USER_ATTRIBUTE = "QUVI_USER";

    // 강제 변경 계정이 session 으로 쓸 수 있는 유일한 문. 로그인·로그아웃 기록(/api/auth/**)은 인증 없이 열려 있다.
    static final RequestMatcher OWN_PASSWORD_CHANGE =
            new AntPathRequestMatcher("/users/me/password", HttpMethod.POST.name());

    private final UserRoleService userRoleService;

    /**
     * 로그인이 끝난 사람을 session 에 세운다. 이미 session 이 있으면 id 를 바꾼 뒤에 싣는다 — 로그인 전에 심긴 id 가 로그인 뒤에도
     * 통하면 그 id 를 심은 쪽이 이 사람의 신원을 얻는다. Spring Security 의 fixation 보호는 이 경로(컨트롤러가 직접 session 을 만든다)를 지나지 않는다.
     */
    public static void establish(HttpServletRequest request, User user) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            request.changeSessionId();
        } else {
            session = request.getSession(true);
        }
        session.setAttribute(SESSION_USER_ATTRIBUTE, new SessionUser(user.getUserId(), user.getPasswordChangedAt()));
    }

    /**
     * 본인이 비밀번호를 바꾼 뒤 지금 session 을 새 값에 맞춘다 — 안 하면 바꾼 사람 자신의 session 도 다음 요청에서 끊긴다. 이 session 에
     * 그 사람이 앉아 있지 않으면(API Key 로 온 호출) 아무것도 하지 않는다.
     */
    public static void restamp(HttpServletRequest request, User user) {
        HttpSession session = request.getSession(false);
        if (session != null && session.getAttribute(SESSION_USER_ATTRIBUTE) instanceof SessionUser seated
                && seated.userId().equals(user.getUserId())) {
            session.setAttribute(SESSION_USER_ATTRIBUTE, new SessionUser(user.getUserId(), user.getPasswordChangedAt()));
        }
    }

    @Override
    public Authentication authenticate(HttpServletRequest request) {
        // MCP 는 어느 경로도 web 로그인 cookie 로 신원을 세우지 않는다 — access token 만 받는다.
        // 여기서 성공하면 틀린·만료·다른 사람의 token 이 cookie 사람으로 대체된다. context-path 무관 매처 사용 — getRequestURI 는 context-path 를 포함해 깨진다.
        if (McpServer.ENDPOINT_MATCHER.matches(request)) {
            return null;
        }
        HttpSession session = request.getSession(false);
        if (session != null) {
            Object userObj = session.getAttribute(SESSION_USER_ATTRIBUTE);
            if (userObj instanceof SessionUser quviUser) {
                // session 에 든 것은 신원뿐이다 — 사람과 역할은 매 요청 저장소에서 읽는다. 거둔 역할이 다음 요청부터
                // 빠지고, 지워진 사람의 session 은 인증을 세우지 않는다.
                Authentication current = userRoleService.authenticationOf(quviUser.userId()).orElse(null);
                if (current == null) {
                    log.debug("session 인증 거절 — 사용자가 없다: userId={}", quviUser.userId());
                    return null;
                }
                // 이 session 이 선 뒤로 비밀번호가 바뀌었다 — 옛 비밀번호로 들어온 쪽이 새 비밀번호 뒤에도 남지 않게.
                if (current.getPrincipal() instanceof QuviUserDetails details
                        && !quviUser.standsWith(details.getUser())) {
                    log.debug("session 인증 거절 — 그 뒤로 비밀번호가 바뀌었다: userId={}", quviUser.userId());
                    return null;
                }
                // 남이 정한 비밀번호로 들어온 사람은 바꾸기 전까지 자기 비밀번호 변경만 — web 의 화면 문만 막으면 quvi-data 를
                // 바로 부르는 호출이 그 비밀번호를 영구 자격으로 쓴다.
                if (current.getPrincipal() instanceof QuviUserDetails details
                        && Boolean.TRUE.equals(details.getUser().getMustChangePassword())
                        && !OWN_PASSWORD_CHANGE.matches(request)) {
                    log.debug("session 인증 거절 — 비밀번호를 바꿔야 한다: userId={}", quviUser.userId());
                    return null;
                }
                log.debug("session 인증 성공: userId={}", quviUser.userId());
                return current;
            }
        }

        return null;
    }
}
