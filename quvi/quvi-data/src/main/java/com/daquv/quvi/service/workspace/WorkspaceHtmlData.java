package com.daquv.quvi.service.workspace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * HTML 문서 머리에 Data Endpoint 의 행을 {@code window.quvi} 로 끼운다 — Orchestrator 가 쓴 화면이 값을 읽는 길이다.
 * 끼운 값은 쓰는 순간의 스냅샷이다.
 *
 * <p>계약: 끼우기는 멱등이다 — 문서에 이미 이 클래스가 끼운 스크립트(옛 {@code queries} 모양 포함)가 있으면 걷어 내고 새로
 * 끼운다. 불러 온 파일을 다시 쓰면 그 안에 지난번 스크립트가 들어 있다.
 */
public final class WorkspaceHtmlData {

    /** Data Endpoint 하나를 이 사람으로 지금 돌린 payload. 없거나 남의 endpoint 면, 돌지 않으면 던진다 — 빈 결과로 삼키지 않는다. */
    @FunctionalInterface
    public interface EndpointSource {
        ObjectNode snapshot(String userId, String endpointId, Integer limit, String workflowId);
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

    private static final String DATASETS_KEY = ",datasets:";

    // 작업 공간의 문서에는 dataset 이 없다 — 값을 실은 읽기는 보고서가 되어야 돈다.
    private static final String NO_VALUES_HERE = "'endpoint '+id+' takes values only in a report or a Canvas draft'";

    // 보고서 안에서 endpoint(id) 는 그 endpoint 가 묶인 dataset 을 보고서 데이터 길(/api/datasets/dataset_N)로 다시 읽는다 —
    // 갱신·자동 갱신이 바꾼 행이 화면에 닿는 길은 이것뿐이다. 묶인 endpoint 는 행을 걷어 두었으므로 그 길이 답하지 않으면
    // (다리 없는 곳·공유 보고서의 읽기 실패) 빈 행을 준다. 함정: 그 길에 답하는 것이 다리만은 아니다 — 내려받은 HTML 파일은
    // 다리 없이 박아 둔 dataset 으로 답하므로(web_quvi ReportStandaloneHtml), 다리가 있을 때만 읽으면 파일이 빈 행이 된다.
    // 주소는 'dataset_N' 글자 그대로 싣는다 — chip 이 쓰이는지는 문서에서 그 글자를 찾아 판정한다.
    // '<' 를 쓰지 않는다 — 걷어 내기(INJECTED_SCRIPT)가 첫 </script> 를 끝으로 읽는다.
    // endpoint(id, {params}) 는 같은 길에 값을 실어 그 값으로 돈 행을 읽는다. 값을 실은 읽기가 실패하면 끼운 행으로 대신하지 않고
    // 실패한다 — 대신 받은 행은 그 값의 행이 아니다.
    private static final String LIVE_ENDPOINT_FN = "endpoint:function(id,o){var self=this,e=self.endpoints[id],k=self.datasets[id];"
            + "var ps=o&&o.params||{},q=Object.keys(ps).sort().map(function(n){"
            + "return encodeURIComponent(n)+'='+encodeURIComponent(String(ps[n]));}).join('&');"
            + "var snap=function(){return e?Promise.resolve(e):Promise.reject(new Error('no endpoint '+id));};"
            + "if(k===undefined)return q?Promise.reject(new Error(" + NO_VALUES_HERE + ")):snap();"
            + "var p=self._live||(self._live={}),c=id+'?'+q;if(p[c])return p[c];"
            + "return p[c]=fetch('/api/datasets/'+k+(q?'?'+q:'')).then(function(r){"
            + "if(!r.ok)return r.json().then(function(b){return b&&b.error;},function(){return null;})"
            + ".then(function(m){throw new Error(m||('HTTP '+r.status));});return r.json();})"
            + ".then(function(b){var rows=Array.isArray(b.data)?b.data:[];"
            + "var cols=e&&e.columns&&e.columns.length?e.columns:(rows.length?Object.keys(rows[0]).map(function(n){return {name:n};}):[]);"
            + "var v={endpointId:id,columns:cols,rows:rows,rowCount:rows.length,truncated:false,executedAt:null};"
            + "if(!q)self.endpoints[id]=v;return v;})"
            + ".catch(function(x){delete p[c];if(q)throw x;return snap();});}";

    // write(id, params) 는 문서가 품은 쓰기 endpoint 를 그 값으로 돌려 달라고 부모에게 청한다 — 부모가 사람에게 확인을 받고, 서버가 그
    // id 를 이 문서가 품었는지 다시 본다. 다리가 없으면(작업 공간의 파일) 돌 곳이 없어 실패한다. 결과는 서버가 돌려준 그대로
    // ({applied, message, statements})이고, 사람이 확인하지 않았거나 거절되면 실패한다.
    private static final String WRITE_FN = "write:function(id,ps){var self=this,b=window.__qvBridge;"
            + "if(!b)return Promise.reject(new Error('quvi.write runs only in a report or a Canvas draft'));"
            + "if(!self._w){self._w={n:0,p:{}};b.on(function(d){if(!d||d.type!=='report-call-write-response')return;"
            + "var f=self._w.p[d.requestId];if(!f)return;delete self._w.p[d.requestId];"
            + "if(d.ok)f[0](d.body);else f[1](new Error(d.error||'not run'));});}"
            + "var r='w'+(++self._w.n)+'-'+Date.now();return new Promise(function(res,rej){self._w.p[r]=[res,rej];"
            + "b.send({type:'report-call-write',endpointId:String(id),params:ps||{},requestId:r});});}";

    private WorkspaceHtmlData() {}

    /** 문서 머리 맨 앞에 끼운다 — 문서의 다른 스크립트보다 먼저 서야 읽을 수 있다. */
    public static String embed(String html, Map<String, Object> endpoints) throws JsonProcessingException {
        // queries·query 는 옛 이름이다 — 개명 전에 쓴 화면의 코드가 다시 쓰이며 그대로 남아 있어도 읽히게 한다.
        String script = ENDPOINTS_PREFIX + scriptSafeJson(endpoints)
                + ",endpoint:function(id,o){var e=this.endpoints[id];"
                + "if(o&&o.params&&Object.keys(o.params).length)return Promise.reject(new Error(" + NO_VALUES_HERE + "));"
                + "return e?Promise.resolve(e):Promise.reject(new Error('no endpoint '+id));}," + WRITE_FN + CLOSE;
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
    // 순서가 계약이다 — OpenInCanvas 가 이 순서로 새 endpoint 에 dataset 번호를 매긴다.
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

    /**
     * 끼운 스크립트를 보고서용으로 바꾼다 — {@code endpoint(id)} 가 {@code datasetIndex} 에 적힌 dataset 을 읽는다. 끼운 endpoint 는
     * 묶였든 아니든 열 정보만 남기고 행을 걷는다: 저장한 문서는 공유되면 여는 사람에게 그대로 가는데, 끼운 행은 쓴 사람으로 가린 값이다.
     * 묶이지 않은 endpoint 는 그래서 빈 행으로 보인다. 끼운 스크립트가 없으면 문서를 그대로 돌려준다.
     */
    public static String bindToDatasets(String html, Map<String, Integer> datasetIndex) throws JsonProcessingException {
        ObjectNode endpoints = embeddedEndpoints(html);
        if (endpoints == null) {
            return html;
        }
        Map<String, String> datasetKeys = new LinkedHashMap<>();
        datasetIndex.forEach((id, index) -> datasetKeys.put(id, "dataset_" + index));
        for (String id : endpointIdsOf(html)) {
            JsonNode embedded = endpoints.get(id);
            ObjectNode empty = endpoints.objectNode();
            empty.put("endpointId", id);
            empty.set("columns", embedded != null && embedded.has("columns") ? embedded.get("columns") : endpoints.arrayNode());
            empty.set("rows", endpoints.arrayNode());
            empty.put("rowCount", 0);
            empty.put("truncated", false);
            empty.putNull("executedAt");
            endpoints.set(id, empty);
        }
        String script = ENDPOINTS_PREFIX + scriptSafeJson(endpoints) + DATASETS_KEY + scriptSafeJson(datasetKeys) + ","
                + LIVE_ENDPOINT_FN + "," + WRITE_FN + CLOSE;
        Matcher m = INJECTED_SCRIPT.matcher(html);
        m.find();
        // 끼운 스크립트는 하나여야 한다 — 에이전트가 파일을 붙여 넣다 둘째 사본이 생기면 첫째만 걷을 때 둘째가 쓴 사람의 행을 든 채 뒤에서
        // window.quvi 를 다시 정해 공유 보고서에 그 행이 나간다. 첫 자리에 다시 쓴 스크립트를 두고 나머지는 모두 걷는다.
        String after = INJECTED_SCRIPT.matcher(html.substring(m.end())).replaceAll("");
        return html.substring(0, m.start()) + script + after;
    }

    /**
     * {@link #bindToDatasets} 가 문서에 적은 endpointId → dataset 번호. 묶인 것이 없거나 읽을 수 없으면 빈 map 이다.
     */
    public static Map<String, Integer> datasetIndexOf(String html) {
        Map<String, Integer> index = new LinkedHashMap<>();
        Matcher m = html == null ? null : INJECTED_SCRIPT.matcher(html);
        String prefix = m == null || !m.find() ? null : endpointsPrefixOf(m.group());
        if (prefix == null) {
            return index;
        }
        String body = m.group().substring(prefix.length());
        try (JsonParser parser = JsonMappers.DEFAULT.getFactory().createParser(body)) {
            JsonMappers.DEFAULT.readTree(parser);
            String rest = body.substring((int) parser.currentLocation().getCharOffset());
            if (!rest.startsWith(DATASETS_KEY)) {
                return index;
            }
            try (JsonParser keys = JsonMappers.DEFAULT.getFactory().createParser(rest.substring(DATASETS_KEY.length()))) {
                JsonNode node = JsonMappers.DEFAULT.readTree(keys);
                node.fields().forEachRemaining(e -> {
                    String key = e.getValue().asText("");
                    if (key.startsWith("dataset_")) {
                        try {
                            index.put(e.getKey(), Integer.parseInt(key.substring("dataset_".length())));
                        } catch (NumberFormatException ignored) {
                            // 이 클래스가 쓴 글자가 아니다 — 묶이지 않은 것으로 둔다.
                        }
                    }
                });
            }
        } catch (Exception e) {
            index.clear();
        }
        return index;
    }

    private static ObjectNode embeddedEndpoints(String html) {
        if (html == null) {
            return null;
        }
        Matcher m = INJECTED_SCRIPT.matcher(html);
        if (!m.find()) {
            return null;
        }
        String prefix = endpointsPrefixOf(m.group());
        if (prefix == null && m.group().startsWith(LEGACY_QUERIES_PREFIX)) {
            prefix = LEGACY_QUERIES_PREFIX;
        }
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

    private static String endpointsPrefixOf(String script) {
        return script.startsWith(ENDPOINTS_PREFIX) ? ENDPOINTS_PREFIX
                : script.startsWith(ASSIGNED_ENDPOINTS_PREFIX) ? ASSIGNED_ENDPOINTS_PREFIX : null;
    }

    /** {@code </script>} 로 문서가 끊기거나 U+2028 로 스크립트가 깨지지 않게 한다. */
    private static String scriptSafeJson(Object value) throws JsonProcessingException {
        return JsonMappers.DEFAULT.writeValueAsString(value)
                .replace("<", "\\u003c").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
    }
}
