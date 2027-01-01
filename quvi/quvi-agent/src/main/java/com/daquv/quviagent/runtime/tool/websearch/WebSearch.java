package com.daquv.quviagent.runtime.tool.websearch;

import com.daquv.quviagent.relay.ToolGate;

/**
 * 이 배포의 웹 검색 — 턴마다 지금 고른 백엔드를 묻는다. 고른 것이 바뀌면 다음 턴부터 그 백엔드다.
 */
public interface WebSearch {

    /** 지금 {@code SearchWeb} 을 내놓는가 — 꺼졌거나 고른 백엔드가 설 수 없으면 false. */
    boolean on();

    /** 고른 백엔드가 MCP 도구면 그 이름 — 그 도구는 {@code SearchWeb} 으로만 부르므로 모델의 도구 목록에서 뺀다. 아니면 null. */
    String mcpTool();

    /**
     * 이 턴의 백엔드. 공급자 검색은 언어모델 연결을, MCP 도구는 그 턴을 일으킨 사람의 게이트를 쓴다.
     *
     * @return 지금 꺼졌으면 null
     */
    WebSearchBackend backend(ToolGate gate, String workflowId) throws WebSearchBackend.WebSearchException;

    /** 늘 같은 백엔드 하나 — 시험과 고정 배선용. */
    static WebSearch of(WebSearchBackend backend) {
        return new WebSearch() {
            public boolean on() {
                return true;
            }

            public String mcpTool() {
                return null;
            }

            public WebSearchBackend backend(ToolGate gate, String workflowId) {
                return backend;
            }
        };
    }
}
