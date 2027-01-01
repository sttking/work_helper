package com.daquv.quvi.dto.universe;

import lombok.Data;

import java.util.List;

/**
 * 조립 요청 — 소스 집합이 곧 이 Universe 의 정체이고, 선 뒤에는 바뀌지 않는다.
 *
 * <p>계약: {@code dbConnectionIds} 는 하나 이상. 넣은 순서가 이 Universe 의 기본 좌표를 정한다.
 */
@Data
public class UniverseCreateRequest {
    private String name;
    private List<Long> dbConnectionIds;
}
