package com.daquv.quviagent.mcp;

import java.net.URI;
import java.util.List;

/**
 * quring 등록부의 MCP Server 하나 — 대화와 앱이 붙는 곳.
 *
 * @param url              등록의 식별자 — 토큰·동의·이름 찾기는 모두 이것으로 한다. 여럿을 적었으면 첫 서버다
 * @param name             관리자가 등록한 이름. 서버가 스스로 밝히는 이름({@code serverInfo.name})과 다를 수 있다 — 앱의
 *                         manifest 는 그쪽으로 서버를 가리킨다({@link AttachedServers#namedByItself})
 * @param asksBeforeWrites 이 서버는 바꾸는 호출마다 스스로 사람에게 묻는다(MCP elicitation)고 관리자가 밝혔다 — 앱의 호출에
 *                         quring 이 먼저 묻지 않는다. MCP 에 서버가 이것을 밝히는 자리가 없어 등록이 적는다
 * @param quringIssued     이 서버는 quring 을 인가 서버로 믿는다 — quring 이 찍는 토큰으로 부른다. 아니면 서버 자신의 인가 서버에서
 *                         사람이 동의한 grant 로 부른다
 * @param authMode         인증 방식 — 기본 {@link McpAuthMode#OAUTH}
 * @param authHeaderName   {@link McpAuthMode#SHARED_HEADER}·{@link McpAuthMode#PERSONAL_KEY} 에서 쓸 헤더 이름 (기본 Authorization)
 * @param authHeaderPrefix {@link McpAuthMode#PERSONAL_KEY} 에서 키 앞에 붙일 접두사 (예: {@code "Bearer "})
 * @param viaPc            quring 이 스스로 닿지 못해 사람의 PC 를 거쳐야 닿는 서버라고 등록이 적었다 — 대화에서만 부른다({@link PcRoute})
 * @param listed           주소 칸에 적은 서버 모두, 우선순위대로 — 호출은 이 가운데 하나로 간다({@link McpEndpoints}). 첫째가 {@code url} 이다
 */
public record McpServer(String name, URI url, boolean asksBeforeWrites, boolean quringIssued,
                        McpAuthMode authMode, String authHeaderName, String authHeaderPrefix, boolean viaPc,
                        List<URI> listed) {

    public McpServer {
        listed = listed == null || listed.isEmpty() ? List.of(url) : List.copyOf(listed);
        authMode = authMode == null ? McpAuthMode.OAUTH : authMode;
    }

    public McpServer(String name, URI url, boolean asksBeforeWrites, boolean quringIssued) {
        this(name, url, asksBeforeWrites, quringIssued, McpAuthMode.OAUTH, null, null);
    }

    public McpServer(String name, URI url, boolean asksBeforeWrites, boolean quringIssued,
                     McpAuthMode authMode, String authHeaderName, String authHeaderPrefix) {
        this(name, url, asksBeforeWrites, quringIssued, authMode, authHeaderName, authHeaderPrefix, false, null);
    }

    /** 이 서버에만 닿는 토큰의 {@code aud} — 주소 끝의 {@code /} 하나를 뗀 그대로다. */
    public String audience() {
        return audienceOf(url);
    }

    public static String audienceOf(URI url) {
        String address = url.toString();
        return address.endsWith("/") ? address.substring(0, address.length() - 1) : address;
    }
}
