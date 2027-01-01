package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeType;

import java.util.List;

/**
 * node 한 줄 — 지금 이 node 에 무엇이 붙어 있는가.
 *
 * <p>표시 문자열이 채널 밖에 있는 이유는 {@link NodeToolRefLegibility} 와 같다: 그 문자열이 곧
 * 판정의 이름이라, 채널이 다시 지으면 같은 상태가 자리마다 다른 말로 불린다.
 *
 * @param enabled 저장된 행이 있는가. {@code false} 인 optional node 도 줄로 실린다 — 안 실으면
 *                꺼진 node 를 켤 자리가 없다
 * @param tools   저장된 순서 그대로
 * @param customContext 꺼진 node 는 null
 */
public record NodeRowView(
        NodeType nodeType,
        boolean optional,
        boolean enabled,
        boolean toolCalling,
        String flowNote,
        String contextName,
        String userPrompt,
        String systemPrompt,
        List<ToolRefView> tools,
        String override,
        CustomContextLoad customContext) {

    /**
     * 이 node 에 겨눈 universe 소유 custom context(켜진 것). 개인 소유는 사람마다 달라 목록에 세지 않는다.
     *
     * @param slot      이 node 의 prompt 가 {@code {custom_context}} 자리를 선언하고 지금 배선된 본문에 그 토큰이 있는가
     * @param targeting 실릴 agent 가 이 node 의 pipeline 과 겹치는 개수 — slot 이 없으면 이만큼이 겨눴는데 안 실린다
     */
    public record CustomContextLoad(boolean slot, int targeting) {}
}
