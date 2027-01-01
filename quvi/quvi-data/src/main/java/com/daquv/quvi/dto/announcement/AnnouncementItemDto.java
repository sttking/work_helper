package com.daquv.quvi.dto.announcement;

/**
 * 저장되는 배포 공지 한 건.
 *
 * <p>계약: 시각은 전부 ISO-8601 instant 다. {@code endsAt} 이 null 이면 누가 내릴 때까지 떠 있다.
 * 떠 있는 구간은 {@code [startsAt, endsAt)} 이고 두 공지의 구간은 겹치지 않는다 — 그래서 어느 시각이든
 * 떠 있는 공지는 많아야 하나다. {@code groupId} 가 가리키는 그룹이 지워졌으면 그룹 없는 공지로 읽는다.
 *
 * <p>계약: {@code updatedAt} 은 배너가 "이 공지를 닫았는가" 를 기억하는 키다 — 문구를 고치면 바뀌어야
 * 닫았던 사람에게 다시 뜬다.
 */
public record AnnouncementItemDto(Long id, Long groupId, String level, String message,
                                  String startsAt, String endsAt,
                                  String createdAt, String createdBy,
                                  String updatedAt, String updatedBy, String endedBy) {
}
