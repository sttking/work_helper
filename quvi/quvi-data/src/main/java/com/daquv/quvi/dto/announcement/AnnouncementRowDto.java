package com.daquv.quvi.dto.announcement;

/**
 * 운영 설정 목록의 한 줄. {@code status} 는 {@code scheduled}·{@code live}·{@code ended} 중 하나로,
 * 서버 시계로 정한다 — 운영자 PC 시계가 틀려도 같은 상태로 읽히게. {@code groupName} 은 그룹이 없거나
 * 지워졌으면 null.
 */
public record AnnouncementRowDto(AnnouncementItemDto item, String status, String groupName) {
}
