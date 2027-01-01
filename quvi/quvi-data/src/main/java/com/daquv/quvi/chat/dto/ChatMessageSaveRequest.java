package com.daquv.quvi.chat.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * {@code role} 은 USER 또는 AGENT. {@code message} 는 화면이 조립한 본문 전체다. {@code workflowId} 는 turn 이 끝난 뒤에 남기는
 * 말(답·합류한 말)이 속한 turn 이고, 여는 질문처럼 속한 turn 이 아직 없으면 비운다.
 */
public record ChatMessageSaveRequest(@NotBlank String sessionId,
                                     @NotBlank String role,
                                     String message,
                                     String workflowId) {
}
