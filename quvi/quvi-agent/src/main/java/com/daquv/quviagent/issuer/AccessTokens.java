package com.daquv.quviagent.issuer;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.account.UiProbeMode;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * quring 이 찍는 access token(JWT, RFC 9068). 사람·역할·Custom Role·Universe 를 찍는 순간의 계정({@link Account})에서 싣는다.
 *
 * <p>claim: {@code iss}·{@code sub}(= {@code user_id})·{@code aud}·{@code iat}·{@code exp}·{@code jti}·{@code client_id}·
 * {@code name}·{@code quvi_roles}(내장 역할 코드)·{@code quvi_custom_roles}(Custom Role id)·{@code quvi_universe_id}(기본 Universe,
 * 없으면 null)와 지닌 Request Attribute 마다 그 이름의 최상위 클레임(글 또는 글의 목록). 헤더 {@code typ=at+jwt} — ID·refresh 로
 * 받아들여지지 않는다. 화면 점검 세션이 받아 간 토큰에는 {@code quvi_ui_probe}({@code READ_ONLY}·{@code FULL})가, 브라우저 로그인
 * 세션이 받아 간 토큰에는 그 세션의 id 인 {@code sid} 가 더 실린다. 사람이 보낸 값은 싣지 않는다(PID-C1).
 *
 * <p>계약: {@link Account} 를 만드는 것은 {@link com.daquv.quviagent.account.Accounts#usable} 뿐이다 — 쓸 수 없는 계정의 토큰은
 * 이 클래스까지 오지 못한다.
 */
public class AccessTokens {

    /** quring 자신의 화면 — 브라우저 로그인 세션이 받아 가는 토큰의 client. */
    public static final String QURING_CLIENT = "quring";

    private final SigningKeys keys;
    private final String issuer;
    private final Clock clock;

    AccessTokens(SigningKeys keys, String issuer, Clock clock) {
        this.keys = keys;
        this.issuer = issuer;
        this.clock = clock;
    }

    public record Minted(String token, long expiresAt) {
    }

    /** 화면 점검 세션이 받아 간 토큰의 표시 claim — 값은 {@code READ_ONLY} 나 {@code FULL}, 점검 세션이 아니면 없다. */
    public static final String UI_PROBE_CLAIM = "quvi_ui_probe";

    /** 토큰을 받아 간 브라우저 로그인 세션의 id — 밖의 client 의 토큰에는 없다. */
    static final String LOGIN_SESSION_CLAIM = "sid";

    /** 토큰이 싣는 클레임과 받는 쪽이 프로토콜의 것으로 버리는 이름 — Request Attribute 는 이 이름으로 실리지 않는다. */
    public static final Set<String> RESERVED_CLAIMS = Set.of("iss", "sub", "aud", "iat", "exp", "jti", "client_id",
            "name", "quvi_roles", "quvi_custom_roles", "quvi_universe_id", UI_PROBE_CLAIM, "act", "nbf", "azp",
            "nonce", "auth_time", "at_hash", "c_hash", "s_hash", LOGIN_SESSION_CLAIM, "acr", "amr", "updated_at", "typ", "scope",
            "session_state", "allowed-origins");

    public Minted mint(Account account, String audience, String clientId, Duration lifetime) {
        return mint(account, audience, clientId, lifetime, null, null);
    }

    /**
     * {@code probe} 가 읽기 전용이나 전체면 토큰에 {@link #UI_PROBE_CLAIM} 이 실린다 — 받는 쪽이 요청마다 그 정도를 다시 잰다.
     *
     * @param loginSessionId 토큰을 받아 가는 브라우저 로그인 세션 — 그 세션이 끝나면 토큰도 받아들여지지 않는다. 세션의 것이 아니면 null
     */
    public Minted mint(Account account, String audience, String clientId, Duration lifetime, UiProbeMode probe,
                       String loginSessionId) {
        long now = clock.millis() / 1000;
        long exp = now + lifetime.toSeconds();
        ObjectNode claims = JsonMappers.DEFAULT.createObjectNode()
                .put("iss", issuer)
                .put("sub", account.userId())
                .put("aud", audience)
                .put("iat", now)
                .put("exp", exp)
                .put("jti", UUID.randomUUID().toString())
                .put("client_id", clientId)
                .put("name", account.name());
        ArrayNode roles = claims.putArray("quvi_roles");
        account.roles().stream().map(Role::name).sorted().forEach(roles::add);
        ArrayNode custom = claims.putArray("quvi_custom_roles");
        account.customRoleIds().forEach(custom::add);
        // quvi-data 는 세 quvi_* 클레임 중 하나라도 없으면 토큰을 거절한다 — Universe 가 없는 사람도 null 로 싣는다.
        if (account.universeId() == null) {
            claims.putNull("quvi_universe_id");
        } else {
            claims.put("quvi_universe_id", account.universeId());
        }
        if (probe == UiProbeMode.READ_ONLY || probe == UiProbeMode.FULL) {
            claims.put(UI_PROBE_CLAIM, probe.name());
        }
        if (loginSessionId != null) {
            claims.put(LOGIN_SESSION_CLAIM, loginSessionId);
        }
        // 지닌 Request Attribute 는 이름 그대로 최상위 클레임이다 — 데이터 쪽이 그것을 Request Attribute 로 읽는다(PID-I29).
        account.attributes().forEach((name, value) -> {
            if (RESERVED_CLAIMS.contains(name)) {
                return;
            }
            if (value instanceof String text) {
                claims.put(name, text);
            } else if (value instanceof List<?> list) {
                ArrayNode values = claims.putArray(name);
                list.forEach(v -> values.add(String.valueOf(v)));
            }
        });
        return new Minted(keys.sign(claims, "at+jwt"), exp);
    }

    /**
     * 밖의 서버가 받는 토큰 — 사람({@code sub}·{@code name})과 {@code aud} 에 더해 {@code scope}(RFC 9068, 공백으로 이은 이름)만 싣는다.
     * 역할·Custom Role·Universe·Request Attribute 는 싣지 않는다 — 그것은 quvi-data 가 읽는 값이다(PID-C1). {@code scopes} 가 비면
     * {@code scope} 도 없다.
     */
    public Minted mintScoped(Account account, String audience, String clientId, Duration lifetime,
                             Set<String> scopes) {
        long now = clock.millis() / 1000;
        long exp = now + lifetime.toSeconds();
        ObjectNode claims = JsonMappers.DEFAULT.createObjectNode()
                .put("iss", issuer)
                .put("sub", account.userId())
                .put("aud", audience)
                .put("iat", now)
                .put("exp", exp)
                .put("jti", UUID.randomUUID().toString())
                .put("client_id", clientId)
                .put("name", account.name());
        if (!scopes.isEmpty()) {
            claims.put("scope", String.join(" ", scopes.stream().sorted().toList()));
        }
        return new Minted(keys.sign(claims, "at+jwt"), exp);
    }
}
