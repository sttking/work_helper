package com.daquv.quviagent.mcp;

import com.daquv.quviagent.words.Words;

/**
 * 인가 서버가 미리 등록한 client 만 받는데 이 MCP Server 의 등록이 client 를 대지 않았다 — 동의를 시작할 수 없다. 사람이 다시 해도
 * 풀리지 않고 등록을 고쳐야 풀리므로, 닿지 못한 것과 가른다.
 */
public class OAuthClientUnnamed extends McpClientException {

    /** @param server 사람에게 보일 서버의 이름 */
    public OAuthClientUnnamed(String server) {
        super(Words.say("oauth.clientUnnamed", "server", server));
    }
}
