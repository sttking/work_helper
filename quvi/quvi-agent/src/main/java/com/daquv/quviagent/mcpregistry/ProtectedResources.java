package com.daquv.quviagent.mcpregistry;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.PcRouteUnavailable;

/** 등록할 서버가 스스로 밝힌 것을 읽는 길 — 시험은 네트워크 없이 이것을 바꿔 끼운다. */
interface ProtectedResources {

    /**
     * 서버가 말한 것 그대로 — 검증은 부르는 쪽이 한다. {@code resourceName} 은 서버가 자기를 부르는 이름(RFC 9728 의
     * {@code resource_name}), 없으면 null.
     */
    record Metadata(String resource, List<String> authorizationServers, List<String> scopesSupported,
                    String resourceName) {

        Metadata(String resource, List<String> authorizationServers, List<String> scopesSupported) {
            this(resource, authorizationServers, scopesSupported, null);
        }
    }

    /** 인가 서버의 metadata 에서 사람이 동의할 수 있는지 가리는 것만. */
    record AuthorizationServer(boolean endpoints, boolean pkce, boolean registers) {
    }

    /** 서버가 initialize 에 답한 {@code serverInfo} — 없는 칸은 null. */
    record ServerInfo(String name, String title) {
    }

    /** 닿는 데까지 어디서 멈췄는가. */
    enum Stage {
        /** 연결하지 못했다 — 이름이 풀리지 않거나 닿지 않거나 TLS 가 맞지 않는다. */
        UNREACHED,
        /** 닿았지만 어느 자리도 2xx 로 답하지 않았다. */
        HTTP,
        /** 2xx 로 답했지만 JSON 이 아니거나 필요한 칸이 없다. */
        MALFORMED
    }

    /** 읽지 못했다 — {@code detail} 은 상태 코드나 오류 글 같은 짧은 사실이다. */
    final class Unreadable extends Exception {
        private final Stage stage;
        private final String detail;

        Unreadable(Stage stage, String detail) {
            super(detail, null, false, false);
            this.stage = stage;
            this.detail = detail;
        }

        Unreadable(String detail) {
            this(Stage.MALFORMED, detail);
        }

        Stage stage() {
            return stage;
        }

        String detail() {
            return detail;
        }
    }

    /** 부르는 스레드에 {@link PcRoute} 가 열려 있으면 이 인터페이스의 읽기는 모두 그 길로 간다. */
    Metadata read(URI address) throws Unreadable;

    /**
     * @param read      닿은 서버마다의 메타데이터, 적은 순서대로 — 비어 있지 않다
     * @param viaPc     quring 은 어느 서버에도 닿지 못했고 대화의 PC 를 거쳐 읽었다
     * @param unreached 닿지 못한 서버
     */
    record Found(Map<URI, Metadata> read, boolean viaPc, List<URI> unreached) {

        Metadata metadata() {
            return read.values().iterator().next();
        }

        /** {@code identity} 가 아닌 것을 자원으로 밝힌 첫 이름 — 그 서버는 {@code identity} 앞으로 찍은 토큰을 받지 않는다. */
        Optional<String> otherResource(URI identity) {
            return read.values().stream().map(Metadata::resource)
                    .filter(named -> !McpServers.sameResource(named, identity.toString())).findFirst();
        }
    }

    /**
     * 주소 칸에 적은 서버를 모두 직접 읽고, 어느 서버에도 연결하지 못했을 때만 {@code route} 를 거쳐 다시 읽는다. 하나라도 읽었으면
     * 닿지 못한 서버는 실패가 아니다 — 닿았는데 읽을 수 없는 서버는 실패다.
     *
     * @param route 묻는 대화의 길. 대화 밖이면 null
     */
    default Found readFrom(List<URI> listed, PcRoute route) throws Unreadable {
        try {
            return readAll(listed, false);
        } catch (Unreadable direct) {
            if (direct.stage() != Stage.UNREACHED || route == null) {
                throw direct;
            }
            try (PcRoute.Scope scope = PcRoute.along(route)) {
                return readAll(listed, true);
            } catch (PcRouteUnavailable e) {
                throw new Unreadable(Stage.UNREACHED, direct.detail() + "; through the PC: " + e.forModel());
            }
        }
    }

    private Found readAll(List<URI> listed, boolean viaPc) throws Unreadable {
        Map<URI, Metadata> read = new LinkedHashMap<>();
        List<URI> unreached = new ArrayList<>();
        Unreadable first = null;
        PcRouteUnavailable away = null;
        for (URI address : listed) {
            try {
                read.put(address, read(address));
            } catch (Unreadable e) {
                if (e.stage() != Stage.UNREACHED) {
                    throw e;
                }
                first = first == null ? e : first;
                unreached.add(address);
            } catch (PcRouteUnavailable e) {
                away = away == null ? e : away;
                unreached.add(address);
            }
        }
        if (!read.isEmpty()) {
            return new Found(read, viaPc, unreached);
        }
        if (away != null) {
            throw away;
        }
        throw first;
    }

    /** 인가 서버의 metadata(RFC 8414·OIDC discovery) — 읽지 못하면 {@link Unreadable}. */
    default AuthorizationServer authorizationServer(String issuer) throws Unreadable {
        throw new Unreadable(Stage.HTTP, "not read");
    }

    /** 토큰 없이 initialize 를 보내 받은 {@code serverInfo} — 서버가 토큰을 요구하거나 답이 읽히지 않으면 비어 있다. */
    default Optional<ServerInfo> serverInfo(URI address) {
        return Optional.empty();
    }
}
