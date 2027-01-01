package com.daquv.quviagent.group;

/** Group 이 좁히는 것의 종류 — 저장되는 값이라 이름을 바꾸지 않는다. */
public enum RestrictionKind {
    TOOL_OFF,
    MODEL_ALLOWED,
    TOOL_ASK,
    /** 다른 것과 달리 구성원이 아닌 사람을 좁힌다 — 이 이름의 MCP Server 는 그렇게 정한 Group 의 구성원만 만난다. */
    SERVER_ONLY,
    /** 구성원에게 끈 {@link GroupFeature} — 대화의 Universe 와 상관없이 하나라도 끈 Group 의 구성원이면 꺼진다. */
    // schema-overlap: 옛 버전은 UNREAD 로 읽어 값과 같은 이름의 도구·서버를 닫는데 그런 이름은 없다(GroupFeature). 기능을 끄지는
    // 못하지만 끄는 문이 없던 그 버전이 하던 대로일 뿐이고, 그 Group 의 제한은 배포가 끝날 때까지 바꾸기를 거절해 이 줄을 지우지 않는다.
    FEATURE_OFF,
    /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 무엇을 좁히는지 모르므로 그 이름의 도구와 MCP Server 를 모두에게 닫는다. */
    UNREAD
}
