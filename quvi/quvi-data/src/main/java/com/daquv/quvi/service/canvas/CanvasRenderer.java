package com.daquv.quvi.service.canvas;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;

@Slf4j
@Component
public class CanvasRenderer {

    // ===== path-based VFS build =====

    /**
     * 최소 베이스 — LLM 이 index.html 을 안 작성해도 빌드 가능하도록 fallback.
     * 정상 케이스에서는 LLM 이 index.html 을 직접 작성한다.
     */
    private static final String MINIMAL_BASE =
            "<!DOCTYPE html>\n<html lang=\"ko\">\n<head>\n<meta charset=\"UTF-8\">\n</head>\n<body>\n</body>\n</html>";

    /**
     * VFS 의 파일들을 합쳐 단일 HTML 산출 — 모든 경로 (Orchestrator 초안 / save / refresh /
     * detail / render-preview) 공통의 단일 빌드 진입점.
     *
     * <p>구성:
     * <ol>
     *   <li>{@code index.html} 가 베이스 골격</li>
     *   <li>{@code <head>} 안에 server-injected 스크립트 (Chart.js / lazy fetch override) + {@code styles.css}</li>
     *   <li>{@code </body>} 직전에 {@code data/*.js} (알파벳순) → {@code ui/*.js} (알파벳순)</li>
     * </ol>
     *
     * <p>데이터는 응답 본문에 인라인하지 않음. iframe 안의 {@code fetch('/api/datasets/dataset_N')}
     * 호출이 부모가 넘긴 포트({@code __qvBridge})로 parent ({@code canvas-iframe.js}) 에 위임되고, parent 가 진짜 backend
     * dataset endpoint 를 호출 ({@code reportId} 면
     * {@code /report/{id}/dataset/{idx}/rows}, {@code draftId} 면
     * {@code /canvas/drafts/{draftId}/{idx}/rows}). HTML 자체는 ~수십 KB
     * 로 가벼움 — 16MB ws 한도와 무관.
     *
     * @param entityType {@code "report"} (저장된 보고서) 또는 {@code "draft"} (저장 전 초안의 transient storage).
     * @param entityKey  {@code entityType} 이 {@code "report"} 면 {@code reportId.toString()},
     *                   {@code "draft"} 면 {@code draftId}.
     */
    public String renderVfsLazy(CanvasVirtualFs vfs, String entityType, String entityKey) {
        if (vfs == null || vfs.isEmpty()) return "";
        if (entityType == null || entityKey == null || entityKey.isBlank()) {
            throw new IllegalArgumentException(
                    "renderVfsLazy: entityType / entityKey are required");
        }
        return assembleFromVfs(vfs, dataScriptLazyFetch(entityType, entityKey));
    }

    /**
     * lazy-fetch fetch override 스크립트. inline 데이터를 박지 않고 entityType + entityKey 만
     * 박은 뒤, iframe 안의 {@code fetch('/api/datasets/dataset_N')} 호출을 부모가 넘긴 포트({@code __qvBridge})로
     * parent 에 위임한다. parent 가 entityType 에 따라 다른 backend endpoint 를 호출하고
     * {@code report-fetch-dataset-response} 메시지로 회신.
     *
     * <p>지원하는 fetch URL: {@code /api/datasets/dataset_{N}} 과, 값을 넣어 읽는 {@code /api/datasets/dataset_{N}?이름=값&…}.
     * 그 외 URL 은 reject — CSP {@code connect-src 'none'} 와 동일한 의도 (defense in depth). 값은 이름 → 글자로 풀어
     * 메시지에 싣는다 — 무엇을 받는지는 서버가 그 dataset 의 선언으로 가른다.
     */
    private String dataScriptLazyFetch(String entityType, String entityKey) {
        String safeType = jsStringLiteral(entityType);
        String safeKey = jsStringLiteral(entityKey);
        StringBuilder sb = new StringBuilder("<script>\n");
        sb.append("(function(){\n");
        sb.append("var ENTITY_TYPE=").append(safeType).append(";\n");
        sb.append("var ENTITY_KEY=").append(safeKey).append(";\n");
        sb.append("var __pending={};var __seq=0;\n");
        // 요청·응답은 부모가 주입하는 __qvBridge 포트로만 오간다. 포트가 없으면(iframe 밖) 요청을 막는다.
        sb.append("var bridge=window.__qvBridge;\n");
        sb.append("if(bridge)bridge.on(function(d){\n");
        sb.append("  if(!d||d.type!=='report-fetch-dataset-response')return;\n");
        sb.append("  var p=__pending[d.requestId];if(!p)return;\n");
        sb.append("  delete __pending[d.requestId];p(d);\n");
        sb.append("});\n");
        sb.append("window.fetch=function(input,init){\n");
        sb.append("  var url=typeof input==='string'?input:(input&&input.url);\n");
        sb.append("  var m=url&&url.match(/^\\/api\\/datasets\\/dataset_(\\d+)(?:\\?(.*))?$/);\n");
        sb.append("  if(!m||!bridge)return Promise.reject(new TypeError('Network request blocked: '+url));\n");
        sb.append("  var idx=parseInt(m[1],10);\n");
        sb.append("  var params=null;\n");
        sb.append("  if(m[2]){params={};try{m[2].split('&').forEach(function(pair){if(!pair)return;\n");
        sb.append("    var at=pair.indexOf('=');var dec=function(t){return decodeURIComponent(t.replace(/\\+/g,' '));};\n");
        sb.append("    params[dec(at<0?pair:pair.slice(0,at))]=at<0?'':dec(pair.slice(at+1));});}\n");
        sb.append("  catch(e){return Promise.reject(new TypeError('Malformed query: '+url));}}\n");
        sb.append("  var requestId=String(++__seq)+':'+Date.now();\n");
        sb.append("  return new Promise(function(resolve,reject){\n");
        sb.append("    __pending[requestId]=function(d){\n");
        sb.append("      var body=d.body||{error:'no body'};var status=d.status||0;\n");
        sb.append("      if(status===0){reject(new TypeError('Network error'));return;}\n");
        sb.append("      if(!window.__fetchedDatasets)window.__fetchedDatasets=new Set();\n");
        sb.append("      window.__fetchedDatasets.add(idx);\n");
        sb.append("      resolve(new Response(JSON.stringify(body),{status:status,headers:{'Content-Type':'application/json'}}));\n");
        sb.append("    };\n");
        sb.append("    try{bridge.send({type:'report-fetch-dataset',entityType:ENTITY_TYPE,entityKey:ENTITY_KEY,idx:idx,"
                + "params:params||undefined,requestId:requestId});}\n");
        sb.append("    catch(e){delete __pending[requestId];reject(e);}\n");
        sb.append("  });\n");
        sb.append("};\n");
        sb.append("})();\n");
        sb.append("</script>\n");
        return sb.toString();
    }

    /**
     * JS string literal — backslash / quote / newline / U+2028/2029 / closing script tag 의
     * inline-safe escape. 모든 분기에서 동일하게 결과 JS source 가 valid 가 되도록 보장.
     */
    private static String jsStringLiteral(String s) {
        if (s == null) return "''";
        StringBuilder out = new StringBuilder(s.length() + 2);
        out.append('\'');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '\'' -> out.append("\\'");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\u2028' -> out.append("\\u2028");
                case '\u2029' -> out.append("\\u2029");
                case '<' -> {
                    // </script> 차단을 위해 < 자체를 \x3c 로
                    out.append("\\x3c");
                }
                default -> out.append(c);
            }
        }
        out.append('\'');
        return out.toString();
    }

    private String assembleFromVfs(CanvasVirtualFs vfs, String dataScript) {
        // 꺼내기와 폴백을 한 식에 둔다 — 아래에서 base 를 다시 담아 쓰는 곳까지 non-null 이 유지된다.
        String raw = vfs.read("index.html");
        // 표식은 저장본에 없어도 여기서 붙는다 — 수정이 소스를 읽을 때도 같은 값이 붙어 화면과 맞는다.
        String base = (raw == null || raw.isBlank()) ? MINIMAL_BASE : CanvasElementIds.stamp(raw);

        // head injection: 차트 라이브러리/data globals/styles.css
        // 런타임 오류 캡처는 심지 않는다 — 부모(canvas-iframe.js)가 한 벌 심는다. 여기도 심으면 한 오류가 두 번 보고돼 Orchestrator 에 가는 오류 다섯 줄 중 둘을 차지한다.
        StringBuilder headInject = new StringBuilder();
        headInject.append("<script src=\"/shared-js/vendor/chart.umd.min.js\"></script>\n");
        headInject.append(dataScript);

        String stylesContent = vfs.read("styles.css");
        if (stylesContent != null && !stylesContent.isBlank()) {
            headInject.append("<style data-rid=\"styles.css\">")
                    .append(stylesContent).append("</style>\n");
        }

        // body injection: data/*.js → ui/*.js (각각 알파벳순)
        // DOM 준비된 후 실행되도록 body 끝 직전에 inject. data 가 ui 보다 먼저 — ui 가 data globals 를 읽기 위함.
        StringBuilder bodyInject = new StringBuilder();
        Map<String, String> snap = vfs.snapshot();
        for (Map.Entry<String, String> e : snap.entrySet()) {
            String path = e.getKey();
            if (path.startsWith("data/") && path.endsWith(".js")) {
                String wrapped = WrapperBuilder.wrapAsRidElement(path, e.getValue());
                if (wrapped != null) bodyInject.append(wrapped).append("\n");
            }
        }
        for (Map.Entry<String, String> e : snap.entrySet()) {
            String path = e.getKey();
            if (path.startsWith("ui/") && path.endsWith(".js")) {
                String wrapped = WrapperBuilder.wrapAsRidElement(path, e.getValue());
                if (wrapped != null) bodyInject.append(wrapped).append("\n");
            }
        }

        // head 삽입
        String result = base;
        if (result.toLowerCase(Locale.ROOT).contains("<head>")) {
            result = result.replaceFirst("(?i)<head>",
                    "<head>\n" + escapeReplacement(headInject.toString()));
        } else if (result.toLowerCase(Locale.ROOT).contains("</head>")) {
            result = result.replaceFirst("(?i)</head>",
                    escapeReplacement(headInject.toString()) + "\n</head>");
        } else {
            result = headInject + result;
        }

        // body 삽입
        if (result.toLowerCase(Locale.ROOT).contains("</body>")) {
            result = result.replaceFirst("(?i)</body>",
                    escapeReplacement(bodyInject.toString()) + "\n</body>");
        } else {
            result = result + "\n" + bodyInject;
        }

        return result;
    }

    private String escapeReplacement(String replacement) {
        return replacement.replace("\\", "\\\\").replace("$", "\\$");
    }
}
