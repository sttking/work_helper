package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.service.tool.ToolResponse;

/** 영역이 화면처럼 거절하는 요청 — code 는 {@link ToolResponse} 의 것, 문장은 영어로 어떤 규칙에 걸렸는지와 맞는 값을 말한다. */
public class SettingRefusal extends RuntimeException {

    private final String code;

    public SettingRefusal(String code, String message) {
        super(message);
        this.code = code;
    }

    public static SettingRefusal invalid(String message) {
        return new SettingRefusal(ToolResponse.INVALID_ARGUMENT, message);
    }

    public static SettingRefusal missing(String message) {
        return new SettingRefusal(ToolResponse.MISSING_ARGUMENT, message);
    }

    public static SettingRefusal notFound(String what, String id) {
        return new SettingRefusal(ToolResponse.INVALID_ARGUMENT, "No " + what + " with id " + id
                + " — use an id the read of this area returned.");
    }

    public String code() {
        return code;
    }
}
