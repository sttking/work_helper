package com.daquv.quvi.dto.sl;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 일괄 status 전환 결과. {@code unchanged} 를 따로 세는 이유는 "이미 그 상태였다" 와 "바꿨다" 가
 * 운영자에게 다른 사실이기 때문이다 — 합만 돌려주면 선택이 맞았는지 알 수 없다.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SlBulkColumnStatusResultDto {
    private int changed;
    private int unchanged;
}
