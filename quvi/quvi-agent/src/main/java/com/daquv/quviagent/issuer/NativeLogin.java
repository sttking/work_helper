package com.daquv.quviagent.issuer;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 데스크톱 앱에 로그인을 넘긴다. 브라우저에서 이미 로그인한 사람이 앱이 만든 PKCE challenge 를 걸어 짧은 code 를 받고, 앱이 code 와 그
 * challenge 의 verifier 를 내밀면 앱의 로그인 세션 하나가 선다.
 *
 * <p>계약: code 는 60초 안에 한 번만 쓰이고(OAuth code 와 같은 표), verifier 를 가진 앱만 바꿀 수 있다. 그 사이 비밀번호가 바뀌거나
 * code 를 받은 브라우저의 로그인 세션이 끝나면 쓸 수 없다. 바꾸지 못한 까닭은 앱에 말하지 않고 막힌 로그인 줄에만 남긴다. 앱 세션도 동시 세션 한도에 든다(다른 로그인과 같다).
 */
public class NativeLogin {

    static final String CODE_PURPOSE = "qnl";
    static final long CODE_SECONDS = 60;
    // S256 challenge 는 SHA-256 을 base64url 로 쓴 43글자다.
    private static final Pattern CHALLENGE = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final String MEANS = "desktop-app";

    private final SignedPayloads signed;
    private final Accounts accounts;
    private final Grants codeUses;
    private final LoginSessions sessions;
    private final AccountAudit audit;

    NativeLogin(SignedPayloads signed, Accounts accounts, Grants codeUses, LoginSessions sessions, AccountAudit audit) {
        this.signed = signed;
        this.accounts = accounts;
        this.codeUses = codeUses;
        this.sessions = sessions;
        this.audit = audit;
    }

    public static boolean isChallenge(String challenge) {
        return challenge != null && CHALLENGE.matcher(challenge).matches();
    }

    /**
     * 이 사람의 code — {@code challenge} 의 verifier 를 가진 쪽만 바꿀 수 있다.
     *
     * @param loginSessionId code 를 받는 브라우저의 살아 있는 로그인 세션
     */
    public String mint(String userId, String loginSessionId, String challenge) {
        if (!isChallenge(challenge)) {
            throw new IllegalArgumentException("challenge is not an S256 challenge");
        }
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("u", userId).put("s", loginSessionId).put("cc", challenge)
                .put("j", UUID.randomUUID().toString()).put("pw", accounts.passwordMark(userId));
        return signed.sign(CODE_PURPOSE, body, CODE_SECONDS);
    }

    /**
     * 앱의 새 로그인 세션 쿠키 값. 비면 거절이다(code 가 틀렸거나 지났거나 이미 썼거나 verifier 가 다르거나 비밀번호가 바뀌었거나
     * code 를 받은 로그인 세션이 끝났거나 계정이 못 쓴다).
     */
    public Optional<String> redeem(String code, String verifier) {
        Optional<JsonNode> body = signed.verify(CODE_PURPOSE, code);
        if (body.isEmpty()) {
            return refused(code, signed.signedBody(CODE_PURPOSE, code).isPresent() ? "code-expired" : "code-invalid");
        }
        if (verifier == null || verifier.length() < 43 || verifier.length() > 128
                || !OAuthServer.challengeS256(verifier).equals(body.get().path("cc").asText())) {
            return refused(code, "wrong-verifier");
        }
        String userId = body.get().path("u").asText();
        if (accounts.usable(userId).isEmpty()) {
            return refused(code, AuthRejected.ACCOUNT_UNAVAILABLE);
        }
        if (!accounts.passwordMark(userId).equals(body.get().path("pw").asText())) {
            return refused(code, "password-changed");
        }
        if (!sessions.isLive(body.get().path("s").asText(), userId)) {
            return refused(code, "sign-in-ended");
        }
        // 모든 검사를 지난 뒤에 소진한다 — 앞서 소진하면 틀린 요청 하나가 앱의 교환을 막는다.
        if (!codeUses.claimCode("native:" + body.get().path("j").asText(), body.get().path("exp").asLong())) {
            return refused(code, "code-used");
        }
        String cookie = sessions.open(userId);
        audit.record(userId, AuditEntry.Action.LOGIN, MEANS, "OK");
        return Optional.of(cookie);
    }

    /** 다른 사이트의 페이지가 부른 교환 — code 를 쓰지 않고 막힌 로그인으로만 남긴다. */
    void refuseCrossOrigin(String code) {
        refused(code, "cross-origin");
    }

    // 행위자는 서명이 맞는 code 가 가리킨 사람이다(지난 code 도). 서명이 틀리면 누구인지 모르니 사람 대신 들어온 문을 적는다.
    private Optional<String> refused(String code, String why) {
        String actor = signed.signedBody(CODE_PURPOSE, code).map(b -> b.path("u").asText()).orElse(MEANS);
        audit.record(actor, AuditEntry.Action.LOGIN_REFUSED, MEANS, why);
        return Optional.empty();
    }
}
