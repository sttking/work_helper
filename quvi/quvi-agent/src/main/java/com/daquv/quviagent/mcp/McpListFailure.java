package com.daquv.quviagent.mcp;

/**
 * 붙은 서버 하나가 {@code tools/list} 를 내지 못한 것({@link McpClient#listFailures}).
 *
 * @param server 실패 줄이 이름 붙이는 그 서버의 host
 */
public record McpListFailure(String server, RuntimeException cause) {
}
