package com.daquv.quviagent.mcp;

/** Skills 확장의 Skill 하나 — 본문은 {@link McpClient#readSkill} 로 {@code uri} 를 읽어야 온다. */
public record McpSkill(String name, String description, String uri) {
}
