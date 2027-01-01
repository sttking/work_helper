package com.daquv.quvi.agent.tool.settings;

/**
 * 카드의 저장이 발급한 비밀 하나 — 누른 사람의 카드에만 한 번 보인다. tool 결과·거절·Audit Log·log 에 싣지 않는다.
 *
 * @param name  무엇인지 — 칸 이름(영어). agent 도 듣는다
 * @param value 원문. 카드의 [적용] 응답 밖으로 내지 않는다
 * @param hint  저장된 뒤 이 비밀을 알아보는 앞 몇 자나 끝 몇 자 — agent 가 듣는 것은 이것까지다
 */
public record IssuedSecret(String name, String value, String hint) {

    // record 의 기본 toString 은 원문을 싣는다 — log 한 줄에 객체째 찍혀도 값이 남지 않게.
    @Override
    public String toString() {
        return "IssuedSecret[name=" + name + ", hint=" + hint + "]";
    }
}
