package com.daquv.quviagent.settings;

/** 허용하지 않는 키 또는 값. 메시지는 로그용이라 받은 값을 싣지 않는다. */
public class SettingRejectedException extends RuntimeException {

    public SettingRejectedException(String message) {
        super(message);
    }
}
