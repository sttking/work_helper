package com.daquv.quvi.service.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — 보고서를 실은 메일은 보고서 링크를 파일 링크와 다른 문단에 싣고 제목은 escape 된 글자로만 싣는다. 서명한
 * 링크가 아니라서 기한 문장을 달지 않고, 받는 곳이 보고서 없이 나가면 그 문단이 없다. 영어 틀에는 한글이 없다.
 *
 * Rule: CR-I30
 */
class NotificationMailReportLinkTest {

    private static final List<NotificationMessage.Table> NO_TABLES = List.of();

    private static NotificationContent.Downloads withReport() {
        return new NotificationContent.Downloads("https://q/rows.xlsx", "https://q/rows.csv", null, null)
                .withReport("주간 <b>보고</b>", "https://q/report/55");
    }

    @Test
    void theReportGetsItsOwnParagraphWithoutAnExpiry_andTheTitleIsEscaped() {
        String html = NotificationMailHtml.render("본문", NO_TABLES, null, withReport(), null, null, null, NotificationFrameText.KO);

        assertThat(html).contains("<a href=\"https://q/report/55\">주간 &lt;b&gt;보고&lt;/b&gt;</a></p>")
                .doesNotContain("<b>보고</b>");
        String reportPart = html.substring(html.indexOf("보고서: "));
        assertThat(reportPart).doesNotContain("뒤 닫힙니다");
    }

    @Test
    void aRecipientWithoutTheReportGetsNoReportParagraph() {
        NotificationContent.Downloads without = withReport().withoutReport();

        String html = NotificationMailHtml.render("본문", NO_TABLES, null, without, null, null, null, NotificationFrameText.KO);

        assertThat(html).doesNotContain("보고서: ").doesNotContain("/report/55");
        assertThat(without.hasReport()).isFalse();
    }

    @Test
    void theEnglishFrameHasNoHangul() {
        NotificationFrameText en = NotificationFrameText.of("en");

        assertThat(en.reportLabel() + en.reportLoginNote("QUVI")).doesNotContainPattern("[\\uAC00-\\uD7A3]");
    }
}
