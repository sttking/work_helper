package com.daquv.quvi.service.checkpoint;

import java.util.Set;

/**
 * 사슬에 오르는 항목의 종류. {@code group} 은 화면이 칩으로 묶는 이름이다 — DB Source 의 접속 정의·Execute as
 * subject·쓰기 설정은 저장 자리가 달라 항목이 셋이지만 화면에서는 DB Source 하나로 읽힌다.
 */
public enum VersionItemKind {
    UNIVERSE(VersionChain.RESOURCES, "universe", false),
    UNIVERSE_ASSIGNMENT(VersionChain.RESOURCES, "universe", true),
    TABLE_OWNER(VersionChain.RESOURCES, "universe", true),
    DB_SOURCE(VersionChain.RESOURCES, "dbSource", true),
    EXECUTE_AS(VersionChain.RESOURCES, "dbSource", true),
    WRITES(VersionChain.RESOURCES, "dbSource", true),
    MCP_SERVER(VersionChain.RESOURCES, "mcpServer", true),
    TOOL_POLICY(VersionChain.RESOURCES, "toolPolicy", true),
    TOOL_POLICY_DEFAULT(VersionChain.RESOURCES, "toolPolicy", true),
    GUARDRAIL_RULE(VersionChain.RESOURCES, "guardrail", true),
    GUARDRAIL_MODE(VersionChain.RESOURCES, "guardrail", true),
    ATTRIBUTE_MAPPING(VersionChain.RESOURCES, "attributeMapping", true),
    API_KEY(VersionChain.RESOURCES, "apiKey", false, true),
    // 지난 정의로 되돌리지 않는다 — 되돌린 정의는 지금 아무도 확인하지 않은 정의라, 다시 저장(=승인)한다(DP-I1).
    PIPELINE(VersionChain.RESOURCES, "pipeline", false, true),
    USER_ACCOUNT(VersionChain.USERS, "account", false),
    // 아래는 quvi-data 가 계정·역할을 바꾸던 때의 이력을 읽는 데만 남는다 — 새로 쌓이지 않고 되돌리지도 않는다. 주인은 quring 이다.
    USER_ROLES(VersionChain.USERS, "roles", false),
    IDP_ROLE_MAPPING(VersionChain.USERS, "idpRoleMapping", false),
    CUSTOM_ROLE(VersionChain.USERS, "roles", false),
    SIGNUP_CODE(VersionChain.USERS, "signupCode", false),
    ROSTER_IMPORT(VersionChain.USERS, "roster", false);

    private final VersionChain chain;
    private final String group;
    private final boolean restorable;
    private final boolean systemAdminOnly;

    VersionItemKind(VersionChain chain, String group, boolean restorable) {
        this(chain, group, restorable, false);
    }

    VersionItemKind(VersionChain chain, String group, boolean restorable, boolean systemAdminOnly) {
        this.chain = chain;
        this.group = group;
        this.restorable = restorable;
        this.systemAdminOnly = systemAdminOnly;
    }

    public VersionChain chain() {
        return chain;
    }

    public String group() {
        return group;
    }

    /**
     * 지난 모습으로 되돌릴 수 있는 종류인가. 아닌 것은 생명주기(Universe 의 조립·해체)이거나, 자격증명(API Key)이거나,
     * 한 번 쓰고 끝나는 것(Signup Code·명단 시트)이거나, 그 자리에서 다시 고치는 것(계정의 이름·등급·배정)이다.
     */
    public boolean restorable() {
        return restorable;
    }

    /**
     * System Admin 과 Auditor 만 읽는 종류인가 — 그 사슬을 여는 다른 사람(Universe Admin)에게는 이력이 보이지 않는다.
     * API Key 가 그렇다: System Admin 만 운영하는 배포 전역 자격증명이다. 다른 Universe 없는 종류(DB Source·MCP Server·
     * Tool Policy·Guardrail·Request Attribute 매핑)는 Universe Admin 도 고치는 자원이라 그대로 보인다.
     */
    public boolean systemAdminOnly() {
        return systemAdminOnly;
    }

    /** 모습 곁에 실리지만 모습을 이루지 않는 칸 — 두 모습이 같은지 잴 때 뺀다. */
    public Set<String> referenceFields() {
        // MCP Server 의 revision 은 되돌리기가 다시 요청할 MCP Server Version 의 번호일 뿐이고, 요청마다(되돌리기도) 새로
        // 붙는다. 그 번호로 재면 되돌린 MCP Server 가 지금 모습이 되지 못하고, 같은 정의를 다시 낸 요청도 바뀐 것으로 남는다.
        return this == MCP_SERVER ? Set.of("revision") : Set.of();
    }
}
