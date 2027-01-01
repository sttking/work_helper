package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.service.mcp.McpToolClient;
import lombok.Getter;

/**
 * OAUTH MCP Server를 호출하려는데 해당 사용자의 grant 가 없을 때. {@link McpToolClient.McpClientException}
 * 를 상속하지만 tool-result 로 접히지 않는다 — {@code McpToolHandler} 가 턴을 끝내고 메시지를
 * 최종 답으로 낸다. 메시지에 사용자가 인증을 시작할 quvi authorize-init URL 을 담는다.
 */
@Getter
public class McpConsentRequiredException extends McpToolClient.McpClientException {

    private final String authorizeUrl;

    public McpConsentRequiredException(String alias, String authorizeUrl) {
        super("MCP 도구 '" + alias + "' 사용에는 계정 연결이 필요합니다. 다음 링크에서 인증하세요: " + authorizeUrl);
        this.authorizeUrl = authorizeUrl;
    }
}
