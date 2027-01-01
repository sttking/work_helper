package com.daquv.quviagent.permission;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.mcp.McpEndpoints;
import com.daquv.quviagent.mcpregistry.McpServerPermissions;

/**
 * 외부 MCP Server 등록의 문 — 권한({@link McpServerPermissions#MCP_SERVER_REGISTER})과 코드가 고정한 금지 주소 둘 다를 본다. 등록을
 * 저장하기 전에 부른다.
 *
 * <p>금지 주소: 루프백, 링크 로컬, 그 밖에 있는 클라우드 메타데이터 주소. 이름은 풀어서 본다 — 이름이 이 주소들로 풀려도 같다.
 * 사설망 주소는 막지 않는다. 배포마다 정말 다른 값이 없어 설정은 없다.
 */
@Component
public class McpServerRegistrations {

    public static final String NOT_HELD = "NOT_HELD";
    public static final String ADDRESS_NOT_ALLOWED = "ADDRESS_NOT_ALLOWED";

    /** 받지 않는 주소의 까닭 — {@code code} 는 화면이 말을 고르는 키다. */
    public enum Blocked {
        INVALID("mcpServer.addressInvalid", "the address is not an absolute http or https address without a user part"),
        LOOPBACK("mcpServer.addressLoopback", "the address is this machine's own (loopback) address"),
        LINK_LOCAL("mcpServer.addressLinkLocal", "the address is a link-local or cloud metadata address");

        private final String code;
        private final String message;

        Blocked(String code, String message) {
            this.code = code;
            this.message = message;
        }

        public String code() {
            return code;
        }

        public String message() {
            return message;
        }
    }

    /** 등록을 받지 않는다 — {@code reason} 은 {@link #NOT_HELD} 또는 {@link #ADDRESS_NOT_ALLOWED}. */
    public static final class Refused extends RuntimeException {
        private final String reason;
        private final Blocked blocked;

        Refused(String reason, Blocked blocked, String message) {
            super(message, null, false, false);
            this.reason = reason;
            this.blocked = blocked;
        }

        public String reason() {
            return reason;
        }

        /** 주소가 거절된 까닭 — 권한 거절이면 null. */
        public Blocked blocked() {
            return blocked;
        }
    }

    // 링크 로컬이 아닌 자리에서 클라우드 메타데이터를 내는 주소 — 뒤의 것은 통신사 사설 대역(100.64.0.0/10) 안에 있다.
    private static final Set<String> METADATA_OUTSIDE_LINK_LOCAL = Set.of("fd00:ec2:0:0:0:0:0:254", "100.100.100.200");

    // 개인 PC 한 대에서 도는 배포 — 같은 PC 의 MCP 서버(127.0.0.1)를 등록할 수 있게 루프백 금지를 푼다. 기본은 원래대로 막는다.
    private static final boolean ALLOW_LOOPBACK = "true".equalsIgnoreCase(System.getenv("QUVI_AGENT_MCP_ALLOW_LOOPBACK"));

    /** 이 배포가 루프백 주소의 MCP 서버를 받는가(QUVI_AGENT_MCP_ALLOW_LOOPBACK=true). */
    public static boolean loopbackAllowed() {
        return ALLOW_LOOPBACK;
    }

    /** 이름을 풀지 않고 보는 루프백 host — localhost, 127.x, ::1. */
    public static boolean isLoopbackHost(URI address) {
        String host = address == null || address.getHost() == null ? "" : address.getHost().toLowerCase(Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        return host.equals("localhost") || host.startsWith("127.") || host.equals("::1") || host.equals("0:0:0:0:0:0:0:1");
    }

    private final Permissions permissions;

    McpServerRegistrations(Permissions permissions) {
        this.permissions = permissions;
    }

    /** @throws Refused 권한이 없거나 주소가 금지 주소다 — 거절은 감사에 남는다 */
    public void admit(String userId, String address) {
        if (!permissions.holds(userId, McpServerPermissions.MCP_SERVER_REGISTER)) {
            permissions.refused(userId, McpServerPermissions.MCP_SERVER_REGISTER, NOT_HELD);
            throw new Refused(NOT_HELD, null, "registering an MCP Server needs its permission");
        }
        Optional<Blocked> blocked = blockedAmong(address);
        if (blocked.isPresent()) {
            permissions.refused(userId, McpServerPermissions.MCP_SERVER_REGISTER, ADDRESS_NOT_ALLOWED);
            throw new Refused(ADDRESS_NOT_ALLOWED, blocked.get(), "an MCP Server cannot be registered at that address: "
                    + blocked.get().message());
        }
    }

    /** 주소 칸에 적은 서버({@link McpEndpoints}) 모두를 {@link #blocked(String)} 로 본다 — 하나라도 막히면 칸 전체를 받지 않는다. */
    public Optional<Blocked> blockedAmong(String address) {
        return McpEndpoints.parse(address).stream().flatMap(server -> blocked(server).stream()).findFirst();
    }

    /**
     * 권한은 보지 않고 주소만 본다 — 등록 전 점검이 아무것도 보내기 전에 부른다. 이름이 풀리지 않으면 막지 않는다(닿는지는 점검의 몫).
     */
    public Optional<Blocked> blocked(String address) {
        URI uri = address(address);
        if (uri == null) {
            return Optional.of(Blocked.INVALID);
        }
        InetAddress[] resolved;
        try {
            resolved = InetAddress.getAllByName(uri.getHost());
        } catch (UnknownHostException e) {
            return Optional.empty();
        }
        for (InetAddress a : resolved) {
            Optional<Blocked> blocked = blocked(a);
            if (blocked.isPresent()) {
                return blocked;
            }
        }
        return Optional.empty();
    }

    /** 풀린 주소 하나가 금지 주소인가. */
    public static Optional<Blocked> blocked(InetAddress a) {
        if (a.isLoopbackAddress() && !ALLOW_LOOPBACK || a.isAnyLocalAddress()) {
            return Optional.of(Blocked.LOOPBACK);
        }
        if (a.isLinkLocalAddress() || METADATA_OUTSIDE_LINK_LOCAL.contains(a.getHostAddress())) {
            return Optional.of(Blocked.LINK_LOCAL);
        }
        return Optional.empty();
    }

    // http(s) 의 절대 주소만 — 사용자 정보가 든 주소는 보이는 host 와 가는 곳이 다를 수 있어 받지 않는다.
    private static URI address(String address) {
        if (address == null) {
            return null;
        }
        try {
            URI uri = new URI(address.strip());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("https") && !scheme.equals("http") || uri.getHost() == null
                    || uri.getRawUserInfo() != null) {
                return null;
            }
            return uri;
        } catch (URISyntaxException e) {
            return null;
        }
    }
}
