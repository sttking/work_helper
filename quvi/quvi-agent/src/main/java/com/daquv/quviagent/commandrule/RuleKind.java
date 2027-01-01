package com.daquv.quviagent.commandrule;

/**
 * 명령이 도는 서버의 종류 — {@code CUSTOMER} 는 고객사 도메인(읽기 전용 목록만 바로 실행), {@code FLEET} 는 사내 박스(묻는 목록에 든 것만 묻는다).
 * 데스크톱 앱의 규칙과 사례 모음은 고객사 도메인을 q-play 이름 그대로 {@code ship} 이라 부른다.
 */
public enum RuleKind {
    CUSTOMER,
    FLEET
}
