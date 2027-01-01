package com.daquv.quvi.chat.dto;

import java.util.List;
import java.util.Map;

/**
 * 알림 응답 화면이 그리는 것 — 그 알림의 근거 표. 메일의 제목·글은 남기지 않으므로(최근 알림에도 없다) 싣지 않는다.
 *
 * @param sentAt    KST {@code yyyy-MM-dd HH:mm} — 화면이 그대로 보인다
 * @param rowCount  결과의 전체 행 수 — {@code rows} 는 그 알림이 실을 수 있던 앞 행까지다
 * @param canDownload 보는 사람이 그 답의 행 전부를 내려받고 근거 표 뒤를 더 볼 수 있다 — 다시 읽을 수 없는 결과는 물은
 *                    사람만이다
 * @param moreRows  {@code rows} 바로 뒤부터 — 그 turn 의 저장본이거나 여는 사람의 신원으로 다시 읽은 행
 * @param moreKeys  {@code moreRows} 와 같은 순서 — 고를 때 그대로 돌려보낸다
 * @param moreReread {@code moreRows} 가 저장본이 아니라 여는 사람의 결과를 처음부터 지금 다시 읽은 행이다 — {@code rows} 와
 *                   겹칠 수 있고, {@code rowCount} 는 그 결과의 행 수가 아니다
 * @param moreTruncated {@code moreRows} 가 한 번에 읽는 상한에서 끊겼다
 * @param moreAccessNotices 다시 읽은 {@code moreRows} 에 여는 사람으로 건 셰이핑의 고지 — 화면이 그대로 싣는다. 없으면 빈 목록
 * @param moreAccessRules   다시 읽은 {@code moreRows} 의 문장에 들어간 Access Rule 의 사용자용 사본. 없으면 빈 목록
 */
public record NotificationResponseView(String recipient, String sentAt, String expiresAt, List<String> columns,
                                       List<Object[]> rows, long rowCount,
                                       boolean canDownload, List<Object[]> moreRows, List<String> moreKeys,
                                       boolean moreReread, boolean moreTruncated, List<String> moreAccessNotices,
                                       List<Map<String, Object>> moreAccessRules) {
}
