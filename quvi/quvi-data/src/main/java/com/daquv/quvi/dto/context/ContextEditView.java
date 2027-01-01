package com.daquv.quvi.dto.context;

import java.util.List;

/**
 * Agent 화면이 고치는 context 행들. {@code productOwned} 는 seed 행이다 — 화면은 읽기로만 그리고, 고치려 해도
 * core 가 거부한다.
 */
public final class ContextEditView {

    private ContextEditView() {}

    /**
     * @param agentTypes {@code AgentType} 이름. 비면 universal(모든 agent 에 걸린다). 값은 prompt 이름 단위라
     *                      같은 이름의 변형은 같은 값을 보인다
     */
    public record Prompt(Long promptId, String name, String description, String content, boolean productOwned,
                         List<String> agentTypes) {}

    /**
     * @param category       화면이 tool 을 묶어 보이는 머리 — node 배선 화면과 같은 값
     * @param handlerMissing 이 이름을 실행할 code 가 없다 — 불러도 아무 일이 없으니 지울 대상이다
     */
    public record Tool(Long id, String toolName, String description, String parameters, boolean productOwned,
                       String category, boolean handlerMissing) {}

    /** @param agentTypes {@link Prompt#agentTypes} 와 같다 */
    public record ResponseFormat(Long id, String formatName, String description, String schema,
                                 boolean productOwned, List<String> agentTypes) {}

    /** @param turnedOff 이 켜기로 꺼진 다른 memory 의 이름 — 화면이 그것을 말해야 무엇이 바뀌었는지 안다 */
    public record ActiveResult(List<String> turnedOff) {}
}
