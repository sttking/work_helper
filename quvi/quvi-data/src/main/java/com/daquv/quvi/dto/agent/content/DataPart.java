package com.daquv.quvi.dto.agent.content;

import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import lombok.NoArgsConstructor;

/**
 * Open escape hatch part — 개발 중/agent-특화 churn 필드를 타입 없이 흡수, 그리고 <b>미등록
 * {@code data_type} 의 fallback</b>({@link ContentPart} 의 {@code defaultImpl}).
 *
 * <p>{@code dataType} 가 곧 kind(예: "report", 미래의 "chart"). 나머지 필드는 {@code payload}
 * 로 들어가 round-trip 된다. 어떤 kind 가 안정되면 전용 part 로 승격하면 된다.</p>
 */
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public final class DataPart implements ContentPart {

    private String dataType = "data";
    private final Map<String, Object> payload = new LinkedHashMap<>();

    public DataPart(String dataType, Map<String, Object> payload) {
        this.dataType = dataType;
        if (payload != null) {
            this.payload.putAll(payload);
        }
    }

    @Override
    public String getDataType() {
        return dataType;
    }

    public void setDataType(String dataType) {
        this.dataType = dataType;
    }

    /** 미지/추가 필드를 payload 로 흡수 (forward-compat). */
    @JsonAnySetter
    public void put(String key, Object value) {
        payload.put(key, value);
    }

    /** payload 를 top-level 로 평탄 직렬화. */
    @JsonAnyGetter
    public Map<String, Object> getPayload() {
        return payload;
    }
}
