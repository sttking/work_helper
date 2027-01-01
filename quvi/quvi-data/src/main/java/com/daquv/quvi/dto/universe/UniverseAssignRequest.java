package com.daquv.quvi.dto.universe;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 배정 요청 — 대상 사용자를 <b>본문이 명시한다.</b> 호출자에서 유도하지 않는 유일한 자리다: 배정하는
 * 쪽(배정하는 운영자)과 받는 쪽이 다른 사람인 것이 이 연산의 요점이라, 유도하면 자기 자신 말고는 배정할 수 없다.
 */
@Data
public class UniverseAssignRequest {
    @NotBlank
    private String targetUserId;
}
