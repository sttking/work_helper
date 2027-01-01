package com.daquv.quvi.entity;

/**
 * custom context 한 건이 <b>언제 실리는가</b>. 두 값은 같은 축의 두 끝이고, 이름은 이 저장소 밖에서
 * 같은 축에 이미 붙어 있는 것을 그대로 쓴다.
 */
public enum AgentCustomContextKind {
    /** custom memory — 그 소유자의 모든 질문에 조건 없이 실린다. */
    MEMORY,
    /** custom skill — 적용 조건이 게이트가 되어, 이번 질문에 맞을 때만 실린다. */
    SKILL
}
