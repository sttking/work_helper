package com.daquv.quviagent.settings;

/**
 * 옛 quvi 의 설정을 quring 으로 한 번 옮기는 일의 한 걸음(LLM-I27) — {@link EarlierSettingsFirstStart} 가 {@code @Order} 순서대로 부른다.
 *
 * <p>계약: 몇 번을 불러도 같은 것을 두 번 옮기지 않고, 사람이 quring 에서 이미 정한 것은 덮지 않는다. 옛 표는 읽기만 한다. 로그에는
 * 개수만 쓴다 — 값·이름·id·비밀은 쓰지 않는다.
 */
public interface EarlierSettingStep {

    /** 걸음 하나의 배포 표시 이름 — 걸음 안에서 더 잘게 표시를 세우는 쪽(Universe 마다 등)도 이것을 머리로 쓴다. */
    static String markOf(String stepKey) {
        return "settings.firstImport." + stepKey;
    }

    /** 이 걸음의 배포 표시 이름 — 소문자·숫자·마침표, 30자 이하. */
    String key();

    /**
     * @return 옮길 것을 모두 옮겼거나 이미 있으면 true — 걸음에 표시가 서고 다시 돌지 않는다. 하나라도 지금 옮기지 못했으면 false —
     *         표시 없이 다음 기동에 이어서 한다
     * @throws org.springframework.dao.DataAccessException 옛 표를 읽지 못했다 — 부르는 쪽이 다음 기동에 다시 본다
     */
    boolean run();
}
