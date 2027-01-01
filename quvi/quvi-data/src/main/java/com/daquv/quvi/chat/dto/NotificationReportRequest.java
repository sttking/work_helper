package com.daquv.quvi.chat.dto;

import java.util.List;

/**
 * 알림 응답의 신고. 신고자는 요청자 신원이고 대상은 링크가 정한다 — 둘 다 여기 없다.
 *
 * @param reason 화면이 고른 사유의 표시 글 — 신고 content 의 첫 줄이 된다
 * @param rows   신고자가 고른 근거 표의 행 번호(0부터). 값은 서버가 저장본에서 다시 읽는다
 * @param moreRows 근거 표 뒤에서 고른 행 — 화면이 받은 {@code moreKeys} 그대로
 */
public record NotificationReportRequest(String token, String reason, List<Integer> rows, List<String> moreRows,
                                        String detail) {
}
