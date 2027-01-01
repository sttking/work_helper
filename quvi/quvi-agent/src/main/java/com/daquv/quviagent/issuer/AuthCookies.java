package com.daquv.quviagent.issuer;

import java.time.Duration;

import org.springframework.http.ResponseCookie;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

/**
 * 브라우저가 들고 다니는 두 쿠키 — 로그인 세션({@value #LOGIN})과 IdP 로그인 중의 상태({@value #IDP_STATE}). 둘 다 HttpOnly 이고
 * SameSite=Lax 다: Strict 면 IdP 에서 돌아오는 첫 요청(밖에서 우리 주소로 오는 이동)에 실리지 않는다.
 *
 * <p>계약: quring-web 은 {@code /api/auth/**}·{@code /api/oauth/**}·{@code /api/native/login-code}·{@code /native/update/**}·{@code /native/browser}·{@code /native/remote/**}·{@code /relay/**} 로 가는 요청에만 이 두 이름의 쿠키를 넘긴다 — 다른 쿠키와 다른
 * 경로에는 쿠키가 가지 않는다.
 */
public final class AuthCookies {

    public static final String LOGIN = "quvi_login";
    static final String IDP_STATE = "quvi_idp";

    private AuthCookies() {
    }

    static String read(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (name.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }

    static String login(String value, boolean secure) {
        return ResponseCookie.from(LOGIN, value).httpOnly(true).secure(secure).sameSite("Lax").path("/api").build()
                .toString();
    }

    static String clearLogin(boolean secure) {
        return ResponseCookie.from(LOGIN, "").httpOnly(true).secure(secure).sameSite("Lax").path("/api")
                .maxAge(Duration.ZERO).build().toString();
    }

    static String idpState(String value, boolean secure, long seconds) {
        return ResponseCookie.from(IDP_STATE, value).httpOnly(true).secure(secure).sameSite("Lax")
                .path("/api/auth/idp").maxAge(Duration.ofSeconds(seconds)).build().toString();
    }

    static String clearIdpState(boolean secure) {
        return ResponseCookie.from(IDP_STATE, "").httpOnly(true).secure(secure).sameSite("Lax").path("/api/auth/idp")
                .maxAge(Duration.ZERO).build().toString();
    }
}
