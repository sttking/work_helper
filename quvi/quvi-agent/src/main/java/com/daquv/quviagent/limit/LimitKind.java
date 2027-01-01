package com.daquv.quviagent.limit;

import java.util.Locale;

/** Organization Limit 의 갈래 — 판의 줄과 대화가 {@link #word} 로 부른다. */
public enum LimitKind {
    /** 한 Group 이 좁히는 것 — target 은 Group 의 id. */
    GROUP_RESTRICTIONS,
    /** 한 고객사 도메인에 더한 사람 — target 은 도메인의 이름. */
    DOMAIN_USERS,
    /** 사내 박스 하나의 스위치 — target 은 박스의 이름. */
    BOX_SWITCH,
    /** 한 사람의 박스 스위치 — target 은 계정 id. */
    PERSON_BOX_SWITCH,
    /** 한 서버에서 늘 먼저 묻는 명령 — target 은 {@code customer:<도메인>} · {@code fleet:<박스>}. */
    ALWAYS_ASK,
    /** PC 파일의 배포 설정 — 배포에 하나라 target 은 {@link #DEPLOYMENT}. */
    PC_FILES,
    /** 다시 묻지 않기를 둘 수 있는가와 그 기간 — target 은 {@link #DEPLOYMENT}. */
    ALLOWANCES;

    public static final String DEPLOYMENT = "deployment";

    public String word() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
