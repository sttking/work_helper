package com.daquv.quvi.service.notification;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Webhook 통로의 글은 서식 태그 없이 나가고, 행 상한에서 끊긴 근거 표는 끊겼다고 글에 적힌다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>근거 표가 끊기지 않았으면 글에 끊김 줄이 붙지 않는다.</li>
 *   <li>알림 설정의 행 상한에서 끊겼으면 실은 행 수와 함께 끊김 줄이 글 뒤에 붙는다.</li>
 *   <li>글에 든 메일 서식 태그는 걷혀 나가고, 태그 없는 글은 쓴 대로 나간다.</li>
 * </ul>
 */
class WebhookChannelTextTest {

    private static NotificationMessage message(String text, int rows, boolean truncated) {
        List<Object[]> body = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            body.add(new Object[]{i});
        }
        NotificationMessage.Table evidence = new NotificationMessage.Table(null, List.of("n"), List.of(true), body, truncated);
        return new NotificationMessage(List.of("alias"), "제목", text, evidence, null);
    }

    @Test
    void untruncatedTableAddsNoLine() {
        assertThat(WebhookChannel.textWithNotes(message("본문", 3, false))).isEqualTo("본문");
        assertThat(WebhookChannel.textWithNotes(message(null, 3, false))).isNull();
    }

    @Test
    void textGoesOutAsWritten() {
        assertThat(WebhookChannel.textWithNotes(message("\n  본문  \n", 3, false))).isEqualTo("\n  본문  \n");
    }

    @Test
    void mailFormattingTagsAreDroppedFromTheText() {
        assertThat(WebhookChannel.textWithNotes(message("<p><strong>두 건</strong> 늘었습니다</p><ul><li>B1</li><li>B2</li></ul>",
                3, false))).isEqualTo("두 건 늘었습니다\n- B1\n- B2");
        assertThat(WebhookChannel.textWithNotes(message("<p>본문</p>", 10, true))).isEqualTo("본문\n\n앞 10행만 실었습니다.");
    }

    @Test
    void tableCutAtSettingsLimitSaysSo() {
        assertThat(WebhookChannel.textWithNotes(message("본문", 10, true))).isEqualTo("본문\n\n앞 10행만 실었습니다.");
        assertThat(WebhookChannel.textWithNotes(message(null, 10, true))).isEqualTo("앞 10행만 실었습니다.");
    }
}
