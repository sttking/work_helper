package com.daquv.quvi.service.issue;

import java.util.Set;

/**
 * 신고 content 의 첫 줄({@code [사유 라벨] 사유})에서 사유를 읽는다.
 *
 * <p>라벨은 신고자의 브라우저 언어로 찍히므로 라벨 글자가 아니라 <b>첫 줄의 첫 {@code "] "} 뒤</b>를 읽는다.
 * 그 모양이 아니면(화면을 거치지 않은 호출) 사유는 없다 — 추측하지 않는다.
 *
 * <p>밖으로 나가는 알림에는 {@link #listedOf} 만 쓴다 — 사유 줄은 등록을 직접 부른 사람이 무엇이든 적을 수 있어서, 읽은
 * 값이 신고 화면의 고정 목록에 들 때만 사유로 인정한다.
 */
public final class VocReason {

    private static final String CLOSE = "] ";

    // 신고 화면(web_quvi 의 chat_page.report.reason.* 라벨, 한국어·영어)과 글자가 같아야 한다 — 모듈이 달라 표를 나눠 갖는다.
    // 화면 문구가 바뀌어 어긋나면 사유가 알림에서 빠질 뿐 내용이 새지는 않는다.
    private static final Set<String> LISTED = Set.of(
            "질문의 의도를 잘못 해석했어요", "의도는 맞는데, 데이터가 틀려요", "이렇게 만들면 더 좋을 것 같아요",
            "It misread what I meant", "Right intent, but the data is wrong", "It would be better this way");

    private VocReason() {
    }

    public static String of(String content) {
        if (content == null || !content.startsWith("[")) {
            return null;
        }
        int lineEnd = content.indexOf('\n');
        String firstLine = lineEnd < 0 ? content : content.substring(0, lineEnd);
        int close = firstLine.indexOf(CLOSE);
        if (close < 0) {
            return null;
        }
        String reason = firstLine.substring(close + CLOSE.length()).trim();
        return reason.isEmpty() ? null : reason;
    }

    /** {@link #of} 로 읽은 값이 고정 목록에 들 때만 — 아니면 없다. */
    public static String listedOf(String content) {
        String reason = of(content);
        return reason != null && LISTED.contains(reason) ? reason : null;
    }
}
