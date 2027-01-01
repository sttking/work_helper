package com.daquv.quviagent.runtime.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.websearch.WebSearch;
import com.daquv.quviagent.runtime.tool.websearch.WebSearchBackend;
import lombok.extern.slf4j.Slf4j;

/**
 * 배포가 정한 검색 백엔드로 공개 웹을 찾아 답과 출처를 돌려주는 내장 도구 — quvi-data 의 {@code SearchWeb} 과 같은 이름·같은 결과다.
 * 검색어가 이 배포 밖으로 나가므로 MCP 도구와 같은 감사를 게이트에서 지난다. 백엔드가 MCP 도구여도 모델은 그 도구가 아니라 이
 * 도구를 부른다 — 결과의 모양·거절·실패가 한 곳이다.
 */
@Slf4j
public final class SearchWebTool implements ToolHandler {

    public static final String NAME = "SearchWeb";

    private final ToolGate gate;
    private final WebSearch webSearch;

    public SearchWebTool(ToolGate gate, WebSearch webSearch) {
        this.gate = gate;
        this.webSearch = webSearch;
    }

    public static ToolDefinition definition() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("query"));
        schema.put("additionalProperties", false);
        schema.put("properties", Map.of("query", Map.of("type", "string", "minLength", 1,
                "description", "A self-contained question rewritten from the user's request")));
        return ToolDefinition.builder()
                .name(NAME)
                .description("Searches the public web and returns an answer grounded in what it found, with its "
                        + "sources. Use it only for outside facts — public standards and specifications, market "
                        + "prices, news, weather, public company information. Do not put this organization's own data "
                        + "in the query; get that from the data tools, and for a question that needs both search only "
                        + "the outside part. Returns sources (title and url of each page found; cite each url as given "
                        + "— it may be a redirect link), answer when the search service writes one (otherwise write it "
                        + "from the sources' snippet), grounded, and truncated when the answer was cut off. grounded "
                        + "false means nothing was found to back the answer — do not present it as fact. "
                        + "WEB_SEARCH_FAILED: the search did not run — say so, do not read it as nothing found. "
                        + "NOT_CONFIGURED: this deployment has no web search")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        Object raw = arguments.get("query");
        String query = raw instanceof String s ? s.strip() : "";
        if (query.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "query is required.");
        }
        return gate.callBuiltIn(control, NAME, Map.of("query", query), () -> search(control, query));
    }

    private String search(WorkflowControl control, String query) {
        try {
            WebSearchBackend backend = webSearch.backend(gate, control.workflowId());
            if (backend == null) {
                // 목록을 받은 뒤 운영자가 껐다.
                return ToolResponse.error(ToolResponse.NOT_CONFIGURED,
                        "Web search is not configured on this deployment — answer without it and say so.");
            }
            return ToolResponse.success(toData(backend.search(query)));
        } catch (WebSearchBackend.UserActionRequired e) {
            // 계정 연결은 다른 도구 호출로 풀리지 않는다 — 안내를 도구 결과로만 주면 모델이 무시하고 찾은 것 없이 답한다.
            String message = e.getMessage() == null || e.getMessage().isBlank()
                    ? "The web search tool needs you to link your account before it can search." : e.getMessage();
            return ToolResponse.error(ToolResponse.USER_ACTION_REQUIRED, message);
        } catch (WebSearchBackend.WebSearchException | RuntimeException e) {
            // 돌지 못한 검색도 감사의 결과 줄을 남기도록 여기서 봉투로 바꾼다.
            log.warn("SearchWeb 백엔드 호출 실패: {}", e.getMessage());
            return ToolResponse.error(ToolResponse.WEB_SEARCH_FAILED, "The web search failed: " + e.getMessage());
        }
    }

    static Map<String, Object> toData(WebSearchBackend.Result result) {
        Map<String, Object> data = new LinkedHashMap<>();
        if (result.answer() != null && !result.answer().isBlank()) {
            data.put("answer", result.answer());
        }
        List<Map<String, Object>> sources = result.sources().stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("title", s.title());
            m.put("url", s.url());
            if (s.snippet() != null) {
                m.put("snippet", s.snippet());
            }
            return m;
        }).toList();
        data.put("sources", sources);
        // 출처가 없는 답은 모델이 기억으로 쓴 것일 수 있다 — 사실로 내놓지 않게 알린다.
        data.put("grounded", !sources.isEmpty());
        if (result.truncated()) {
            data.put("truncated", true);
        }
        return data;
    }
}
