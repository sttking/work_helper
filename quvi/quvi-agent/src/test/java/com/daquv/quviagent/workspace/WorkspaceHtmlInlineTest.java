package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * invariant — 진입 HTML 의 상대 경로 stylesheet·script 는 폴더의 파일 내용으로 합쳐지고, 폴더 밖·외부 주소·없는 파일 참조와
 * 그 밖의 태그는 그대로 남는다. 합친 script·stylesheet 본문의 닫는 태그는 문서를 끊지 못한다.
 */
class WorkspaceHtmlInlineTest {

    @Test
    void relativeStylesheetAndScriptAreMerged_otherAttributesKept() {
        String html = "<head><link rel=\"stylesheet\" href=\"css/a.css?v=2\"></head>"
                + "<body><script type=\"module\" src=\"./app.js\"></script></body>";

        String out = WorkspaceHtmlInline.inline(html, Map.of("css/a.css", "a{}", "app.js", "go()"));

        assertThat(out).isEqualTo("<head><style>a{}</style></head><body><script type=\"module\">go()</script></body>");
    }

    @Test
    void externalOutsideAndMissingReferencesStayAsTheyWere() {
        String html = "<link rel=\"stylesheet\" href=\"https://cdn.example.com/x.css\">"
                + "<script src=\"//cdn.example.com/x.js\"></script>"
                + "<script src=\"../up.js\"></script><script src=\"nope.js\"></script>"
                + "<link rel=\"icon\" href=\"a.css\">";

        assertThat(WorkspaceHtmlInline.inline(html, Map.of("a.css", "a{}", "up.js", "x"))).isEqualTo(html);
    }

    @Test
    void aClosingScriptTagInsideTheMergedFileCannotEndTheDocument() {
        String out = WorkspaceHtmlInline.inline("<script src=\"a.js\"></script>",
                Map.of("a.js", "var s='</script><b>';"));

        assertThat(out).isEqualTo("<script>var s='<\\/script><b>';</script>");
    }

    @Test
    void aClosingStyleTagInsideTheMergedStylesheetCannotEndTheElement() {
        String out = WorkspaceHtmlInline.inline("<link rel=\"stylesheet\" href=\"a.css\">",
                Map.of("a.css", "/* </STYLE> */ a::after{content:'</style>'}"));

        assertThat(out).isEqualTo("<style>/* <\\/STYLE> */ a::after{content:'<\\/style>'}</style>");
    }

    @Test
    void dollarSignsAndBackslashesInTheFilesSurviveVerbatim() {
        String out = WorkspaceHtmlInline.inline("<script src=\"a.js\"></script>", Map.of("a.js", "var p='$1\\\\n';"));

        assertThat(out).contains("var p='$1\\\\n';");
    }
}
