package com.daquv.quvi.dto.announcement;

/**
 * 공지 그룹 — 운영자가 만든다. {@code template} 은 이 그룹으로 공지를 쓸 때 문구 칸에 채워지는 양식이고,
 * {@code collectInUpdates} 가 켜진 그룹의 공지는 chat 의 업데이트 내역에 모이고 보관 상한에서 빠진다.
 */
public record AnnouncementGroupDto(Long id, String name, String template, boolean collectInUpdates,
                                   String updatedAt, String updatedBy) {
}
