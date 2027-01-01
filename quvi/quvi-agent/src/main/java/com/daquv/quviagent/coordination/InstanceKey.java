package com.daquv.quviagent.coordination;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 인스턴스끼리의 문({@code /internal/instance/…})의 비밀값. 정하지 않은 배포에서는 아무 값도 맞지 않는다. */
@Component
public class InstanceKey {

    private final String expected;

    public InstanceKey(@Value("${quvi.agent.instance-key:}") String key) {
        this.expected = key == null || key.isBlank() ? null : "Bearer " + key.strip();
    }

    /** 이 배포에 문이 있는가. */
    public boolean isSet() {
        return expected != null;
    }

    /** 다른 인스턴스에 내밀 {@code Authorization} 헤더의 값. */
    public String authorization() {
        return expected;
    }

    public boolean matches(String authorization) {
        return expected != null && authorization != null && MessageDigest.isEqual(
                authorization.strip().getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8));
    }
}
