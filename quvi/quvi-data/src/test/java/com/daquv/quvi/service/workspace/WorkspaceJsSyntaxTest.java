package com.daquv.quvi.service.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — 모델이 쓴 script 의 구문 오류는 파일 기준 줄로 알려 주고, 멀쩡한 최신 문법(async/await·?.·??·class·템플릿
 *          리터럴 …)을 깨졌다고 하지 않는다. 서버 파서가 못 읽는 문법은 오류가 아니라 "검사하지 않음" 이다.
 */
class WorkspaceJsSyntaxTest {

    private static final List<String> MODERN_BUT_VALID = List.of(
            "async function main() { const e = await window.quvi.endpoint('a'); return e?.rows ?? []; } main();",
            "const rows = [1, 2, 3].map((v) => v * 2); const { a, b } = { a: 1, b: 2 }; console.log(`${rows} ${a}${b}`);",
            "class Chart2 { x = 1; static y = 2; #z = 3; get z() { return this.#z; } }",
            "for (const [k, v] of Object.entries({ a: 1 })) { console.log(k, v); }",
            "try { risky(); } catch { fallback(); }",
            "const big = 1_000_000n; let n = 2 ** 8; n ||= 1; n ??= 2;",
            "const f = (a = 1, ...rest) => [...rest, a]; const o = { ...{ a: 1 }, f(a,) { return a; }, [`k`]: 1 };",
            "function* g() { yield 1; } const re = /a.b/su;",
            "const t = document.querySelector('#x') ?.textContent; label: for (;;) { break label; }");

    @Test
    void aBrokenScriptIsReportedAtItsFileLine_withTheLineText() {
        String js = "var a = 1;\nvar b = (2 + ;\nvar c = 3;\n";

        List<WorkspaceJsSyntax.Problem> problems = WorkspaceJsSyntax.check("js", js);

        assertThat(problems).hasSize(1);
        assertThat(problems.get(0).line()).isEqualTo(2);
        assertThat(problems.get(0).text()).isEqualTo("var b = (2 + ;");
    }

    @Test
    void anInlineScriptInHtmlIsReportedAtTheLineOfTheWholeFile() {
        String html = "<!doctype html>\n<html><head><title>t</title></head>\n<body>\n<h1>x</h1>\n"
                + "<script>\nvar ok = 1;\nfunction f( { }\n</script>\n</body></html>";

        List<WorkspaceJsSyntax.Problem> problems = WorkspaceJsSyntax.check("html", html);

        assertThat(problems).hasSize(1);
        assertThat(problems.get(0).line()).isEqualTo(7);
        assertThat(problems.get(0).text()).isEqualTo("function f( { }");
    }

    @Test
    void validModernSyntaxIsNeverCalledBroken_inAJsFileOrAScriptTag() {
        for (String js : MODERN_BUT_VALID) {
            assertThat(WorkspaceJsSyntax.check("js", js)).as(js).isEmpty();
            assertThat(WorkspaceJsSyntax.check("html", "<html><head></head><body><script>\n" + js + "\n</script></body></html>"))
                    .as(js).isEmpty();
        }
    }

    @Test
    void aBrokenScriptThatUsesAsyncAndForOf_isStillChecked() {
        String js = "async function main() {\n  const e = await window.quvi.endpoint('a');\n"
                + "  for (const r of e.rows) {\n    console.log(r;\n  }\n}\nmain();\n";

        List<WorkspaceJsSyntax.Problem> problems = WorkspaceJsSyntax.check("js", js);

        assertThat(problems).hasSize(1);
        assertThat(problems.get(0).line()).isEqualTo(4);
    }

    @Test
    void scriptsThatAreNotInlineJavaScriptAreNotParsed() {
        String html = "<html><head>"
                + "<script src=\"app.js\"></script>"
                + "<script type=\"application/json\">{\"a\": [1, 2,}</script>"
                + "<script type=\"module\">import x from './x.js'; export default (</script>"
                + "</head><body></body></html>";

        assertThat(WorkspaceJsSyntax.check("html", html)).isEmpty();
    }

    @Test
    void otherFileKindsAndEmptyTextAreNotChecked() {
        assertThat(WorkspaceJsSyntax.check("css", "var a = (;")).isEmpty();
        assertThat(WorkspaceJsSyntax.check("json", "{ [ }")).isEmpty();
        assertThat(WorkspaceJsSyntax.check("js", "")).isEmpty();
        assertThat(WorkspaceJsSyntax.check("js", null)).isEmpty();
    }

    @Test
    void oneScriptReportsItsFirstErrorOnly_andTheListIsCapped() {
        String broken = "<script>var a = (;</script>\n";

        assertThat(WorkspaceJsSyntax.check("js", "var a = (;\nvar b = (;\nvar c = (;")).hasSize(1);
        assertThat(WorkspaceJsSyntax.check("html", broken.repeat(9))).hasSize(5);
    }
}
