package com.daquv.quviagent.account;

/**
 * 로그인·가입·토큰 찍기의 거절. {@code code} 는 화면이 문구를 고르는 이름이고 {@code status} 는 HTTP 상태다.
 *
 * <p>계약: 메시지에 비밀번호·코드·토큰을 담지 않는다 — 응답 본문에 그대로 나간다.
 */
public class AuthRejected extends RuntimeException {

    public static final String INVALID_CREDENTIALS = "auth.invalidCredentials";
    public static final String PAUSED = "auth.paused";
    public static final String PASSWORD_LOGIN_OFF = "auth.passwordLoginOff";
    public static final String ACCOUNT_UNAVAILABLE = "auth.accountUnavailable";
    public static final String INVALID_SECOND_FACTOR = "auth.invalidSecondFactor";
    public static final String TICKET_EXPIRED = "auth.ticketExpired";
    public static final String WEAK_PASSWORD = "auth.weakPassword";
    public static final String SIGNUP_UNAVAILABLE = "auth.signupUnavailable";
    public static final String SIGNUP_ID_TAKEN = "auth.signupIdTaken";
    public static final String IDP_FAILED = "auth.idpFailed";
    public static final String IDP_DOMAIN_NOT_ALLOWED = "auth.idpDomainNotAllowed";
    public static final String NOT_SIGNED_IN = "auth.required";
    public static final String SIGNED_IN_ELSEWHERE = "auth.signedInElsewhere";
    public static final String SECOND_FACTOR_REQUIRED = "auth.secondFactorRequired";
    public static final String SECOND_FACTOR_OFF = "auth.secondFactorOff";
    public static final String NO_PASSWORD = "auth.noPassword";
    public static final String INVALID_NAME = "auth.invalidName";
    public static final String UI_PROBE_ENDED = "auth.uiProbeEnded";
    public static final String UI_PROBE_READ_ONLY = "auth.uiProbeReadOnly";

    private final String code;
    private final int status;

    public AuthRejected(String code, int status, String message) {
        super(message, null, false, false);
        this.code = code;
        this.status = status;
    }

    public static AuthRejected unavailable() {
        return new AuthRejected(ACCOUNT_UNAVAILABLE, 403, "the account is not active");
    }

    public String code() {
        return code;
    }

    public int status() {
        return status;
    }
}
