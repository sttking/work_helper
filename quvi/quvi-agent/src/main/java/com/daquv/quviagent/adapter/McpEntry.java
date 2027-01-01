package com.daquv.quviagent.adapter;

import java.net.URI;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpServerSet;
import com.daquv.quviagent.mcp.PcRoute;

/**
 * 오케스트레이터가 만나는 MCP 서버 한 곳 — 이름, 주소와 요청마다 읽는 접근 토큰.
 *
 * <p>계약: {@code token} 은 신원을 싣는 유일한 자리다. 도구 인자에 신원을 싣지 않는다. 값은 로그·이벤트에 옮기지 않는다.
 * {@code tokensOf} 는 사람 키로 그 사람의 토큰 공급자를 준다 — 대화에 사람이 여럿일 수 있어 턴마다 그 턴을 일으킨 사람의 토큰으로 부른다.
 * 없으면 {@code token} 은 세션을 연 소유자의 것이라 다른 사람의 턴에는 쓰지 못한다. {@code address} 가 null 이면 뒤에 붙은 서버가
 * 없다 — 이 자리가 내는 도구가 없다. {@code name} 은 배포가 그 서버에 붙인 이름이고, null 이면 주소의 host 다. {@code route} 는 PC 를
 * 거쳐야 닿는 서버로 가는 이 대화의 길이고, 직접 닿는 서버면 null 이다. {@code listed} 는 그 서버의 주소 칸에 적은
 * 서버 모두이고 {@code address} 가 첫째다. {@code onlyFor} 는 그 서버를 자기 것으로 등록한 사람이고({@code
 * PersonalServers}), 모두의 서버면 null 이다 — 그 사람이 아닌 사람의 턴에는 {@code ToolRules#owning} 이 뺀다.
 */
public record McpEntry(String name, URI address, Supplier<String> token, Function<String, Supplier<String>> tokensOf,
                       PcRoute route, List<URI> listed, String onlyFor) {

    public McpEntry(String name, URI address, Supplier<String> token, Function<String, Supplier<String>> tokensOf,
                    PcRoute route, List<URI> listed) {
        this(name, address, token, tokensOf, route, listed, null);
    }

    public McpEntry(String name, URI address, Supplier<String> token, Function<String, Supplier<String>> tokensOf) {
        this(name, address, token, tokensOf, null, null);
    }

    public McpEntry(URI address, Supplier<String> token) {
        this(null, address, token, null);
    }

    public McpEntry(URI address, Supplier<String> token, Function<String, String> tokenOf) {
        this(null, address, token, tokenOf == null ? null : person -> () -> tokenOf.apply(person));
    }

    public McpEntry {
        token = token == null ? () -> null : token;
        listed = address == null ? List.of() : listed == null || listed.isEmpty() ? List.of(address) : List.copyOf(listed);
        name = name == null && address != null ? address.getHost() : name;
    }

    /** 이 서버를 {@code client} 로 부르는 자리. */
    public McpServerSet.Member member(McpClient client) {
        return new McpServerSet.Member(name, address.getHost(), client, route != null, onlyFor != null);
    }

    /** 뒤에 서버가 없는 항목 — 붙은 MCP 서버가 없는 배포의 턴이 만나는 자리다. */
    public static McpEntry none() {
        return new McpEntry(null, null, null, null);
    }

    /**
     * 그 사람의 토큰으로 서버를 부르는 항목.
     *
     * @param owner 이 항목의 {@code token} 이 누구의 것인지 — 세션을 연 소유자
     * @throws IllegalStateException {@code person} 이 소유자가 아닌데 그 사람의 토큰을 읽을 길이 없을 때 — 뒤에 서버가 없으면
     *                               읽을 토큰도 없어 던지지 않는다
     */
    public McpEntry forPerson(String person, String owner) {
        if (address == null) {
            return this;
        }
        if (tokensOf != null && person != null) {
            return new McpEntry(name, address, tokensOf.apply(person), tokensOf, route == null ? null : route.as(person),
                    listed, onlyFor);
        }
        if (person == null || person.equals(owner)) {
            return this;
        }
        throw new IllegalStateException("이 항목은 소유자의 토큰만 읽는다 — 다른 사람의 턴에 쓰지 않는다");
    }
}
