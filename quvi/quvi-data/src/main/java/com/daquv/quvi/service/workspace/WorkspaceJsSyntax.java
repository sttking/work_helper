package com.daquv.quvi.service.workspace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.mozilla.javascript.CompilerEnvirons;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.ErrorReporter;
import org.mozilla.javascript.EvaluatorException;
import org.mozilla.javascript.Parser;

import lombok.extern.slf4j.Slf4j;

/**
 * 모델이 쓴 {@code .js} 와 {@code .html} 의 인라인 script 를 서버에서 파싱해 브라우저가 멈출 자리를 알려 준다 — 실행하지 않고
 * {@link Parser} 만 쓴다.
 *
 * <p>함정: Rhino 의 ECMAScript 지원은 브라우저보다 좁다. 못 읽는 문법이 든 script 를 "깨졌다" 고 오판하면 멀쩡한 파일을 고치게
 * 만들므로, 부팅 시 문법별 probe 를 돌려 못 읽는 문법을 알아 둔다. 구조만 지워도 같은 모양으로 읽히는 문법(async/await·
 * for-of)은 파싱 전에 그 표지만 바꿔 읽고(줄 수는 그대로다), 그렇지 않은 문법의 표지가 보이는 script 는 검사하지
 * 않는다 — 잡는 범위만 줄고 없는 오류를 지어내지 않는다. 그래서 Rhino 를 올리거나 내려도 동작이 깨지지 않는다.
 */
@Slf4j
public final class WorkspaceJsSyntax {

    /** @param line 파일 기준 1부터 · @param text 그 줄의 앞부분(공백을 줄인 것) — 바꿔 읽은 문법이 있으면 열 위치는 믿을 수 없어 싣지 않는다 */
    public record Problem(int line, String message, String text) {
        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("line", line);
            m.put("message", message);
            m.put("text", text);
            return m;
        }
    }

    /** @param rewrite 못 읽을 때 구조만 같은 모양으로 바꿔 읽는 규칙, 없으면 null */
    private record Probe(String snippet, Pattern marker, Pattern rewrite, String replacement) {
        static Probe of(String snippet, String marker) {
            return new Probe(snippet, Pattern.compile(marker, Pattern.MULTILINE), null, null);
        }

        static Probe of(String snippet, String marker, String rewrite, String replacement) {
            return new Probe(snippet, Pattern.compile(marker, Pattern.MULTILINE), Pattern.compile(rewrite, Pattern.MULTILINE), replacement);
        }
    }

    private static final int MAX_PROBLEMS = 5;
    private static final int MAX_SCRIPT_CHARS = 1_000_000;
    private static final int TEXT_MAX = 160;

    private static final Pattern SCRIPT = Pattern.compile(
            "<script\\b([^>]*)>(.*?)</script\\s*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern SRC_ATTR = Pattern.compile("\\bsrc\\s*=", Pattern.CASE_INSENSITIVE);
    private static final Pattern TYPE_ATTR = Pattern.compile("\\btype\\s*=\\s*[\"']?([^\"'\\s>]*)", Pattern.CASE_INSENSITIVE);

    /** 브라우저가 읽는 문법 중 Rhino 가 읽는지 확인할 것들 — 표지는 그 문법이 쓰였을 법한 글자 모양이다. */
    private static final List<Probe> PROBES = List.of(
            Probe.of("async function f(){ await g(); }", "\\b(?:async|await)\\b",
                    "(?<![.\\w$])(?:async(?=\\s+function\\b|\\s*\\(|\\s+[\\w$]+\\s*(?:=>|\\())|await\\b)", ""),
            Probe.of("for await (const x of y) {}", "\\bfor\\s+await\\b",
                    "(?<![.\\w$])await\\b", ""),
            Probe.of("var f = (a) => a;", "=>"),
            Probe.of("var s = `a${1}b`;", "`"),
            Probe.of("var a = b?.c;", "\\?\\.(?!\\d)"),
            Probe.of("var a = b ?? c;", "\\?\\?"),
            Probe.of("a ||= b; a &&= b;", "\\|\\|=|&&="),
            // 스프레드는 지워 읽을 수 없다 — {...f()} 가 {f()} 가 되어 멀쩡한 코드가 깨진 것으로 읽힌다.
            Probe.of("f(...a);", "\\(\\s*\\.\\.\\.|,\\s*\\.\\.\\."),
            Probe.of("var o = {...a};", "\\.\\.\\."),
            Probe.of("var a = 2 ** 3;", "\\*\\*"),
            Probe.of("class A { x = 1; static y = 2; }", "\\bclass\\b"),
            Probe.of("class A { #x = 1; }", "\\bthis\\.#[A-Za-z_$]|^\\s*#[A-Za-z_$][\\w$]*\\s*[=;(]"),
            Probe.of("try { a(); } catch { b(); }", "\\bcatch\\s*\\{"),
            Probe.of("var n = 1_000;", "\\d_\\d"),
            Probe.of("var n = 10n;", "\\b\\d+n\\b"),
            Probe.of("var n = 0b101 + 0o17;", "\\b0[bBoO]"),
            Probe.of("function* g(){ yield 1; }", "function\\s*\\*|\\byield\\b"),
            Probe.of("for (const x of y) {}", "\\bfor\\s*\\(\\s*(?:const|let|var)\\s+[^;)]*\\bof\\b",
                    "(\\bfor\\s*\\(\\s*)(?:(?:const|let|var)\\s+)?([^;()]*?)\\bof\\b", "$1var $2in"),
            Probe.of("const a = 1; let b = 2;", "\\b(?:const|let)\\b"),
            Probe.of("var {a, b} = c; var [d, e] = f;", "\\b(?:const|let|var)\\s*[{\\[]|\\(\\s*[{\\[]"),
            Probe.of("function f(a = 1, ...r){}", "function\\s*\\w*\\s*\\([^)]*="),
            Probe.of("f(a,);", ",\\s*\\)"),
            Probe.of("var o = { f(){}, [k]: 1 };", "\\{\\s*\\[|\\{\\s*[\\w$]+\\s*\\([^)]*\\)\\s*\\{"),
            Probe.of("var r = /a/su;", "/[gimy]*[suvd][gimsuvyd]*(?=[\\s,;).])"),
            Probe.of("import('x');", "\\bimport\\b"));

    /** 부팅 시 정해진다 — 이 Rhino 가 못 읽는 문법을 어떻게 다룰지. */
    private static final Plan PLAN = plan();

    /** @param rewrites 파싱 전에 적용하는 바꿔 읽기 · @param unverifiable 그래도 못 읽는 문법의 표지 */
    private record Plan(List<Probe> rewrites, List<Pattern> unverifiable) {
    }

    private WorkspaceJsSyntax() {
    }

    /**
     * @param extension 소문자 확장자. {@code js}·{@code html}·{@code htm} 만 본다
     * @return 구문 오류 자리(파일 기준 줄), 없거나 검사할 수 없으면 빈 목록. script 하나에서는 첫 오류만 — 뒤 오류는 첫 오류의 여파다
     */
    public static List<Problem> check(String extension, String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        List<Problem> problems = new ArrayList<>();
        if ("js".equals(extension)) {
            addFirstProblem(problems, text, 1, text);
        } else if ("html".equals(extension) || "htm".equals(extension)) {
            Matcher m = SCRIPT.matcher(text);
            while (m.find() && problems.size() < MAX_PROBLEMS) {
                if (!isInlineJavaScript(m.group(1))) {
                    continue;
                }
                int firstLine = 1 + countNewlines(text, m.start(2));
                addFirstProblem(problems, m.group(2), firstLine, text);
            }
        }
        return problems;
    }

    public static List<Map<String, Object>> toMaps(List<Problem> problems) {
        return problems.stream().map(Problem::toMap).toList();
    }

    private static void addFirstProblem(List<Problem> out, String script, int firstLine, String whole) {
        if (script.isBlank() || script.length() > MAX_SCRIPT_CHARS || unverifiable(script)) {
            return;
        }
        Collector collector = parse(rewritten(script, PLAN.rewrites()));
        if (collector.line == 0) {
            return;
        }
        int fileLine = firstLine + collector.line - 1;
        out.add(new Problem(fileLine, collector.message, lineText(whole, fileLine)));
    }

    /** 오류가 없으면 {@code line == 0}. 파서가 던지는 것은 오류를 센 뒤의 마무리라 collector 가 받은 것이 전부다. */
    private static Collector parse(String script) {
        Collector collector = new Collector();
        CompilerEnvirons env = new CompilerEnvirons();
        env.setLanguageVersion(Context.VERSION_ES6);
        env.setErrorReporter(collector);
        try {
            new Parser(env, collector).parse(script, "script", 1);
        } catch (EvaluatorException expected) {
            // 위와 같다.
        } catch (RuntimeException e) {
            log.debug("script syntax check skipped: {}", e.toString());
            collector.line = 0;
        }
        return collector;
    }

    /** 줄바꿈은 건드리지 않는다 — 오류 줄이 원문과 같아야 한다. */
    private static String rewritten(String script, List<Probe> rewrites) {
        String out = script;
        for (Probe probe : rewrites) {
            out = probe.rewrite().matcher(out).replaceAll(probe.replacement());
        }
        return out;
    }

    private static boolean isInlineJavaScript(String attrs) {
        if (SRC_ATTR.matcher(attrs).find()) {
            return false;
        }
        Matcher type = TYPE_ATTR.matcher(attrs);
        if (!type.find() || type.group(1).isEmpty()) {
            return true;
        }
        String t = type.group(1).toLowerCase(Locale.ROOT);
        return t.equals("text/javascript") || t.equals("application/javascript");
    }

    private static boolean unverifiable(String script) {
        for (Pattern marker : PLAN.unverifiable()) {
            if (marker.matcher(script).find()) {
                return true;
            }
        }
        return false;
    }

    private static Plan plan() {
        List<Probe> rejected = new ArrayList<>();
        for (Probe probe : PROBES) {
            if (parse(probe.snippet()).line != 0) {
                rejected.add(probe);
            }
        }
        List<Probe> rewrites = rejected.stream().filter(p -> p.rewrite() != null).toList();
        List<Pattern> unverifiable = new ArrayList<>();
        for (Probe probe : rejected) {
            if (parse(rewritten(probe.snippet(), rewrites)).line != 0) {
                unverifiable.add(probe.marker());
            }
        }
        log.info("script syntax check: {} of {} probe syntaxes are outside the parser — {} read after a rewrite, {} not checked",
                rejected.size(), PROBES.size(), rejected.size() - unverifiable.size(), unverifiable.size());
        return new Plan(rewrites, List.copyOf(unverifiable));
    }

    private static int countNewlines(String text, int end) {
        int n = 0;
        for (int i = 0; i < end; i++) {
            if (text.charAt(i) == '\n') {
                n++;
            }
        }
        return n;
    }

    private static String lineText(String text, int line) {
        int start = 0;
        for (int i = 1; i < line; i++) {
            int nl = text.indexOf('\n', start);
            if (nl < 0) {
                return "";
            }
            start = nl + 1;
        }
        int end = text.indexOf('\n', start);
        String flat = text.substring(start, end < 0 ? text.length() : end).strip().replaceAll("\\s+", " ");
        return flat.length() > TEXT_MAX ? flat.substring(0, TEXT_MAX) : flat;
    }

    private static final class Collector implements ErrorReporter {
        int line;
        int column;
        String message;

        @Override
        public void warning(String message, String sourceName, int line, String lineSource, int lineOffset) {
            // 경고는 브라우저를 멈추지 않는다.
        }

        @Override
        public void error(String message, String sourceName, int line, String lineSource, int lineOffset) {
            if (this.line == 0) {
                this.line = Math.max(line, 1);
                this.column = Math.max(lineOffset, 0);
                this.message = message;
            }
        }

        @Override
        public EvaluatorException runtimeError(String message, String sourceName, int line, String lineSource, int lineOffset) {
            return new EvaluatorException(message, sourceName, line, lineSource, lineOffset);
        }
    }
}
