package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.util.PublicAddresses;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 사람이 밖의 agent 에 이 배포의 데이터 표면을 붙일 때 옮겨 적는 것 — 주소와, 그 연결로 이 사람이 부를 수 있는 도구 이름.
 *
 * <p>주소는 OAuth 가 audience 로 재는 값({@link McpOAuthServer#resourceOf})이다 — 브라우저 주소창에서 만들면 VPN·내부 IP 로
 * 들어온 사람에게 token 이 통하지 않는 주소가 간다.
 */
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpConnectionService {

    private final McpOAuthServer oauthServer;
    private final McpDataPlaneService dataPlaneService;
    private final McpDataEndpointToolService dataEndpointToolService;
    private final McpNotificationToolService notificationToolService;

    private static final Pattern IPV4_LITERAL = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

    public record Connection(String url, String serverName, List<String> tools, boolean reachableFromInternet) {}

    // 순서와 거르기는 tools/list 와 같다(McpServerController#dataPlane) — 화면에 보이는 것과 밖의 agent 가 받는 것이 갈리면 안 된다.
    public Connection connectionOf(String userId) {
        List<String> tools = new ArrayList<>(dataPlaneService.toolNamesFor(userId));
        addNames(tools, dataEndpointToolService.listTools(userId));
        addNames(tools, notificationToolService.listTools(userId));
        String url = oauthServer.resourceOf(McpSurface.DATA);
        return new Connection(url, McpSurface.DATA.getServerName(), tools, reachableFromInternet(url));
    }

    /**
     * 인터넷 너머에서 붙는 client(그 회사 서버가 대신 접속하는 Claude 앱의 커넥터 같은 것)가 닿을 수 있는 주소인가 — https 이고
     * host 가 사설·loopback 이 아닌 이름이나 공인 IP 일 때만 참이다.
     */
    // 이름은 풀지 않는다 — DNS 를 물으면 이 읽기가 배포의 DNS 에 묶이고 느려진다. 사설 이름이 공인 주소로 풀리는 배포는 경고를 못
    // 받을 뿐이고, 공인 이름이 사내에서만 열리는 배포도 같다: 이 값은 "확실히 안 닿는다" 만 말한다.
    static boolean reachableFromInternet(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException | NullPointerException e) {
            return false;
        }
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || host.isBlank()) {
            return false;
        }
        host = host.toLowerCase(Locale.ROOT);
        boolean ipv6 = host.startsWith("[");
        if (ipv6 || IPV4_LITERAL.matcher(host).matches()) {
            return isPublicAddress(ipv6 ? host.substring(1, host.length() - 1) : host);
        }
        return host.contains(".") && !host.equals("localhost") && !host.endsWith(".localhost")
                && !host.endsWith(".local") && !host.endsWith(".internal") && !host.endsWith(".lan");
    }

    private static boolean isPublicAddress(String literal) {
        InetAddress address;
        try {
            address = InetAddress.getByName(literal); // literal 이라 이름 풀이가 일어나지 않는다
        } catch (UnknownHostException e) {
            return false;
        }
        return PublicAddresses.isPublic(address);
    }

    private static void addNames(List<String> into, JsonNode listed) {
        listed.path("tools").forEach(tool -> into.add(tool.path("name").asText()));
    }
}
