package com.daquv.quvi.chat.dto;

import java.time.LocalDateTime;

/** @param answeredAt 신고자에게 보여 준 답변의 시각 — 그 뒤에 달린 답변은 새 답변으로 남는다. */
public record ChatVocSeenRequest(LocalDateTime answeredAt) {
}
