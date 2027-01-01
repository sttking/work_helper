package com.daquv.quviagent.llmsetting;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 등록한 공급자를 읽은 그대로.
 *
 * @param credentials 봉인을 연 자격 항목(한 공급자의 자격 항목). 없으면 null. ⛔ 로그·화면·감사에 싣지 않는다
 */
public record RegisteredProvider(String id, String name, String modelType, String url, Map<String, Object> credentials,
                                 String updatedBy, LocalDateTime updatedAt) {

    public RegisteredProvider {
        credentials = credentials == null ? null : Map.copyOf(credentials);
    }

    @Override
    public String toString() {
        return "RegisteredProvider[" + id + ", " + modelType + ", credentials redacted]";
    }
}
