package com.daquv.quvi.service.canvas;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 표식은 결정적·멱등이라 화면 렌더와 수정이 같은 소스에서 같은 값을 얻는다.
 *          표식이 없는 옛 보고서도 따로 옮기지 않고 같은 번호가 선다.
 */
public class CanvasElementIdsTest {

    private static final String PAGE = "<!DOCTYPE html>\n<html lang=\"ko\">\n<head>\n<meta charset=\"UTF-8\">"
            + "<title>제목 <b>아님</b></title>\n</head>\n<body>\n"
            + "<div class=\"card\"><h2>매출</h2><canvas id=\"sales\"></canvas></div>\n"
            + "<img src=\"x.png\"/>\n"
            + "</body>\n</html>";

    @Test
    public void stampsBodyElementsInDocumentOrder() {
        String out = CanvasElementIds.stamp(PAGE);
        assertThat(out).contains("<div class=\"card\" data-qid=\"q1\">");
        assertThat(out).contains("<h2 data-qid=\"q2\">");
        assertThat(out).contains("<canvas id=\"sales\" data-qid=\"q3\">");
        assertThat(out).contains("<img src=\"x.png\" data-qid=\"q4\"/>");
    }

    @Test
    public void leavesDocumentAndHeadAlone() {
        String out = CanvasElementIds.stamp(PAGE);
        assertThat(out).contains("<html lang=\"ko\">", "<head>", "<meta charset=\"UTF-8\">", "<body>");
        // title 안은 글자다 — 태그로 읽지 않는다.
        assertThat(out).contains("<title>제목 <b>아님</b></title>");
    }

    @Test
    public void isIdempotent() {
        String once = CanvasElementIds.stamp(PAGE);
        assertThat(CanvasElementIds.stamp(once)).isSameAs(once);
    }

    @Test
    public void keepsExistingIdsAndNumbersNewOnesAfterTheLargest() {
        String html = "<body><div data-qid=\"q7\">a</div><p>new</p><span data-qid='q2'>b</span></body>";
        String out = CanvasElementIds.stamp(html);
        assertThat(out).contains("<div data-qid=\"q7\">", "<p data-qid=\"q8\">", "<span data-qid='q2'>");
    }

    @Test
    public void renumbersCopiedIdsButKeepsTheFirst() {
        String html = "<body><div class=\"kpi\" data-qid=\"q3\">1</div><div class=\"kpi\" data-qid=\"q3\">2</div>"
                + "<p data-qid=\"\">x</p></body>";
        String out = CanvasElementIds.stamp(html);
        assertThat(out).contains("<div class=\"kpi\" data-qid=\"q3\">1", "<div class=\"kpi\" data-qid=\"q4\">2",
                "<p data-qid=\"q5\">");
    }

    @Test
    public void skipsScriptStyleAndCommentContents() {
        String html = "<body><!-- <div>c</div> --><script>if (a<b) x = '<div>';</script>"
                + "<style>a>b{}</style><textarea><p>t</p></textarea></body>";
        String out = CanvasElementIds.stamp(html);
        assertThat(out).contains("<!-- <div>c</div> -->", "x = '<div>';", "<style>a>b{}</style>");
        assertThat(out).contains("<textarea data-qid=\"q1\"><p>t</p></textarea>");
    }

    @Test
    public void quotedGreaterThanIsNotTheTagEnd() {
        String out = CanvasElementIds.stamp("<body><div title=\"a > b\">x</div></body>");
        assertThat(out).contains("<div title=\"a > b\" data-qid=\"q1\">x</div>");
    }

    @Test
    public void inlineTagsAndDrawingPartsCarryNoMark() {
        String html = "<body><h2>매출 <span class=\"v\">1,234</span><b>억</b></h2>"
                + "<svg viewBox=\"0 0 10 10\"><g><rect width=\"4\"/><svg><circle r=\"1\"/></svg></g></svg>"
                + "<select><option>a</option></select><p>after</p></body>";
        String out = CanvasElementIds.stamp(html);
        assertThat(out).contains("<h2 data-qid=\"q1\">매출 <span class=\"v\">1,234</span><b>억</b></h2>");
        assertThat(out).contains("<svg viewBox=\"0 0 10 10\" data-qid=\"q2\"><g><rect width=\"4\"/><svg><circle r=\"1\"/>");
        assertThat(out).contains("<select data-qid=\"q3\"><option>a</option></select>", "<p data-qid=\"q4\">after");
    }

    @Test
    public void templateContentsCarryNoMark() {
        // JS 가 template 을 복제하면 같은 표식이 여럿 생긴다 — 안쪽에 두지 않는다.
        String html = "<body><template id=\"row\"><div class=\"card\">x</div></template><div>y</div></body>";
        String out = CanvasElementIds.stamp(html);
        assertThat(out).contains("<template id=\"row\"><div class=\"card\">x</div></template>", "<div data-qid=\"q1\">y");
    }

    @Test
    public void rawTextCloseIsFoundInOriginalTextEvenWhenLowercasingChangesLength() {
        // 소문자로 바꾸면 길이가 늘어나는 'İ' 가 script 앞에 있어도 script 뒤 요소의 위치가 어긋나지 않는다.
        String html = "<body><p>İİİİİİİİİİ</p><SCRIPT>var a = '<div>';</SCRIPT><div>y</div></body>";
        String out = CanvasElementIds.stamp(html);
        assertThat(out).contains("<SCRIPT>var a = '<div>';</SCRIPT>", "<div data-qid=\"q2\">y</div>");
    }

    @Test
    public void nullAndEmptyPassThrough() {
        assertThat(CanvasElementIds.stamp(null)).isNull();
        assertThat(CanvasElementIds.stamp("")).isEmpty();
    }

}
