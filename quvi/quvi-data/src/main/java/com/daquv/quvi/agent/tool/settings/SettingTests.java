package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.config.security.QuviRole;

import java.util.Map;
import java.util.Set;

/**
 * 설정 카드 op test 가 돌리는 한 화면의 시험 — 그 화면의 시험 버튼과 같은 service 를 같은 역할로 부른다. 시험은 아무것도
 * 저장하지 않지만 바깥(LLM 공급자·고객 DB·원격 서버)에 닿을 수 있다. 바깥에 무엇을 보내는 일(시험 메일, Webhook 시험 발송)은
 * 시험이 아니라 설정 카드 의 {@link SettingEdit#SEND} 카드다.
 */
public interface SettingTests {

    /** 도구 인자의 {@code area} 값. */
    String name();

    /** 사람이 대신 시험할 화면의 이름(영어). */
    String screen();

    /** 시험을 돌리는 사람 — 그 화면의 시험 버튼과 같다. 펼친 역할({@link QuviRole#expand})로 잰다. */
    Set<QuviRole> testers();

    /** 시험 이름 → 무엇을 확인하는지 영어 한 줄. 시험이 없으면 빈 map. */
    default Map<String, String> tests() {
        return Map.of();
    }

    /**
     * 시험 하나를 부르는 사람으로 돌린다.
     *
     * @param id     저장된 행을 시험할 때 그 id. 없으면 null
     * @param values 저장 전의 값으로 시험할 때 그 칸들. 비밀 칸은 오지 않는다 — 저장된 행의 비밀을 쓴다. null 이 아니다
     * @return agent 에게 돌아갈 결과 — 실패도 결과다(무엇이 왜 안 됐는지). 비밀 값은 싣지 않는다
     * @throws SettingRefusal 화면이 시험 전에 거절할 요청
     */
    default Object test(SettingScope scope, String test, String id, Map<String, Object> values) {
        throw SettingRefusal.invalid(name() + " has no test `" + test + "`. Tests: " + tests().keySet());
    }
}
