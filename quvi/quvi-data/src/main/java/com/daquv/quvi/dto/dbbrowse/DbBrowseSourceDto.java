package com.daquv.quvi.dto.dbbrowse;

/**
 * DB 탐색 화면의 소스 선택 항목 하나 — <b>고객이 보는 모양</b>.
 *
 * <p>같은 소스를 운영자 콘솔은 {@code UniverseSourceDto} 로 본다. 나눠 놓은 이유는 저쪽에 접속
 * 좌표(`postgresql://host:5432/db`)와 카탈로그 전역 연결 id 가 실려 있기 때문이다 — 한 DTO 를 두
 * 표면이 나눠 쓰면 admin 쪽에 필드를 하나 더 다는 순간 그것이 고객 브라우저까지 간다.
 *
 * @param name   좌표를 밝히지 않는 표시 이름 ({@code DbSourceDisplay.customerLabels}).
 * @param active 비활성 소스도 목록에는 남는다(그 소스에 박힌 저장물의 지목이 거부되도록). 화면은 고르는 자리에서
 *               이것이 false 인 소스를 뺀다.
 */
public record DbBrowseSourceDto(Long universeSourceId, String name, boolean active) {
}
