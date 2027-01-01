package com.daquv.quvi.service.sql.write;

import java.util.LinkedHashMap;
import java.util.Map;

import com.daquv.quvi.service.audit.AuditLogService;

/**
 * 쓰기 한 건의 Audit Log 줄이 함께 남기는 출처 — 어느 길로 물었는지, 저장한 Data Endpoint 의 쓰기면 그 id 와 만들 때 승인한 사람,
 * 부를 때 넣은 값. 모르는 칸은 null 이고 줄에 싣지 않는다. 비밀을 가리키는 이름의 값은 줄에 표식으로만 남는다.
 *
 * @param via 사람에게 물은 길(채팅 확인 카드·form elicitation). 확인 카드와 묻지 않는 저장한 쓰기의 호출은 null 이다
 */
public record WriteTrail(String via, String endpointId, String endpointApprovedBy, Map<String, String> values) {

    public static final WriteTrail NONE = new WriteTrail(null, null, null, null);

    public static final String VIA_CHAT_CARD = "chat card";
    public static final String VIA_FORM = "form elicitation";

    public static WriteTrail via(String via) {
        return new WriteTrail(via, null, null, null);
    }

    public WriteTrail withEndpoint(String id, String approvedBy, Map<String, String> callValues) {
        return new WriteTrail(via, id, approvedBy, callValues);
    }

    void into(Map<String, Object> summary) {
        if (via != null) {
            summary.put("via", via);
        }
        if (endpointId != null) {
            summary.put("endpointId", endpointId);
        }
        if (endpointApprovedBy != null) {
            summary.put("endpointApprovedBy", endpointApprovedBy);
        }
        if (values != null && !values.isEmpty()) {
            Map<String, String> shown = new LinkedHashMap<>();
            values.forEach((name, value) -> shown.put(name, AuditLogService.maskIfSecret(name, value)));
            summary.put("values", shown);
        }
    }

    // 저장한 쓰기의 문장은 부른 값을 글자 그대로 채운 것이다 — 값만 가리면 같은 비밀이 문장에 그대로 남는다. 짧은 값이면 문장의 다른 자리까지
    // 가려질 수 있지만, 비밀이 남는 것보다 낫다.
    String masked(String statement) {
        if (statement == null || values == null) {
            return statement;
        }
        String out = statement;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String value = entry.getValue();
            if (value != null && !value.isEmpty()
                    && AuditLogService.MASKED.equals(AuditLogService.maskIfSecret(entry.getKey(), value))) {
                out = out.replace(value, AuditLogService.MASKED);
            }
        }
        return out;
    }
}
