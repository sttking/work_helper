package com.daquv.quviagent.mcpregistry;

import java.io.IOException;
import java.net.ConnectException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.permission.McpServerRegistrations;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.PersonalMcpServerSetting;

/**
 * 사람이 스스로 등록한 MCP Server 와 그 인가 서버로 가는 길. 등록에 권한이 없으므로 이 길이 곧 문이다 — 이름을 한 번 풀어 나온 주소를 모두 보고,
 * 본 그 주소로 연결한다. 등록 때만 보면 뒤에 이름이 사내 주소로 바뀌고, 보고 나서 이름으로 연결하면 그 사이에 바뀐다.
 *
 * <p>불변식: 이 길은 직접 가라고(null) 하지 않는다. 리다이렉트는 {@code SocketHttpExchange} 가 따라가지 않는다.
 */
@Component
class PersonalRoutes {

    static final String AUDIT_TARGET = "personal-mcp-server";
    static final String ADDRESS_NOT_ALLOWED = "ADDRESS_NOT_ALLOWED";
    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final Pattern IPV4 = Pattern.compile("[0-9]+(?:\\.[0-9]+){3}");

    /** 갈 수 없는 주소다 — 글은 사람에게 그대로 옮겨도 된다. */
    static final class AddressRefused extends McpClientException {
        AddressRefused(String message) {
            super(message);
        }
    }

    /** 이름 풀이와 연결 — 시험이 바꿔 끼운다. */
    interface Network {
        InetAddress[] resolve(String host) throws UnknownHostException;

        Socket connect(InetAddress address, int port) throws IOException;

        Network REAL = new Network() {
            @Override
            public InetAddress[] resolve(String host) throws UnknownHostException {
                return InetAddress.getAllByName(host);
            }

            @Override
            public Socket connect(InetAddress address, int port) throws IOException {
                Socket socket = new Socket();
                try {
                    socket.connect(new InetSocketAddress(address, port), CONNECT_TIMEOUT_MS);
                    return socket;
                } catch (IOException e) {
                    socket.close();
                    throw e;
                }
            }
        };
    }

    private final PersonalMcpServerSetting setting;
    private final AuditLog audit;
    private volatile Network network = Network.REAL;

    PersonalRoutes(PersonalMcpServerSetting setting, AuditLog audit) {
        this.setting = setting;
        this.audit = audit;
    }

    void network(Network network) {
        this.network = network;
    }

    PcRoute of(String person) {
        return new Guarded(person);
    }

    private final class Guarded implements PcRoute {
        private final String person;

        private Guarded(String person) {
            this.person = person;
        }

        // 대화의 PC 를 거치지 않는다.
        @Override
        public String sessionId() {
            return null;
        }

        @Override
        public PcRoute as(String other) {
            return new Guarded(other);
        }

        // 설정의 TLS 검증 끄기는 관리자가 등록한 사내 서버를 위한 것이다.
        @Override
        public boolean alwaysVerifies() {
            return true;
        }

        @Override
        public void check(URI target) {
            admitted(target);
        }

        @Override
        public Socket open(URI target) {
            int port = target.getPort() >= 0 ? target.getPort() : "https".equalsIgnoreCase(target.getScheme()) ? 443 : 80;
            IOException last = null;
            for (InetAddress address : admitted(target)) {
                try {
                    return network.connect(address, port);
                } catch (IOException e) {
                    last = e;
                }
            }
            throw unreached(target, last);
        }

        private List<InetAddress> admitted(URI target) {
            InetAddress[] resolved;
            try {
                resolved = network.resolve(bare(target.getHost()));
            } catch (UnknownHostException e) {
                throw unreached(target, e);
            }
            boolean privateAllowed = setting.limits().privateAddresses();
            for (InetAddress address : resolved) {
                if (McpServerRegistrations.loopbackAllowed() && address.isLoopbackAddress()) {
                    continue;   // 같은 PC 의 서버 — 1인 배포가 열어 둔 길
                }
                String why = whyNot(address, privateAllowed);
                if (why == null && !"https".equalsIgnoreCase(target.getScheme()) && !isPrivate(address)) {
                    why = "a server on the internet must be reached over https";
                }
                if (why != null) {
                    audit.record(new AuditEntry(Instant.now(), null, null, person, AuditEntry.Action.PERMISSION_REFUSED,
                            AUDIT_TARGET, null, ADDRESS_NOT_ALLOWED, null, null));
                    throw new AddressRefused("this deployment does not connect to " + target.getHost()
                            + " for a server a person registered for themselves: " + why);
                }
            }
            return List.of(resolved);
        }
    }

    private static McpClientException unreached(URI target, IOException cause) {
        IOException why = cause instanceof UnknownHostException ? cause
                : (IOException) new ConnectException("no connection to " + target.getHost()).initCause(cause);
        return new McpClientException("could not reach " + target.getHost(), why);
    }

    private static String bare(String host) {
        return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }

    /** @return 이 주소로 가지 않는 까닭. 가도 되면 null */
    static String whyNot(InetAddress address, boolean privateAllowed) {
        if (McpServerRegistrations.blocked(address).isPresent()) {
            return McpServerRegistrations.blocked(address).get().message();
        }
        if (isPrivate(address)) {
            return privateAllowed ? null : "it is an address of the internal network, which a System Admin has not opened"
                    + " to servers people register for themselves";
        }
        return isSpecial(address) ? "it is not an address of a server on the internet" : null;
    }

    static boolean isPrivate(InetAddress address) {
        byte[] b = address.getAddress();
        if (address instanceof Inet4Address) {
            return address.isSiteLocalAddress() || in(b, 100, 64, 10);
        }
        return (b[0] & 0xfe) == 0xfc || address.isSiteLocalAddress();
    }

    // 인터넷의 서버에 주지 않는 대역. IPv6 는 전역 단일 주소(2000::/3)만 받고, 그 안에서 IPv4 주소를 싸는 대역(6to4·Teredo)은 뺀다 —
    // 싼 주소가 사내 것일 수 있다. NAT64 와 IPv4 호환 주소는 2000::/3 밖이다.
    private static boolean isSpecial(InetAddress address) {
        byte[] b = address.getAddress();
        if (address instanceof Inet4Address) {
            return u(b, 0) == 0 || u(b, 0) >= 224
                    || in(b, 192, 0, 24) && u(b, 2) == 0 || in(b, 192, 0, 24) && u(b, 2) == 2
                    || in(b, 192, 88, 24) && u(b, 2) == 99
                    || in(b, 198, 18, 15) || in(b, 198, 51, 24) && u(b, 2) == 100 || in(b, 203, 0, 24) && u(b, 2) == 113;
        }
        int first = u(b, 0) << 8 | u(b, 1);
        int second = u(b, 2) << 8 | u(b, 3);
        return (first & 0xe000) != 0x2000 || first == 0x2002 || first == 0x2001 && second < 0x0200 || first == 0x2001 && second == 0x0db8
                || first == 0x3fff;
    }

    // 앞의 두 바이트로 가르는 대역 — bits 가 16 을 넘으면 셋째 바이트는 부르는 쪽이 본다.
    private static boolean in(byte[] b, int first, int second, int bits) {
        int kept = Math.min(bits, 16);
        int mask = 0xffff << 16 - kept & 0xffff;
        return ((u(b, 0) << 8 | u(b, 1)) & mask) == ((first << 8 | second) & mask);
    }

    private static int u(byte[] b, int i) {
        return b[i] & 0xff;
    }

    /** 이름을 풀지 않고도 사내 주소로만 갈 수 있는 것인가 — https 가 아니거나 host 가 사내 IP 다. */
    static boolean onlyInternal(URI address) {
        String host = address.getHost();
        if (McpServerRegistrations.loopbackAllowed() && McpServerRegistrations.isLoopbackHost(address)) {
            return false;
        }
        if (!https(address)) {
            return true;
        }
        if (!host.startsWith("[") && !IPV4.matcher(host).matches()) {
            return false;
        }
        try {
            return isPrivate(InetAddress.getByName(bare(host)));
        } catch (UnknownHostException e) {
            return false;
        }
    }

    static boolean https(URI address) {
        return "https".equals(address.getScheme().toLowerCase(Locale.ROOT));
    }
}
