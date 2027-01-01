package com.daquv.quvi.chat.dto;

import com.daquv.quvi.chat.entity.ChatVocStatus;

import java.time.LocalDateTime;
import java.util.List;

/**
 * @param replyArrived 답변 뒤에 신고자가 이어 말해 운영자 차례로 돌아왔는가.
 * @param answerUnread 신고자가 아직 안 본 답변인가 — 신고자 목록의 "새 답변".
 * @param issueId 운영자 쪽의 이 신고 — kind VOC 인 Issue. 아직 옮기지 않은 옛 신고면 null.
 * @param closed 운영자가 그 Issue 를 닫았는가 — 신고자 화면의 "완료". 옛 신고면 false.
 * @param thread 운영자와 신고자가 주고받은 말. <b>단건 조회에만 실린다 — 목록에서는 null</b>(빈 목록과 다르다). 목록이
 *               행마다 스레드를 읽으면 조회가 페이지 크기에 곱해진다.
 */
public record ChatVocDto(Long id,
                         String userId,
                         Long universeId,
                         String universeName,
                         String utteranceContents,
                         String workflowId,
                         String sessionId,
                         String content,
                         String answer,
                         LocalDateTime registeredAt,
                         LocalDateTime answeredAt,
                         ChatVocStatus status,
                         boolean replyArrived,
                         boolean answerUnread,
                         List<ChatVocThreadEntry> thread,
                         Long issueId,
                         boolean closed) {
}
