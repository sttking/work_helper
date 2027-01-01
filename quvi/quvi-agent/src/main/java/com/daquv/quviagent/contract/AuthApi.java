package com.daquv.quviagent.contract;

import java.util.List;
import java.util.Map;

/**
 * Request and response bodies of {@code /api/auth/**} and the consent screen's {@code /api/oauth/authorize/*}. The
 * person is never named in a body after sign-in: the session cookie and the access token say who it is. The login
 * id a person types is {@code loginId}.
 *
 * <p>Trap: a body that carries a password, code, ticket or token prints {@code [hidden]} in its {@code toString} —
 * the web layer logs bodies through it at DEBUG.
 */
public final class AuthApi {

    private AuthApi() {
    }

    /** What the sign-in screen offers. {@code idpName} is the button's name, absent when there is none. */
    @WireRecord
    public record AuthOptions(boolean passwordLogin, boolean signup, String idpName) {
    }

    @WireRecord
    public record LoginRequest(String loginId, String password) {
        @Override
        public String toString() {
            return "LoginRequest[hidden]";
        }
    }

    /** {@code code} is a TOTP code or an unused recovery code. */
    @WireRecord
    public record CodeRequest(String ticket, String code) {
        @Override
        public String toString() {
            return "CodeRequest[hidden]";
        }
    }

    /** {@code ticket} is absent when a signed-in person starts enrolment from their session. */
    @WireRecord
    public record TicketRequest(String ticket) {
        @Override
        public String toString() {
            return "TicketRequest[hidden]";
        }
    }

    @WireRecord
    public record PasswordRequest(String ticket, String password) {
        @Override
        public String toString() {
            return "PasswordRequest[hidden]";
        }
    }

    @WireRecord
    public record SignupRequest(String signupCode, String loginId, String name, String password) {
        @Override
        public String toString() {
            return "SignupRequest[hidden]";
        }
    }

    /**
     * The next step: {@code signedIn} (the session cookie is set), {@code secondFactor}, {@code enrollSecondFactor} or
     * {@code changePassword}, each but the first with the {@code ticket} to send with it. {@code recoveryCodes} are shown
     * once, when enrolment completes.
     */
    @WireRecord
    public record LoginStepResponse(String status, String ticket, List<String> recoveryCodes) {
        @Override
        public String toString() {
            return "LoginStepResponse[hidden]";
        }
    }

    /**
     * The authenticator app reads {@code otpauthUri}; {@code secret} is for typing it in by hand. {@code ticket} goes
     * with the confirming code.
     */
    @WireRecord
    public record EnrollmentStart(String secret, String otpauthUri, String ticket) {
        @Override
        public String toString() {
            return "EnrollmentStart[hidden]";
        }
    }

    @WireRecord
    public record AccessToken(String accessToken, long expiresIn) {
        @Override
        public String toString() {
            return "AccessToken[hidden]";
        }
    }

    /** The idle limit the screen's own clock counts down from after the person's input. */
    @WireRecord
    public record SessionExtended(int idleSeconds) {
    }

    /** What the consent screen shows before the person decides. */
    @WireRecord
    public record ConsentRequest(String clientName, String redirectUri, String resource) {
    }

    /** {@code params} are the authorize query parameters as the client sent them. */
    @WireRecord
    public record ConsentDecision(boolean approve, Map<String, String> params) {
        @Override
        public String toString() {
            return "ConsentDecision[hidden]";
        }
    }

    /** Where the browser goes next — back to the client. */
    @WireRecord
    public record ConsentLocation(String location) {
        @Override
        public String toString() {
            return "ConsentLocation[hidden]";
        }
    }
}
