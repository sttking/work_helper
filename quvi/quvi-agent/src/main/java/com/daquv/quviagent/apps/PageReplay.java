package com.daquv.quviagent.apps;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 파일로 나가는 페이지에 읽은 값을 박는다 — 받는 사람에게는 물을 콘솔이 없으므로, 페이지가 {@code window.quvi.request} 로 부른 도구의 답을
 * 마지막에 받은 것으로 돌려준다. 받은 적 없는 부름은 거절한다. 값을 바꿔 부른 같은 Data Endpoint 의 읽기에는 마지막에 받은 것을 준다.
 */
final class PageReplay {

    private static final Pattern HEAD = Pattern.compile("<head(?:\\s[^>]*)?>", Pattern.CASE_INSENSITIVE);
    private static final Pattern DOCTYPE = Pattern.compile("^\\s*<!doctype\\b[^>]*>", Pattern.CASE_INSENSITIVE);

    // request 를 고정하는 것은 저장된 앱이 품은 호스트 파일이 뒤에 서서 제 것으로 바꾸려 하기 때문이다.
    private static final String SCRIPT = """
            (function (answers) {
                var quvi = window.quvi = window.quvi || {};
                function plain(value) {
                    if (Array.isArray(value)) return '[' + value.map(plain).join(',') + ']';
                    if (!value || typeof value !== 'object') return JSON.stringify(value === undefined ? null : value);
                    return '{' + Object.keys(value).sort().map(function (k) { return JSON.stringify(k) + ':' + plain(value[k]); }).join(',') + '}';
                }
                function found(name, args) {
                    var same = answers.filter(function (a) { return a.name === name && plain(a.arguments || {}) === plain(args || {}); });
                    if (!same.length && args && args.endpointId) {
                        same = answers.filter(function (a) { return a.name === name && a.arguments && a.arguments.endpointId === args.endpointId; });
                    }
                    return same[same.length - 1];
                }
                function request(method, params) {
                    var answer = method === 'tools/call' && params ? found(params.name, params.arguments) : null;
                    return answer ? Promise.resolve(JSON.parse(JSON.stringify(answer.result)))
                        : Promise.reject(new Error('this file holds only what was read when it was made'));
                }
                Object.defineProperty(quvi, 'request', { get: function () { return request; }, set: function () {} });
                if (!quvi.registerTool) quvi.registerTool = function () { return function () {}; };
            })""";

    private PageReplay() {
    }

    /** @param answers {@code [{name, arguments, result}]} — 받은 차례대로 */
    static String into(String page, JsonNode answers) {
        String script = "<script>" + SCRIPT + "(" + json(answers) + ");</script>";
        Matcher head = HEAD.matcher(page);
        if (head.find()) {
            return page.substring(0, head.end()) + script + page.substring(head.end());
        }
        Matcher doctype = DOCTYPE.matcher(page);
        int at = doctype.find() ? doctype.end() : 0;
        return page.substring(0, at) + script + page.substring(at);
    }

    // `</script>` 가 문서를 끊지 않게, U+2028/9 가 줄바꿈으로 읽히지 않게.
    private static String json(JsonNode answers) {
        try {
            return JsonMappers.DEFAULT.writeValueAsString(answers).replace("<", "\\u003c").replace("\u2028", "\\u2028")
                    .replace("\u2029", "\\u2029");
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
