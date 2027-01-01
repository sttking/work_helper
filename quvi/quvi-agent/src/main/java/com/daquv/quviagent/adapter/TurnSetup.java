package com.daquv.quviagent.adapter;

/**
 * 대화의 턴이 무엇으로 도는가 — 대화가 고른 모델·생각 수준과 도구. Group 이 끈 도구는 턴을 일으킨 사람마다 달라
 * 여기 없다 — 턴의 게이트가 안다.
 *
 * @param model     등록한 모델의 id. null 이면 대화를 만든 사람의 기본, 그것도 없으면 배포의 기본이다
 * @param effort    none·low·medium·high. null 이면 모델의 것이다
 * @param toolsOnly 이 대화가 쓸 도구를 좁힌 이름. null 이면 좁히지 않는다
 */
public record TurnSetup(String model, String effort, ToolChoice toolsOnly) {

    public static final TurnSetup NONE = new TurnSetup(null, null, null);

    public boolean disables(String tool) {
        return toolsOnly != null && !toolsOnly.keeps(tool);
    }
}
