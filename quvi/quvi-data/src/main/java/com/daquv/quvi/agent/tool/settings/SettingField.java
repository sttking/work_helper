package com.daquv.quvi.agent.tool.settings;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 영역이 받는 칸 하나 — 설정 읽기 가 agent 에게 그대로 보여 쓰는 모양을 알린다(도구 schema 는 영역마다 다른 칸을 적지 않는다).
 *
 * @param type     JSON 형 — string·integer·number·boolean·object·array
 * @param required add 에 반드시 있어야 하는가
 * @param secret   값 대신 {@code {"secret": true}} 만 받고, 값은 카드에서 사람이 넣는다
 * @param sealed   비밀 칸이 봉인된 값(아스키 아머 age 메시지)도 받는다 — 그 값은 비밀이 아니라 카드의 값으로 넘길 수 있다. 푸는 것은 영역이다
 * @param values   허용값. 없으면 null
 * @param note     값이 어디서 오는지·단위 같은, 이름과 형이 말하지 않는 것(영어). 없으면 null
 */
@JsonInclude(JsonInclude.Include.NON_DEFAULT)
public record SettingField(String name, String type, boolean required, boolean secret, boolean sealed,
                           List<String> values,
                           String note) {

    public static SettingField of(String name, String type) {
        return new SettingField(name, type, false, false, false, null, null);
    }

    public static SettingField required(String name, String type) {
        return new SettingField(name, type, true, false, false, null, null);
    }

    public static SettingField secret(String name) {
        return new SettingField(name, "string", false, true, false, null, null);
    }

    /** 비밀 칸이 봉인된 값도 받는다 — 사람이 값을 옮기지 않는 길. */
    public SettingField orSealed() {
        return new SettingField(name, type, required, secret, true, values, note);
    }

    public SettingField requiredOnAdd() {
        return new SettingField(name, type, true, secret, sealed, values, note);
    }

    public SettingField oneOf(List<String> allowed) {
        return new SettingField(name, type, required, secret, sealed, allowed, note);
    }

    public SettingField note(String text) {
        return new SettingField(name, type, required, secret, sealed, values, text);
    }
}
