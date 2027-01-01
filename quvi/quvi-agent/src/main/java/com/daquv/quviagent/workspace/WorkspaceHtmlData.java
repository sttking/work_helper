package com.daquv.quviagent.workspace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * HTML 문서 머리에 Data Endpoint 의 행을 {@code window.quvi} 로 끼운다 — agent 가 쓴 화면이 값을 읽는 길이다.
 * 끼운 값은 쓰는 순간의 스냅샷이다.
 *
 * <p>계약: 끼우기는 멱등이다 — 문서에 이미 이 클래스가 끼운 스크립트(옛 {@code queries} 모양 포함)가 있으면 걷어 내고 새로
 * 끼운다. 불러 온 파일을 다시 쓰면 그 안에 지난번 스크립트가 들어 있다.
 */
public final class WorkspaceHtmlData {

    /** Data Endpoint 하나를 이 사람으로 지금 돌린 payload. 없거나 남의 endpoint 면, 돌지 않으면 던진다 — 빈 결과로 삼키지 않는다. */
    @FunctionalInterface
    public interface EndpointSource {
        ObjectNode snapshot(String endpointId, Integer limit);
    }

    /** 끼울 endpoint 를 돌리지 못했다 — 메시지는 agent 에게 그대로 간다. */
    public static class Unrunnable extends RuntimeException {
        private final String code;

        public Unrunnable(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    // <head> 여는 태그만 — /<head[^>]*>/ 는 <header> 에도 걸려 head 없는 문서에서 스크립트가 body 안에 선다.
    private static final Pattern HEAD_OPEN_TAG = Pattern.compile("<head(?:\\s[^>]*)?>", Pattern.CASE_INSENSITIVE);

    // 이 클래스가 끼운 스크립트 — 값의 JSON 은 '<' 를 이스케이프하므로 첫 </script> 가 그 스크립트의 끝이다. 대입으로 끼운 옛 모양도 잡는다.
    private static final Pattern INJECTED_SCRIPT = Pattern.compile(
            "<script>window\\.quvi=(?:\\{|Object\\.assign\\(window\\.quvi\\|\\|\\{\\},\\{).*?</script>", Pattern.DOTALL);

    // 부모가 먼저 실은 차트 키트(window.quvi.chart·format)를 덮지 않게 더해 쓴다.
    private static final String ENDPOINTS_PREFIX = "<script>window.quvi=Object.assign(window.quvi||{},{endpoints:";
    private static final String CLOSE =
            "});window.quvi.queries=window.quvi.endpoints;window.quvi.query=window.quvi.endpoint;</script>";
    // 대입으로 끼운 옛 모양 — 저장된 문서에 남아 있어 계속 읽는다.
    private static final String ASSIGNED_ENDPOINTS_PREFIX = "<script>window.quvi={endpoints:";
    // 개명 전에 끼운 모양 — 옛 이름을 읽는 동안은 그 문서의 데이터도 이어 받는다(덮어 버리면 주지 않은 endpoint 의 행이 사라진다).
    private static final String LEGACY_QUERIES_PREFIX = "<script>window.quvi={queries:";

    // 작업 공간의 문서에는 dataset 이 없다 — 끼운 행이 전부라 값을 실은 읽기는 돌 곳이 없다.
    private static final String NO_VALUES_HERE = "'endpoint '+id+' takes no params in this page — its rows are the snapshot put in it'";

    private WorkspaceHtmlData() {}

    /** 문서 머리 맨 앞에 끼운다 — 문서의 다른 스크립트보다 먼저 서야 읽을 수 있다. */
    public static String embed(String html, Map<String, Object> endpoints) throws JsonProcessingException {
        // queries·query 는 옛 이름이다 — 개명 전에 쓴 화면의 코드가 다시 쓰이며 그대로 남아 있어도 읽히게 한다.
        String script = ENDPOINTS_PREFIX + scriptSafeJson(endpoints)
                + ",endpoint:function(id,o){var e=this.endpoints[id];"
                + "if(o&&o.params&&Object.keys(o.params).length)return Promise.reject(new Error(" + NO_VALUES_HERE + "));"
                + "return e?Promise.resolve(e):Promise.reject(new Error('no endpoint '+id));}" + CLOSE;
        html = INJECTED_SCRIPT.matcher(html).replaceAll("");
        Matcher head = HEAD_OPEN_TAG.matcher(html);
        if (head.find()) {
            return html.substring(0, head.end()) + script + html.substring(head.end());
        }
        return script + html;
    }

    /**
     * 문서에 이미 끼운 데이터에 {@code endpoints} 를 더해 다시 끼운다 — 이미 있는 id 는 제자리에서 새 값으로, 새 id 는 맨 뒤에 선다.
     * 넘기지 않은 endpoint 는 끼운 값 그대로다.
     */
    public static String merge(String html, Map<String, Object> endpoints) throws JsonProcessingException {
        Map<String, Object> merged = new LinkedHashMap<>();
        ObjectNode embedded = embeddedEndpoints(html);
        if (embedded != null) {
            embedded.fields().forEachRemaining(e -> merged.put(e.getKey(), e.getValue()));
        }
        merged.putAll(endpoints);
        return embed(html, merged);
    }

    /** 문서에 끼운 Data Endpoint 의 id — 끼운 순서대로. 끼운 스크립트가 없거나 읽을 수 없으면 빈 목록이다. */
    public static List<String> endpointIdsOf(String html) {
        ObjectNode endpoints = embeddedEndpoints(html);
        List<String> ids = new ArrayList<>();
        if (endpoints != null) {
            endpoints.fieldNames().forEachRemaining(ids::add);
        }
        return ids;
    }

    private static ObjectNode embeddedEndpoints(String html) {
        if (html == null) {
            return null;
        }
        Matcher m = INJECTED_SCRIPT.matcher(html);
        if (!m.find()) {
            return null;
        }
        String prefix = prefixOf(m.group());
        if (prefix == null) {
            return null;
        }
        // 값 뒤에 함수가 이어지므로 JSON 값 하나만 읽고 멈춘다.
        try (JsonParser parser = JsonMappers.DEFAULT.getFactory().createParser(m.group().substring(prefix.length()))) {
            JsonNode node = JsonMappers.DEFAULT.readTree(parser);
            return node instanceof ObjectNode o ? o : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String prefixOf(String script) {
        return script.startsWith(ENDPOINTS_PREFIX) ? ENDPOINTS_PREFIX
                : script.startsWith(ASSIGNED_ENDPOINTS_PREFIX) ? ASSIGNED_ENDPOINTS_PREFIX
                : script.startsWith(LEGACY_QUERIES_PREFIX) ? LEGACY_QUERIES_PREFIX : null;
    }

    /** {@code </script>} 로 문서가 끊기거나 U+2028 로 스크립트가 깨지지 않게 한다. */
    private static String scriptSafeJson(Object value) throws JsonProcessingException {
        return JsonMappers.DEFAULT.writeValueAsString(value)
                .replace("<", "\\u003c").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
    }
}
