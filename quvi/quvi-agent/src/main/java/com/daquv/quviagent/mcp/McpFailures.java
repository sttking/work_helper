package com.daquv.quviagent.mcp;

/** MCP Server 호출의 실패를 이 패키지 밖에서 읽는 곳 — 클라이언트를 모르는 쪽(턴의 실패 줄)이 status 만 묻는다. */
public final class McpFailures {

    private McpFailures() {
    }

    /** 실패의 원인 사슬에서 서버가 준 2xx 밖의 HTTP status. 그런 응답이 아니었으면 0. */
    public static int httpStatusOf(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof McpClientException mcp && mcp.httpStatus() > 0) {
                return mcp.httpStatus();
            }
        }
        return 0;
    }
}
