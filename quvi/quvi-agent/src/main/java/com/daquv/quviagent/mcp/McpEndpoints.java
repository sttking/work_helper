package com.daquv.quviagent.mcp;

import java.net.URI;
import java.util.List;
import java.util.regex.Pattern;

import com.daquv.quviagent.llm.egress.EgressTarget;
import com.daquv.quviagent.llm.egress.EndpointCandidates;
import com.daquv.quviagent.llm.egress.EndpointHealth;

/**
 * MCP Server 의 주소 칸에 적은 서버들 — 쉼표·공백으로 가르고 앞쪽이 우선이다. 첫 서버가 그 등록의 식별자(resource·동의·토큰의
 * {@code aud})이고, 나머지는 닿는 길일 뿐이다.
 */
public final class McpEndpoints {

    private static final Pattern ABSOLUTE = Pattern.compile("(?i)https?://.+");

    private McpEndpoints() {
    }

    /** 주소로 쓸 수 있는지는 보지 않는다. 비어 있지 않다 — 빈 칸은 빈 글 하나다. */
    public static List<String> parse(String address) {
        String whole = address == null ? "" : address.strip();
        List<String> listed = EndpointCandidates.parse(whole);
        // 쉼표가 든 주소 하나(…?tools=a,b)를 둘로 가르지 않는다 — 조각이 모두 주소일 때만 목록이다.
        return listed.size() > 1 && listed.stream().allMatch(s -> ABSOLUTE.matcher(s).matches())
                ? listed.stream().distinct().toList() : List.of(whole);
    }

    /** @throws IllegalArgumentException 주소로 읽히지 않는 것이 있다 */
    public static List<URI> uris(String address) {
        return parse(address).stream().map(URI::create).toList();
    }

    /**
     * 한 호출이 시도할 순서.
     *
     * @param route  PC 를 거치는 길이면 적은 순서 그대로다 — quring 의 점검은 그 서버에 닿지 못해 살아 있는지 모른다. null 이면 직접 간다
     * @param target 그 호출이 고르는 대상 종류 — 점검이 같은 검증 판단을 받는다
     */
    public static List<URI> order(List<URI> listed, PcRoute route, EgressTarget target) {
        if (listed.size() == 1 || route != null) {
            return listed;
        }
        List<String> addresses = listed.stream().map(URI::toString).toList();
        EndpointHealth.shared().declare(addresses, target);
        return EndpointHealth.shared().order(addresses).stream().map(URI::create).toList();
    }

    /** 요청이 서버에 닿기 전의 실패인가 — 그때만 다른 서버로 다시 보내도 두 번 실행되지 않는다. */
    public static boolean unreached(McpClientException failure) {
        return failure instanceof PcRouteUnavailable || EndpointHealth.isUnreachable(failure);
    }
}
