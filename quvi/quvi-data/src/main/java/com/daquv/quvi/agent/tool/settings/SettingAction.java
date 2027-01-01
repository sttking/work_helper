package com.daquv.quvi.agent.tool.settings;

import java.util.List;

/**
 * 영역 화면의 기록 하나(설정 읽기 의 view) 또는 버튼 하나(설정 카드 의 op) — 설정 읽기 가 그 영역을 읽을 때 무엇을 돌려주는지·
 * 누르면 무엇이 일어나는지와 받는 칸을 agent 에게 보인다. 도구 schema 는 영역마다 다른 view·op 를 적지 않는다.
 *
 * @param note  영어 — view 는 무엇을 어떤 순서로 몇 개 돌려주는지, op 는 누르면 무엇이 일어나고 무엇이 거절되는지
 * @param takes view 는 {@code filters}, op 는 {@code values} 의 칸. op 가 행 하나를 가리키면 {@code id} 도 여기 적는다
 */
public record SettingAction(String name, String note, List<SettingField> takes) {

    public boolean takes(String field) {
        return takes.stream().anyMatch(f -> f.name().equals(field));
    }
}
