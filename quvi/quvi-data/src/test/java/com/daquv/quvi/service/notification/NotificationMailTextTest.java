package com.daquv.quvi.service.notification;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 알림 글에서 메일 HTML 이 되는 것은 허용 목록의 서식 태그와 style 뿐이다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>허용한 서식(굵게·기울임·밑줄·취소선·글자색·배경색·크기·글꼴·정렬·목록·들여쓰기·인용·http(s) 링크·표)은 태그로 실린다.</li>
 *   <li>허용 밖 태그, 허용 밖 속성·style 값이 하나라도 든 태그, 따옴표 없는 속성, javascript: 링크는 태그가 되지 않고 통째로
 *   글자로 남는다 — 일부만 떼어 내고 태그를 살리지 않는다.</li>
 *   <li>짝이 안 맞는 태그가 뒤따르는 글로 번지지 않는다 — 열고 안 닫은 태그는 글 끝에서 닫히고, 열지 않은 닫는 태그는 버린다.</li>
 *   <li>표 구조 태그는 제자리(칸은 줄 안, 줄은 표 안)에서만 열린다. 칸 밖 표 안에 온 글·태그는 표를 닫고 표 아래에 실린다.</li>
 *   <li>서식 없는 글에는 메일에서 서식이 된 태그가 남지 않고 줄·목록·칸 구분이 된다. 메일에서 글자로 보인 태그는 글자 그대로
 *   남는다.</li>
 * </ul>
 */
class NotificationMailTextTest {

    private static String html(String text) {
        return NotificationMailText.html(text);
    }

    @Test
    void allowedFormattingBecomesMarkup() {
        assertThat(html("**굵게** <i>기울임</i> <u>밑줄</u> <s>취소선</s>"))
                .isEqualTo("<strong>굵게</strong> <i>기울임</i> <u>밑줄</u> <s>취소선</s>");
        assertThat(html("<span style=\"color:#ff0000;font-size:14px;background-color:yellow\">x</span>"))
                .isEqualTo("<span style=\"color:#ff0000;font-size:14px;background-color:yellow;\">x</span>");
        assertThat(html("<div style='text-align:center'>가운데</div>"))
                .isEqualTo("<div style=\"text-align:center;\">가운데</div>");
        assertThat(html("<font color=\"#00f\" size=\"5\" face=\"Malgun Gothic\">f</font>"))
                .isEqualTo("<font color=\"#00f\" size=\"5\" face=\"Malgun Gothic\">f</font>");
        assertThat(html("<a href=\"https://q.example/a?b=1&amp;c=2\">링크</a>"))
                .isEqualTo("<a href=\"https://q.example/a?b=1&amp;c=2\">링크</a>");
    }

    @Test
    void listsAndQuotesDoNotAddBlankLinesBetweenTheirTags() {
        assertThat(html("<ul>\n<li>하나</li>\n<li>둘</li>\n</ul>\n다음"))
                .isEqualTo("<ul style=\"margin:0 0 8px;padding-left:24px;white-space:normal;\"><li>하나</li><li>둘</li></ul>다음");
        assertThat(html("줄1<br>\n줄2")).isEqualTo("줄1<br>줄2");
    }

    @Test
    void anythingOutsideTheAllowListStaysLiteralText() {
        assertThat(html("<script>alert(1)</script>")).isEqualTo("&lt;script&gt;alert(1)&lt;/script&gt;");
        assertThat(html("<img src=\"http://x/a.png\">")).doesNotContain("<img");
        assertThat(html("<a href=\"javascript:alert(1)\">x</a>")).doesNotContain("<a ").doesNotContain("href=\"javascript");
        assertThat(html("<!-- c --><b>x</b>")).startsWith("&lt;!--").endsWith("<b>x</b>");
        assertThat(html("<scr<script>ipt>x</script>")).doesNotContain("<script");
        assertThat(html("a < b && c > d")).isEqualTo("a &lt; b &amp;&amp; c &gt; d");
        assertThat(html("2 ** 3 ** 4")).isEqualTo("2 ** 3 ** 4");
    }

    @Test
    void aTagCarryingAnAttributeOrStyleValueOutsideTheAllowListStaysLiteralText() {
        assertThat(html("<b onclick=\"x()\">b</b>")).isEqualTo("&lt;b onclick=&quot;x()&quot;&gt;b");
        assertThat(html("<span style=\"color:red;position:fixed;background:url(http://x/y)\">x</span>"))
                .isEqualTo("&lt;span style=&quot;color:red;position:fixed;background:url(http://x/y)&quot;&gt;x");
        assertThat(html("<span style=\"font-family:expression(alert(1))\">x</span>"))
                .isEqualTo("&lt;span style=&quot;font-family:expression(alert(1))&quot;&gt;x");
        assertThat(html("<font color=\"#00f\" size=\"9\">f</font>")).startsWith("&lt;font").doesNotContain("<font");
        assertThat(html("<a href=\"https://q.example/\" target=\"_blank\">x</a>")).doesNotContain("<a ");
        assertThat(html("<b style=\"color:red\" style=\"color:blue\">b</b>")).startsWith("&lt;b");
        assertThat(html("<span style=\"color:red; ;\">x</span>")).isEqualTo("<span style=\"color:red;\">x</span>");
    }

    @Test
    void tablesBecomeMarkupWithTheEvidenceTableLook() {
        assertThat(html("<table>\n<tr><th>품목</th><th>수량</th></tr>\n<tr><td colspan=\"2\" style=\"text-align:right\">1,200</td></tr>\n</table>\n다음"))
                .isEqualTo("<table style=\"border-collapse:collapse;font-size:13px;margin:0 0 8px;\"><tr>"
                        + "<th style=\"border:1px solid #d0d7de;padding:4px 8px;background-color:#f6f8fa;text-align:left;\">품목</th>"
                        + "<th style=\"border:1px solid #d0d7de;padding:4px 8px;background-color:#f6f8fa;text-align:left;\">수량</th>"
                        + "</tr><tr><td colspan=\"2\" style=\"border:1px solid #d0d7de;padding:4px 8px;text-align:right;\">1,200</td>"
                        + "</tr></table>다음");
        assertThat(html("<table style=\"border-collapse:separate;width:100%\"><tr><td style=\"border:0;padding:2px 4px;"
                + "vertical-align:top;white-space:nowrap\">x</td></tr></table>"))
                .contains("<table style=\"border-collapse:collapse;font-size:13px;margin:0 0 8px;border-collapse:separate;width:100%;\">")
                .contains("border:0;padding:2px 4px;vertical-align:top;white-space:nowrap;\">x</td>");
    }

    @Test
    void tableStructureOpensOnlyInPlace() {
        // 칸·줄의 닫는 태그를 빼먹어도 같은 표 안에서 닫고 연다
        assertThat(html("<table><tr><td>a<td>b<tr><td>c</table>"))
                .isEqualTo(html("<table><tr><td>a</td><td>b</td></tr><tr><td>c</td></tr></table>"));
        // 표 밖의 칸·줄은 태그가 되지 않는다
        assertThat(html("<td>a</td>")).isEqualTo("&lt;td&gt;a");
        assertThat(html("<table><td>a</td></table>")).doesNotContain("<td");
        // 칸 밖 표 안의 글·태그는 표를 닫고 표 아래에 실린다
        assertThat(html("<table><tr>글<td>a</td></tr></table>")).startsWith("<table").contains("</table>글");
        assertThat(html("<table><tr><b>x</b></tr></table>")).contains("</tr></table><b>x</b>");
        // 칸 안에는 서식과 다른 표가 든다
        assertThat(html("<table><tr><td><b>x</b><table><tr><td>y</td></tr></table></td></tr></table>"))
                .contains("<b>x</b><table").endsWith("</td></tr></table></td></tr></table>");
    }

    @Test
    void aTableTagCarryingAnAttributeOrStyleValueOutsideTheAllowListStaysLiteralText() {
        assertThat(html("<table background=\"http://x/a.png\"><tr><td>a</td></tr></table>"))
                .doesNotContain("<table").doesNotContain("<tr").doesNotContain("<td");
        assertThat(html("<table><tr><td colspan=\"0\">a</td></tr></table>")).contains("&lt;td colspan=&quot;0&quot;&gt;a")
                .doesNotContain("<td");
        assertThat(html("<table><tr><td rowspan=\"x\">a</td></tr></table>")).doesNotContain("<td");
        assertThat(html("<table><tr><td style=\"border:1px solid url(http://x)\">a</td></tr></table>")).doesNotContain("<td");
        assertThat(html("<table><tr><td style=\"width:expression(1)\">a</td></tr></table>")).doesNotContain("<td");
        assertThat(html("<table><tr><td onclick=\"x()\">a</td></tr></table>")).doesNotContain("<td");
    }

    @Test
    void unbalancedTagsDoNotBleedIntoTheRest() {
        assertThat(html("<b>열림만")).isEqualTo("<b>열림만</b>");
        assertThat(html("닫힘만</b> 끝")).isEqualTo("닫힘만 끝");
        assertThat(html("<b>".repeat(50))).doesNotContain("<b>".repeat(21));
    }

    @Test
    void plainTextKeepsWhatTheRecipientReadWithoutTheFormattingTags() {
        assertThat(NotificationMailText.plain("<p><span style=\"color:#d00\">재고 3건</span>이 늘었습니다.</p>"
                + "<ul><li><strong>B1</strong> 12,000kg</li><li>B2</li></ul><p>확인 바랍니다.</p>"))
                .isEqualTo("재고 3건이 늘었습니다.\n- B1 12,000kg\n- B2\n확인 바랍니다.");
        assertThat(NotificationMailText.plain("<ol>\n<li>하나</li>\n<li>둘</li>\n</ol>")).isEqualTo("1. 하나\n2. 둘");
        assertThat(NotificationMailText.plain("<table><tr><th>LOT</th><th>kg</th></tr><tr><td>B1</td><td>10</td></tr></table>"))
                .isEqualTo("LOT | kg\nB1 | 10");
        assertThat(NotificationMailText.plain("줄1<br>줄2\n\n\n줄3")).isEqualTo("줄1\n줄2\n\n\n줄3");
        assertThat(NotificationMailText.plain("\n  태그 없는 글  \n")).isEqualTo("\n  태그 없는 글  \n");
        assertThat(NotificationMailText.plain("<a href=\"https://q.example/a?b=1&amp;c=2\">링크</a>"))
                .isEqualTo("링크 (https://q.example/a?b=1&c=2)");
        assertThat(NotificationMailText.plain("<a href=\"https://q.example\">https://q.example</a>")).isEqualTo("https://q.example");
    }

    @Test
    void plainTextKeepsDoubleAsterisksAsWrittenWhileTheMailShowsBold() {
        assertThat(html("**굵게**")).isEqualTo("<strong>굵게</strong>");
        assertThat(NotificationMailText.plain("**굵게**")).isEqualTo("**굵게**");
        assertThat(NotificationMailText.plain("2**10 and 3**4")).isEqualTo("2**10 and 3**4");
        assertThat(NotificationMailText.plain("<b>**x**</b>")).isEqualTo("**x**");
    }

    @Test
    void plainTextLeavesATagTheMailShowedAsTextAsText() {
        assertThat(NotificationMailText.plain("<script>x</script> a &amp; b < c"))
                .isEqualTo("<script>x</script> a &amp; b < c");
        assertThat(NotificationMailText.plain("<span style=\"position:fixed\">덮기</span>"))
                .isEqualTo("<span style=\"position:fixed\">덮기"); // 열지 않은 닫는 태그는 메일에서도 버려진다
    }
}
