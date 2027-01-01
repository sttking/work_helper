package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeType;

import java.util.List;
import java.util.Map;

/**
 * 한 node 가 실행 때 <b>실제로 받는 것</b> — 배선 이름이 아니라 그 이름이 푼 결과. 배선·본문을 고치는 자리(Agent 화면)와
 * 한 session 이 지금 보는 것(콘솔 대화 화면)이 같은 이 읽기를 본다. 두 화면이 각자 풀면 표시가 갈린다.
 *
 * <p>계약: 쓰기 손잡이가 없다 — 이 읽기는 푼 결과이고, 고치는 것은 각 행의 창구(본문은 {@code /context}, 배선은
 * {@code /agent-nodes})다.
 *
 * @param versionId    푼 version. 요청이 비우면 그 범위의 main
 * @param tools        tool-calling node 가 아니면 빈 목록
 * @param responseFormat tool-calling node 는 쓰지 않으므로 null
 */
public record NodeContextView(
        NodeType nodeType,
        String contextName,
        Long versionId,
        String branchName,
        boolean toolCalling,
        PromptBody systemPrompt,
        PromptBody userPrompt,
        ResponseFormatBody responseFormat,
        ToolLoad tools,
        CustomContext customContext) {

    /** 걸린 description 과 그 본문. {@code description} 이 비면 안 걸린 것, 본문이 null 이면 걸렸지만 실물이 없는 것. */
    public record PromptBody(String description, String content) {}

    public record ResponseFormatBody(String name, Map<String, Object> schema) {}

    /**
     * @param deferred {@code true} 면 Resident 만 정의째 실리고 나머지는 이름만 실린다. {@code false} 면 걸린 도구가 전부 Resident 라 전부 실린다
     * @param entries  배선 순서. 해석되지 않은 이름({@code missing})도 실린다 — 안 실으면 "안 보인다" 와 "없다" 가 갈리지 않는다
     */
    public record ToolLoad(boolean deferred, List<ToolEntry> entries) {}

    /** @param standing agent 가 링크 없이 링크된 도구와 함께 받는 도구 — 배선에 없어 배선 순서 뒤에 선다 */
    public record ToolEntry(String name, String category, boolean resident, boolean missing, boolean standing) {}

    /**
     * @param slot       이 node 의 프롬프트가 {@code custom_context} 자리를 선언했는가 — 없으면 아래 목록은 어디에도 실리지 않는다
     * @param skillPull  {@code Skill} 이 이 node 에 link 돼 있는가 — 없으면 skill 목록이 서지 않는다
     * @param sessionSelection 이 읽기가 session 선택 위에서 풀렸는가 — {@code false} 면 {@code selected} 는 version 의 켜짐이다
     */
    public record CustomContext(boolean slot, boolean skillPull, boolean sessionSelection,
                                List<CustomContextEntry> entries) {}

    /**
     * @param active   version 행의 켜짐
     * @param selected 이 session 에 실리는가 — session 선택이 없으면 {@code active} 와 같다
     * @param nodes    항목이 고른 node. 비면 그 agent 의 node 전부
     * @param targetsNode 항목의 target agent·실릴 node 가 이 node 를 겨누는가 — 켜짐·선택·slot 과 무관하다.
     *                 session 선택의 기본값과 선택지는 이것만 센다(겨누지 않는 항목은 골라도 이 node 에 실리지 않는다)
     * @param productSkillName skill 인데 이 node 의 agent 에 같은 이름의 제품 skill 이 있는가 — 있으면 실리지 않는다
     * @param loads    이 node 에 실제로 실리는가 — {@code selected} 에 slot·{@code targetsNode}, skill 이면 {@code skillPull} 과
     *                 {@code productSkillName} 의 부정까지 겹친 값
     */
    public record CustomContextEntry(String title, String kind, String description,
                                     List<String> agentTypes, List<String> nodes, boolean targetsNode,
                                     boolean active, boolean selected, boolean productSkillName, boolean loads) {}
}
