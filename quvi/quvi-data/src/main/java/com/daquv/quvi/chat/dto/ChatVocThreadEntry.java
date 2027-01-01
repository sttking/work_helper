package com.daquv.quvi.chat.dto;

import java.time.LocalDateTime;

/**
 * 신고 대화의 한 발언 — 운영자의 답변 또는 신고자의 답글. 첫 신고 내용은 여기 들지 않는다(자기 키에
 * 산다).
 *
 * @param userId 신고자에게 내보낼 때는 운영자 발언에서 비운다. 대화가 생기기 전의 답변을 이어받은
 *               항목도 비어 있다(누가 썼는지 남아 있지 않다).
 * @param role {@code OPERATOR} | {@code REPORTER}
 */
public record ChatVocThreadEntry(String role, String userId, String body, LocalDateTime at) {

    public static final String OPERATOR = "OPERATOR";
    public static final String REPORTER = "REPORTER";
}
