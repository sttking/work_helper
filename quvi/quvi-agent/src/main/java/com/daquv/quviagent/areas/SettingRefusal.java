package com.daquv.quviagent.areas;

import com.daquv.quviagent.runtime.tool.ToolResponse;

/** 영역이 이 편집을 받지 않는다 — {@code code} 는 {@link ToolResponse} 의 코드이고 문장은 모델이 그대로 사람에게 옮길 수 있다. */
public final class SettingRefusal extends RuntimeException {

    private final String code;

    public SettingRefusal(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static SettingRefusal invalid(String message) {
        return new SettingRefusal(ToolResponse.INVALID_ARGUMENT, message);
    }

    public static SettingRefusal missing(String message) {
        return new SettingRefusal(ToolResponse.MISSING_ARGUMENT, message);
    }

    public static SettingRefusal forbidden(String message) {
        return new SettingRefusal(ToolResponse.NOT_AUTHORIZED, message);
    }

    public static SettingRefusal precondition(String message) {
        return new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, message);
    }
}
