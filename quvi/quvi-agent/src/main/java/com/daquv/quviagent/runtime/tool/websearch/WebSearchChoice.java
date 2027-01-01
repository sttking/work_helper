package com.daquv.quviagent.runtime.tool.websearch;

import java.util.Locale;

/**
 * 배포가 고른 검색 백엔드 — quvi-data 가 Universe 마다 두는 세 칸(백엔드·검색 모델·MCP 도구)과 같다.
 *
 * @param backend gemini|claude|openai|mcp. null 이면 꺼짐
 * @param model   null 이면 언어모델의 이름. MCP 도구에는 쓰지 않는다
 * @param mcpTool backend 가 mcp 일 때 부를 도구 — 대화에 붙은 MCP 서버가 내놓는 이름 그대로
 */
public record WebSearchChoice(String backend, String model, String mcpTool) {

    public static final String MCP = "mcp";
    public static final WebSearchChoice OFF = new WebSearchChoice(null, null, null);

    public WebSearchChoice {
        backend = blankToNull(backend) == null ? null : backend.strip().toLowerCase(Locale.ROOT);
        model = blankToNull(model);
        mcpTool = blankToNull(mcpTool);
    }

    public boolean mcp() {
        return MCP.equals(backend);
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.strip();
    }
}
