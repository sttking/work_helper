package com.daquv.quvi.service.notification;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 근거 표 칸과 열 이름 안의 줄바꿈은 메일 서식이 white-space 를 정하지 않으면 메일에서 줄바꿈으로 보이고,
 * 정하면 그 선언을 따른다. 값은 어느 쪽이든 escape 된 글자로만 실린다.
 */
class NotificationMailHtmlLineBreakTest {

    @Test
    void aLineBreakInACellOrHeaderShowsAsALineBreakAndTheValueStaysEscaped() {
        NotificationMessage.Table table = new NotificationMessage.Table(null,
                List.of("경과\n일수"), List.of(false),
                List.<Object[]>of(new Object[]{"871일\n(2024-07-05)<br>"}), false);

        String html = NotificationMailHtml.render(null, List.of(table));

        assertThat(html).contains("<th style=\"border:1px solid #d0d7de;padding:4px 8px;white-space:pre-line;")
                .contains("<td style=\"border:1px solid #d0d7de;padding:4px 8px;white-space:pre-line\">")
                .contains("경과\n일수")
                .contains("871일\n(2024-07-05)&lt;br&gt;")
                .doesNotContain("<br>");
    }

    @Test
    void aMailStyleThatSetsWhiteSpaceDecidesHowTheCellWraps() {
        NotificationMessage.Table table = new NotificationMessage.Table(null,
                List.of("경과\n일수"), List.of(false), List.<Object[]>of(new Object[]{"871일\n(2024-07-05)"}), false);
        NotificationMailStyle style = new NotificationMailStyle(null, "white-space:nowrap", "color:#333333;white-space:normal",
                null, null);

        String html = NotificationMailHtml.render(null, List.of(table), null, null, null, null, style,
                NotificationFrameText.KO);

        assertThat(html).containsPattern("<th style=\"[^\"]*;white-space:nowrap\">경과\n일수</th>")
                .containsPattern("<td style=\"[^\"]*;color:#333333;white-space:normal\">871일\n")
                .doesNotContainPattern("white-space:(nowrap|normal);white-space:pre-line");
    }

    @Test
    void aCellStyleOfPreKeepsTheValuesLineBreaksWithoutWrapping() {
        NotificationMessage.Table table = new NotificationMessage.Table(null,
                List.of("경과\n일수"), List.of(false), List.<Object[]>of(new Object[]{"871일\n(2024-07-05)"}), false);
        NotificationMailStyle style = new NotificationMailStyle(null, null, "white-space:pre", null, null);

        String html = NotificationMailHtml.render(null, List.of(table), null, null, null, null, style,
                NotificationFrameText.KO);

        assertThat(html).containsPattern("<td style=\"[^\"]*;white-space:pre\">871일\n\\(2024-07-05\\)</td>");
    }
}
