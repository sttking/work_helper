package com.daquv.quvi.dto.sl;

import java.util.List;

/**
 * {@code GET /semantic-layer/semantic-context} 의 응답 — 한 version 의 Semantic Context 항목.
 *
 * @param applicability 항목이 없으면 null
 */
public record SemanticContextListDto(List<Item> items, Applicability applicability) {

    /**
     * 그 version 의 SQL_AGENT 가 Semantic Context 를 받는가 — Agent 화면의 node 카드와 같은 판정이다. 켜짐은 항목마다
     * {@link Item#active()} 가 말한다.
     *
     * @param slot        SQL_AGENT 의 prompt 에 {@code {custom_context}} 자리가 있는가. 없으면 켠 항목도 하나도 실리지 않는다
     * @param skillLinked SQL_AGENT 에 {@code Skill} 도구가 link 되어 있는가. 없으면 Skill 은 실리지 않는다(Memory 와는 무관)
     */
    public record Applicability(boolean slot, boolean skillLinked) {}

    /**
     * @param when          skill 의 적용 조건. memory 면 null
     * @param agentTypes {@code AgentType} 이름
     * @param nodes         {@code NodeType} 이름
     * @param citations     본문의 {@code [[...]]} 인용 — 같은 이름은 한 번, 본문에 나온 순서
     * @param citedBy       이 항목을 인용한 그 version 의 설명·주석과 다른 Universe custom context. memory 는 인용이
     *                      가리킬 수 없어 늘 비어 있다
     */
    public record Item(Long id, String kind, String title, String when, boolean active, String ownerKey,
                       List<String> agentTypes, List<String> nodes, String body,
                       List<Citation> citations, List<CitedBy> citedBy) {}

    /**
     * @param targetKind TABLE·COLUMN·EXPRESSION·JOIN·CONTEXT(Semantic Context Skill). 가리킬 것이 없으면(MISSING) null
     * @param status     LIVE·HIDDEN(질의 표면에서 내려간 컬럼)·MISSING
     */
    public record Citation(String name, String targetKind, String status) {}

    /** @param kind TABLE·COLUMN·EXPRESSION·JOIN 이면 그 설명·주석, MEMORY·SKILL 이면 그 custom context 본문이다 */
    public record CitedBy(String kind, Long id, String name) {}
}
