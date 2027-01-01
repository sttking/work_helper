package com.daquv.quviagent.mcp;

import java.util.List;

/**
 * MCP 서버가 표준 자리로 내놓은 Semantic Context — {@code instructions} 끝의 Memory 와 Skills 확장의 Skill 목록.
 *
 * <p>계약: {@code instructions} 는 서버가 준 그대로다 — 자르거나 고치지 않는다(크기는 서버가 등록 쪽에서 한정한다). 광고가 없으면
 * 빈 글과 빈 목록이다. {@code ttlMs} 는 서버가 이 결과를 얼마 동안 믿어도 된다고 한 시간이고, 서버가 말하지 않으면 0 이다.
 * {@code decodingRules} 는 서버가 Decoding Rule 을 내는 자원의 주소이고, 알리지 않았으면 null 이다.
 * {@code serverName} 은 서버가 밝힌 {@code serverInfo.name} — 밝히지 않았으면 null 이다. {@code servers} 는 붙은 서버가 여럿일 때만
 * 있고, {@code instructions} 를 낸 서버마다 그 글이다.
 */
public record McpContext(String instructions, List<McpSkill> skills, long ttlMs, DecodingRulesLink decodingRules,
                         String serverName, List<ServerInstructions> servers) {

    /** 붙은 서버가 여럿일 때 서버 하나의 {@code instructions} — {@code name} 은 배포가 그 서버에 붙인 이름이다. */
    public record ServerInstructions(String name, String instructions) {
    }

    /**
     * Decoding Rule 을 읽을 자리 — 규칙은 실을 수 있는 모델일 때만 읽는다.
     *
     * @param server 붙은 서버가 여럿일 때 그 주소를 알린 서버의 이름. 하나뿐이면 null
     */
    public record DecodingRulesLink(String server, String uri) {
    }

    public static final McpContext NONE = new McpContext("", List.of(), 0, null, null, List.of());

    public McpContext(String instructions, List<McpSkill> skills, long ttlMs, DecodingRulesLink decodingRules,
                      String serverName) {
        this(instructions, skills, ttlMs, decodingRules, serverName, List.of());
    }

    public McpContext(String instructions, List<McpSkill> skills, long ttlMs) {
        this(instructions, skills, ttlMs, null, null);
    }

    public McpContext(String instructions, List<McpSkill> skills, long ttlMs, DecodingRulesLink decodingRules) {
        this(instructions, skills, ttlMs, decodingRules, null);
    }

    public McpContext {
        instructions = instructions == null ? "" : instructions;
        skills = List.copyOf(skills);
        servers = servers == null ? List.of() : List.copyOf(servers);
    }

    public boolean isEmpty() {
        return instructions.isBlank() && skills.isEmpty();
    }
}
