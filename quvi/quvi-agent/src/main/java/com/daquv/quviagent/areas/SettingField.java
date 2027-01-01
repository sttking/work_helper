package com.daquv.quviagent.areas;

import java.util.List;

/**
 * 한 칸의 선언 — 도구가 이 선언으로 인자를 검사하고 모델에게 칸을 알려 준다.
 *
 * @param secret 값이 비밀인 칸 — 모델은 {@code {"secret":true}} 표지만 넘기고 값은 사람이 카드의 입력칸에 친다. 치지 않게 하려면
 *               {@code {"sealed":"<id>"}} 로 원격 서버의 명령이 암호화해 낸 것을 가리킨다
 * @param values 고를 수 있는 값. 열린 칸이면 빈 목록
 */
public record SettingField(String name, String type, boolean required, boolean secret, List<String> values,
                           String note) {

    private static final String PICTURE = "picture";

    public SettingField {
        values = values == null ? List.of() : List.copyOf(values);
    }

    public static SettingField of(String name, String type, String note) {
        return new SettingField(name, type, false, false, List.of(), note);
    }

    public static SettingField required(String name, String type, String note) {
        return new SettingField(name, type, true, false, List.of(), note);
    }

    public static SettingField secret(String name, String note) {
        return new SettingField(name, "secret", false, true, List.of(), note);
    }

    /** 그림 한 장 — 값은 대화에 올라온 파일의 이름이거나, 사람이 카드에서 고르게 하는 {@link SettingEdit#UPLOAD_MARKER} 다. */
    public static SettingField picture(String name, String note) {
        return new SettingField(name, PICTURE, false, false, List.of(), note);
    }

    public boolean picture() {
        return PICTURE.equals(type);
    }

    public SettingField oneOf(List<String> allowed) {
        return new SettingField(name, type, required, secret, allowed, note);
    }
}
