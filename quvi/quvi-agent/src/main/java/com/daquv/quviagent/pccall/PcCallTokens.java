package com.daquv.quviagent.pccall;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcpregistry.McpServers;
import com.daquv.quviagent.relay.TurnTokens;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 등록한 서버가 한 턴의 이름으로 PC call 을 만들 때 내미는 값(SHL-C13). quring 이 도구 호출마다 서버에 실어 보낸다 — 사람·대화·서버(audience)를
 * 가리키는 서명값이고, 서버를 부르는 시간과 호출의 기다림만큼만 산다. 사람의 계정에는 아무것도 열지 않는다.
 *
 * <p>계약: 값은 (1) 그 서버의 등록이 {@link #SCOPE} 를 선언하고 이 사람이 그 권한을 가졌을 때, (2) 이 사람이 그 대화를 만든 사람일 때만 찍힌다. 내밀 때도
 * 둘을 다시 본다 — 값이 살아 있는 동안 등록이나 권한이 빠지면 그 순간부터 쓸 수 없다. 남이 만든 대화의 턴에는 찍지 않는다(그 사람의 PC 가 아니다).
 */
@Slf4j
@Component
public class PcCallTokens implements TurnTokens {

    /** 서버가 등록에 선언하고 사람이 권한으로 가져야 하는 scope. */
    public static final String SCOPE = "pc.call";

    static final String PURPOSE = "qpt";
    // 도구 호출에 제한이 없는 배포에서 도구 호출의 시간으로 치는 것 — 제한으로 정할 수 있는 가장 긴 값. 서명값은 끝이 있어야 한다.
    private static final Duration UNLIMITED_CALL = Duration.ofDays(1);
    // 요청마다 등록·권한·대화 주인을 읽지 않게 이만큼 들고 있다.
    private static final long HOLD_MS = 30_000;

    /** 내민 값이 가리키는 것 — 누구의 어느 대화에서 어느 서버가. */
    public record Turn(String person, String sessionId, String server) {
    }

    private record Held(String token, long at) {
    }

    private final SignedPayloads signed;
    private final McpServers servers;
    private final SessionOwners owners;
    private final Map<String, Held> held = new ConcurrentHashMap<>();

    public PcCallTokens(SignedPayloads signed, McpServers servers, SessionOwners owners) {
        this.signed = signed;
        this.servers = servers;
        this.owners = owners;
    }

    @Override
    public String mint(String person, String sessionId, String audience, Duration callLimit) {
        if (person == null || sessionId == null || audience == null) {
            return null;
        }
        String key = person + "\n" + sessionId + "\n" + audience + "\n" + callLimit;
        Held cached = held.get(key);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.at() < HOLD_MS) {
            return cached.token();
        }
        String token = permitted(person, sessionId, audience).map(server -> {
            ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("u", person).put("s", sessionId).put("a", audience);
            return signed.sign(PURPOSE, body, life(callLimit).toSeconds());
        }).orElse(null);
        if (held.size() > 1024) {
            held.clear();
        }
        held.put(key, new Held(token, now));
        return token;
    }

    // 들고 있다가 다시 준 값도 도구 호출이 끝날 때까지 살아 있게 들고 있는 시간을 더한다.
    private static Duration life(Duration callLimit) {
        return (callLimit.isZero() ? UNLIMITED_CALL : callLimit).plus(PcCalls.WHOLE_WAIT).plusMillis(HOLD_MS);
    }

    @Override
    public Duration waits() {
        return PcCalls.WHOLE_WAIT;
    }

    /** 내민 값을 읽는다 — 서명과 기한이 맞고 지금도 그 서버·권한·대화 주인이 그대로일 때만. */
    public Optional<Turn> verify(String token) {
        Optional<JsonNode> body = signed.verify(PURPOSE, token);
        if (body.isEmpty()) {
            return Optional.empty();
        }
        String person = body.get().path("u").asText("");
        String sessionId = body.get().path("s").asText("");
        String audience = body.get().path("a").asText("");
        return permitted(person, sessionId, audience).map(server -> new Turn(person, sessionId, server.name()));
    }

    /**
     * {@link #verify} 와 같되 {@code audience} 의 서버에 찍은 값만 — 다른 서버에 준 값을 그 서버가 이 주소로 되내밀어도 받지 않는다. 값을 받는
     * 쪽이 자기 주소를 대는 문(quring 이 내는 MCP Server)이 쓴다.
     */
    public Optional<Turn> verifyFor(String token, String audience) {
        Optional<JsonNode> body = signed.verify(PURPOSE, token);
        if (body.isEmpty() || !sameAddress(body.get().path("a").asText(""), audience)) {
            return Optional.empty();
        }
        return verify(token);
    }

    // scheme·host 의 대소문자, 기본 포트, 끝의 / 는 같은 주소로 본다.
    static boolean sameAddress(String a, String b) {
        String na = normalize(a);
        return na != null && na.equals(normalize(b));
    }

    private static String normalize(String address) {
        try {
            URI u = URI.create(address == null ? "" : address.strip());
            if (u.getScheme() == null || u.getHost() == null) {
                return null;
            }
            String scheme = u.getScheme().toLowerCase(Locale.ROOT);
            int port = u.getPort();
            boolean usual = port == -1 || "http".equals(scheme) && port == 80 || "https".equals(scheme) && port == 443;
            String path = u.getPath() == null ? "" : u.getPath().replaceAll("/+$", "");
            return scheme + "://" + u.getHost().toLowerCase(Locale.ROOT) + (usual ? "" : ":" + port) + path;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Optional<McpServer> permitted(String person, String sessionId, String audience) {
        Optional<McpServer> server = servers.attachable().stream().filter(s -> s.audience().equals(audience)).findFirst();
        if (server.isEmpty() || !servers.scopesHeld(person, server.get().name()).contains(SCOPE)) {
            return Optional.empty();
        }
        boolean maker = owners.of(sessionId).filter(s -> s.state() == SessionOwners.State.ACTIVE)
                .map(s -> person.equals(s.ownerId())).orElse(false);
        return maker ? server : Optional.empty();
    }
}
