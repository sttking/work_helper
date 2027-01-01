package com.daquv.quvi.dto.issue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 계약: 목록에서는 {@code body}·{@code events} 가 null 이다 — 한 건을 열 때만 싣는다. {@code question} 은 질문 Issue 에만,
 * {@code voc} 는 신고 Issue 에만 있다. {@code *Name} 은 그 계정의 이름이고 이름이 없는 계정이면 userId 다.
 * {@code vocTurn} 은 열린 신고 Issue 에만 있다 — {@code OPERATOR}(아직 답이 없거나 신고자가 마지막으로 말했다) ·
 * {@code REPORTER}(운영자가 마지막으로 말했다).
 */
public record IssueDto(Long id, Long universeId, String title, String kind, String state, String closeReason,
                       String assigneeId, String assigneeName, LocalDate dueDate, String createdBy,
                       String createdByName, LocalDateTime createdAt, LocalDateTime updatedAt, LocalDateTime closedAt,
                       List<IssueLinkDto> links, String body, List<IssueEventDto> events,
                       IssueQuestion question, IssueVoc voc, String vocTurn) {
}
