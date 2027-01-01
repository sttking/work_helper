package com.daquv.quviagent.trigger;

/**
 * {@link TriggerSourceKind#MCP} 트리거가 무엇을 읽고 거기서 item 을 어떻게 꺼내는가 — 서버나 서비스를 아는 코드는 없고 이 값이 전부다.
 *
 * @param server         등록된 MCP Server 의 이름
 * @param resource       구독할 자원의 주소. null 이면 저장한 호출로만 읽는다
 * @param tool           저장한 호출의 도구. null 이면 구독으로만 읽는다
 * @param arguments      저장한 호출의 인자 — JSON object 의 글. null 이면 인자가 없다
 * @param pollMinutes    저장한 호출의 간격(분)
 * @param itemsPath      읽은 것에서 item 의 배열(또는 item 하나)이 있는 JSON Pointer. 빈 글은 읽은 것 전체다
 * @param cursorPath     item 에서 커서 값이 있는 JSON Pointer
 * @param cursorArgument 읽을 때마다 커서 값을 실을 저장한 호출의 인자 이름. null 이면 싣지 않는다
 */
record McpSettings(String server, String resource, String tool, String arguments, Integer pollMinutes,
                   String itemsPath, String cursorPath, String cursorArgument) {

    /** 고칠 값을 얹는다 — null 은 지금 값 그대로, 비울 수 있는 칸의 빈 글은 비움이다. */
    McpSettings with(McpSettings changes) {
        String nextTool = pick(changes.tool, tool);
        return new McpSettings(changes.server == null ? server : changes.server, pick(changes.resource, resource),
                nextTool, nextTool == null ? null : pick(changes.arguments, arguments),
                changes.pollMinutes == null ? pollMinutes : changes.pollMinutes,
                changes.itemsPath == null ? itemsPath : changes.itemsPath,
                changes.cursorPath == null ? cursorPath : changes.cursorPath,
                nextTool == null ? null : pick(changes.cursorArgument, cursorArgument));
    }

    private static String pick(String change, String current) {
        return change == null ? current : change.isEmpty() ? null : change;
    }
}
