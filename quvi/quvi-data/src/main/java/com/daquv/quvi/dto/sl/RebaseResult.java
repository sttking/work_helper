package com.daquv.quvi.dto.sl;

import com.daquv.quvi.entity.LayerVersion;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** Rebase 결과. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class RebaseResult {

    public enum Status {
        /** rebase 성공 — branch 필드 채움. */
        APPLIED("applied"),
        /** 같은 필드 충돌 발견 — conflicts 채움. UI 에서 사용자 선택 후 다시 호출. */
        NEEDS_RESOLUTION("needs_resolution");

        private final String value;

        Status(String value) {
            this.value = value;
        }

        @JsonValue
        public String getValue() {
            return value;
        }

        @JsonCreator
        public static Status fromValue(String v) {
            for (Status s : values()) {
                if (s.value.equals(v)) return s;
            }
            throw new IllegalArgumentException("Unknown RebaseResult.Status: " + v);
        }
    }

    private Status status;
    private List<ConflictCheckResult.ConflictEntry> conflicts;
    private LayerVersion branch;
}
