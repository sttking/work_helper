package com.daquv.quviagent.customcontext;

/**
 * quring 이 쥐는 custom context 의 소유 — 조직(배포 전체의 모든 사람의 턴에 실린다), Group(그 Group 이 적용되는 턴에 실린다)과
 * 사람(그 계정이 연 턴에만 실린다). 저장되는 값이라 이름을 바꾸지 않는다.
 */
public enum Ownership {
    ORGANIZATION,
    PERSON,
    /** 주인 키는 Group 의 id 다. */
    GROUP,
    /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 누구의 것도 아니다. */
    UNREAD;

    /** 조직 소유의 주인 키 — 계정 id 가 될 수 없는 값이다. */
    static final String ORGANIZATION_KEY = "*";

    /** 본문 상한 — quvi-data 의 universe 소유(8000)와 user 소유(2000) 그대로다. Group 소유는 universe 소유의 것이다. */
    int maxBodyLength() {
        return this == PERSON ? CustomContextRules.MAX_PERSON_BODY_LENGTH
                : CustomContextRules.MAX_ORGANIZATION_BODY_LENGTH;
    }

    /** 바꿈이 Approval Request 로만 들어오는 소유인가. */
    boolean shared() {
        return this != PERSON;
    }

    String auditName() {
        return switch (this) {
            case ORGANIZATION -> "organization";
            case PERSON -> "person";
            case GROUP -> "group";
            case UNREAD -> "unread";
        };
    }
}
