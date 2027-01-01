package com.daquv.quvi.dto.issue;

import java.time.LocalDateTime;

/**
 * {@code body} 는 댓글에만 있다. {@code viaAgent} 면 agent 가 {@code actorId} 를 위해 남긴 줄이다.
 * {@code detailName} 은 ASSIGNED 의 새 담당자 이름이고 다른 type 에는 없다. 신고자에게 가는 대화에는 이름을 싣지 않는다.
 */
public record IssueEventDto(Long id, String type, String actorId, String actorName, boolean viaAgent, String detail,
                            String detailName, String body, LocalDateTime createdAt) {
}
