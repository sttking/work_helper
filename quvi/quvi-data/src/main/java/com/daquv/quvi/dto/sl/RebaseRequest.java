package com.daquv.quvi.dto.sl;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.Data;

import java.util.List;

/**
 * Rebase 요청.
 * resolutions가 비어있으면 자동 시도 (충돌 시 needs_resolution 응답).
 * resolutions가 채워져있으면 충돌 해소를 적용하고 rebase 완료.
 */
@Data
public class RebaseRequest {
    private List<Resolution> resolutions;

    @Data
    public static class Resolution {
        /** "column:Products.companyBizNo" 같은 entryKey */
        private String entryKey;
        /** 충돌 필드 이름 (예: "description", "label") */
        private String field;
        private Choice choice;
    }

    /** 같은 필드 충돌 하나에서 어느 쪽 값을 남길지. 모르는 값은 요청 본문을 읽는 단계에서 거절된다. */
    public enum Choice {
        /** Branch 값 유지. */
        OURS("ours"),
        /** main 값 가져오기. */
        THEIRS("theirs");

        private final String value;

        Choice(String value) {
            this.value = value;
        }

        @JsonValue
        public String getValue() {
            return value;
        }

        @JsonCreator
        public static Choice fromValue(String v) {
            for (Choice c : values()) {
                if (c.value.equals(v)) return c;
            }
            throw new IllegalArgumentException("Unknown RebaseRequest.Choice: " + v);
        }
    }
}
