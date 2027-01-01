package com.daquv.quvi.dto.universe;

/** Universe 하나의 사람이 읽는 이름. 표시 전용이라 이름이 비어 있어도 실패가 아니다. */
public record UniverseNameDto(Long universeId, String name) {
}
