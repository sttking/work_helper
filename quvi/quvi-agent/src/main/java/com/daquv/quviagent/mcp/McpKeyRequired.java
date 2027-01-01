package com.daquv.quviagent.mcp;

import com.daquv.quviagent.words.Words;

/**
 * 사람마다 자기 키로 부르는 MCP 서버에 그 사람이 키를 등록하지 않았다 — 부를 키가 없다. {@link McpConsentRequired} 처럼 서버의 실패가
 * 아니라 사람의 일이지만, 열어 줄 동의 주소가 없어 그것과 가른다.
 */
public class McpKeyRequired extends McpClientException {

    /** @param server 사람에게 보일 서버의 이름 */
    public McpKeyRequired(String server) {
        super(Words.say("mcp.registerKeyFirst", "server", server));
    }
}
