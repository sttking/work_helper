package com.daquv.quviagent.mcp;

import java.util.Map;

/**
 * MCP 서버가 {@code prompts/list} 로 내놓은 prompt 하나.
 *
 * @param title          사람에게 보일 이름. 서버가 밝히지 않았으면 null
 * @param takesArguments 인자를 밝혔는가 — 인자 없는 prompt 만 그대로 보낼 수 있는 문장이다
 * @param listMeta       목록 전체의 {@code _meta} — 서버가 밝히지 않았으면 빈 map
 */
public record McpPrompt(String name, String title, String description, boolean takesArguments,
                        Map<String, Object> listMeta) {

    public McpPrompt {
        listMeta = listMeta == null ? Map.of() : Map.copyOf(listMeta);
    }
}
