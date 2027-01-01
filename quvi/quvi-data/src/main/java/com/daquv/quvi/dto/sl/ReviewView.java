package com.daquv.quvi.dto.sl;

import java.time.LocalDateTime;
import java.util.List;

import com.daquv.quvi.entity.SlReviewVerdict;

/**
 * 한 사람의 마지막 판정. {@code lapsed} 는 그 판정(승인·변경 요청·닫기)이 더 세지 않는 까닭이고 세면 {@code null} 이다 —
 * PR 의 판정 상태와 내 PR 목록의 열린 PR 만 재고, main 이력·닫힌 PR 에서는 늘 {@code null} 이다.
 */
public record ReviewView(String reviewerId, SlReviewVerdict verdict, String comment, LocalDateTime reviewedAt,
                         boolean approver, List<String> ownerOf, String lapsed) {
}
