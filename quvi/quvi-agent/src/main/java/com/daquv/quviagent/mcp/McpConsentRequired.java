package com.daquv.quviagent.mcp;

import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.daquv.quviagent.words.Words;

/**
 * 그 사람이 이 MCP 서버에 아직 동의하지 않았다 — 부를 토큰이 없다. 실패가 아니라 사람의 일이라, 모델의 턴이면 이 글을 답으로 턴을
 * 끝내고(붙은 서버가 여럿이고 동의한 서버가 있으면 그 서버만 빼고 이 글은 경고가 된다) 화면의 호출이면 그 글로 거절한다. 글에 그 사람이 동의를 시작할 주소가 들어 있다.
 *
 * <p>함정: 도구 결과로 접어 다음 회차를 돌리지 않는다 — 다른 도구 호출로 풀리지 않고, 결과에 남은 주소로 모델이 계정 없이 답을 짓는다.
 *
 * <p>주소는 처음 읽을 때 만들어진다 — 주소마다 한 번 쓰는 표가 생기는데, 이 예외는 보일 일이 없는 턴에서도 난다.
 */
public class McpConsentRequired extends McpClientException {

    private final String server;
    private final Supplier<String> issue;
    private final List<McpConsentRequired> others;
    private String authorizeUrl;

    /** @param server 사람에게 보일 서버의 이름 */
    public McpConsentRequired(String server, String authorizeUrl) {
        this(server, () -> authorizeUrl);
    }

    /**
     * @param server 사람에게 보일 서버의 이름
     * @param issue  동의를 시작할 주소를 만든다 — 많아야 한 번 불린다
     */
    public McpConsentRequired(String server, Supplier<String> issue) {
        this(server, issue, List.of());
    }

    private McpConsentRequired(String server, Supplier<String> issue, List<McpConsentRequired> others) {
        super(null);
        this.server = server;
        this.issue = issue;
        this.others = others;
    }

    /** 연결할 서버 여럿을 하나로 — {@link #getMessage} 가 서버마다 한 줄씩 말한다. 나머지는 첫 서버의 것이다. */
    public static McpConsentRequired all(List<McpConsentRequired> unconsented) {
        McpConsentRequired first = unconsented.get(0);
        return unconsented.size() == 1 ? first
                : new McpConsentRequired(first.server, first::authorizeUrl, unconsented.subList(1, unconsented.size()));
    }

    @Override
    public String getMessage() {
        // 화면이 이 문장과 주소를 계정 연결 카드로 바꿔 그린다(quring-web consent.ts) — 문장을 바꾸면 함께 바꾼다.
        String mine;
        try {
            mine = Words.say("oauth.connectFirst", "server", server, "link", authorizeUrl());
        } catch (OAuthClientUnnamed e) {
            // 열어도 시작되지 않는 동의다 — 주소 대신 까닭을 말한다.
            mine = new OAuthClientUnnamed(server).getMessage();
        }
        return others.isEmpty() ? mine
                : mine + others.stream().map(o -> "\n\n" + o.getMessage()).collect(Collectors.joining());
    }

    // 로그에 찍히는 글이다 — 주소를 만들지도 싣지도 않는다.
    @Override
    public String toString() {
        return getClass().getName() + ": " + server;
    }

    /** 시스템 프롬프트에 붙는 글. 빠진 서버가 없으면 빈 글이다. */
    public static String forModel(List<McpConsentRequired> pending) {
        if (pending.isEmpty()) {
            return "";
        }
        return "\n\nThe person has not connected these MCP servers yet, so none of their tools are available this turn. "
                + "If the question needs one, say it is not connected and give the person a link to connect it: EditSettings, "
                + "area my-mcp-credentials (my-mcp-servers when the name starts with my_), op test, id the server's name, "
                + "when you have that tool. Do not answer as if it had nothing to say, and do not bring it up when the question does not need it: "
                + pending.stream().map(McpConsentRequired::server).collect(Collectors.joining(", "));
    }

    public String server() {
        return server;
    }

    /** @throws OAuthClientUnnamed 등록이 client 를 대지 않아 동의를 시작할 수 없다 — {@link #getMessage} 가 그 까닭을 말한다 */
    public synchronized String authorizeUrl() {
        if (authorizeUrl == null) {
            authorizeUrl = issue.get();
        }
        return authorizeUrl;
    }
}
